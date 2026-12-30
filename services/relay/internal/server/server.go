package server

import (
	"encoding/json"
	"fmt"
	"io"
	"log"
	"net/http"
	"sort"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"hearthlane-relay/internal/broker"
	"hearthlane-relay/internal/state"
	"hearthlane-relay/internal/store"
)

const (
	maxBodyBytes      = 16 * 1024
	maxNicknameLength = 200

	// defaultKeepalive is the interval between SSE comment keepalives. It keeps
	// proxies and idle-connection reapers from dropping a quiet stream.
	defaultKeepalive = 20 * time.Second

	// defaultPresenceTTL is how long a qualifying communication keeps a device
	// online before it is considered offline. It is sized to cover the slowest
	// client heartbeat cadence (120 s on cellular) plus a tolerated miss, so a
	// slow-but-healthy client is never reported offline between beats.
	defaultPresenceTTL = 300 * time.Second

	// presenceSweepInterval is how often the server scans for devices whose
	// last qualifying communication aged past the presence TTL, so an offline
	// transition is announced even when no new requests arrive.
	presenceSweepInterval = 10 * time.Second

	sseEventLocationUpdated = "location.updated"
	sseEventPresenceUpdated = "presence.updated"
	sseCommentConnected     = ": connected"
	sseCommentKeepalive     = ": keepalive"
)

type Server struct {
	st        *state.State
	store     *store.Store
	logger    *log.Logger
	broker    *broker.Broker
	keepalive time.Duration
	queueSize int
	writeMu   sync.Mutex

	// Ephemeral device-presence tracker (never persisted, see presence.go).
	presence      *Presence
	presenceTTL   time.Duration
	presenceSweep bool

	// Serializes presence transitions with their SSE publication so an
	// expiry sweep can never publish an offline event after a concurrent
	// revival already published online. Lock order: writeMu -> presenceMu ->
	// Presence.mu; Sweep only takes presenceMu -> Presence.mu.
	presenceMu sync.Mutex

	now func() time.Time

	sweepDone chan struct{}
	closeOnce sync.Once

	// shuttingDown becomes true when Close begins graceful shutdown. It is the
	// only unhealthy condition the read-only health probe currently reports.
	shuttingDown atomic.Bool
}

// Option configures a Server created by New.
type Option func(*Server)

// WithKeepalive overrides the SSE keepalive interval. Non-positive values are
// ignored.
func WithKeepalive(d time.Duration) Option {
	return func(s *Server) {
		if d > 0 {
			s.keepalive = d
		}
	}
}

// WithQueueSize overrides the per-subscriber event queue size.
func WithQueueSize(n int) Option {
	return func(s *Server) { s.queueSize = n }
}

// WithPresenceTTL overrides the online/offline presence threshold. Non-positive
// values are ignored.
func WithPresenceTTL(ttl time.Duration) Option {
	return func(s *Server) {
		if ttl > 0 {
			s.presenceTTL = ttl
		}
	}
}

// WithNow overrides the server clock. Presence expiry and last-seen timestamps
// use server-received time, so tests inject a controllable clock.
func WithNow(now func() time.Time) Option {
	return func(s *Server) { s.now = now }
}

// WithPresenceSweepDisabled disables the background presence sweep goroutine.
// It is a test hook: production always runs the sweeper so devices expire even
// when no new requests arrive.
func WithPresenceSweepDisabled() Option {
	return func(s *Server) { s.presenceSweep = false }
}

type errorResponse struct {
	Error string `json:"error"`
}

type deviceListResponse struct {
	Devices []state.DeviceSummary `json:"devices"`
}

type healthResponse struct {
	Status string `json:"status"`
}

func New(st *state.State, sts *store.Store, logger *log.Logger, opts ...Option) *Server {
	s := &Server{
		st:           st,
		store:        sts,
		logger:       logger,
		keepalive:    defaultKeepalive,
		queueSize:    broker.DefaultQueueSize,
		presenceTTL:  defaultPresenceTTL,
		presenceSweep: true,
		now:          time.Now,
	}
	for _, opt := range opts {
		opt(s)
	}
	s.broker = broker.NewWithQueueSize(s.queueSize)
	s.presence = NewPresence(s.now, s.presenceTTL)
	if s.presenceSweep {
		s.sweepDone = make(chan struct{})
		go s.sweepLoop()
	}
	return s
}

// Broker returns the event broker used to notify SSE subscribers. It is exposed
// for lifecycle management and tests.
func (s *Server) Broker() *broker.Broker {
	return s.broker
}

// Close disconnects every SSE subscriber, stops the presence sweeper and
// prevents new subscriptions. It should be called during graceful shutdown so
// streaming requests can finish.
func (s *Server) Close() {
	s.closeOnce.Do(func() {
		s.shuttingDown.Store(true)
		if s.sweepDone != nil {
			close(s.sweepDone)
		}
		s.broker.Close()
	})
}

