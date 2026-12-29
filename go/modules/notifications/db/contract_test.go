package db

import (
	"context"
	"testing"
	"time"

	"mpbuilder/modules/notifications"
	"mpbuilder/modules/notifications/internal/core"
	"mpbuilder/modules/notifications/memory"
	"mpbuilder/shared"
	"mpbuilder/testkit"
)

func TestContract(t *testing.T) {
	adapters := map[string]func(*testing.T) core.Repository{
		"memory":   func(*testing.T) core.Repository { return memory.NewOutbox() },
		"postgres": func(t *testing.T) core.Repository { return outbox{testkit.Database(t, Migrations)} },
	}
	contract := map[string]func(*testing.T, core.Repository){
		"insert once":      insertContract,
		"delivery state":   deliveryContract,
		"due and search":   queryContract,
		"service delivers": serviceContract,
	}
	for adapter, fresh := range adapters {
		for name, check := range contract {
			t.Run(adapter+"/"+name, func(t *testing.T) {
				t.Parallel()
				check(t, fresh(t))
			})
		}
	}
}

var (
	t0     = shared.MustInstant("2026-12-01T10:00:00.123456Z")
	order1 = shared.Ptr(shared.OrderId("ord-1"))
	order2 = shared.Ptr(shared.OrderId("ord-2"))

	messages = map[notifications.Channel]notifications.RenderedMessage{
		notifications.ChannelEmail: {V: notifications.EmailMessage{
			Subject: "Objednávka ORD-1 pozastavena", Text: "Důvod: Barva <Pantone>", Html: "<p>Důvod: Barva &lt;Pantone&gt;</p>",
		}},
		notifications.ChannelSms:      {V: notifications.SmsMessage{Text: "Order ORD-2 is ready for pickup."}},
		notifications.ChannelWhatsApp: {V: notifications.WhatsAppMessage{TemplateName: "order_dispatched", LanguageCode: "cs", Parameters: []string{"ORD-3", "PPL"}}},
	}
)

func at(seconds int) shared.Instant { return t0.Plus(time.Duration(seconds) * time.Second) }

func note(t *testing.T, id notifications.Id, channel notifications.Channel, order *shared.OrderId, created shared.Instant) notifications.Notification {
	t.Helper()
	raw := "+420777123456"
	if channel == notifications.ChannelEmail {
		raw = "jana@example.cz"
	}
	address, err := notifications.ParseRecipientAddress(channel, raw)
	if err != nil {
		t.Fatal(err)
	}
	return core.NewNotification(notifications.NotifyCmd{
		Id:        id,
		Recipient: notifications.Recipient{Name: "Jana Nováková", Language: shared.Cs, Address: address},
		OrderId:   order,
		Content:   notifications.Content{V: notifications.OrderResumed{}},
	}, messages[channel], created)
}

func failed(n notifications.Notification, permanent bool, when shared.Instant) notifications.Notification {
	return core.MarkFailed(n, notifications.DeliveryError{Message: "421 busy", Permanent: permanent}, core.DefaultRetryPolicy, when)
}

func insert(t *testing.T, r core.Repository, n notifications.Notification) bool {
	t.Helper()
	stored, err := r.InsertIfAbsent(t.Context(), n)
	if err != nil {
		t.Fatal(err)
	}
	return stored
}

func update(t *testing.T, r core.Repository, ns ...notifications.Notification) {
	t.Helper()
	for _, n := range ns {
		if err := r.Update(t.Context(), n); err != nil {
			t.Fatal(err)
		}
	}
}

func search(t *testing.T, r core.Repository, f core.Filter) []notifications.Notification {
	t.Helper()
	found, err := r.Search(t.Context(), f)
	if err != nil {
		t.Fatal(err)
	}
	return found
}

func insertContract(t *testing.T, r core.Repository) {
	email := note(t, "n-email", notifications.ChannelEmail, order1, t0)
	sms := note(t, "n-sms", notifications.ChannelSms, order1, at(1))
	whatsApp := note(t, "n-wa", notifications.ChannelWhatsApp, nil, at(2))
	again := email
	again.Attempts = 3
	stored := []bool{insert(t, r, email), insert(t, r, again), insert(t, r, sms), insert(t, r, whatsApp)}
	testkit.Equal(t, []bool{true, false, true, true}, stored)
	testkit.Equal(t, []notifications.Notification{whatsApp, sms, email}, search(t, r, core.Filter{Limit: 100}))
}

