package notifications

import (
	"fmt"

	"mpbuilder/wire"
)

// Error is a failure to render a notification. Any other error the context returns is an infrastructure failure.
type Error interface {
	error
	notificationError()
}

type (
	UnsupportedChannel struct {
		Channel Channel `json:"channel"`
	}
	// ChannelMismatch means that a renderer returned a message for another channel.
	ChannelMismatch struct {
		Expected Channel `json:"expected"`
		Actual   Channel `json:"actual"`
	}
	RenderFailed struct {
		Channel Channel `json:"channel"`
		Reason  string  `json:"reason"`
	}
)

var _ = wire.Register(
	wire.Case[UnsupportedChannel, Error]("UnsupportedChannel"),
	wire.Case[ChannelMismatch, Error]("ChannelMismatch"),
	wire.Case[RenderFailed, Error]("RenderFailed"),
)

func (UnsupportedChannel) notificationError() {}
func (ChannelMismatch) notificationError()    {}
func (RenderFailed) notificationError()       {}

func (e UnsupportedChannel) Error() string {
	return fmt.Sprintf("No notification renderer configured for channel %s", e.Channel)
}

func (e ChannelMismatch) Error() string {
	return fmt.Sprintf("Renderer returned %s payload for %s recipient", e.Actual, e.Expected)
}

func (e RenderFailed) Error() string {
	return fmt.Sprintf("Failed to render %s notification: %s", e.Channel, e.Reason)
}

// DeliveryError is why a [Sender] could not deliver. A permanent one (bad address, rejected message) is not retried.
type DeliveryError struct {
	Message   string
	Permanent bool
}

func (e DeliveryError) Error() string { return e.Message }