// Presence exposes the presence tracker for tests.
func (s *Server) Presence() *Presence {
	return s.presence
}

func (s *Server) Handler() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("PUT /devices/{deviceID}/location", s.handlePutLocation)
	mux.HandleFunc("PUT /devices/{deviceID}/presence", s.handlePutPresence)
	mux.HandleFunc("GET /devices", s.handleListDevices)
	mux.HandleFunc("GET /devices/{deviceID}/location", s.handleGetLocation)
	mux.HandleFunc("PUT /devices/{deviceID}/nickname", s.handlePutNickname)
	mux.HandleFunc("GET /events", s.handleEvents)
	mux.HandleFunc("GET /health", s.handleHealth)
	return s.logRequests(mux)
}

// handleHealth is a read-only operational probe. It reports ok while the relay
// is serving and unhealthy once graceful shutdown has begun. It never inspects
// or mutates device registration, locations, presence, or SSE subscribers.
func (s *Server) handleHealth(w http.ResponseWriter, r *http.Request) {
	if s.shuttingDown.Load() {
		writeJSON(w, http.StatusServiceUnavailable, healthResponse{Status: "unhealthy"})
		return
	}
	writeJSON(w, http.StatusOK, healthResponse{Status: "ok"})
}

// sweepLoop periodically ages devices whose last qualifying communication
// crossed the presence TTL and announces the offline transition. This makes
// offline detection independent of new requests.
func (s *Server) sweepLoop() {
	ticker := time.NewTicker(presenceSweepInterval)
	defer ticker.Stop()
	for {
		select {
		case <-s.sweepDone:
			return
		case <-ticker.C:
			s.sweepPresence()
		}
	}
}

func (s *Server) sweepPresence() {
	s.presenceMu.Lock()
	defer s.presenceMu.Unlock()
	for _, deviceID := range s.presence.Sweep() {
		s.broker.Publish(broker.Event{DeviceID: deviceID, Type: sseEventPresenceUpdated})
	}
}

// touchPresence transitions a registered device online (or refreshes its TTL)
// and publishes the online event while holding presenceMu, preserving event
// ordering against a concurrent sweep.
func (s *Server) touchPresence(deviceID string) {
	s.presenceMu.Lock()
	defer s.presenceMu.Unlock()
	if s.presence.Touch(deviceID) {
		s.broker.Publish(broker.Event{DeviceID: deviceID, Type: sseEventPresenceUpdated})
	}
}

// SweepPresence ages presence immediately. It is a deterministic test hook for
// the same logic the background sweeper runs; production never calls it
// directly.
func (s *Server) SweepPresence() {
	s.sweepPresence()
}

// handlePutPresence records a lightweight device heartbeat. It is a qualifying
// communication for presence only: it never carries coordinates, never changes
// the stored location, never writes the state file, and never creates a device.
// Only devices already present in the persistent registry may update presence;
// an unknown ID receives 404 with no tracker or SSE side effects.
func (s *Server) handlePutPresence(w http.ResponseWriter, r *http.Request) {
	deviceID, ok := s.requireDeviceID(w, r)
	if !ok {
		return
	}
	// Drain at most the body cap; an empty or absent body is valid.
	r.Body = http.MaxBytesReader(w, r.Body, maxBodyBytes)
	_, _ = io.Copy(io.Discard, r.Body)
	if !s.st.HasDevice(deviceID) {
		writeError(w, http.StatusNotFound, "device not registered")
		return
	}
	s.touchPresence(deviceID)
	w.WriteHeader(http.StatusNoContent)
}

