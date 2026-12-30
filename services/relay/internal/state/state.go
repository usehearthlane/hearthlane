package state

import (
	"encoding/json"
	"errors"
	"math"
	"sort"
	"sync"
)

const MaxDeviceIDLength = 128

func ValidateCoordinates(lat, lon float64) error {
	if math.IsNaN(lat) || math.IsInf(lat, 0) || lat < -90 || lat > 90 {
		return errors.New("latitude out of range")
	}
	if math.IsNaN(lon) || math.IsInf(lon, 0) || lon < -180 || lon > 180 {
		return errors.New("longitude out of range")
	}
	return nil
}

type Location struct {
	Latitude           float64  `json:"latitude"`
	Longitude          float64  `json:"longitude"`
	Accuracy           *float64 `json:"accuracy,omitempty"`
	Provider           *string  `json:"provider,omitempty"`
	RecordedAtEpochMs  *int64   `json:"recordedAtEpochMs,omitempty"`
	PublishedAtEpochMs int64    `json:"publishedAtEpochMs"`
}

type Device struct {
	Nickname string    `json:"nickname,omitempty"`
	Location *Location `json:"location,omitempty"`
}

type State struct {
	mu      sync.RWMutex
	Devices map[string]*Device `json:"devices"`
}

func New() *State {
	return &State{Devices: make(map[string]*Device)}
}

func (s *State) PublishLocation(deviceID string, loc *Location) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.Devices == nil {
		s.Devices = make(map[string]*Device)
	}
	merged, accepted, _ := mergeLocation(currentLocation(s.Devices, deviceID), loc)
	if !accepted {
		return
	}
	dev, ok := s.Devices[deviceID]
	if !ok || dev == nil {
		dev = &Device{}
		s.Devices[deviceID] = dev
	}
	dev.Location = merged
}

// PublishLocationIfNewer atomically applies the strict ordering rule for a
// device and, when the update is accepted, returns a serialized snapshot of
// the state suitable for persistence.
//
// The comparison and the state mutation happen under a single lock, so
// concurrent publishes for the same device cannot regress recordedAtEpochMs.
// This is the atomic, in-memory primitive; the server uses BeginLocation and
// Commit instead so that persistence can be transactional.
func (s *State) PublishLocationIfNewer(deviceID string, loc *Location) (bool, []byte, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.Devices == nil {
		s.Devices = make(map[string]*Device)
	}
	merged, accepted, _ := mergeLocation(currentLocation(s.Devices, deviceID), loc)
	if !accepted {
		return false, nil, nil
	}
	dev, ok := s.Devices[deviceID]
	if !ok || dev == nil {
		dev = &Device{}
		s.Devices[deviceID] = dev
	}
	dev.Location = merged
	data, err := json.MarshalIndent(s, "", "  ")
	if err != nil {
		return false, nil, err
	}
	return true, data, nil
}

// Update is a proposed state change built from a consistent snapshot of the
// live state without mutating it. It is serialized and persisted before being
// committed, so a persistence failure never changes the visible state.
type Update struct {
	devices   map[string]*Device
	heartbeat bool
}

// Heartbeat reports whether a location update was accepted only as a heartbeat:
// an equal recordedAtEpochMs that preserves the stored position and refreshes
// only publishedAtEpochMs. A heartbeat is not a location change, so callers
// must not notify subscribers about it.
func (u *Update) Heartbeat() bool {
	if u == nil {
		return false
	}
	return u.heartbeat
}

// BeginLocation builds a candidate update for a location publish. It applies
// the strict ordering rule and returns accepted=false when the incoming
// timestamp is older than the stored one. The live state is not modified.
//
// Ordering rule, based on recordedAtEpochMs:
//   - no stored location: accept and replace;
//   - incoming > stored: accept and replace;
//   - incoming == stored (both present): accept as a heartbeat, preserving the
//     stored latitude, longitude, accuracy, provider and recordedAtEpochMs,
//     refreshing only publishedAtEpochMs;
//   - incoming < stored: reject;
//   - either timestamp absent (legacy/optional): accept and replace.
func (s *State) BeginLocation(deviceID string, loc *Location) (*Update, bool) {
	s.mu.RLock()
	defer s.mu.RUnlock()
	devices := cloneDeviceMap(s.Devices)
	merged, accepted, heartbeat := mergeLocation(currentLocation(devices, deviceID), loc)
	if !accepted {
		return nil, false
	}
	dev := cloneDevice(devices[deviceID])
	if dev == nil {
		dev = &Device{}
	}
	dev.Location = merged
	devices[deviceID] = dev
	return &Update{devices: devices, heartbeat: heartbeat}, true
}

