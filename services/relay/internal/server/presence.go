package server

import (
	"sync"
	"time"
)

// Presence statuses reported to viewers. Presence is two-state: a registered
// device without fresh qualifying activity is offline, including after a relay
// restart and before its first activity in this process.
const (
	presenceOnline  = "online"
	presenceOffline = "offline"
)

// Presence is the ephemeral device-presence tracker.
//
// Presence is deliberately NOT persisted:
//   - the online/offline TTL is short, so a missed persist would both be
//     pointless and outlive its usefulness;
//   - after a relay restart a device is only reported online once fresh
//     qualifying communication arrives (a heartbeat or an accepted location
//     publish), so a restart can never fabricate an online state from stale
//     data; a registered device with no fresh activity is offline;
//   - keeping it out of the persisted Device/state means heartbeats never
//     trigger a state-file write.
//
// "Last seen" uses server-received time only ([now]); client timestamps never
// influence it. Viewer activity (GETs and the SSE subscription itself) never
// touches this tracker.
//
// SSE deduplication: [emittedOnline] records the last transition polarity that
// was announced per device, so redundant status events are never published.
// The reported status is always derived from lastSeen + the TTL; expired
// entries are deleted by Sweep and announced once as online→offline.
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
// when a qualifying communication happened within the TTL, or [presenceOffline]
// when there is no fresh qualifying activity (including no tracker entry at all,
// for example after a relay restart).
func (p *Presence) Status(deviceID string) string {
	status, _ := p.StatusAndLastSeen(deviceID)
	return status
}

// StatusAndLastSeen returns a consistent presence snapshot for [deviceID] under
// one lock. lastSeenEpochMs is zero when the device is offline or has no fresh
// qualifying activity, so a viewer never sees stale last-seen data attached to
// an offline status.
func (p *Presence) StatusAndLastSeen(deviceID string) (string, int64) {
	p.mu.Lock()
	defer p.mu.Unlock()
	now := p.now()
	last, ok := p.lastSeen[deviceID]
	if !ok || now.Sub(last) > p.ttl {
		return presenceOffline, 0
	}
	return presenceOnline, last.UnixMilli()
}

// LastSeenEpochMs returns the server-received epoch ms of the last qualifying
// communication for [deviceID] while it is fresh, or 0 when there is none or
// the entry has expired.
func (p *Presence) LastSeenEpochMs(deviceID string) int64 {
	_, ms := p.StatusAndLastSeen(deviceID)
	return ms
}

// Touch records a qualifying communication at the current time and reports
// whether the device transitioned to online (true) or was already online
// (false). A device with no tracker entry, or one whose entry already aged past
// the TTL but has not yet been swept, is offline and therefore transitions to
// online on the next qualifying communication. Callers publish a presence event
// only when true, so an already online device is never re-announced.
func (p *Presence) Touch(deviceID string) bool {
	p.mu.Lock()
	defer p.mu.Unlock()
	now := p.now()
	last, present := p.lastSeen[deviceID]
	expired := present && now.Sub(last) > p.ttl
	alreadyOnline := p.emittedOnline[deviceID] && !expired
	p.lastSeen[deviceID] = now
	p.emittedOnline[deviceID] = true
	return !alreadyOnline
}

// Sweep ages devices whose last qualifying communication crossed the TTL. It
// returns the device IDs that transitioned from online to offline so the
// caller can publish the (single) offline event for each, and deletes every
// expired ephemeral tracking entry. The persistent device registry and stored
// locations are owned elsewhere and are never touched here. Idempotent: a
// device is reported at most once until new qualifying communication revives
// it, and a later heartbeat creates a fresh entry and announces online again.
func (p *Presence) Sweep() []string {
	p.mu.Lock()
	defer p.mu.Unlock()
	now := p.now()
	var aged []string
	for deviceID, last := range p.lastSeen {
		if now.Sub(last) <= p.ttl {
			continue
		}
		if p.emittedOnline[deviceID] {
			aged = append(aged, deviceID)
		}
		delete(p.lastSeen, deviceID)
		delete(p.emittedOnline, deviceID)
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