// Package memory keeps the outbox in process (demo and showcase servers, tests).
package memory

import (
	"cmp"
	"context"
	"slices"
	"sync"

	"mpbuilder/modules/notifications"
	"mpbuilder/modules/notifications/internal/core"
	"mpbuilder/shared"
)

// New is a notifications service with an empty outbox.
func New(renderer notifications.Renderer, sender notifications.Sender) notifications.Service {
	return core.NewService(NewOutbox(), renderer, sender, core.DefaultRetryPolicy)
}

type Outbox struct {
	mu   sync.RWMutex
	byId map[notifications.Id]notifications.Notification
}

func NewOutbox() *Outbox { return &Outbox{byId: map[notifications.Id]notifications.Notification{}} }

func (o *Outbox) InsertIfAbsent(_ context.Context, n notifications.Notification) (bool, error) {
	o.mu.Lock()
	defer o.mu.Unlock()
	if _, exists := o.byId[n.Id]; exists {
		return false, nil
	}
	o.byId[n.Id] = n
	return true, nil
}

func (o *Outbox) Update(_ context.Context, n notifications.Notification) error {
	o.mu.Lock()
	defer o.mu.Unlock()
	o.byId[n.Id] = n
	return nil
}

func (o *Outbox) Due(_ context.Context, now shared.Instant, limit int) ([]notifications.Notification, error) {
	due := o.filter(func(n notifications.Notification) bool {
		return n.Status == notifications.Pending && !n.NextAttemptAt.After(now)
	})
	slices.SortFunc(due, func(a, b notifications.Notification) int {
		return cmp.Or(a.NextAttemptAt.Compare(*b.NextAttemptAt), a.CreatedAt.Compare(b.CreatedAt), cmp.Compare(a.Id, b.Id))
	})
	return due[:min(limit, len(due))], nil
}

func (o *Outbox) Search(_ context.Context, f core.Filter) ([]notifications.Notification, error) {
	found := o.filter(func(n notifications.Notification) bool {
		return (f.OrderId == nil || n.OrderId != nil && *n.OrderId == *f.OrderId) &&
			(f.Channel == nil || n.Channel == *f.Channel)
	})
	slices.SortFunc(found, func(a, b notifications.Notification) int {
		return cmp.Or(b.CreatedAt.Compare(a.CreatedAt), cmp.Compare(b.Id, a.Id))
	})
	return found[:min(f.Limit, len(found))], nil
}

func (o *Outbox) filter(matches func(notifications.Notification) bool) []notifications.Notification {
	o.mu.RLock()
	defer o.mu.RUnlock()
	var found []notifications.Notification
	for _, n := range o.byId {
		if matches(n) {
			found = append(found, n)
		}
	}
	return found
}
