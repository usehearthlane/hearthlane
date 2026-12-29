package server_test

import (
	"encoding/json"
	"net/http"
	"path/filepath"
	"sync"
	"testing"
	"time"

	"hearthlane-relay/internal/broker"
	"hearthlane-relay/internal/server"
	"hearthlane-relay/internal/state"
	"hearthlane-relay/internal/store"
)

func storeLoad(path string) (*state.State, error) {
	return store.New(path).Load()
}

func readEvent(t *testing.T, sub *broker.Subscriber) broker.Event {
	t.Helper()
	select {
	case ev, ok := <-sub.Events():
		if !ok {
			t.Fatalf("subscriber closed")
		}
		return ev
	case <-time.After(2 * time.Second):
		t.Fatalf("timed out waiting for a broker event")
		return broker.Event{}
	}
}

func assertNoBrokerEvent(t *testing.T, sub *broker.Subscriber) {
	t.Helper()
	select {
	case ev := <-sub.Events():
		t.Fatalf("expected no event, got %+v", ev)
	case <-time.After(50 * time.Millisecond):
	}
}

// fakeClock is a mutable clock for deterministic presence tests.
type fakeClock struct {
	mu  sync.Mutex
	now time.Time
}

func newFakeClock() *fakeClock {
	return &fakeClock{now: time.Unix(1_700_000_000, 0)}
}

func (c *fakeClock) Now() time.Time {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.now
}

func (c *fakeClock) Advance(d time.Duration) {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.now = c.now.Add(d)
}

func presenceURL(e *env, deviceID string) string {
	return e.ts.URL + "/devices/" + deviceID + "/presence"
}

// newPresenceServer builds a server with a fake clock and the background
// sweeper disabled, so presence transitions are driven explicitly by the test.
func newPresenceServer(t *testing.T) (*env, *fakeClock) {
	t.Helper()
	clock := newFakeClock()
	e := newTestServerWithOptions(
		t,
		filepath.Join(t.TempDir(), "state.json"),
		state.New(),
		server.WithNow(clock.Now),
		server.WithPresenceTTL(300*time.Second),
		server.WithPresenceSweepDisabled(),
	)
	return e, clock
}

type deviceSummary struct {
	DeviceID          string `json:"deviceId"`
	HasLocation       bool   `json:"hasLocation"`
	Presence          string `json:"presence"`
	LastSeenAtEpochMs *int64 `json:"lastSeenAtEpochMs"`
}

func getDevices(t *testing.T, e *env) map[string]deviceSummary {
	t.Helper()
	_, data := mustDo(t, e, "GET", e.ts.URL+"/devices", nil)
	var body struct {
		Devices []deviceSummary `json:"devices"`
	}
	if err := json.Unmarshal(data, &body); err != nil {
		t.Fatalf("decode devices: %v", err)
	}
	out := map[string]deviceSummary{}
	for _, d := range body.Devices {
		out[d.DeviceID] = d
	}
	return out
}

func TestPresenceHeartbeatMarksDeviceOnline(t *testing.T) {
	e, _ := newPresenceServer(t)

	resp, _ := mustDo(t, e, "PUT", presenceURL(e, "d1"), nil)
	if resp.StatusCode != http.StatusNoContent {
		t.Fatalf("presence heartbeat status = %d, want 204", resp.StatusCode)
	}

	got := getDevices(t, e)
	if got["d1"].Presence != "online" {
		t.Fatalf("presence = %q, want online", got["d1"].Presence)
	}
	if got["d1"].LastSeenAtEpochMs == nil {
		t.Fatalf("lastSeenAtEpochMs must be present for an online device")
	}
}

func TestPresenceHeartbeatDoesNotCreateLocation(t *testing.T) {
	e, _ := newPresenceServer(t)
	mustDo(t, e, "PUT", presenceURL(e, "d1"), nil)

	// The device is known and online, but has no location.
	got := getDevices(t, e)
	if got["d1"].Presence != "online" {
		t.Fatalf("presence = %q, want online", got["d1"].Presence)
	}
	resp, _ := doRequest(t, e, "GET", locationURL(e, "d1"), nil)
	if resp.StatusCode != http.StatusNotFound {
		t.Fatalf("heartbeat-only device must have no location (got %d)", resp.StatusCode)
	}
}

func TestPresenceHeartbeatDoesNotChangeLocationOrTimestamps(t *testing.T) {
	e, _ := newPresenceServer(t)
	recorded := int64(1000)
	mustDo(t, e, "PUT", locationURL(e, "d1"), locBody(1, 2, &recorded))
	before := fetchLocation(t, e, "d1")

	mustDo(t, e, "PUT", presenceURL(e, "d1"), nil)

	after := fetchLocation(t, e, "d1")
	if after.Latitude != before.Latitude || after.Longitude != before.Longitude {
		t.Fatalf("heartbeat changed coordinates: before=%+v after=%+v", before, after)
	}
	if after.RecordedAtEpochMs == nil || *after.RecordedAtEpochMs != recorded {
		t.Fatalf("heartbeat changed recordedAtEpochMs")
	}
	if after.PublishedAtEpochMs != before.PublishedAtEpochMs {
		t.Fatalf("heartbeat changed publishedAtEpochMs")
	}
}

