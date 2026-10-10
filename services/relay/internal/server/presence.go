package server

import (
	"sync"
	"time"
)

// Presence statuses reported to viewers. Unknown means the relay currently has
// no last-seen evidence for the device (for example after a relay restart, or
// before the device's first qualifying communication in this process).
const (
	presenceOnline  = "online"
	presenceOffline = "offline"
	presenceUnknown = "unknown"
)

// Presence is the ephemeral device-presence tracker.
//
// Presence is deliberately NOT persisted:
//   - the online/offline TTL is short (90 s), so a missed persist would both be
//     pointless and outlive its usefulness;
//   - after a relay restart a device is only reported online once fresh
//     qualifying communication arrives (a heartbeat or an accepted location
//     publish), so a restart can never fabricate an online state from stale
//     data;
//   - keeping it out of the persisted Device/state means heartbeats never
//     trigger a state-file write.
//
// "Last seen" uses server-received time only ([now]); client timestamps never
// influence it. Viewer activity (GETs and the SSE subscription itself) never
// touches this tracker.
//
// SSE deduplication: [emittedOnline] records the last transition polarity that
// was announced per device, so redundant status events are never published.
// The reported status is always derived from lastSeen + the TTL; the tracker
// only decides whether that status is new.
type Presence struct {
	mu sync.Mutex

	now func() time.Time
	ttl time.Duration

	lastSeen     map[string]time.Time
	emittedOnline map[string]bool
}

// NewPresence returns an empty tracker using [now] for timestamps and [ttl]
// for the online/offline threshold.
func NewPresence(now func() time.Time, ttl time.Duration) *Presence {
	return &Presence{
		now:           now,
		ttl:           ttl,
		lastSeen:      make(map[string]time.Time),
		emittedOnline: make(map[string]bool),
	}
}

// Status returns the current presence status for [deviceID]: [presenceOnline]
// when a qualifying communication happened within the TTL, [presenceOffline]
// when the last qualifying communication aged beyond the TTL, and
// [presenceUnknown] when there is no last-seen evidence at all.
func (p *Presence) Status(deviceID string) string {
	p.mu.Lock()
	defer p.mu.Unlock()
	return p.statusLocked(deviceID, p.now())
}

func (p *Presence) statusLocked(deviceID string, now time.Time) string {
	last, ok := p.lastSeen[deviceID]
	if !ok {
		return presenceUnknown
	}
	if now.Sub(last) <= p.ttl {
		return presenceOnline
	}
	return presenceOffline
}

// LastSeenEpochMs returns the server-received epoch ms of the last qualifying
// communication for [deviceID], or 0 when there is none (also 0 when the time
// source is zero).
func (p *Presence) LastSeenEpochMs(deviceID string) int64 {
	p.mu.Lock()
	defer p.mu.Unlock()
	last, ok := p.lastSeen[deviceID]
	if !ok {
		return 0
	}
	return last.UnixMilli()
}

// Touch records a qualifying communication at the current time and reports
// whether the device transitioned to online (true) or was already online
// (false). The first qualifying communication of a device is an online
// transition. Callers publish a presence event only when true, so an already
// online device is never re-announced.
func (p *Presence) Touch(deviceID string) bool {
	p.mu.Lock()
	defer p.mu.Unlock()
	now := p.now()
	p.lastSeen[deviceID] = now
	if p.emittedOnline[deviceID] {
		// Already announced online; a heartbeat only refreshes the TTL.
		return false
	}
	p.emittedOnline[deviceID] = true
	return true
}

// Sweep ages devices whose last qualifying communication crossed the TTL. It
// returns the device IDs that transitioned from online to offline so the
// caller can publish the (single) offline event for each. Idempotent: a device
// is reported at most once until new qualifying communication revives it.
func (p *Presence) Sweep() []string {
	p.mu.Lock()
	defer p.mu.Unlock()
	now := p.now()
	var aged []string
	for deviceID, online := range p.emittedOnline {
		if !online {
			continue
		}
		last, ok := p.lastSeen[deviceID]
		if !ok {
			continue
		}
		if now.Sub(last) > p.ttl {
			p.emittedOnline[deviceID] = false
			aged = append(aged, deviceID)
		}
	}
	return aged
}

// DeviceIDs returns the device identifiers currently known to the presence
// tracker (those that have communicated qualifying activity in this process).
func (p *Presence) DeviceIDs() []string {
	p.mu.Lock()
	defer p.mu.Unlock()
	ids := make([]string, 0, len(p.lastSeen))
	for id := range p.lastSeen {
		ids = append(ids, id)
	}
	return ids
}

// ResetForTest clears all tracker state so an isolated test starts fresh.
func (p *Presence) ResetForTest() {
	p.mu.Lock()
	defer p.mu.Unlock()
	p.lastSeen = make(map[string]time.Time)
	p.emittedOnline = make(map[string]bool)
}