// BeginNickname builds a candidate update for a nickname change mirroring
// SetNickname, without modifying the live state.
func (s *State) BeginNickname(deviceID, nickname string) *Update {
	s.mu.RLock()
	defer s.mu.RUnlock()
	devices := cloneDeviceMap(s.Devices)
	dev, ok := devices[deviceID]
	if !ok {
		if nickname == "" {
			return &Update{devices: devices}
		}
		dev = &Device{}
	} else {
		dev = cloneDevice(dev)
	}
	dev.Nickname = nickname
	if nickname == "" && dev.Location == nil {
		delete(devices, deviceID)
	} else {
		devices[deviceID] = dev
	}
	return &Update{devices: devices}
}

// Snapshot serializes the candidate state using the same JSON shape as State.
func (u *Update) Snapshot() ([]byte, error) {
	return json.MarshalIndent(&State{Devices: u.devices}, "", "  ")
}

// Commit publishes a candidate update into the live state. Readers observe
// either the previous state or the committed state, never a partial update.
func (s *State) Commit(u *Update) {
	if u == nil {
		return
	}
	s.mu.Lock()
	s.Devices = u.devices
	s.mu.Unlock()
}

// mergeLocation decides how an incoming location is applied over a stored one.
// It returns the location to store, whether the incoming location is accepted,
// and whether the update is a heartbeat (equal recordedAtEpochMs, which
// preserves the stored position and refreshes only publishedAtEpochMs). The
// returned location is never the same object as stored, so the caller may
// commit it without mutating the previous state.
func mergeLocation(stored, incoming *Location) (loc *Location, accepted, heartbeat bool) {
	if stored == nil {
		return incoming, true, false
	}
	if !acceptsRecordedAt(incoming.RecordedAtEpochMs, stored.RecordedAtEpochMs) {
		return nil, false, false
	}
	if equalRecordedAt(incoming.RecordedAtEpochMs, stored.RecordedAtEpochMs) {
		merged := *stored
		merged.PublishedAtEpochMs = incoming.PublishedAtEpochMs
		return cloneLocation(&merged), true, true
	}
	return incoming, true, false
}

func currentLocation(devices map[string]*Device, deviceID string) *Location {
	dev, ok := devices[deviceID]
	if !ok || dev == nil {
		return nil
	}
	return dev.Location
}

func acceptsRecordedAt(incoming, stored *int64) bool {
	if incoming == nil || stored == nil {
		return true
	}
	return *incoming >= *stored
}

func equalRecordedAt(incoming, stored *int64) bool {
	return incoming != nil && stored != nil && *incoming == *stored
}

func cloneDeviceMap(src map[string]*Device) map[string]*Device {
	dst := make(map[string]*Device, len(src))
	for id, dev := range src {
		dst[id] = dev
	}
	return dst
}

func cloneDevice(dev *Device) *Device {
	if dev == nil {
		return nil
	}
	cp := *dev
	cp.Location = cloneLocation(dev.Location)
	return &cp
}

func cloneLocation(loc *Location) *Location {
	if loc == nil {
		return nil
	}
	cp := *loc
	if loc.Accuracy != nil {
		a := *loc.Accuracy
		cp.Accuracy = &a
	}
	if loc.Provider != nil {
		p := *loc.Provider
		cp.Provider = &p
	}
	if loc.RecordedAtEpochMs != nil {
		r := *loc.RecordedAtEpochMs
		cp.RecordedAtEpochMs = &r
	}
	return &cp
}

