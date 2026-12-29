package events_test

import (
	"context"
	"errors"
	"testing"

	"mpbuilder/demodata"
	"mpbuilder/modules/artwork"
	"mpbuilder/modules/notifications"
	"mpbuilder/modules/notifications/events"
	"mpbuilder/modules/ordering"
	orderingmemory "mpbuilder/modules/ordering/memory"
	"mpbuilder/shared"
	"mpbuilder/testkit"
)

// outbox records what is enqueued, by id.
type outbox struct {
	notifications.Service
	enqueued   []notifications.NotifyCmd
	dispatches int
}

func (o *outbox) Enqueue(_ context.Context, cmd notifications.NotifyCmd) (bool, error) {
	for _, known := range o.enqueued {
		if known.Id == cmd.Id {
			return false, nil
		}
	}
	o.enqueued = append(o.enqueued, cmd)
	return true, nil
}

func (o *outbox) DispatchDue(context.Context) (notifications.DispatchReport, error) {
	o.dispatches++
	return notifications.DispatchReport{}, nil
}

const (
	guestPickup = shared.OrderId("ord-seed-0901") // Czech guest, pickup, bank transfer
	invoice     = shared.OrderId("ord-seed-0902") // Czech customer, courier, invoice
	courier     = shared.OrderId("ord-seed-0904") // English customer, courier, bank transfer
)

var at = shared.MustInstant("2025-06-15T12:00:00.250Z") // 1749988800250

func start(t *testing.T, mode events.DispatchMode, change ...func(*ordering.InitialData)) (*shared.EventBus, *outbox) {
	t.Helper()
	data := demodata.Ordering()
	for _, f := range change {
		f(&data)
	}
	bus, box := shared.NewEventBus(), &outbox{}
	if err := events.Register(bus, box, orderingmemory.New(shared.NewEventBus(), data), mode); err != nil {
		t.Fatal(err)
	}
	return bus, box
}

// only publishes e and returns the notification it caused, if any.
func only(t *testing.T, e shared.DomainEvent, change ...func(*ordering.InitialData)) *notifications.NotifyCmd {
	t.Helper()
	bus, box := start(t, events.Background, change...)
	bus.Publish(t.Context(), e)
	switch len(box.enqueued) {
	case 0:
		return nil
	case 1:
		return &box.enqueued[0]
	}
	t.Fatalf("%d notifications", len(box.enqueued))
	return nil
}

func content(cmd *notifications.NotifyCmd) notifications.ContentCase {
	if cmd == nil {
		return nil
	}
	return cmd.Content.V
}

var (
	guestRef = notifications.OrderRef{Number: "ORD-2026-0901",
		Page: notifications.OrderPage{V: notifications.GuestPage{AccessKey: "demo-guest-order-0901"}}}
	courierRef = notifications.OrderRef{Number: "ORD-2026-0904", Page: notifications.OrderPage{V: notifications.AccountPage{}}}
	prague     = notifications.PickupPlace{
		Name: "Praha — Václavské náměstí 1", Address: "Václavské náměstí 1, 110 00 Praha 1",
		OpeningHours: shared.Ptr("Po–Pá 08:00–18:00"),
	}
)

