// Package core implements the notifications service over its outbox.
package core

import (
	"context"
	"errors"
	"fmt"
	"log/slog"

	"mpbuilder/modules/notifications"
	"mpbuilder/shared"
)

// Repository is the outbox. It returns shared values, which must not be modified.
type Repository interface {
	// InsertIfAbsent reports whether it stored n; it does not when the id exists.
	InsertIfAbsent(ctx context.Context, n notifications.Notification) (bool, error)
	// Update stores the delivery state of n; everything else is fixed since the insert.
	Update(ctx context.Context, n notifications.Notification) error
	// Due lists Pending notifications whose next attempt is at or before now, by next attempt, creation and id.
	Due(ctx context.Context, now shared.Instant, limit int) ([]notifications.Notification, error)
	// Search lists the newest first, then by descending id.
	Search(ctx context.Context, f Filter) ([]notifications.Notification, error)
}

type Filter struct {
	OrderId *shared.OrderId
	Channel *notifications.Channel
	Limit   int
}

const (
	batchSize       = 50
	orderLogEntries = 100
)

type service struct {
	outbox   Repository
	renderer notifications.Renderer
	sender   notifications.Sender
	policy   RetryPolicy
	turn     chan struct{} // holds one token while a round runs, so that two rounds never send the same notification
}

func NewService(outbox Repository, renderer notifications.Renderer, sender notifications.Sender, policy RetryPolicy) notifications.Service {
	return &service{outbox, renderer, sender, policy, make(chan struct{}, 1)}
}

func (s *service) Enqueue(ctx context.Context, cmd notifications.NotifyCmd) (bool, error) {
	message, err := s.renderer.Render(cmd.Content, cmd.Recipient)
	if err != nil {
		return false, err
	}
	expected, actual := cmd.Recipient.Channel(), notifications.Channel(message.CaseName())
	if actual != expected {
		return false, notifications.ChannelMismatch{Expected: expected, Actual: actual}
	}
	return s.outbox.InsertIfAbsent(ctx, NewNotification(cmd, message, shared.Now(ctx)))
}

func (s *service) DispatchDue(ctx context.Context) (report notifications.DispatchReport, err error) {
	select {
	case s.turn <- struct{}{}:
		defer func() { <-s.turn }()
	case <-ctx.Done():
		return report, ctx.Err()
	}
	now := shared.Now(ctx)
	due, err := s.outbox.Due(ctx, now, batchSize)
	if err != nil {
		return report, err
	}
	for _, n := range due {
		if n, err = s.attempt(ctx, n, now); err != nil {
			return report, err
		}
		switch n.Status {
		case notifications.Sent:
			report.Sent++
		case notifications.Failed:
			report.Failed++
		default:
			report.Retrying++
		}
	}
	return report, nil
}

// attempt sends n and records the outcome. When ctx is cancelled before n is sent, n stays as it was.
func (s *service) attempt(ctx context.Context, n notifications.Notification, now shared.Instant) (notifications.Notification, error) {
	if err := ctx.Err(); err != nil {
		return n, err
	}
	err := s.send(ctx, n)
	switch {
	case err == nil:
		n = MarkSent(n, now)
	case ctx.Err() != nil:
		return n, ctx.Err()
	default:
		failure, ok := errors.AsType[notifications.DeliveryError](err)
		if !ok {
			failure.Message = err.Error()
		}
		n = MarkFailed(n, failure, s.policy, now)
		s.logFailure(ctx, n)
	}
	// Not cancellable: a message that was sent but not recorded would be sent again.
	return n, s.outbox.Update(context.WithoutCancel(ctx), n)
}

// send turns a panic into an error: one message that breaks the sender must not block those behind it.
func (s *service) send(ctx context.Context, n notifications.Notification) (err error) {
	defer func() {
		if p := recover(); p != nil {
			err = fmt.Errorf("panic: %v", p)
		}
	}()
	return s.sender.Send(ctx, notifications.OutboundNotification{
		Id: n.Id, Kind: n.Kind, Recipient: n.Recipient, Message: n.Message,
	})
}

func (s *service) logFailure(ctx context.Context, n notifications.Notification) {
	log := slog.With("id", n.Id, "channel", n.Channel, "to", n.Recipient.Address.V.Raw(),
		"attempt", n.Attempts, "maxAttempts", s.policy.MaxAttempts, "error", *n.LastError)
	if n.NextAttemptAt != nil {
		log.WarnContext(ctx, "notification failed, retrying", "at", *n.NextAttemptAt)
	} else {
		log.ErrorContext(ctx, "notification failed permanently")
	}
}

func (s *service) ListForOrder(ctx context.Context, id shared.OrderId) ([]notifications.Notification, error) {
	return s.outbox.Search(ctx, Filter{OrderId: &id, Limit: orderLogEntries})
}

func (s *service) ListRecent(ctx context.Context, limit int) ([]notifications.Notification, error) {
	return s.outbox.Search(ctx, Filter{Limit: limit})
}