func (s *State) SetNickname(deviceID, nickname string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.Devices == nil {
		s.Devices = make(map[string]*Device)
	}
	dev, ok := s.Devices[deviceID]
	if !ok {
		if nickname == "" {
			return
		}
		dev = &Device{}
		s.Devices[deviceID] = dev
	}
	dev.Nickname = nickname
	if nickname == "" && dev.Location == nil {
		delete(s.Devices, deviceID)
	}
}

func (s *State) Snapshot() ([]byte, error) {
	s.mu.RLock()
	defer s.mu.RUnlock()
	return json.MarshalIndent(s, "", "  ")
}

type DeviceSummary struct {
	DeviceID           string   `json:"deviceId"`
	Nickname           string   `json:"nickname,omitempty"`
	HasLocation        bool     `json:"hasLocation"`
	PublishedAtEpochMs *int64   `json:"publishedAtEpochMs,omitempty"`
	Accuracy           *float64 `json:"accuracy,omitempty"`
	// Presence is the two-state online/offline status, computed by the server
	// from its ephemeral last-seen tracker. It is not part of the persisted
	// state and is always present in the response.
	Presence string `json:"presence"`
	// LastSeenAtEpochMs is the server-received time of fresh qualifying
	// communication, omitted when the device is offline or has no fresh tracker
	// entry.
	LastSeenAtEpochMs *int64 `json:"lastSeenAtEpochMs,omitempty"`
}

func (s *State) DeviceList() []DeviceSummary {
	s.mu.RLock()
	defer s.mu.RUnlock()
	ids := make([]string, 0, len(s.Devices))
	for id := range s.Devices {
		ids = append(ids, id)
	}
	sort.Strings(ids)
	list := make([]DeviceSummary, 0, len(ids))
	for _, id := range ids {
		dev := s.Devices[id]
		ds := DeviceSummary{DeviceID: id, Nickname: dev.Nickname}
		if dev.Location != nil {
			ds.HasLocation = true
			p := dev.Location.PublishedAtEpochMs
			ds.PublishedAtEpochMs = &p
			if dev.Location.Accuracy != nil {
				a := *dev.Location.Accuracy
				ds.Accuracy = &a
			}
		}
		list = append(list, ds)
	}
	return list
}

type LocationView struct {
	DeviceID           string   `json:"deviceId"`
	Latitude           float64  `json:"latitude"`
	Longitude          float64  `json:"longitude"`
	Accuracy           *float64 `json:"accuracy,omitempty"`
	Provider           *string  `json:"provider,omitempty"`
	RecordedAtEpochMs  *int64   `json:"recordedAtEpochMs,omitempty"`
	PublishedAtEpochMs int64    `json:"publishedAtEpochMs"`
}

func (s *State) Location(deviceID string) (LocationView, bool) {
	s.mu.RLock()
	defer s.mu.RUnlock()
	dev, ok := s.Devices[deviceID]
	if !ok || dev.Location == nil {
		return LocationView{}, false
	}
	l := dev.Location
	v := LocationView{
		DeviceID:           deviceID,
		Latitude:           l.Latitude,
		Longitude:          l.Longitude,
		PublishedAtEpochMs: l.PublishedAtEpochMs,
	}
	if l.Accuracy != nil {
		a := *l.Accuracy
		v.Accuracy = &a
	}
	if l.Provider != nil {
		p := *l.Provider
		v.Provider = &p
	}
	if l.RecordedAtEpochMs != nil {
		r := *l.RecordedAtEpochMs
		v.RecordedAtEpochMs = &r
	}
	return v, true
}

func (s *State) DeviceCount() int {
	s.mu.RLock()
	defer s.mu.RUnlock()
	return len(s.Devices)
}

// HasDevice reports whether deviceID is present in the persistent device
// registry. Registration is created by a first valid location publish or by a
// nickname write; presence heartbeats never register a device.
func (s *State) HasDevice(deviceID string) bool {
	s.mu.RLock()
	defer s.mu.RUnlock()
	dev, ok := s.Devices[deviceID]
	return ok && dev != nil
}