func TestStatusChanges(t *testing.T) {
	hold, cancelled := ordering.OnHold{Reason: "Which paper?"}, ordering.Cancelled{Reason: "Duplicate"}
	for _, c := range []struct {
		order    shared.OrderId
		from, to ordering.OrderStatusCase
		want     notifications.ContentCase
	}{
		{guestPickup, ordering.AwaitingPayment{}, cancelled, notifications.OrderCancelled{Order: guestRef, Reason: "Duplicate"}},
		{guestPickup, hold, cancelled, notifications.OrderCancelled{Order: guestRef, Reason: "Duplicate"}},
		{guestPickup, ordering.Accepted{}, hold, notifications.OrderOnHold{Order: guestRef, Reason: "Which paper?"}},
		{guestPickup, hold, ordering.Accepted{}, notifications.OrderResumed{Order: guestRef}},
		{guestPickup, hold, ordering.InProduction{}, notifications.OrderResumed{Order: guestRef}},
		{guestPickup, ordering.Confirmed{}, ordering.Accepted{}, notifications.OrderAccepted{Order: guestRef}},
		{guestPickup, ordering.InProduction{}, ordering.ReadyForDispatch{}, notifications.ReadyForPickup{Order: guestRef, Place: &prague}},
		{guestPickup, ordering.ReadyForDispatch{}, ordering.Dispatched{}, notifications.OrderDispatched{Order: guestRef}},
		{courier, ordering.InProduction{}, ordering.ReadyForDispatch{}, nil},
		{courier, ordering.ReadyForDispatch{}, ordering.Dispatched{},
			notifications.OrderDispatched{Order: courierRef, Service: shared.Ptr("Standard Delivery")}},
		{guestPickup, ordering.AwaitingPayment{}, ordering.Confirmed{}, nil},
		{guestPickup, ordering.Accepted{}, ordering.InProduction{}, nil},
		{guestPickup, ordering.Dispatched{}, ordering.Completed{}, nil},
	} {
		from, to := ordering.StatusOf(c.from), ordering.StatusOf(c.to)
		t.Run(from.CaseName()+"-"+to.CaseName(), func(t *testing.T) {
			got := only(t, ordering.OrderStatusChanged{OrderId: c.order, From: from, To: to, At: at})
			testkit.Equal(t, c.want, content(got))
		})
	}
}

func TestIdRecipientAndOrderOfANotification(t *testing.T) {
	got := only(t, ordering.OrderStatusChanged{
		OrderId: guestPickup, From: ordering.StatusOf(ordering.Confirmed{}), To: ordering.StatusOf(ordering.Accepted{}), At: at,
	})
	testkit.Equal(t, &notifications.NotifyCmd{
		Id: "order/ord-seed-0901/status/Confirmed-Accepted/1749988800250/email",
		Recipient: notifications.Recipient{
			Name: "Lukáš Dvořák", Language: shared.Cs, Address: notifications.EmailTo("lukas.dvorak@email.cz"),
		},
		OrderId: shared.Ptr(guestPickup),
		Content: notifications.Content{V: notifications.OrderAccepted{Order: guestRef}},
	}, got)
}

func TestPlacedOrders(t *testing.T) {
	received := func(id shared.OrderId, change ...func(*ordering.InitialData)) notifications.OrderReceived {
		t.Helper()
		cmd := only(t, ordering.OrderPlaced{OrderId: id, At: at}, change...)
		testkit.Equal(t, notifications.Id("order/"+string(id)+"/placed/1749988800250/email"), cmd.Id)
		return cmd.Content.V.(notifications.OrderReceived)
	}

	guest := received(guestPickup)
	testkit.Equal(t, guestRef, guest.Order)
	testkit.Equal(t, "Vizitky", guest.Lines[0].Description)
	testkit.Equal(t, notifications.DeliveryInfo{V: notifications.Pickup{Place: prague}}, guest.Delivery)
	transfer := guest.Payment.V.(notifications.BankTransfer)
	testkit.Equal(t, "CZ6508000000192000145399", transfer.Iban)
	testkit.Equal(t, "20260901", transfer.VariableSymbol)

	onAccount := received(invoice)
	testkit.Equal(t, notifications.PaymentInfo{V: notifications.OnAccount{}}, onAccount.Payment)
	testkit.Equal(t, notifications.DeliveryInfo{V: notifications.Courier{
		Service: "Expresní doručení", Address: "Vinohradská 10, 12000 Praha",
	}}, onAccount.Delivery)

	// Deleted delivery options are named by their id.
	empty := func(d *ordering.InitialData) { d.PickupLocations, d.CourierOptions = nil, nil }
	testkit.Equal(t, notifications.DeliveryInfo{V: notifications.Pickup{Place: notifications.PickupPlace{Name: "shop-prague"}}},
		received(guestPickup, empty).Delivery)
	testkit.Equal(t, "courier-express", received(invoice, empty).Delivery.V.(notifications.Courier).Service)

	byCard := func(d *ordering.InitialData) { d.Orders[0].Payment.Method = ordering.PayByCard }
	testkit.Equal(t, notifications.PaymentInfo{V: notifications.Card{}}, received(guestPickup, byCard).Payment)
}

