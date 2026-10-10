package server_test

import (
	"bufio"
	"context"
	"encoding/json"
	"io"
	"net/http"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"

	"hearthlane-relay/internal/broker"
	"hearthlane-relay/internal/server"
	"hearthlane-relay/internal/state"
)

type sseClient struct {
	resp   *http.Response
	reader *bufio.Reader
	cancel context.CancelFunc
	once   sync.Once
}

func (c *sseClient) close() {
	c.once.Do(func() {
		c.cancel()
		_ = c.resp.Body.Close()
	})
}

func openSSE(t *testing.T, e *env) *sseClient {
	t.Helper()
	ctx, cancel := context.WithCancel(context.Background())
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, e.ts.URL+"/events", nil)
	if err != nil {
		cancel()
		t.Fatal(err)
	}
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		cancel()
		t.Fatal(err)
	}
	sc := &sseClient{resp: resp, reader: bufio.NewReader(resp.Body), cancel: cancel}
	t.Cleanup(sc.close)
	return sc
}

// readSSEEvent reads lines until a complete event frame (terminated by a blank
// line) carrying an event name or data is assembled. Comment lines are skipped.
func readSSEEvent(t *testing.T, r *bufio.Reader) (event, data string) {
	t.Helper()
	for {
		line, err := r.ReadString('\n')
		if err != nil {
			t.Fatalf("read SSE stream: %v", err)
		}
		line = strings.TrimRight(line, "\r\n")
		switch {
		case strings.HasPrefix(line, "event:"):
			event = strings.TrimSpace(strings.TrimPrefix(line, "event:"))
		case strings.HasPrefix(line, "data:"):
			data = strings.TrimSpace(strings.TrimPrefix(line, "data:"))
		case line == "":
			if event != "" || data != "" {
				return event, data
			}
		}
	}
}

func drainSub(sub *broker.Subscriber) {
	for {
		select {
		case _, ok := <-sub.Events():
			if !ok {
				return
			}
		default:
			return
		}
	}
}

func assertNoEvent(t *testing.T, sub *broker.Subscriber) {
	t.Helper()
	select {
	case ev := <-sub.Events():
		t.Fatalf("unexpected event: %+v", ev)
	default:
	}
}

func waitFor(t *testing.T, cond func() bool) {
	t.Helper()
	deadline := time.Now().Add(3 * time.Second)
	for time.Now().Before(deadline) {
		if cond() {
			return
		}
		time.Sleep(time.Millisecond)
	}
	t.Fatal("condition not met before deadline")
}

func TestSSEEndpointHeadersAndActiveComment(t *testing.T) {
	e := newTestServer(t)
	sc := openSSE(t, e)

	if ct := sc.resp.Header.Get("Content-Type"); ct != "text/event-stream" {
		t.Fatalf("unexpected Content-Type %q", ct)
	}
	if cc := sc.resp.Header.Get("Cache-Control"); cc != "no-cache" {
		t.Fatalf("unexpected Cache-Control %q", cc)
	}
	if xab := sc.resp.Header.Get("X-Accel-Buffering"); xab != "no" {
		t.Fatalf("unexpected X-Accel-Buffering %q", xab)
	}
	if resp := sc.resp.StatusCode; resp != http.StatusOK {
		t.Fatalf("unexpected status %d", resp)
	}

	line, err := sc.reader.ReadString('\n')
	if err != nil {
		t.Fatalf("read active comment: %v", err)
	}
	if got := strings.TrimRight(line, "\r\n"); got != ": connected" {
		t.Fatalf("expected active stream comment, got %q", got)
	}
}

func TestSSEEventFormat(t *testing.T) {
	e := newTestServer(t)
	sc := openSSE(t, e)

	mustDo(t, e, "PUT", locationURL(e, "d1"), map[string]any{"latitude": 1, "longitude": 2})

	event, data := readSSEEvent(t, sc.reader)
	if event != "location.updated" {
		t.Fatalf("unexpected event name %q", event)
	}
	if data != `{"deviceId":"d1"}` {
		t.Fatalf("unexpected event data %q", data)
	}
	if strings.Contains(data, "latitude") || strings.Contains(data, "longitude") ||
		strings.Contains(data, "accuracy") || strings.Contains(data, "provider") ||
		strings.Contains(data, "EpochMs") {
		t.Fatalf("event must not carry location fields: %s", data)
	}
}