func (s *Server) handlePutLocation(w http.ResponseWriter, r *http.Request) {
	deviceID, ok := s.requireDeviceID(w, r)
	if !ok {
		return
	}
	r.Body = http.MaxBytesReader(w, r.Body, maxBodyBytes)
	var req locationRequest
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		writeError(w, http.StatusBadRequest, "invalid JSON body")
		return
	}
	loc, errMsg := buildLocation(&req)
	if errMsg != "" {
		writeError(w, http.StatusBadRequest, errMsg)
		return
	}
	loc.PublishedAtEpochMs = time.Now().UnixMilli()
	accepted, err := s.publishLocation(deviceID, loc)
	if err != nil {
		s.logger.Printf("error persisting state: %v", err)
		writeError(w, http.StatusInternalServerError, "persistence error")
		return
	}
	if !accepted {
		writeError(w, http.StatusConflict, "recordedAtEpochMs_out_of_order")
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

func (s *Server) handleGetLocation(w http.ResponseWriter, r *http.Request) {
	deviceID, ok := s.requireDeviceID(w, r)
	if !ok {
		return
	}
	loc, found := s.st.Location(deviceID)
	if !found {
		writeError(w, http.StatusNotFound, "location not found")
		return
	}
	writeJSON(w, http.StatusOK, loc)
}

func (s *Server) handleListDevices(w http.ResponseWriter, r *http.Request) {
	// Only registered devices (persistent state) are listed. Presence is an
	// ephemeral dimension layered onto that registry and never adds membership.
	devices := s.st.DeviceList()
	// Merge the ephemeral presence dimension separately from the persisted
	// location state. presence is always present; lastSeenAtEpochMs is omitted
	// when the relay has no last-seen evidence for the device.
	for i := range devices {
		id := devices[i].DeviceID
		status, lastSeenMs := s.presence.StatusAndLastSeen(id)
		devices[i].Presence = status
		if lastSeenMs > 0 {
			ms := lastSeenMs
			devices[i].LastSeenAtEpochMs = &ms
		}
	}
	sort.Slice(devices, func(i, j int) bool { return devices[i].DeviceID < devices[j].DeviceID })
	writeJSON(w, http.StatusOK, deviceListResponse{Devices: devices})
}

// handleEvents streams Server-Sent Events notifications. Events carry only the
// affected deviceId; subscribers must refresh through the existing GET API. The
// stream is ephemeral: there is no event replay and no Last-Event-ID support, so
// a subscriber performs a full GET after connecting and after every
// reconnection.
func (s *Server) handleEvents(w http.ResponseWriter, r *http.Request) {
	flusher, ok := w.(http.Flusher)
	if !ok {
		writeError(w, http.StatusInternalServerError, "streaming unsupported")
		return
	}
	sub := s.broker.Subscribe()
	if sub == nil {
		writeError(w, http.StatusServiceUnavailable, "server shutting down")
		return
	}
	defer s.broker.Unsubscribe(sub)

	h := w.Header()
	h.Set("Content-Type", "text/event-stream")
	h.Set("Cache-Control", "no-cache")
	h.Set("Connection", "keep-alive")
	h.Set("X-Accel-Buffering", "no")
	w.WriteHeader(http.StatusOK)
	// An initial comment confirms to the client that the stream is active and
	// that it may perform its initial full GET synchronization.
	if _, err := fmt.Fprintf(w, "%s\n\n", sseCommentConnected); err != nil {
		return
	}
	flusher.Flush()

	ticker := time.NewTicker(s.keepalive)
	defer ticker.Stop()

	ctx := r.Context()
	for {
		select {
		case <-ctx.Done():
			return
		case ev, open := <-sub.Events():
			if !open {
				return
			}
			if err := writeSSEEvent(w, ev); err != nil {
				return
			}
			flusher.Flush()
		case <-ticker.C:
			if _, err := fmt.Fprintf(w, "%s\n\n", sseCommentKeepalive); err != nil {
				return
			}
			flusher.Flush()
		}
	}
}

// sseLocationEvent is the JSON payload of a location.updated event. It
// deliberately contains only the device identifier.
type sseLocationEvent struct {
	DeviceID string `json:"deviceId"`
}

// writeSSEEvent writes a single SSE frame in the standard wire format. The
// event name comes from the broker event type; an empty type is the location
// contract (backward compatible).
func writeSSEEvent(w io.Writer, ev broker.Event) error {
	eventName := ev.Type
	if eventName == "" {
		eventName = sseEventLocationUpdated
	}
	data, err := json.Marshal(sseLocationEvent{DeviceID: ev.DeviceID})
	if err != nil {
		return err
	}
	_, err = fmt.Fprintf(w, "event: %s\ndata: %s\n\n", eventName, data)
	return err
}

func (s *Server) handlePutNickname(w http.ResponseWriter, r *http.Request) {
	deviceID, ok := s.requireDeviceID(w, r)
	if !ok {
		return
	}
	r.Body = http.MaxBytesReader(w, r.Body, maxBodyBytes)
	var req nicknameRequest
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		writeError(w, http.StatusBadRequest, "invalid JSON body")
		return
	}
	if req.Nickname == nil {
		writeError(w, http.StatusBadRequest, "nickname is required")
		return
	}
	nick := *req.Nickname
	if len(nick) > maxNicknameLength {
		writeError(w, http.StatusBadRequest, "nickname too long")
		return
	}
	if err := s.setNickname(deviceID, nick); err != nil {
		s.logger.Printf("error persisting state: %v", err)
		writeError(w, http.StatusInternalServerError, "persistence error")
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

// publishLocation serializes the ordering check, the persistence write and the
// in-memory commit. The candidate state is persisted first and only committed
// to memory after Save succeeds, so a persistence failure never exposes the
// unsuccessful location or advances the ordering watermark.
func (s *Server) publishLocation(deviceID string, loc *state.Location) (bool, error) {
	s.writeMu.Lock()
	defer s.writeMu.Unlock()
	update, accepted := s.st.BeginLocation(deviceID, loc)
	if !accepted {
		return false, nil
	}
	data, err := update.Snapshot()
	if err != nil {
		return false, fmt.Errorf("serialize state: %w", err)
	}
	if err := s.store.Save(data); err != nil {
		return false, err
	}
	s.st.Commit(update)
	// Publish only after the update is durably persisted and committed, so an
	// event never becomes visible before the state it announces. Heartbeats
	// only refresh publishedAtEpochMs and do not represent a location change.
	if !update.Heartbeat() {
		s.broker.Publish(broker.Event{DeviceID: deviceID})
	}
	// A location publish is also qualifying device activity: it refreshes
	// last-seen (server-received time) independently of location freshness, so
	// an online device stays online while it moves. The presence transition is
	// announced separately and only when the status actually changes.
	s.touchPresence(deviceID)
	return true, nil
}

func (s *Server) setNickname(deviceID, nickname string) error {
	s.writeMu.Lock()
	defer s.writeMu.Unlock()
	update := s.st.BeginNickname(deviceID, nickname)
	data, err := update.Snapshot()
	if err != nil {
		return fmt.Errorf("serialize state: %w", err)
	}
	if err := s.store.Save(data); err != nil {
		return err
	}
	s.st.Commit(update)
	return nil
}

func (s *Server) requireDeviceID(w http.ResponseWriter, r *http.Request) (string, bool) {
	id := r.PathValue("deviceID")
	if !validDeviceID(id) {
		writeError(w, http.StatusBadRequest, "invalid deviceId")
		return "", false
	}
	return id, true
}

func validDeviceID(id string) bool {
	if id == "" {
		return false
	}
	if len(id) > state.MaxDeviceIDLength {
		return false
	}
	if strings.ContainsRune(id, '/') {
		return false
	}
	for _, c := range id {
		if c < 0x20 || c == 0x7f {
			return false
		}
	}
	return true
}

type statusWriter struct {
	http.ResponseWriter
	status int
}

func (w *statusWriter) WriteHeader(code int) {
	w.status = code
	w.ResponseWriter.WriteHeader(code)
}

// Flush forwards to the underlying writer when it supports flushing, so SSE
// responses are not buffered by the logging middleware.
func (w *statusWriter) Flush() {
	if f, ok := w.ResponseWriter.(http.Flusher); ok {
		f.Flush()
	}
}

// Unwrap exposes the wrapped writer to http.ResponseController and to optional
// interface discovery.
func (w *statusWriter) Unwrap() http.ResponseWriter {
	return w.ResponseWriter
}

func (s *Server) logRequests(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		start := time.Now()
		sw := &statusWriter{ResponseWriter: w, status: http.StatusOK}
		next.ServeHTTP(sw, r)
		s.logger.Printf("method=%s path=%s status=%d duration=%s", r.Method, r.URL.Path, sw.status, time.Since(start).Round(time.Microsecond))
	})
}

