package notifications_test

import (
	"testing"

	"mpbuilder/modules/notifications"
	"mpbuilder/testkit"
	"mpbuilder/wire"
)

func TestFixtures(t *testing.T) {
	testkit.RoundTrips(t, "notifications", map[string]testkit.Codec{
		"DeliveryInfo":        testkit.Of[notifications.DeliveryInfo](),
		"DeliveryStatus":      testkit.Of[notifications.DeliveryStatus](),
		"NotificationChannel": testkit.Of[notifications.Channel](),
		"NotificationContent": testkit.Of[notifications.Content](),
		"NotificationError":   testkit.Of[wire.Sum[notifications.Error]](),
		"NotificationId":      testkit.Of[notifications.Id](),
		"NotificationKind":    testkit.Of[notifications.Kind](),
		"OrderPage":           testkit.Of[notifications.OrderPage](),
		"PaymentInfo":         testkit.Of[notifications.PaymentInfo](),
		"Recipient":           testkit.Of[notifications.Recipient](),
		"RecipientAddress":    testkit.Of[notifications.RecipientAddress](),
		"RenderedMessage":     testkit.Of[notifications.RenderedMessage](),
	})
}

func TestErrorMessages(t *testing.T) {
	testkit.Messages[notifications.Error](t, "notifications/NotificationError.messages.json")
}

func TestParseRecipientAddress(t *testing.T) {
	for _, c := range []struct {
		channel notifications.Channel
		raw     string
		want    notifications.RecipientAddressCase // nil when refused
	}{
		{notifications.ChannelEmail, " A@b.cz ", notifications.EmailRecipient{Address: "a@b.cz"}},
		{notifications.ChannelEmail, "not-an-email", nil},
		{notifications.ChannelSms, "+420777123456", notifications.SmsRecipient{Phone: "+420777123456"}},
		{notifications.ChannelSms, "   ", nil},
		{notifications.ChannelWhatsApp, "+420777123456", notifications.WhatsAppRecipient{Phone: "+420777123456"}},
		{"Pigeon", "x", nil},
	} {
		got, err := notifications.ParseRecipientAddress(c.channel, c.raw)
		if c.want == nil {
			if err == nil {
				t.Errorf("%s %q was accepted", c.channel, c.raw)
			}
			continue
		}
		if err != nil {
			t.Errorf("%s %q: %v", c.channel, c.raw, err)
		}
		testkit.Equal(t, c.want, got.V)
		testkit.Equal(t, c.channel, notifications.Recipient{Address: got}.Channel())
	}
}