func TestSSEKeepaliveComment(t *testing.T) {
	dir := t.TempDir()
	e := newTestServerWithOptions(t, filepath.Join(dir, "state.json"), state.New(),
		server.WithKeepalive(2*time.Millisecond))
	sc := openSSE(t, e)

	// The first line is the active-stream comment; keepalives follow.
	if _, err := sc.reader.ReadString('\n'); err != nil {
		t.Fatalf("read active comment: %v", err)
	}
	for i := 0; i < 100; i++ {
		line, err := sc.reader.ReadString('\n')
		if err != nil {
			t.Fatalf("read keepalive: %v", err)
		}
		if strings.TrimRight(line, "\r\n") == ": keepalive" {
			return
		}
	}
	t.Fatal("no keepalive comment observed")
}

func TestNoEventOnRejectedOrdering(t *testing.T) {
	e := newTestServer(t)
	sub := e.srv.Broker().Subscribe()
	defer e.srv.Broker().Unsubscribe(sub)

	newer := int64(2000)
	mustDo(t, e, "PUT", locationURL(e, "d1"), locBody(1, 2, &newer))
	drainSub(sub) // consume the accepted update

	older := int64(1000)
	resp, _ := doRequest(t, e, "PUT", locationURL(e, "d1"), locBody(9, 9, &older))
	if resp.StatusCode != http.StatusConflict {
		t.Fatalf("expected 409, got %d", resp.StatusCode)
	}
	assertNoEvent(t, sub)
}

func TestNoEventOnInvalidInput(t *testing.T) {
	e := newTestServer(t)
	sub := e.srv.Broker().Subscribe()
	defer e.srv.Broker().Unsubscribe(sub)

	for _, body := range []string{`{}`, `not json`, `{"latitude":91,"longitude":0}`, ``} {
		req, err := http.NewRequest("PUT", locationURL(e, "d1"), strings.NewReader(body))
		if err != nil {
			t.Fatal(err)
		}
		resp, err := http.DefaultClient.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		_, _ = io.Copy(io.Discard, resp.Body)
		resp.Body.Close()
		if resp.StatusCode != http.StatusBadRequest {
			t.Fatalf("body %q: expected 400, got %d", body, resp.StatusCode)
		}
	}
	assertNoEvent(t, sub)
}

func TestNoEventOnPersistenceFailure(t *testing.T) {
	e := newFailingPathServer(t)
	sub := e.srv.Broker().Subscribe()
	defer e.srv.Broker().Unsubscribe(sub)

	ts := int64(2000)
	resp, _ := doRequest(t, e, "PUT", locationURL(e, "d1"), locBody(1, 2, &ts))
	if resp.StatusCode != http.StatusInternalServerError {
		t.Fatalf("expected 500, got %d", resp.StatusCode)
	}
	assertNoEvent(t, sub)
}

func TestNoEventOnHeartbeatOnlyUpdate(t *testing.T) {
	e := newTestServer(t)
	sub := e.srv.Broker().Subscribe()
	defer e.srv.Broker().Unsubscribe(sub)

	ts := int64(2000)
	mustDo(t, e, "PUT", locationURL(e, "d1"), locBody(1, 2, &ts))
	drainSub(sub) // consume the accepted update

	// Equal timestamp, different coordinates: accepted as heartbeat, no event.
	mustDo(t, e, "PUT", locationURL(e, "d1"), locBody(3, 4, &ts))
	assertNoEvent(t, sub)
}

func TestEventOnAcceptedLocationChange(t *testing.T) {
	e := newTestServer(t)
	sub := e.srv.Broker().Subscribe()
	defer e.srv.Broker().Unsubscribe(sub)

	older := int64(1000)
	newer := int64(2000)
	mustDo(t, e, "PUT", locationURL(e, "d1"), locBody(1, 2, &older))
	mustDo(t, e, "PUT", locationURL(e, "d2"), locBody(3, 4, &newer))

	// Each accepted publish emits a location.updated event, and the device's
	// first qualifying activity also emits a presence.updated (online) event.
	got := map[string]bool{}
	for i := 0; i < 4; i++ {
		select {
		case ev := <-sub.Events():
			if ev.Type == "" {
				got[ev.DeviceID] = true
			}
		default:
			t.Fatalf("expected 4 events, got %d", i)
		}
	}
	if !got["d1"] || !got["d2"] {
		t.Fatalf("unexpected location events: %+v", got)
	}
}

func TestNoEventWithoutSubscribers(t *testing.T) {
	e := newTestServer(t)
	// A publish with no subscribers must not block or fail the write.
	mustDo(t, e, "PUT", locationURL(e, "d1"), locBody(1, 2, nil))
}

