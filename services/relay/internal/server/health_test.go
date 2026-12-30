package server_test

import (
	"net/http"
	"strings"
	"testing"
)

func TestHealthReturnsOKWithoutSideEffects(t *testing.T) {
	e, _ := newPresenceServer(t)
	registerDevice(t, e, "d1")
	sub := e.srv.Broker().Subscribe()
	defer e.srv.Broker().Unsubscribe(sub)

	resp, data := doRequest(t, e, "GET", e.ts.URL+"/health", nil)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("health status = %d, want 200: %s", resp.StatusCode, data)
	}
	if ct := resp.Header.Get("Content-Type"); !strings.Contains(ct, "application/json") {
		t.Fatalf("health content type = %q, want application/json", ct)
	}
	if got := strings.TrimSpace(string(data)); got != `{"status":"ok"}` {
		t.Fatalf("health body = %q, want {\"status\":\"ok\"}", got)
	}
	// The probe must never register, refresh presence, or publish SSE.
	assertNoBrokerEvent(t, sub)
	devices := getDevices(t, e)
	if len(devices) != 1 {
		t.Fatalf("health probe changed device list: %+v", devices)
	}
	d1 := devices["d1"]
	if d1.Presence != "offline" || d1.LastSeenAtEpochMs != nil {
		t.Fatalf("health probe changed presence: %+v", d1)
	}
}

func TestHealthReturns503AfterShutdownBegins(t *testing.T) {
	e, _ := newPresenceServer(t)

	resp, data := doRequest(t, e, "GET", e.ts.URL+"/health", nil)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("health before shutdown = %d, want 200: %s", resp.StatusCode, data)
	}

	e.srv.Close()

	resp, data = doRequest(t, e, "GET", e.ts.URL+"/health", nil)
	if resp.StatusCode != http.StatusServiceUnavailable {
		t.Fatalf("health during shutdown = %d, want 503: %s", resp.StatusCode, data)
	}
	if got := strings.TrimSpace(string(data)); got != `{"status":"unhealthy"}` {
		t.Fatalf("unhealthy body = %q, want {\"status\":\"unhealthy\"}", got)
	}
}
