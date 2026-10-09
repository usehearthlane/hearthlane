package state

import (
	"encoding/json"
	"strings"
	"sync"
	"testing"
)

func ptr(v int64) *int64 { return &v }

func newLoc(lat, lon float64, published int64) *Location {
	return &Location{Latitude: lat, Longitude: lon, PublishedAtEpochMs: published}
}

func TestPublishReplacesLocation(t *testing.T) {
	s := New()
	s.PublishLocation("d1", newLoc(1, 2, 100))
	l1, ok1 := s.Location("d1")
	if !ok1 || l1.Latitude != 1 || l1.Longitude != 2 || l1.PublishedAtEpochMs != 100 {
		t.Fatalf("unexpected first location: %+v ok=%v", l1, ok1)
	}
	s.PublishLocation("d1", newLoc(3, 4, 200))
	l2, ok2 := s.Location("d1")
	if !ok2 {
		t.Fatal("expected location after replacement")
	}
	if l2.Latitude != 3 || l2.Longitude != 4 || l2.PublishedAtEpochMs != 200 {
		t.Fatalf("unexpected second location: %+v", l2)
	}
}

func TestAtMostOneLocation(t *testing.T) {
	s := New()
	s.PublishLocation("d1", newLoc(1, 2, 100))
	s.PublishLocation("d1", newLoc(3, 4, 200))
	if s.DeviceCount() != 1 {
		t.Fatalf("expected 1 device, got %d", s.DeviceCount())
	}
	loc, ok := s.Location("d1")
	if !ok || loc.Latitude != 3 {
		t.Fatalf("expected single latest location, got %+v", loc)
	}
}

func TestLocationNotFound(t *testing.T) {
	s := New()
	if _, ok := s.Location("unknown"); ok {
		t.Fatal("expected no location")
	}
}

func TestSetNicknameDoesNotAffectLocation(t *testing.T) {
	s := New()
	s.PublishLocation("d1", newLoc(1, 2, 100))
	s.SetNickname("d1", "Meu celular")
	l, ok := s.Location("d1")
	if !ok || l.Latitude != 1 || l.Longitude != 2 {
		t.Fatalf("location changed by nickname: %+v", l)
	}
}

func TestPublishKeepsNickname(t *testing.T) {
	s := New()
	s.SetNickname("d1", "Meu celular")
	s.PublishLocation("d1", newLoc(1, 2, 100))
	if got := s.DeviceList(); len(got) != 1 || got[0].Nickname != "Meu celular" {
		t.Fatalf("nickname lost after publish: %+v", got)
	}
}

func TestClearNicknameKeepsDeviceWithLocation(t *testing.T) {
	s := New()
	s.PublishLocation("d1", newLoc(1, 2, 100))
	s.SetNickname("d1", "x")
	s.SetNickname("d1", "")
	if s.DeviceCount() != 1 {
		t.Fatalf("device with location should remain, got %d devices", s.DeviceCount())
	}
	if l, ok := s.Location("d1"); !ok || l.Latitude != 1 {
		t.Fatalf("location lost after clearing nickname: %+v", l)
	}
}

func TestClearNicknameRemovesDeviceWithoutLocation(t *testing.T) {
	s := New()
	s.SetNickname("d1", "x")
	s.SetNickname("d1", "")
	if s.DeviceCount() != 0 {
		t.Fatalf("device without location and with cleared nickname should be dropped, got %d", s.DeviceCount())
	}
}

func TestSnapshotShape(t *testing.T) {
	s := New()
	s.PublishLocation("d1", &Location{
		Latitude:           -23.55,
		Longitude:          -46.63,
		PublishedAtEpochMs: 1234567895000,
	})
	s.SetNickname("d1", "Meu celular")
	data, err := s.Snapshot()
	if err != nil {
		t.Fatal(err)
	}
	var parsed map[string]json.RawMessage
	if err := json.Unmarshal(data, &parsed); err != nil {
		t.Fatal(err)
	}
	if _, ok := parsed["devices"]; !ok {
		t.Fatalf("snapshot missing devices key: %s", data)
	}
	var devices map[string]*Device
	if err := json.Unmarshal(parsed["devices"], &devices); err != nil {
		t.Fatal(err)
	}
	if len(devices) != 1 {
		t.Fatalf("expected 1 device, got %d", len(devices))
	}
	dev := devices["d1"]
	if dev == nil || dev.Nickname != "Meu celular" || dev.Location == nil {
		t.Fatalf("unexpected device in snapshot: %+v", dev)
	}
	if dev.Location.Latitude != -23.55 || dev.Location.Longitude != -46.63 {
		t.Fatalf("unexpected location in snapshot: %+v", dev.Location)
	}
}