func writeJSON(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(v)
}

func writeError(w http.ResponseWriter, status int, msg string) {
	writeJSON(w, status, errorResponse{Error: msg})
}

type locationRequest struct {
	Latitude          *float64 `json:"latitude"`
	Longitude         *float64 `json:"longitude"`
	Accuracy          *float64 `json:"accuracy"`
	Provider          *string  `json:"provider"`
	RecordedAtEpochMs *int64   `json:"recordedAtEpochMs"`
	PublishedAtEpoch  *int64   `json:"publishedAtEpochMs"`
}

func buildLocation(req *locationRequest) (*state.Location, string) {
	if req.Latitude == nil {
		return nil, "latitude is required"
	}
	if req.Longitude == nil {
		return nil, "longitude is required"
	}
	if err := state.ValidateCoordinates(*req.Latitude, *req.Longitude); err != nil {
		return nil, err.Error()
	}
	loc := &state.Location{Latitude: *req.Latitude, Longitude: *req.Longitude}
	if req.Accuracy != nil {
		if *req.Accuracy < 0 {
			return nil, "accuracy must be >= 0"
		}
		a := *req.Accuracy
		loc.Accuracy = &a
	}
	if req.Provider != nil {
		p := *req.Provider
		loc.Provider = &p
	}
	if req.RecordedAtEpochMs != nil {
		if *req.RecordedAtEpochMs < 0 {
			return nil, "recordedAtEpochMs must be >= 0"
		}
		r := *req.RecordedAtEpochMs
		loc.RecordedAtEpochMs = &r
	}
	return loc, ""
}

type nicknameRequest struct {
	Nickname *string `json:"nickname"`
}
