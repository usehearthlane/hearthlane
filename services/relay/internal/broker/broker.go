// Package broker implements a small in-memory, non-blocking fan-out used to
// notify Server-Sent Events subscribers about location updates.
//
// Events are ephemeral. They are never persisted, never replayed and never
// carry coordinates, accuracy, provider or timestamps: an event is only a
// signal telling a subscriber to refresh the device through the existing GET
// API. Because a slow subscriber must never block a location write, every
// subscriber owns a bounded queue; a subscriber whose queue overflows is
// disconnected and is expected to reconnect and perform a full GET sync.
package broker

import "sync"

// Event is a notification that something relevant about a device changed. The
// Type distinguishes (for example) a location change from a presence change;
// the empty value means a location change (the pre-presence contract). Only the
// affected device is carried; payloads never include coordinates or secrets.
type Event struct {
	DeviceID string
	Type     string
}

// DefaultQueueSize is the per-subscriber buffer used when no explicit size is
// provided. The expected universe is a handful of devices, so a small buffer is
// enough to absorb bursts without ever blocking a publisher.
const DefaultQueueSize = 16

// Subscriber receives events for a single connection. The channel returned by
// Events is closed when the subscriber is unsubscribed, disconnected for
// overflowing its queue, or when the broker shuts down.
type Subscriber struct {
	events <-chan Event
	ch     chan Event
}

// Events returns the receive-only channel of the subscriber.
func (s *Subscriber) Events() <-chan Event {
	return s.events
}

// Broker fans events out to in-memory subscribers.
//
// All access to the subscriber set and to every subscriber channel is
// serialized by mu, so publishing, subscribing, unsubscribing and shutdown are
// race-free. Channel sends are non-blocking: a slow subscriber is dropped
// rather than making a publisher wait.
type Broker struct {
	mu     sync.Mutex
	subs   map[*Subscriber]struct{}
	closed bool
	size   int
}

// New returns a broker using the default per-subscriber queue size.
func New() *Broker {
	return NewWithQueueSize(DefaultQueueSize)
}

// NewWithQueueSize returns a broker whose subscribers buffer up to size events
// before being considered too slow. A non-positive size falls back to
// DefaultQueueSize.
func NewWithQueueSize(size int) *Broker {
	if size <= 0 {
		size = DefaultQueueSize
	}
	return &Broker{subs: make(map[*Subscriber]struct{}), size: size}
}

// Subscribe registers a new subscriber. It returns nil when the broker has been
// shut down.
func (b *Broker) Subscribe() *Subscriber {
	b.mu.Lock()
	defer b.mu.Unlock()
	if b.closed {
		return nil
	}
	ch := make(chan Event, b.size)
	sub := &Subscriber{events: ch, ch: ch}
	b.subs[sub] = struct{}{}
	return sub
}

// Unsubscribe removes a subscriber and closes its channel so the consumer can
// stop. It is safe to call more than once, with nil, and after shutdown.
func (b *Broker) Unsubscribe(sub *Subscriber) {
	if sub == nil {
		return
	}
	b.mu.Lock()
	defer b.mu.Unlock()
	b.removeLocked(sub)
}

// Publish delivers an event to every current subscriber without blocking. A
// subscriber whose queue is full is removed and disconnected.
func (b *Broker) Publish(ev Event) {
	b.mu.Lock()
	defer b.mu.Unlock()
	if b.closed {
		return
	}
	for sub := range b.subs {
		select {
		case sub.ch <- ev:
		default:
			b.removeLocked(sub)
		}
	}
}

// SubscriberCount returns the number of active subscribers.
func (b *Broker) SubscriberCount() int {
	b.mu.Lock()
	defer b.mu.Unlock()
	return len(b.subs)
}

// Close disconnects every subscriber and prevents new subscriptions. It is safe
// to call more than once.
func (b *Broker) Close() {
	b.mu.Lock()
	defer b.mu.Unlock()
	if b.closed {
		return
	}
	b.closed = true
	for sub := range b.subs {
		delete(b.subs, sub)
		close(sub.ch)
	}
}

// removeLocked removes and closes a subscriber. The caller must hold b.mu. The
// map lookup makes the operation idempotent, so double unsubscribe and
// shutdown-then-unsubscribe never close a channel twice.
func (b *Broker) removeLocked(sub *Subscriber) {
	if _, ok := b.subs[sub]; !ok {
		return
	}
	delete(b.subs, sub)
	close(sub.ch)
}
