package notifications

import (
	"context"
	"errors"
	"testing"
	"testing/synctest"
	"time"

	"mpbuilder/testkit"
)

type rounds struct {
	Service
	dispatch func(ctx context.Context, round int) error
	count    int
}

func (r *rounds) DispatchDue(ctx context.Context) (DispatchReport, error) {
	r.count++
	return DispatchReport{Sent: 1, Failed: 1}, r.dispatch(ctx, r.count)
}

func TestDispatcherRunsUntilCancelled(t *testing.T) {
	synctest.Test(t, func(t *testing.T) {
		ctx, stop := context.WithCancel(t.Context())
		start := time.Now()
		var at []time.Duration
		service := &rounds{dispatch: func(_ context.Context, round int) error {
			at = append(at, time.Since(start))
			time.Sleep(time.Second) // the pause starts after the round
			if round == 1 {
				return errors.New("database down")
			}
			return nil
		}}
		stopped := make(chan struct{})
		go func() {
			RunDispatcher(ctx, service, 2*time.Second)
			close(stopped)
		}()
		time.Sleep(8 * time.Second)
		synctest.Wait()
		stop()
		<-stopped
		testkit.Equal(t, []time.Duration{0, 3 * time.Second, 6 * time.Second}, at)
		testkit.Equal(t, 8*time.Second, time.Since(start)) // the pause was cut short
	})
}

func TestDispatcherStopsDuringARound(t *testing.T) {
	synctest.Test(t, func(t *testing.T) {
		ctx, stop := context.WithTimeout(t.Context(), time.Second)
		defer stop()
		service := &rounds{dispatch: func(ctx context.Context, _ int) error {
			<-ctx.Done()
			return ctx.Err()
		}}
		RunDispatcher(ctx, service, time.Second)
		testkit.Equal(t, 1, service.count)
	})
}

func TestLoggedMessages(t *testing.T) {
	phone := RecipientAddress{V: WhatsAppRecipient{"+420777999888"}}
	for want, n := range map[string]OutboundNotification{
		"[DEV EMAIL] to=a@b.cz id=n subject=\"Hi\"\nText": {
			Id: "n", Recipient: Recipient{Address: EmailTo("a@b.cz")}, Message: RenderedMessage{V: EmailMessage{Subject: "Hi", Text: "Text", Html: "<p>"}},
		},
		"[DEV SMS] to=+420777999888 id=n Text": {
			Id: "n", Recipient: Recipient{Address: phone}, Message: RenderedMessage{V: SmsMessage{"Text"}},
		},
		"[DEV WHATSAPP] to=+420777999888 id=n template=tpl lang=en params=[a, b]": {
			Id: "n", Recipient: Recipient{Address: phone}, Message: RenderedMessage{V: WhatsAppMessage{"tpl", "en", []string{"a", "b"}}},
		},
	} {
		testkit.Equal(t, want, describe(n))
	}
}