func TestSnapshotHasNoHistory(t *testing.T) {
	s := New()
	s.PublishLocation("d1", newLoc(1, 2, 100))
	s.PublishLocation("d1", newLoc(3, 4, 200))
	data, _ := s.Snapshot()
	for _, word := range []string{"locations", "history", "events", "timestamp"} {
		if strings.Contains(string(data), word) {
			t.Fatalf("snapshot must not contain %q: %s", word, data)
		}
	}
	var parsed map[string]json.RawMessage
	if err := json.Unmarshal(data, &parsed); err != nil {
		t.Fatal(err)
	}
	var devices map[string]*Device
	if err := json.Unmarshal(parsed["devices"], &devices); err != nil {
		t.Fatal(err)
	}
	if devices["d1"].Location.Latitude != 3 {
		t.Fatalf("snapshot kept old location: %s", data)
	}
}

func TestDeviceListSortedWithoutCoordinates(t *testing.T) {
	s := New()
	s.PublishLocation("d2", &Location{Latitude: 2, Longitude: 3, PublishedAtEpochMs: 200})
	s.SetNickname("d1", "b")
	s.PublishLocation("d1", &Location{Latitude: 1, Longitude: 2, Accuracy: new(float64), PublishedAtEpochMs: 100})
	list := s.DeviceList()
	if len(list) != 2 {
		t.Fatalf("expected 2 devices, got %d", len(list))
	}
	if list[0].DeviceID != "d1" || list[1].DeviceID != "d2" {
		t.Fatalf("expected sorted list, got %+v", list)
	}
	if list[0].Nickname != "b" || !list[0].HasLocation || list[0].PublishedAtEpochMs == nil {
		t.Fatalf("unexpected summary: %+v", list[0])
	}
	list[1].Accuracy = nil
}

func TestLocationViewDeepCopy(t *testing.T) {
	s := New()
	s.PublishLocation("d1", &Location{Latitude: 1, Longitude: 2, PublishedAtEpochMs: 100})
	v1, _ := s.Location("d1")
	s.PublishLocation("d1", &Location{Latitude: 3, Longitude: 4, PublishedAtEpochMs: 200})
	if v1.Latitude != 1 || v1.Longitude != 2 || v1.PublishedAtEpochMs != 100 {
		t.Fatalf("view mutated by later publish: %+v", v1)
	}
}

func TestValidateCoordinates(t *testing.T) {
	valid := [][2]float64{{0, 0}, {-90, 90}, {90, -180}}
	for _, v := range valid {
		if err := ValidateCoordinates(v[0], v[1]); err != nil {
			t.Fatalf("expected valid %v: %v", v, err)
		}
	}
	invalid := [][2]float64{{91, 0}, {-91, 0}, {0, 181}, {0, -181}}
	for _, v := range invalid {
		if err := ValidateCoordinates(v[0], v[1]); err == nil {
			t.Fatalf("expected invalid %v", v)
		}
	}
}