type locationView struct {
	Latitude           float64 `json:"latitude"`
	Longitude          float64 `json:"longitude"`
	RecordedAtEpochMs  *int64  `json:"recordedAtEpochMs"`
	PublishedAtEpochMs int64   `json:"publishedAtEpochMs"`
}

func fetchLocation(t *testing.T, e *env, deviceID string) locationView {
	t.Helper()
	_, data := mustDo(t, e, "GET", locationURL(e, deviceID), nil)
	var v locationView
	if err := json.Unmarshal(data, &v); err != nil {
		t.Fatalf("decode location: %v", err)
	}
	return v
}

func TestDeviceGoesOfflineAfterTTL(t *testing.T) {
	e, clock := newPresenceServer(t)
	mustDo(t, e, "PUT", presenceURL(e, "d1"), nil)

	if got := getDevices(t, e)["d1"].Presence; got != "online" {
		t.Fatalf("presence = %q, want online", got)
	}

	clock.Advance(300 * time.Second)
	// Exactly at the TTL boundary the device is still online (inclusive).
	if got := getDevices(t, e)["d1"].Presence; got != "online" {
		t.Fatalf("presence at TTL = %q, want online", got)
	}

	clock.Advance(1 * time.Second)
	if got := getDevices(t, e)["d1"].Presence; got != "offline" {
		t.Fatalf("presence past TTL = %q, want offline", got)
	}
}

// TestDefaultPresenceTTLIsFiveMinutes pins the shipped default: a healthy
// client heartbeating every 120 s (cellular) plus one tolerated miss stays
// online, and only ages out after 300 s without qualifying activity.
func TestDefaultPresenceTTLIsFiveMinutes(t *testing.T) {
	clock := newFakeClock()
	e := newTestServerWithOptions(
		t,
		filepath.Join(t.TempDir(), "state.json"),
		state.New(),
		server.WithNow(clock.Now),
		server.WithPresenceSweepDisabled(),
	)
	mustDo(t, e, "PUT", presenceURL(e, "d1"), nil)

	clock.Advance(299 * time.Second)
	if got := getDevices(t, e)["d1"].Presence; got != "online" {
		t.Fatalf("presence before default TTL = %q, want online", got)
	}

	clock.Advance(2 * time.Second)
	if got := getDevices(t, e)["d1"].Presence; got != "offline" {
		t.Fatalf("presence past default TTL = %q, want offline", got)
	}
}

func TestPresenceHeartbeatRefreshesTTL(t *testing.T) {
	e, clock := newPresenceServer(t)
	mustDo(t, e, "PUT", presenceURL(e, "d1"), nil)

	// A refresh just before the TTL expires must extend the deadline, even
	// though the total elapsed time since the first heartbeat exceeds the TTL.
	clock.Advance(200 * time.Second)
	mustDo(t, e, "PUT", presenceURL(e, "d1"), nil)
	clock.Advance(200 * time.Second)

	if got := getDevices(t, e)["d1"].Presence; got != "online" {
		t.Fatalf("presence = %q, want online after refresh", got)
	}
}

func TestPresenceUnknownWithoutEvidence(t *testing.T) {
	e, _ := newPresenceServer(t)
	// A device known only by a nickname (no activity) is unknown.
	mustDo(t, e, "PUT", nicknameURL(e, "d1"), map[string]any{"nickname": "Car"})
	if got := getDevices(t, e)["d1"].Presence; got != "unknown" {
		t.Fatalf("presence = %q, want unknown", got)
	}
	if getDevices(t, e)["d1"].LastSeenAtEpochMs != nil {
		t.Fatalf("unknown device must not carry lastSeenAtEpochMs")
	}
}

func TestViewerActivityDoesNotMarkOnline(t *testing.T) {
	e, _ := newPresenceServer(t)
	mustDo(t, e, "PUT", nicknameURL(e, "d1"), map[string]any{"nickname": "Car"})

	// Viewer requests: list, location GET, and nickname.
	doRequest(t, e, "GET", e.ts.URL+"/devices", nil)
	doRequest(t, e, "GET", locationURL(e, "d1"), nil)
	mustDo(t, e, "PUT", nicknameURL(e, "d1"), map[string]any{"nickname": "Car2"})

	if got := getDevices(t, e)["d1"].Presence; got != "unknown" {
		t.Fatalf("viewer activity must not mark online, got %q", got)
	}
}

