package core_test

import (
	"context"
	"errors"
	"slices"
	"sync"
	"sync/atomic"
	"testing"
	"testing/synctest"
	"time"

	"mpbuilder/modules/notifications"
	"mpbuilder/modules/notifications/internal/core"
	"mpbuilder/modules/notifications/memory"
	"mpbuilder/shared"
	"mpbuilder/testkit"
)

type renderFunc func(notifications.Content, notifications.Recipient) (notifications.RenderedMessage, error)

func (f renderFunc) Render(c notifications.Content, r notifications.Recipient) (notifications.RenderedMessage, error) {
	return f(c, r)
}

type sendFunc func(context.Context, notifications.OutboundNotification) error

func (f sendFunc) Send(ctx context.Context, n notifications.OutboundNotification) error {
	return f(ctx, n)
}

func failing(err error) sendFunc {
	return func(context.Context, notifications.OutboundNotification) error { return err }
}

var (
	start    = shared.MustInstant("2026-12-01T10:00:00Z")
	policy   = core.RetryPolicy{MaxAttempts: 4, Backoff: []time.Duration{time.Minute, 5 * time.Minute}}
	order    = shared.OrderId("ord-1")
	accepted = notifications.Content{V: notifications.OrderAccepted{Order: notifications.OrderRef{
		Number: "ORD-2026-0042", Page: notifications.OrderPage{V: notifications.AccountPage{}},
	}}}

	alice = notifications.Recipient{Name: "Alice", Language: shared.En, Address: notifications.EmailTo("alice@example.com")}
	bob   = notifications.Recipient{Name: "Bob", Language: shared.Cs, Address: notifications.RecipientAddress{V: notifications.SmsRecipient{Phone: "+420777123456"}}}
	carol = notifications.Recipient{Name: "Carol", Language: shared.En, Address: notifications.RecipientAddress{V: notifications.WhatsAppRecipient{Phone: "+420777999888"}}}

	stub renderFunc = func(c notifications.Content, r notifications.Recipient) (notifications.RenderedMessage, error) {
		switch r.Channel() {
		case notifications.ChannelEmail:
			return notifications.RenderedMessage{V: notifications.EmailMessage{Subject: c.CaseName()}}, nil
		case notifications.ChannelSms:
			return notifications.RenderedMessage{V: notifications.SmsMessage{Text: c.CaseName()}}, nil
		default:
			return notifications.RenderedMessage{V: notifications.WhatsAppMessage{TemplateName: c.CaseName()}}, nil
		}
	}
)

func newService(sender notifications.Sender) notifications.Service {
	return core.NewService(memory.NewOutbox(), stub, sender, policy)
}

func enqueue(t *testing.T, ctx context.Context, s notifications.Service, id notifications.Id, to notifications.Recipient) bool {
	t.Helper()
	stored, err := s.Enqueue(ctx, notifications.NotifyCmd{Id: id, Recipient: to, OrderId: &order, Content: accepted})
	if err != nil {
		t.Fatal(err)
	}
	return stored
}

func dispatch(t *testing.T, ctx context.Context, s notifications.Service) notifications.DispatchReport {
	t.Helper()
	report, err := s.DispatchDue(ctx)
	if err != nil {
		t.Error(err)
	}
	return report
}

func onlyEntry(t *testing.T, s notifications.Service) notifications.Notification {
	t.Helper()
	log, err := s.ListForOrder(t.Context(), order)
	if err != nil || len(log) != 1 {
		t.Fatalf("%v, %v", log, err)
	}
	return log[0]
}

func TestANotificationIsEnqueuedAndSentOnce(t *testing.T) {
	ctx, _ := shared.WithManualClock(t.Context(), start)
	var sent []notifications.OutboundNotification
	s := newService(sendFunc(func(_ context.Context, n notifications.OutboundNotification) error {
		sent = append(sent, n)
		return nil
	}))
	if !enqueue(t, ctx, s, "n", alice) || enqueue(t, ctx, s, "n", bob) {
		t.Error("only the first command must be stored")
	}
	testkit.Equal(t, notifications.DispatchReport{Sent: 1}, dispatch(t, ctx, s))
	testkit.Equal(t, notifications.DispatchReport{}, dispatch(t, ctx, s))

	message := notifications.RenderedMessage{V: notifications.EmailMessage{Subject: "OrderAccepted"}}
	testkit.Equal(t, []notifications.OutboundNotification{
		{Id: "n", Kind: notifications.KindOrderAccepted, Recipient: alice, Message: message},
	}, sent)
	testkit.Equal(t, notifications.Notification{
		Id: "n", Kind: notifications.KindOrderAccepted, Channel: notifications.ChannelEmail, Recipient: alice, OrderId: &order,
		Message: message, Status: notifications.Sent, Attempts: 1, CreatedAt: start, SentAt: &start,
	}, onlyEntry(t, s))
}

func TestTransientFailuresAreRetriedWithBackoffThenGivenUp(t *testing.T) {
	ctx, clock := shared.WithManualClock(t.Context(), start)
	s := newService(failing(errors.New("connection reset")))
	enqueue(t, ctx, s, "n", alice)
	for i, delay := range []time.Duration{time.Minute, 5 * time.Minute, 5 * time.Minute} {
		testkit.Equal(t, notifications.DispatchReport{Retrying: 1}, dispatch(t, ctx, s))
		n := onlyEntry(t, s)
		testkit.Equal(t, i+1, n.Attempts)
		testkit.Equal(t, notifications.Pending, n.Status)
		testkit.Equal(t, shared.Ptr(clock.Now().Plus(delay)), n.NextAttemptAt)

		clock.Advance(delay - time.Second)
		testkit.Equal(t, notifications.DispatchReport{}, dispatch(t, ctx, s))
		clock.Advance(time.Second)
	}
	testkit.Equal(t, notifications.DispatchReport{Failed: 1}, dispatch(t, ctx, s))
	n := onlyEntry(t, s)
	testkit.Equal(t, notifications.Failed, n.Status)
	testkit.Equal(t, 4, n.Attempts)
	testkit.Equal(t, shared.Ptr("connection reset"), n.LastError)
	if n.NextAttemptAt != nil {
		t.Errorf("next attempt at %s", n.NextAttemptAt)
	}
}