func TestSSEDisconnectCleanup(t *testing.T) {
	e := newTestServer(t)
	sc := openSSE(t, e)
	if got := e.srv.Broker().SubscriberCount(); got != 1 {
		t.Fatalf("expected 1 subscriber, got %d", got)
	}
	sc.close()
	waitFor(t, func() bool { return e.srv.Broker().SubscriberCount() == 0 })
}

func TestSSEGracefulShutdownEndsStreams(t *testing.T) {
	e := newTestServer(t)
	sc := openSSE(t, e)
	if got := e.srv.Broker().SubscriberCount(); got != 1 {
		t.Fatalf("expected 1 subscriber, got %d", got)
	}

	e.srv.Close()
	waitFor(t, func() bool { return e.srv.Broker().SubscriberCount() == 0 })

	done := make(chan struct{})
	go func() {
		_, _ = io.Copy(io.Discard, sc.resp.Body)
		close(done)
	}()
	select {
	case <-done:
	case <-time.After(3 * time.Second):
		t.Fatal("stream did not end after graceful shutdown")
	}
}

func TestSlowSubscriberDoesNotBlockLocationWrites(t *testing.T) {
	dir := t.TempDir()
	e := newTestServerWithOptions(t, filepath.Join(dir, "state.json"), state.New(),
		server.WithQueueSize(1))
	sub := e.srv.Broker().Subscribe()
	defer e.srv.Broker().Unsubscribe(sub)
	// The subscriber is never read from, so its single-slot queue overflows and
	// the broker disconnects it. Location writes must keep succeeding.

	const writes = 50
	statuses := make(chan int, writes)
	go func() {
		for i := 0; i < writes; i++ {
			body, _ := json.Marshal(map[string]any{
				"latitude": i, "longitude": i, "recordedAtEpochMs": i + 1,
			})
			req, _ := http.NewRequest("PUT", locationURL(e, "d1"), strings.NewReader(string(body)))
			resp, err := http.DefaultClient.Do(req)
			if err != nil {
				statuses <- -1
				return
			}
			_, _ = io.Copy(io.Discard, resp.Body)
			resp.Body.Close()
			statuses <- resp.StatusCode
		}
	}()
	for i := 0; i < writes; i++ {
		select {
		case st := <-statuses:
			if st != http.StatusNoContent {
				t.Fatalf("location write returned status %d", st)
			}
		case <-time.After(5 * time.Second):
			t.Fatal("location writes blocked by a slow subscriber")
		}
	}
	if got := e.srv.Broker().SubscriberCount(); got != 0 {
		t.Fatalf("overflowing subscriber must be disconnected, got %d", got)
	}
}

func TestConcurrentPublishAndSubscription(t *testing.T) {
	e := newTestServer(t)
	b := e.srv.Broker()
	const workers = 16
	var wg sync.WaitGroup
	for i := 0; i < workers; i++ {
		wg.Add(1)
		go func(i int) {
			defer wg.Done()
			for j := 0; j < 100; j++ {
				sub := b.Subscribe()
				if sub == nil {
					continue
				}
				b.Publish(broker.Event{DeviceID: "d1"})
				select {
				case <-sub.Events():
				default:
				}
				b.Unsubscribe(sub)
			}
		}(i)
	}
	wg.Wait()
}

func TestEventsEndpointMethodNotAllowed(t *testing.T) {
	e := newTestServer(t)
	resp, _ := doRequest(t, e, "POST", e.ts.URL+"/events", nil)
	if resp.StatusCode != http.StatusMethodNotAllowed {
		t.Fatalf("expected 405, got %d", resp.StatusCode)
	}
}

func TestExistingAPIUnaffectedByEvents(t *testing.T) {
	e := newTestServer(t)
	sc := openSSE(t, e)
	_ = sc

	mustDo(t, e, "PUT", locationURL(e, "d1"), map[string]any{
		"latitude": -23.55, "longitude": -46.63, "accuracy": 50, "recordedAtEpochMs": 1234567890000,
	})
	_, data := mustDo(t, e, "GET", locationURL(e, "d1"), nil)
	var loc struct {
		Latitude  float64 `json:"latitude"`
		Longitude float64 `json:"longitude"`
	}
	if err := json.Unmarshal(data, &loc); err != nil {
		t.Fatal(err)
	}
	if loc.Latitude != -23.55 || loc.Longitude != -46.63 {
		t.Fatalf("GET location affected by SSE: %+v", loc)
	}
	_, list := mustDo(t, e, "GET", e.ts.URL+"/devices", nil)
	if !strings.Contains(string(list), `"deviceId":"d1"`) {
		t.Fatalf("GET /devices affected by SSE: %s", list)
	}
}
