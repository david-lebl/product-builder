package shared

import (
	"context"
	"fmt"
	"log/slog"
	"reflect"
	"slices"
	"sync"
	"sync/atomic"
)

// IdSequence is a source of increasing numbers behind human-friendly ids (ord-N, ORD-YYYY-NNNN).
type IdSequence interface {
	Next(ctx context.Context) (int64, error)
}

type memoryIds struct{ n atomic.Int64 }

// NewMemoryIds returns start+1 first.
func NewMemoryIds(start int64) IdSequence {
	s := &memoryIds{}
	s.n.Store(start)
	return s
}

func (s *memoryIds) Next(context.Context) (int64, error) { return s.n.Add(1), nil }

// DomainEvent is published to other contexts over the [EventBus].
type DomainEvent interface{ OccurredAt() Instant }

// EventHandler is a named consumer of some domain events.
type EventHandler struct {
	Name    string
	Applies func(DomainEvent) bool
	Handle  func(context.Context, DomainEvent) error
}

// OnEvent is a handler for one event type.
func OnEvent[E DomainEvent](name string, handle func(context.Context, E) error) EventHandler {
	return EventHandler{
		Name:    name,
		Applies: func(e DomainEvent) bool { _, ok := e.(E); return ok },
		Handle:  func(ctx context.Context, e DomainEvent) error { return handle(ctx, e.(E)) },
	}
}

// EventBus delivers events in process: synchronously, one handler after the other in registration order. A handler
// that fails or panics is logged and skipped; it never fails the publisher. Handlers run to completion even when the
// request that caused the event is cancelled: the change they react to is already committed.
type EventBus struct {
	mu       sync.RWMutex
	handlers []*EventHandler
}

func NewEventBus() *EventBus { return &EventBus{} }

// Register fails when the name is taken.
func (b *EventBus) Register(h EventHandler) error {
	b.mu.Lock()
	defer b.mu.Unlock()
	if h.Name != "" && slices.ContainsFunc(b.handlers, func(o *EventHandler) bool { return o.Name == h.Name }) {
		return fmt.Errorf("An event handler named '%s' is already registered", h.Name)
	}
	b.handlers = append(slices.Clone(b.handlers), &h)
	return nil
}

func (b *EventBus) Publish(ctx context.Context, e DomainEvent) {
	b.mu.RLock()
	handlers := b.handlers
	b.mu.RUnlock()
	ctx = context.WithoutCancel(ctx)
	for _, h := range handlers {
		if h.Applies != nil && !h.Applies(e) {
			continue
		}
		if err := guarded(func() error { return h.Handle(ctx, e) }); err != nil {
			slog.ErrorContext(ctx, "event handler failed",
				"handler", h.Name, "event", reflect.TypeOf(e).Name(), "error", err)
		}
	}
}

func guarded(f func() error) (err error) {
	defer func() {
		if p := recover(); p != nil {
			err = fmt.Errorf("panic: %v", p)
		}
	}()
	return f()
}

// Recorder buffers published events (tests).
type Recorder struct {
	mu     sync.Mutex
	events []DomainEvent
	close  func()
}

// Record subscribes until Close is called.
func (b *EventBus) Record() *Recorder {
	r := &Recorder{}
	h := &EventHandler{Handle: func(_ context.Context, e DomainEvent) error {
		r.mu.Lock()
		defer r.mu.Unlock()
		r.events = append(r.events, e)
		return nil
	}}
	b.mu.Lock()
	defer b.mu.Unlock()
	b.handlers = append(slices.Clone(b.handlers), h)
	r.close = func() {
		b.mu.Lock()
		defer b.mu.Unlock()
		b.handlers = slices.DeleteFunc(slices.Clone(b.handlers), func(o *EventHandler) bool { return o == h })
	}
	return r
}

func (r *Recorder) Close() { r.close() }

// Drain returns and forgets the events received so far, oldest first.
func (r *Recorder) Drain() []DomainEvent {
	r.mu.Lock()
	defer r.mu.Unlock()
	events := r.events
	r.events = nil
	return events
}

// DrainOf drains the recorder and keeps the events of type E.
func DrainOf[E DomainEvent](r *Recorder) (out []E) {
	for _, e := range r.Drain() {
		if v, ok := e.(E); ok {
			out = append(out, v)
		}
	}
	return out
}

// Cached is a lazily loaded, invalidatable copy of one value. Callers share the value: it must not be modified.
//
// Concurrent callers share one load. A failed load is not cached. A load running when Invalidate is called still
// answers its waiters but is not kept.
type Cached[A any] struct {
	load func(context.Context) (A, error)
	slot atomic.Pointer[cachedLoad[A]]
	mu   sync.Mutex
}

type cachedLoad[A any] struct {
	done  chan struct{}
	value A
	err   error
}

func NewCached[A any](load func(context.Context) (A, error)) *Cached[A] {
	return &Cached[A]{load: load}
}

func (c *Cached[A]) Get(ctx context.Context) (A, error) {
	l := c.slot.Load()
	if l == nil {
		l = c.start(ctx)
	}
	select {
	case <-l.done:
		return l.value, l.err
	default:
	}
	select {
	case <-l.done:
		return l.value, l.err
	case <-ctx.Done():
		var none A
		return none, ctx.Err()
	}
}

func (c *Cached[A]) start(ctx context.Context) *cachedLoad[A] {
	c.mu.Lock()
	defer c.mu.Unlock()
	if l := c.slot.Load(); l != nil {
		return l
	}
	l := &cachedLoad[A]{done: make(chan struct{})}
	c.slot.Store(l)
	// Detached, so a cancelled caller does not fail the others.
	ctx = context.WithoutCancel(ctx)
	go func() {
		l.err = guarded(func() (err error) { l.value, err = c.load(ctx); return err })
		if l.err != nil {
			c.slot.CompareAndSwap(l, nil)
		}
		close(l.done)
	}()
	return l
}

// Invalidate drops the value; call it after every write of the underlying data.
func (c *Cached[A]) Invalidate() { c.slot.Store(nil) }

// Ptr returns a pointer to v, for optional fields.
func Ptr[A any](v A) *A { return &v }

// Errors accumulates validation failures.
type Errors []error

// Add appends err unless it is nil.
func (e *Errors) Add(err error) {
	if err != nil {
		*e = append(*e, err)
	}
}
