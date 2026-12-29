package core

import (
	"time"

	"mpbuilder/modules/notifications"
	"mpbuilder/shared"
)

// RetryPolicy waits Backoff[n-1] after the nth failed attempt (the last delay repeats) and gives up after MaxAttempts.
type RetryPolicy struct {
	MaxAttempts int
	Backoff     []time.Duration
}

var DefaultRetryPolicy = RetryPolicy{
	MaxAttempts: 6,
	Backoff:     []time.Duration{time.Minute, 5 * time.Minute, 15 * time.Minute, time.Hour, 4 * time.Hour},
}

func (p RetryPolicy) delayAfter(attempt int) time.Duration {
	if len(p.Backoff) == 0 {
		return 0
	}
	return p.Backoff[min(attempt, len(p.Backoff))-1]
}

func NewNotification(cmd notifications.NotifyCmd, message notifications.RenderedMessage, now shared.Instant) notifications.Notification {
	return notifications.Notification{
		Id:            cmd.Id,
		Kind:          notifications.KindOf(cmd.Content),
		Channel:       cmd.Recipient.Channel(),
		Recipient:     cmd.Recipient,
		OrderId:       cmd.OrderId,
		Message:       message,
		Status:        notifications.Pending,
		CreatedAt:     now,
		NextAttemptAt: &now,
	}
}

func MarkSent(n notifications.Notification, now shared.Instant) notifications.Notification {
	n.Status = notifications.Sent
	n.Attempts++
	n.LastError = nil
	n.NextAttemptAt = nil
	n.SentAt = &now
	return n
}

// MarkFailed schedules the next attempt, or gives up.
func MarkFailed(n notifications.Notification, e notifications.DeliveryError, p RetryPolicy, now shared.Instant) notifications.Notification {
	n.Attempts++
	n.LastError = &e.Message
	if e.Permanent || n.Attempts >= p.MaxAttempts {
		n.Status = notifications.Failed
		n.NextAttemptAt = nil
	} else {
		n.NextAttemptAt = shared.Ptr(now.Plus(p.delayAfter(n.Attempts)))
	}
	return n
}