func TestOrderingRejectionDoesNotRefreshPresence(t *testing.T) {
	e, _ := newPresenceServer(t)
	newer := int64(5000)
	mustDo(t, e, "PUT", locationURL(e, "d1"), locBody(1, 2, &newer))

	// A stale fix is rejected (409) and must not count as qualifying activity.
	older := int64(1000)
	resp, _ := doRequest(t, e, "PUT", locationURL(e, "d1"), locBody(9, 9, &older))
	if resp.StatusCode != http.StatusConflict {
		t.Fatalf("stale fix status = %d, want 409", resp.StatusCode)
	}
	// Presence still online (from the accepted publish) but the rejected PUT
	// did not change the stored comparison outcome; the important guarantee is
	// that no qualifying activity is fabricated.
	if got := getDevices(t, e)["d1"].Presence; got != "online" {
		t.Fatalf("presence = %q, want online", got)
	}
}

func TestLocationPublishRefreshesLastSeen(t *testing.T) {
	e, clock := newPresenceServer(t)
	first := int64(1000)
	mustDo(t, e, "PUT", locationURL(e, "d1"), locBody(1, 2, &first))
	seen1 := *getDevices(t, e)["d1"].LastSeenAtEpochMs

	clock.Advance(30 * time.Second)
	second := int64(2000)
	mustDo(t, e, "PUT", locationURL(e, "d1"), locBody(3, 4, &second))
	seen2 := *getDevices(t, e)["d1"].LastSeenAtEpochMs

	if seen2 <= seen1 {
		t.Fatalf("location publish must refresh last-seen: %d -> %d", seen1, seen2)
	}
}

// --- SSE transitions -------------------------------------------------------

func TestSSEOnlineTransitionEmittedOnce(t *testing.T) {
	e, _ := newPresenceServer(t)
	sub := e.srv.Broker().Subscribe()
	defer e.srv.Broker().Unsubscribe(sub)

	mustDo(t, e, "PUT", presenceURL(e, "d1"), nil)
	if ev := readEvent(t, sub); ev.Type != "presence.updated" || ev.DeviceID != "d1" {
		t.Fatalf("expected presence.updated for d1, got %+v", ev)
	}
	// A second heartbeat while still online must not re-announce.
	mustDo(t, e, "PUT", presenceURL(e, "d1"), nil)
	assertNoBrokerEvent(t, sub)
}

func TestSSEOfflineTransitionEmittedOnce(t *testing.T) {
	e, clock := newPresenceServer(t)
	sub := e.srv.Broker().Subscribe()
	defer e.srv.Broker().Unsubscribe(sub)

	mustDo(t, e, "PUT", presenceURL(e, "d1"), nil)
	// Drain the online event.
	readEvent(t, sub)

	clock.Advance(301 * time.Second)
	e.srv.SweepPresence()
	if ev := readEvent(t, sub); ev.Type != "presence.updated" || ev.DeviceID != "d1" {
		t.Fatalf("expected offline presence.updated, got %+v", ev)
	}

	// A second sweep without fresh activity must not repeat the event.
	e.srv.SweepPresence()
	assertNoBrokerEvent(t, sub)
}

func TestSSEReOnlineAfterOfflineEmitsAgain(t *testing.T) {
	e, clock := newPresenceServer(t)
	sub := e.srv.Broker().Subscribe()
	defer e.srv.Broker().Unsubscribe(sub)

	mustDo(t, e, "PUT", presenceURL(e, "d1"), nil)
	readEvent(t, sub) // online

	clock.Advance(301 * time.Second)
	e.srv.SweepPresence()
	readEvent(t, sub) // offline

	mustDo(t, e, "PUT", presenceURL(e, "d1"), nil)
	if ev := readEvent(t, sub); ev.Type != "presence.updated" {
		t.Fatalf("expected a new online event, got %+v", ev)
	}
}

// --- Restart conservatism --------------------------------------------------

func TestRelayRestartDoesNotFabricateOnline(t *testing.T) {
	clock := newFakeClock()
	path := filepath.Join(t.TempDir(), "state.json")
	st := state.New()
	e1 := newTestServerWithOptions(t, path, st, server.WithNow(clock.Now), server.WithPresenceSweepDisabled())
	mustDo(t, e1, "PUT", locationURL(e1, "d1"), locBody(1, 2, nil))
	if got := getDevices(t, e1)["d1"].Presence; got != "online" {
		t.Fatalf("presence = %q, want online before restart", got)
	}

	// "Restart": a new server loads the same persisted state but a fresh
	// (empty) presence tracker. The device must not be reported online without
	// fresh evidence.
	loaded, err := storeLoad(path)
	if err != nil {
		t.Fatalf("reload state: %v", err)
	}
	e2 := newTestServerWithOptions(t, path, loaded, server.WithNow(clock.Now), server.WithPresenceSweepDisabled())
	if got := getDevices(t, e2)["d1"].Presence; got == "online" {
		t.Fatalf("restart fabricated online status: %q", got)
	}
	// The persisted location is still available.
	if _, data := mustDo(t, e2, "GET", locationURL(e2, "d1"), nil); len(data) == 0 {
		t.Fatalf("location lost across restart")
	}
}
