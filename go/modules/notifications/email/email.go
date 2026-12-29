// Package email delivers rendered e-mail notifications through a mail client.
package email

import (
	"context"
	"errors"
	"fmt"
	"strings"

	"mpbuilder/modules/notifications"
	"mpbuilder/platform/mail"
	"mpbuilder/shared"
)

// Envelope is the sender of every notification e-mail.
type Envelope struct {
	From    mail.Mailbox
	ReplyTo shared.EmailAddress // optional
}

var DefaultEnvelope = Envelope{From: mail.Mailbox{Email: "orders@printcraft.demo", Name: "PrintCraft Studio"}}

type sender struct {
	client   mail.Client
	envelope Envelope
}

// NewSender delivers over the e-mail channel only.
func NewSender(client mail.Client, envelope Envelope) notifications.Sender {
	return sender{client, envelope}
}

func (s sender) Send(ctx context.Context, n notifications.OutboundNotification) error {
	to, isEmail := n.Recipient.Address.V.(notifications.EmailRecipient)
	message, hasEmail := n.Message.V.(notifications.EmailMessage)
	if !isEmail || !hasEmail {
		return notifications.DeliveryError{
			Message: fmt.Sprintf("EmailNotificationSender cannot deliver recipient channel %s with %s payload",
				n.Recipient.Channel(), n.Channel()),
			Permanent: true,
		}
	}
	err := s.client.Send(ctx, mail.Message{
		From:    s.envelope.From,
		To:      mail.Mailbox{Email: to.Address, Name: strings.TrimSpace(n.Recipient.Name)},
		ReplyTo: s.envelope.ReplyTo,
		Subject: message.Subject,
		Text:    message.Text,
		Html:    message.Html,
		Headers: map[string]string{"X-Notification-Id": string(n.Id)},
	})
	if e, ok := errors.AsType[mail.Error](err); ok {
		return notifications.DeliveryError{Message: e.Message, Permanent: e.Permanent}
	}
	return err
}
