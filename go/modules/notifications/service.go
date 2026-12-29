package notifications

import (
	"context"
	"fmt"
	"log/slog"
	"strings"
	"time"

	"mpbuilder/shared"
)

type NotifyCmd struct {
	Id        Id
	Recipient Recipient
	OrderId   *shared.OrderId // the order whose delivery log lists the notification
	Content   Content
}

// DispatchReport counts the outcomes of one round of deliveries.
type DispatchReport struct{ Sent, Retrying, Failed int }

// Service is the public API of the notifications context. Returned notifications are shared and must not be modified.
type Service interface {
	// Enqueue renders the notification and stores it as Pending. It reports false, and stores nothing, when the id
	// exists already. It fails with an [Error] when the notification cannot be rendered.
	Enqueue(ctx context.Context, cmd NotifyCmd) (bool, error)
	// DispatchDue attempts the notifications that are due: each becomes Sent, is scheduled for a retry, or is given up.
	// Rounds of one service run one after the other. Two servers on one database may both send a notification.
	DispatchDue(ctx context.Context) (DispatchReport, error)
	// ListForOrder lists the newest 100 notifications of an order, newest first.
	ListForOrder(ctx context.Context, id shared.OrderId) ([]Notification, error)
	// ListRecent lists the newest first.
	ListRecent(ctx context.Context, limit int) ([]Notification, error)
}

// Renderer turns content into a message for the channel of the recipient. It fails with an [Error].
type Renderer interface {
	Render(content Content, recipient Recipient) (RenderedMessage, error)
}

// RendererByChannel uses the renderer registered for the channel of the recipient.
type RendererByChannel map[Channel]Renderer

func (r RendererByChannel) Render(content Content, recipient Recipient) (RenderedMessage, error) {
	renderer, ok := r[recipient.Channel()]
	if !ok {
		return RenderedMessage{}, UnsupportedChannel{recipient.Channel()}
	}
	return renderer.Render(content, recipient)
}

type OutboundNotification struct {
	Id        Id
	Kind      Kind
	Recipient Recipient
	Message   RenderedMessage
}

func (n OutboundNotification) Channel() Channel { return Channel(n.Message.CaseName()) }

// Sender delivers a message. It fails with a [DeliveryError]; any other error counts as a transient one.
type Sender interface {
	Send(ctx context.Context, n OutboundNotification) error
}

// SenderByChannel uses the sender registered for the channel of the message.
type SenderByChannel map[Channel]Sender

func (s SenderByChannel) Send(ctx context.Context, n OutboundNotification) error {
	sender, ok := s[n.Channel()]
	if !ok {
		return DeliveryError{Message: fmt.Sprintf("No sender configured for channel %s", n.Channel()), Permanent: true}
	}
	return sender.Send(ctx, n)
}

// LoggingSender logs messages instead of sending them (development). It logs at WARN, so that sign-in codes show at the
// default log level.
type LoggingSender struct{}

func (LoggingSender) Send(ctx context.Context, n OutboundNotification) error {
	slog.WarnContext(ctx, describe(n))
	return nil
}

func describe(n OutboundNotification) string {
	header := fmt.Sprintf("[DEV %s] to=%s id=%s ", strings.ToUpper(string(n.Channel())), n.Recipient.Address.V.Raw(), n.Id)
	switch m := n.Message.V.(type) {
	case EmailMessage:
		return header + fmt.Sprintf("subject=\"%s\"\n%s", m.Subject, m.Text)
	case SmsMessage:
		return header + m.Text
	case WhatsAppMessage:
		return header + fmt.Sprintf("template=%s lang=%s params=[%s]", m.TemplateName, m.LanguageCode, strings.Join(m.Parameters, ", "))
	default:
		panic(fmt.Sprintf("unknown message %T", m))
	}
}

// RunDispatcher delivers due notifications, pausing for interval after every round, until ctx is cancelled. Run it in
// its own goroutine and wait for it to return before closing the database. A failed round is logged; what it left
// undone is due again in the next one.
func RunDispatcher(ctx context.Context, service Service, interval time.Duration) {
	pause := time.NewTimer(0)
	defer pause.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case <-pause.C:
		}
		report, err := service.DispatchDue(ctx)
		switch {
		case ctx.Err() != nil:
			return
		case err != nil:
			slog.ErrorContext(ctx, "customer notification dispatch failed", "error", err)
		case report.Retrying+report.Failed > 0:
			slog.WarnContext(ctx, "customer notifications",
				"sent", report.Sent, "retrying", report.Retrying, "failed", report.Failed)
		}
		pause.Reset(interval)
	}
}