func TestPublishLocationIfNewerOrdering(t *testing.T) {
	cases := []struct {
		name          string
		stored        *int64
		incoming      *int64
		accept        bool
		wantLat       float64
		wantLon       float64
		wantPublished int64
	}{
		{"first position", nil, nil, true, 3, 4, 200},
		{"first position with timestamp", nil, ptr(5), true, 3, 4, 200},
		{"newer timestamp", ptr(10), ptr(11), true, 3, 4, 200},
		{"equal timestamp heartbeat", ptr(10), ptr(10), true, 1, 2, 200},
		{"older timestamp", ptr(10), ptr(9), false, 1, 2, 100},
		{"incoming timestamp absent", ptr(10), nil, true, 3, 4, 200},
		{"stored timestamp absent", nil, ptr(10), true, 3, 4, 200},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			s := New()
			if tc.stored != nil {
				s.PublishLocation("d1", &Location{
					Latitude: 1, Longitude: 2, RecordedAtEpochMs: tc.stored, PublishedAtEpochMs: 100,
				})
			}
			accepted, data, err := s.PublishLocationIfNewer("d1", &Location{
				Latitude: 3, Longitude: 4, RecordedAtEpochMs: tc.incoming, PublishedAtEpochMs: 200,
			})
			if err != nil {
				t.Fatal(err)
			}
			if accepted != tc.accept {
				t.Fatalf("accepted=%v, want %v", accepted, tc.accept)
			}
			if accepted && len(data) == 0 {
				t.Fatal("accepted publish must return a snapshot")
			}
			if !accepted && len(data) != 0 {
				t.Fatal("rejected publish must not return a snapshot")
			}
			loc, ok := s.Location("d1")
			if !ok {
				t.Fatal("expected stored location")
			}
			if loc.Latitude != tc.wantLat || loc.Longitude != tc.wantLon || loc.PublishedAtEpochMs != tc.wantPublished {
				t.Fatalf("unexpected stored location: %+v", loc)
			}
		})
	}
}

func TestPublishEqualTimestampPreservesPayload(t *testing.T) {
	s := New()
	accuracy := 10.0
	provider := "gps"
	s.PublishLocation("d1", &Location{
		Latitude: 1, Longitude: 2, Accuracy: &accuracy, Provider: &provider,
		RecordedAtEpochMs: ptr(10), PublishedAtEpochMs: 100,
	})
	newAccuracy := 20.0
	newProvider := "network"
	accepted, _, err := s.PublishLocationIfNewer("d1", &Location{
		Latitude: 3, Longitude: 4, Accuracy: &newAccuracy, Provider: &newProvider,
		RecordedAtEpochMs: ptr(10), PublishedAtEpochMs: 200,
	})
	if err != nil || !accepted {
		t.Fatalf("equal timestamp must be accepted: accepted=%v err=%v", accepted, err)
	}
	loc, _ := s.Location("d1")
	if loc.Latitude != 1 || loc.Longitude != 2 {
		t.Fatalf("equal timestamp must preserve coordinates: %+v", loc)
	}
	if loc.Accuracy == nil || *loc.Accuracy != 10 || loc.Provider == nil || *loc.Provider != "gps" {
		t.Fatalf("equal timestamp must preserve accuracy/provider: %+v", loc)
	}
	if loc.RecordedAtEpochMs == nil || *loc.RecordedAtEpochMs != 10 {
		t.Fatalf("equal timestamp must preserve recordedAtEpochMs: %+v", loc)
	}
	if loc.PublishedAtEpochMs != 200 {
		t.Fatalf("equal timestamp must refresh publishedAtEpochMs: %+v", loc)
	}
}

func TestPublishLocationEnforcesOrdering(t *testing.T) {
	s := New()
	s.PublishLocation("d1", &Location{Latitude: 1, Longitude: 2, RecordedAtEpochMs: ptr(100), PublishedAtEpochMs: 1})
	s.PublishLocation("d1", &Location{Latitude: 9, Longitude: 9, RecordedAtEpochMs: ptr(50), PublishedAtEpochMs: 2})
	loc, _ := s.Location("d1")
	if loc.Latitude != 1 || loc.Longitude != 2 {
		t.Fatalf("guard bypassed by PublishLocation: %+v", loc)
	}
}

func TestConcurrentPublishLocationIfNewerPreservesMax(t *testing.T) {
	s := New()
	const n = 128
	var wg sync.WaitGroup
	for i := 0; i < n; i++ {
		wg.Add(1)
		go func(i int) {
			defer wg.Done()
			ts := int64(i + 1)
			_, _, _ = s.PublishLocationIfNewer("d1", &Location{
				Latitude: float64(i), Longitude: 0, RecordedAtEpochMs: &ts, PublishedAtEpochMs: int64(i),
			})
		}(i)
	}
	wg.Wait()
	loc, ok := s.Location("d1")
	if !ok || loc.RecordedAtEpochMs == nil || *loc.RecordedAtEpochMs != n {
		t.Fatalf("recordedAtEpochMs regressed under concurrency: %+v ok=%v", loc, ok)
	}
}
