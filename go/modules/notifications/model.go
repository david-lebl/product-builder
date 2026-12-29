// Package notifications is the public API of the notifications context: an outbox of customer messages that are
// rendered when an event happens and delivered, with retries, over the channel of their recipient.
package notifications

import (
	"fmt"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

// Id identifies one notification. Producers derive it from the event and the channel, for example
// "order/ord-1/status/Accepted/1733130000000/email": handling an event twice then enqueues it once, while the same event
// can go out over several channels.
type Id string

func NewId(raw string) (Id, error) { return wire.NonBlank[Id]("NotificationId", raw) }

func (x *Id) UnmarshalText(b []byte) error { return wire.DecodeText(x, "NotificationId", b, NewId) }

// Channel is a way to reach a customer. A new provider only needs a [Renderer] and a [Sender].
type Channel string

const (
	ChannelEmail    Channel = "Email"
	ChannelSms      Channel = "Sms"
	ChannelWhatsApp Channel = "WhatsApp"
)

var Channels = []Channel{ChannelEmail, ChannelSms, ChannelWhatsApp}

func (x *Channel) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "NotificationChannel", b, Channels)
}

// RecipientAddress is where a channel delivers to. Its case names are the names of the channels.
type RecipientAddress = wire.Sum[RecipientAddressCase]

type RecipientAddressCase interface {
	recipientAddress()
	// Raw is the plain address or phone number.
	Raw() string
}

type EmailRecipient struct {
	Address shared.EmailAddress `json:"address"`
}

type SmsRecipient struct {
	Phone shared.NonEmptyString `json:"phone"`
}

type WhatsAppRecipient struct {
	Phone shared.NonEmptyString `json:"phone"`
}

func (EmailRecipient) recipientAddress()    {}
func (SmsRecipient) recipientAddress()      {}
func (WhatsAppRecipient) recipientAddress() {}

func (a EmailRecipient) Raw() string    { return string(a.Address) }
func (a SmsRecipient) Raw() string      { return string(a.Phone) }
func (a WhatsAppRecipient) Raw() string { return string(a.Phone) }

var _ = wire.Register(
	wire.Case[EmailRecipient, RecipientAddressCase]("Email"),
	wire.Case[SmsRecipient, RecipientAddressCase]("Sms"),
	wire.Case[WhatsAppRecipient, RecipientAddressCase]("WhatsApp"),
)

func EmailTo(address shared.EmailAddress) RecipientAddress {
	return wire.Of[RecipientAddressCase](EmailRecipient{address})
}

// ParseRecipientAddress reads what [RecipientAddressCase].Raw returns.
func ParseRecipientAddress(channel Channel, raw string) (RecipientAddress, error) {
	if channel == ChannelEmail {
		address, err := shared.NewEmailAddress(raw)
		return EmailTo(address), err
	}
	phone, err := shared.NewNonEmptyString(raw)
	switch channel {
	case ChannelSms:
		return wire.Of[RecipientAddressCase](SmsRecipient{phone}), err
	case ChannelWhatsApp:
		return wire.Of[RecipientAddressCase](WhatsAppRecipient{phone}), err
	}
	return RecipientAddress{}, fmt.Errorf("unknown notification channel '%s'", channel)
}

type Recipient struct {
	Name     string           `json:"name"`
	Language shared.Language  `json:"language"`
	Address  RecipientAddress `json:"address"`
}

func (r Recipient) Channel() Channel { return Channel(r.Address.CaseName()) }

// RenderedMessage is what a [Renderer] made for one channel; the outbox keeps it as it is. Its case names are the names
// of the channels.
type RenderedMessage = wire.Sum[RenderedMessageCase]

type RenderedMessageCase interface{ renderedMessage() }

type EmailMessage struct {
	Subject string `json:"subject"`
	Text    string `json:"text"`
	Html    string `json:"html"`
}

type SmsMessage struct {
	Text string `json:"text"`
}

// WhatsAppMessage names a template approved by WhatsApp and its positional parameters.
type WhatsAppMessage struct {
	TemplateName string   `json:"templateName"`
	LanguageCode string   `json:"languageCode"`
	Parameters   []string `json:"parameters"`
}

func (EmailMessage) renderedMessage()    {}
func (SmsMessage) renderedMessage()      {}
func (WhatsAppMessage) renderedMessage() {}

var _ = wire.Register(
	wire.Case[EmailMessage, RenderedMessageCase]("Email"),
	wire.Case[SmsMessage, RenderedMessageCase]("Sms"),
	wire.Case[WhatsAppMessage, RenderedMessageCase]("WhatsApp"),
)

type DeliveryStatus string

const (
	Pending DeliveryStatus = "Pending" // waits for its first or next attempt
	Sent    DeliveryStatus = "Sent"
	Failed  DeliveryStatus = "Failed" // given up: a permanent error or too many attempts
)

var DeliveryStatuses = []DeliveryStatus{Pending, Sent, Failed}

func (x *DeliveryStatus) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "DeliveryStatus", b, DeliveryStatuses)
}

// Notification is one message in the outbox, which is also the delivery log.
type Notification struct {
	Id            Id
	Kind          Kind
	Channel       Channel
	Recipient     Recipient
	OrderId       *shared.OrderId
	Message       RenderedMessage
	Status        DeliveryStatus
	Attempts      int
	LastError     *string
	CreatedAt     shared.Instant
	NextAttemptAt *shared.Instant // set while Pending
	SentAt        *shared.Instant // set once Sent
}