func deliveryContract(t *testing.T, r core.Repository) {
	a := note(t, "a", notifications.ChannelEmail, order1, t0)
	b := note(t, "b", notifications.ChannelSms, order2, at(1))
	c := note(t, "c", notifications.ChannelWhatsApp, nil, at(2))
	for _, n := range []notifications.Notification{a, b, c} {
		insert(t, r, n)
	}
	a = failed(a, false, at(10))
	update(t, r, a)
	testkit.Equal(t, []notifications.Notification{a}, search(t, r, core.Filter{OrderId: order1, Limit: 100}))
	a, b, c = core.MarkSent(a, at(70)), failed(b, false, at(10)), failed(c, true, at(10))
	update(t, r, a, b, c)
	testkit.Equal(t, []notifications.Notification{c, b, a}, search(t, r, core.Filter{Limit: 100}))
}

func queryContract(t *testing.T, r core.Repository) {
	email, sms, whatsApp := notifications.ChannelEmail, notifications.ChannelSms, notifications.ChannelWhatsApp
	insert(t, r, note(t, "tie-b", email, nil, t0))
	insert(t, r, note(t, "tie-a", email, nil, t0))
	insert(t, r, note(t, "old", email, order1, at(1)))
	insert(t, r, note(t, "new", sms, order2, at(30)))
	retry := note(t, "retry", whatsApp, order1, at(5))
	sent := note(t, "sent", email, order1, at(20))
	gaveUp := note(t, "failed", sms, nil, at(25))
	for _, n := range []notifications.Notification{retry, sent, gaveUp} {
		insert(t, r, n)
	}
	update(t, r, failed(retry, false, at(10)), core.MarkSent(sent, at(21)), failed(gaveUp, true, at(26)))

	ids := func(ns []notifications.Notification, err error) []notifications.Id {
		t.Helper()
		if err != nil {
			t.Fatal(err)
		}
		found := make([]notifications.Id, len(ns))
		for i, n := range ns {
			found[i] = n.Id
		}
		return found
	}
	for _, c := range []struct {
		now   shared.Instant
		limit int
		want  []notifications.Id
	}{
		{at(-1), 10, []notifications.Id{}},
		{t0, 10, []notifications.Id{"tie-a", "tie-b"}},
		{at(30), 10, []notifications.Id{"tie-a", "tie-b", "old", "new"}},
		{at(69), 10, []notifications.Id{"tie-a", "tie-b", "old", "new"}},
		{at(70), 10, []notifications.Id{"tie-a", "tie-b", "old", "new", "retry"}},
		{at(3600), 1, []notifications.Id{"tie-a"}},
	} {
		testkit.Equal(t, c.want, ids(r.Due(t.Context(), c.now, c.limit)))
	}
	for _, c := range []struct {
		filter core.Filter
		want   []notifications.Id
	}{
		{core.Filter{Limit: 100}, []notifications.Id{"new", "failed", "sent", "retry", "old", "tie-b", "tie-a"}},
		{core.Filter{Limit: 2}, []notifications.Id{"new", "failed"}},
		{core.Filter{OrderId: order1, Limit: 100}, []notifications.Id{"sent", "retry", "old"}},
		{core.Filter{Channel: &sms, Limit: 100}, []notifications.Id{"new", "failed"}},
		{core.Filter{OrderId: order1, Channel: &email, Limit: 100}, []notifications.Id{"sent", "old"}},
		{core.Filter{OrderId: order1, Channel: &sms, Limit: 100}, []notifications.Id{}},
	} {
		testkit.Equal(t, c.want, ids(r.Search(t.Context(), c.filter)))
	}
}

type sms struct{}

func (sms) Render(notifications.Content, notifications.Recipient) (notifications.RenderedMessage, error) {
	return messages[notifications.ChannelSms], nil
}

func (sms) Send(context.Context, notifications.OutboundNotification) error { return nil }

func serviceContract(t *testing.T, r core.Repository) {
	ctx, _ := shared.WithManualClock(t.Context(), t0)
	s := core.NewService(r, sms{}, sms{}, core.DefaultRetryPolicy)
	n := note(t, "n", notifications.ChannelSms, order1, t0)
	n.Kind = notifications.KindReadyForPickup
	if _, err := s.Enqueue(ctx, notifications.NotifyCmd{
		Id: n.Id, Recipient: n.Recipient, OrderId: n.OrderId, Content: notifications.Content{V: notifications.ReadyForPickup{}},
	}); err != nil {
		t.Fatal(err)
	}
	report, err := s.DispatchDue(ctx)
	if err != nil {
		t.Fatal(err)
	}
	testkit.Equal(t, notifications.DispatchReport{Sent: 1}, report)
	log, err := s.ListForOrder(ctx, *order1)
	if err != nil {
		t.Fatal(err)
	}
	testkit.Equal(t, []notifications.Notification{core.MarkSent(n, t0)}, log)
}