func TestPermanentFailuresAreNotRetried(t *testing.T) {
	ctx, _ := shared.WithManualClock(t.Context(), start)
	s := newService(failing(notifications.DeliveryError{Message: "550 no such user", Permanent: true}))
	enqueue(t, ctx, s, "n", alice)
	testkit.Equal(t, notifications.DispatchReport{Failed: 1}, dispatch(t, ctx, s))
	n := onlyEntry(t, s)
	testkit.Equal(t, 1, n.Attempts)
	testkit.Equal(t, notifications.Failed, n.Status)
}

func TestAPanickingSenderDoesNotBlockTheOthers(t *testing.T) {
	ctx, _ := shared.WithManualClock(t.Context(), start)
	s := newService(sendFunc(func(_ context.Context, n notifications.OutboundNotification) error {
		if n.Id == "a" {
			panic("boom")
		}
		return nil
	}))
	enqueue(t, ctx, s, "a", alice)
	enqueue(t, ctx, s, "b", alice)
	testkit.Equal(t, notifications.DispatchReport{Sent: 1, Retrying: 1}, dispatch(t, ctx, s))
}

func TestConcurrentRoundsSendOnce(t *testing.T) {
	synctest.Test(t, func(t *testing.T) {
		var sent atomic.Int32
		s := newService(sendFunc(func(context.Context, notifications.OutboundNotification) error {
			sent.Add(1)
			time.Sleep(time.Second) // lets every other round start
			return nil
		}))
		for _, id := range []notifications.Id{"a", "b", "c"} {
			enqueue(t, t.Context(), s, id, alice)
		}
		var wg sync.WaitGroup
		for range 10 {
			wg.Go(func() { dispatch(t, t.Context(), s) })
		}
		wg.Wait()
		testkit.Equal(t, int32(3), sent.Load())
	})
}

func TestCancellationLeavesUnsentNotificationsUntouched(t *testing.T) {
	ctx, _ := shared.WithManualClock(t.Context(), start)
	ctx, cancel := context.WithCancel(ctx)
	var attempted []notifications.Id
	s := newService(sendFunc(func(ctx context.Context, n notifications.OutboundNotification) error {
		attempted = append(attempted, n.Id)
		if n.Id == "a" {
			return nil
		}
		cancel()
		return ctx.Err()
	}))
	for _, id := range []notifications.Id{"a", "b", "c"} {
		enqueue(t, ctx, s, id, alice)
	}
	report, err := s.DispatchDue(ctx)
	if !errors.Is(err, context.Canceled) {
		t.Errorf("got %v", err)
	}
	testkit.Equal(t, notifications.DispatchReport{Sent: 1}, report)
	testkit.Equal(t, []notifications.Id{"a", "b"}, attempted)
	log, _ := s.ListRecent(t.Context(), 10)
	for _, n := range log {
		if n.Id != "a" && (n.Attempts != 0 || n.Status != notifications.Pending) {
			t.Errorf("%s was touched: %+v", n.Id, n)
		}
	}
}

func TestRendererProblemsAreRefused(t *testing.T) {
	enqueue := func(r notifications.Renderer, to notifications.Recipient) error {
		_, err := core.NewService(memory.NewOutbox(), r, notifications.LoggingSender{}, policy).
			Enqueue(t.Context(), notifications.NotifyCmd{Id: "n", Recipient: to, Content: accepted})
		return err
	}
	emailOnly := notifications.RendererByChannel{notifications.ChannelEmail: stub}
	if err := enqueue(emailOnly, bob); err != (notifications.UnsupportedChannel{Channel: notifications.ChannelSms}) {
		t.Errorf("got %v", err)
	}
	if err := enqueue(emailOnly, alice); err != nil {
		t.Error(err)
	}
	wrong := renderFunc(func(notifications.Content, notifications.Recipient) (notifications.RenderedMessage, error) {
		return notifications.RenderedMessage{V: notifications.SmsMessage{}}, nil
	})
	if err := enqueue(wrong, alice); err != (notifications.ChannelMismatch{Expected: notifications.ChannelEmail, Actual: notifications.ChannelSms}) {
		t.Errorf("got %v", err)
	}
}

func TestSendersAreChosenByChannel(t *testing.T) {
	ctx, _ := shared.WithManualClock(t.Context(), start)
	var log []string
	via := func(name string) sendFunc {
		return func(_ context.Context, n notifications.OutboundNotification) error {
			log = append(log, name+" "+string(n.Id))
			return nil
		}
	}
	s := newService(notifications.SenderByChannel{notifications.ChannelEmail: via("email"), notifications.ChannelSms: via("sms")})
	enqueue(t, ctx, s, "e1", alice)
	enqueue(t, ctx, s, "s1", bob)
	enqueue(t, ctx, s, "w1", carol)
	testkit.Equal(t, notifications.DispatchReport{Sent: 2, Failed: 1}, dispatch(t, ctx, s))
	testkit.Equal(t, []string{"email e1", "sms s1"}, log)
	all, _ := s.ListRecent(ctx, 10)
	i := slices.IndexFunc(all, func(n notifications.Notification) bool { return n.Id == "w1" })
	testkit.Equal(t, shared.Ptr("No sender configured for channel WhatsApp"), all[i].LastError)
}
