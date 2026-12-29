package email_test

import (
	"context"
	"errors"
	"testing"

	"mpbuilder/modules/notifications"
	"mpbuilder/modules/notifications/email"
	"mpbuilder/platform/mail"
	"mpbuilder/testkit"
)

type recorder struct {
	sent []mail.Message
	err  error
}

func (r *recorder) Send(_ context.Context, m mail.Message) error {
	r.sent = append(r.sent, m)
	return r.err
}

func accepted() notifications.OutboundNotification {
	return notifications.OutboundNotification{
		Id: "order/ord-7/status/Accepted/1/email", Kind: notifications.KindOrderAccepted,
		Recipient: notifications.Recipient{Name: "  Jana Nováková  ", Language: "Cs", Address: notifications.EmailTo("jana@example.cz")},
		Message:   notifications.RenderedMessage{V: notifications.EmailMessage{Subject: "Přijata", Text: "Dobrý den", Html: "<p>Dobrý den</p>"}},
	}
}

func TestSendsTheMessageInTheEnvelope(t *testing.T) {
	client := &recorder{}
	envelope := email.Envelope{From: mail.Mailbox{Email: "orders@shop.test", Name: "PrintCraft"}, ReplyTo: "support@shop.test"}
	blank := accepted()
	blank.Recipient.Name = "   "
	for _, n := range []notifications.OutboundNotification{accepted(), blank} {
		if err := email.NewSender(client, envelope).Send(t.Context(), n); err != nil {
			t.Fatal(err)
		}
	}
	want := mail.Message{
		From: envelope.From, To: mail.Mailbox{Email: "jana@example.cz", Name: "Jana Nováková"}, ReplyTo: "support@shop.test",
		Subject: "Přijata", Text: "Dobrý den", Html: "<p>Dobrý den</p>",
		Headers: map[string]string{"X-Notification-Id": "order/ord-7/status/Accepted/1/email"},
	}
	unnamed := want
	unnamed.To.Name = ""
	testkit.Equal(t, []mail.Message{want, unnamed}, client.sent)
}

func TestMailErrorsKeepTheirPermanence(t *testing.T) {
	for _, permanent := range []bool{true, false} {
		client := &recorder{err: mail.Error{Message: "550 no", Permanent: permanent}}
		if err := email.NewSender(client, email.DefaultEnvelope).Send(t.Context(), accepted()); err != (notifications.DeliveryError{Message: "550 no", Permanent: permanent}) {
			t.Errorf("got %v", err)
		}
	}
}

func TestOtherChannelsAreRefused(t *testing.T) {
	phone, body := accepted(), accepted()
	phone.Recipient.Address = notifications.RecipientAddress{V: notifications.SmsRecipient{Phone: "+420123456789"}}
	body.Message = notifications.RenderedMessage{V: notifications.SmsMessage{Text: "x"}}
	client := &recorder{}
	for want, n := range map[string]notifications.OutboundNotification{
		"EmailNotificationSender cannot deliver recipient channel Sms with Email payload": phone,
		"EmailNotificationSender cannot deliver recipient channel Email with Sms payload": body,
	} {
		err := email.NewSender(client, email.DefaultEnvelope).Send(t.Context(), n)
		if e, ok := errors.AsType[notifications.DeliveryError](err); !ok || !e.Permanent || e.Message != want {
			t.Errorf("got %v, want %s", err, want)
		}
	}
	testkit.Equal(t, 0, len(client.sent))
}