func TestPayments(t *testing.T) {
	change := ordering.OrderPaymentStatusChanged{
		OrderId: courier, From: ordering.PaymentPending, To: ordering.PaymentConfirmed, At: at,
	}
	cmd := only(t, change)
	testkit.Equal(t, notifications.Id("order/ord-seed-0904/payment/Pending-Confirmed/1749988800250/email"), cmd.Id)
	paid := cmd.Content.V.(notifications.PaymentReceived)
	testkit.Equal(t, courierRef, paid.Order)
	testkit.Equal(t, demodata.Orders()[3].Totals.GrandTotalGross, paid.Amount)

	change.To = ordering.PaymentFailed
	testkit.Equal(t, nil, content(only(t, change)))
}

func TestArtworkReview(t *testing.T) {
	line := artwork.OrderLine(guestPickup, 0)
	cmd := only(t, artwork.ChangesRequested{ArtworkId: "art-1", Owner: line, ComponentKey: "main", Notes: "Add bleed", At: at})
	testkit.Equal(t, notifications.Id("order/ord-seed-0901/artwork/art-1/changes/1749988800250/email"), cmd.Id)
	testkit.Equal(t, content(cmd), notifications.ContentCase(
		notifications.ArtworkChangesRequested{Order: guestRef, Item: "Vizitky", Notes: "Add bleed"}))

	twoParts := func(d *ordering.InitialData) {
		product := &d.Orders[0].Lines[0].Product
		product.Components = append(product.Components, product.Components[0])
	}
	for component, item := range map[shared.ComponentKey]string{
		shared.ComponentCover: "Vizitky – obálka", "sleeve": "Vizitky – sleeve",
	} {
		cmd = only(t, artwork.Rejected{ArtworkId: "art-1", Owner: line, ComponentKey: component, Reason: "Wrong file", At: at}, twoParts)
		testkit.Equal(t, notifications.Id("order/ord-seed-0901/artwork/art-1/rejected/1749988800250/email"), cmd.Id)
		testkit.Equal(t, content(cmd), notifications.ContentCase(
			notifications.ArtworkRejected{Order: guestRef, Item: item, Reason: "Wrong file"}))
	}

	for _, owner := range []artwork.Owner{
		artwork.DraftOf(shared.GuestShopper("guest-1")),
		artwork.OrderLine(guestPickup, 1),
		artwork.OrderLine("ord-unknown", 0),
	} {
		testkit.Equal(t, nil, content(only(t, artwork.Rejected{ArtworkId: "art-1", Owner: owner, Reason: "No", At: at})))
	}
}

func TestARepeatedEventIsAnnouncedOnce(t *testing.T) {
	accepted := ordering.OrderStatusChanged{
		OrderId: guestPickup, From: ordering.StatusOf(ordering.Confirmed{}), To: ordering.StatusOf(ordering.Accepted{}), At: at,
	}
	for mode, dispatches := range map[events.DispatchMode]int{events.Inline: 1, events.Background: 0} {
		bus, box := start(t, mode)
		bus.Publish(t.Context(), accepted)
		bus.Publish(t.Context(), accepted)
		testkit.Equal(t, 1, len(box.enqueued))
		testkit.Equal(t, dispatches, box.dispatches)
	}
}

func TestOneHandlerPerBus(t *testing.T) {
	bus, box := start(t, events.Inline)
	if err := events.Register(bus, box, ordering.Services{}, events.Inline); err == nil {
		t.Error("registered twice")
	}
}

type brokenOptions struct {
	ordering.CheckoutOptionsService
}

func (brokenOptions) ListAllPickupLocations(context.Context) ([]ordering.ShopPickupLocation, error) {
	return nil, errors.New("database down")
}

func TestAFailedLookupSendsNothing(t *testing.T) {
	bus, box := shared.NewEventBus(), &outbox{}
	services := orderingmemory.New(shared.NewEventBus(), demodata.Ordering())
	services.CheckoutOptions = brokenOptions{services.CheckoutOptions}
	if err := events.Register(bus, box, services, events.Inline); err != nil {
		t.Fatal(err)
	}
	bus.Publish(t.Context(), ordering.OrderPlaced{OrderId: guestPickup, At: at})
	testkit.Equal(t, 0, len(box.enqueued))
}
