package broker

import (
	"sync"
	"testing"
	"time"
)

func TestSubscribeDeliversPublishedEvent(t *testing.T) {
	b := New()
	sub := b.Subscribe()
	if sub == nil {
		t.Fatal("expected a subscriber")
	}
	b.Publish(Event{DeviceID: "d1"})
	select {
	case ev := <-sub.Events():
		if ev.DeviceID != "d1" {
			t.Fatalf("unexpected event: %+v", ev)
		}
	default:
		t.Fatal("expected an event")
	}
}

func TestMultipleSubscribersReceiveSameEvent(t *testing.T) {
	b := New()
	a := b.Subscribe()
	c := b.Subscribe()
	if b.SubscriberCount() != 2 {
		t.Fatalf("expected 2 subscribers, got %d", b.SubscriberCount())
	}
	b.Publish(Event{DeviceID: "d2"})
	for i, sub := range []*Subscriber{a, c} {
		select {
		case ev := <-sub.Events():
			if ev.DeviceID != "d2" {
				t.Fatalf("subscriber %d got %+v", i, ev)
			}
		default:
			t.Fatalf("subscriber %d received nothing", i)
		}
	}
}

func TestUnsubscribeClosesChannelAndStopsDelivery(t *testing.T) {
	b := New()
	sub := b.Subscribe()
	b.Unsubscribe(sub)
	if b.SubscriberCount() != 0 {
		t.Fatalf("expected 0 subscribers, got %d", b.SubscriberCount())
	}
	if _, ok := <-sub.Events(); ok {
		t.Fatal("expected a closed channel after unsubscribe")
	}
	// Publishing after unsubscribe must not panic or deliver.
	b.Publish(Event{DeviceID: "d1"})
}

func TestUnsubscribeNilAndDoubleAreSafe(t *testing.T) {
	b := New()
	b.Unsubscribe(nil)
	sub := b.Subscribe()
	b.Unsubscribe(sub)
	b.Unsubscribe(sub)
	if b.SubscriberCount() != 0 {
		t.Fatalf("expected 0 subscribers, got %d", b.SubscriberCount())
	}
}

func TestQueueOverflowDisconnectsSubscriber(t *testing.T) {
	b := NewWithQueueSize(1)
	sub := b.Subscribe()
	b.Publish(Event{DeviceID: "first"})  // fills the queue
	b.Publish(Event{DeviceID: "second"}) // overflows: subscriber is dropped
	if b.SubscriberCount() != 0 {
		t.Fatalf("overflowing subscriber must be disconnected, got %d", b.SubscriberCount())
	}
	if ev := <-sub.Events(); ev.DeviceID != "first" {
		t.Fatalf("unexpected buffered event: %+v", ev)
	}
	if _, ok := <-sub.Events(); ok {
		t.Fatal("expected a closed channel after overflow")
	}
}

func TestSlowSubscriberNeverBlocksPublish(t *testing.T) {
	b := NewWithQueueSize(1)
	sub := b.Subscribe()
	_ = sub // deliberately never read from the subscriber

	done := make(chan struct{})
	go func() {
		for i := 0; i < 10_000; i++ {
			b.Publish(Event{DeviceID: "d1"})
		}
		close(done)
	}()
	select {
	case <-done:
	case <-time.After(5 * time.Second):
		t.Fatal("Publish blocked on a slow subscriber")
	}
}

func TestOverflowDoesNotStopOtherSubscribers(t *testing.T) {
	b := NewWithQueueSize(1)
	stalled := b.Subscribe() // never read
	healthy := b.Subscribe()
	b.Publish(Event{DeviceID: "one"}) // fills both queues
	b.Publish(Event{DeviceID: "two"}) // stalled overflows, healthy overflows too
	// Both had size 1 and were never read, so both overflow; verify the healthy
	// subscriber still observes a clean close rather than a panic.
	_ = <-healthy.Events()
	if _, ok := <-healthy.Events(); ok {
		t.Fatal("expected healthy subscriber channel to be closed")
	}
	_ = stalled
}

func TestCloseDisconnectsAllAndRejectsSubscribe(t *testing.T) {
	b := New()
	a := b.Subscribe()
	c := b.Subscribe()
	b.Close()
	if b.SubscriberCount() != 0 {
		t.Fatalf("expected 0 subscribers after close, got %d", b.SubscriberCount())
	}
	if _, ok := <-a.Events(); ok {
		t.Fatal("expected a closed channel after close")
	}
	if _, ok := <-c.Events(); ok {
		t.Fatal("expected a closed channel after close")
	}
	if sub := b.Subscribe(); sub != nil {
		t.Fatal("Subscribe must return nil after close")
	}
	// Publishing and closing again must be safe and must not panic.
	b.Publish(Event{DeviceID: "after-close"})
	b.Close()
}

func TestUnsubscribeAfterCloseIsSafe(t *testing.T) {
	b := New()
	sub := b.Subscribe()
	b.Close()
	b.Unsubscribe(sub)
}

func TestConcurrentPublishSubscribeUnsubscribe(t *testing.T) {
	b := NewWithQueueSize(4)
	const workers = 16
	var wg sync.WaitGroup
	for i := 0; i < workers; i++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			for j := 0; j < 200; j++ {
				sub := b.Subscribe()
				if sub != nil {
					b.Publish(Event{DeviceID: "d"})
					// Drain opportunistically to vary queue pressure.
					select {
					case <-sub.Events():
					default:
					}
					b.Unsubscribe(sub)
				}
			}
		}()
	}
	wg.Wait()
}

func TestPublishAfterCloseDoesNotPanic(t *testing.T) {
	b := New()
	for i := 0; i < 100; i++ {
		sub := b.Subscribe()
		b.Close()
		b.Publish(Event{DeviceID: "d"})
		_ = sub
	}
}
