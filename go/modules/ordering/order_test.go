package ordering_test

import (
	"encoding/json/v2"
	"testing"
	"time"

	"mpbuilder/modules/ordering"
	"mpbuilder/modules/ordering/memory"
	"mpbuilder/shared"
	"mpbuilder/testkit"
	"mpbuilder/wire"
)

var staff = ordering.EmployeeActor{EmployeeId: "emp-1", Name: shared.Ptr(shared.NonEmptyString("Operations Lead"))}

func lastEntry(o *ordering.OrderView) ordering.OrderStatusEvent {
	return o.StatusHistory[len(o.StatusHistory)-1]
}

func TestPlacingAnOrder(t *testing.T) {
	b := newBench(t)
	events := b.bus.Record()
	cmd := placeCmd("o1", ordering.PayByInvoiceOnAccount, cartLine("l1", shared.CZK, "1000"))
	cmd.Delivery.V = ordering.Courier{ServiceId: "ppl", ShippingFeeNet: shared.MoneyInt(100), ShippingTaxRate: shared.TaxCzStandard}
	cmd.CustomerNote = shared.Ptr("Leave at reception")
	refused[*ordering.OrderView](t, ordering.InvoiceNotAllowed{CustomerEmail: "petra@agency.cz"})(b.Orders.PlaceOrder(b.ctx, cmd))
	refused[*ordering.OrderView](t, ordering.OrderNotFound{OrderId: "o1"})(b.Orders.GetOrder(b.ctx, "o1"))
	equal(t, 0, len(events.Drain()))

	cmd.InvoiceApproved = true
	o := b.order(b.Orders.PlaceOrder(b.ctx, cmd))
	now := b.clock.Now()
	equal(t, ordering.StatusOf(ordering.Confirmed{}), o.Status)
	equal(t, ordering.PaymentAuthorized, o.Payment.Status)
	money(t, "tax", "231.00", o.Totals.TaxTotal)
	money(t, "gross", "1331.00", o.Totals.GrandTotalGross)
	actor := ordering.OrderActor{V: ordering.CustomerActor{CustomerId: cmd.Customer.CustomerId, Name: "Petra Svobodová"}}
	equal(t, []ordering.OrderStatusEvent{{To: o.Status, Actor: actor, Note: cmd.CustomerNote, OccurredAt: now}}, o.StatusHistory)
	equal(t, []shared.DomainEvent{
		ordering.OrderPlaced{OrderId: "o1", OrderNumber: "ORD-o1", CustomerId: cmd.Customer.CustomerId, GrandTotalGross: shared.MoneyInt(1331), Currency: shared.CZK, At: now},
		ordering.OrderConfirmed{OrderId: "o1", OrderNumber: "ORD-o1", Lines: o.Lines, At: now},
	}, events.Drain())
	equal(t, o, b.order(b.Orders.GetOrder(b.ctx, "o1")))

	mixed := placeCmd("o2", ordering.PayByCard, cartLine("l1", shared.CZK, "1"), cartLine("l2", shared.EUR, "1"))
	refused[*ordering.OrderView](t, ordering.CurrencyMismatch{Expected: shared.CZK, Actual: shared.EUR})(b.Orders.PlaceOrder(b.ctx, mixed))
}

// The recorded orders are results of the Scala service, so the same command must give the same totals and scales.
func TestRecordedTotalsAreReproduced(t *testing.T) {
	checked := 0
	for _, sample := range testkit.Samples(t, "ordering/OrderView.json") {
		var want ordering.OrderView
		if err := json.Unmarshal(sample, &want); err != nil {
			t.Fatal(err)
		}
		if !recorded(want.Lines[0].Price) {
			continue // generated samples have arbitrary amounts
		}
		b := newBench(t)
		got := b.order(b.Orders.PlaceOrder(b.ctx, ordering.PlaceOrderCmd{
			OrderId: want.Id, Lines: want.Lines, Delivery: want.Delivery, AppliedPromo: want.AppliedPromo,
		}))
		testkit.EqualJSON(t, string(want.Id), testkit.Encode(t, want.Totals), testkit.Encode(t, got.Totals))
		checked++
	}
	if checked < 10 {
		t.Errorf("only %d orders checked", checked)
	}
}

func TestLifecycleAndItsEvents(t *testing.T) {
	b := newBench(t)
	b.order(b.Orders.PlaceOrder(b.ctx, placeCmd("o1", ordering.PayByCard, cartLine("l1", shared.CZK, "2000"))))
	events := b.bus.Record()
	refuse := func(from, to ordering.OrderStatusCase) func(*ordering.OrderView, error) {
		return refused[*ordering.OrderView](t, ordering.InvalidStatusTransition{OrderId: "o1", From: ordering.StatusOf(from), To: ordering.StatusOf(to)})
	}
	refuse(ordering.AwaitingPayment{}, ordering.InProduction{})(b.Orders.MarkInProduction(b.ctx, "o1"))
	paid := b.order(b.Orders.ConfirmPayment(b.ctx, "o1", shared.Ptr("STRIPE-999")))
	equal(t, ordering.PaymentRecord{
		Method: ordering.PayByCard, Status: ordering.PaymentConfirmed, ExternalReference: shared.Ptr("STRIPE-999"), ConfirmedAt: shared.Ptr(b.clock.Now()),
	}, paid.Payment)
	refuse(ordering.Confirmed{}, ordering.Confirmed{})(b.Orders.ConfirmPayment(b.ctx, "o1", nil))
	b.order(b.Orders.MarkInProduction(b.ctx, "o1"))
	refuse(ordering.InProduction{}, ordering.Cancelled{Reason: "Changed mind"})(b.Orders.Cancel(b.ctx, "o1", "Changed mind"))
	b.order(b.Orders.MarkReadyForDispatch(b.ctx, "o1"))
	b.order(b.Orders.MarkDispatched(b.ctx, "o1"))
	done := b.order(b.Orders.Complete(b.ctx, "o1"))
	equal(t, 6, len(done.StatusHistory))

	system, now := ordering.OrderActor{V: ordering.SystemActor{}}, b.clock.Now()
	changed := func(from, to ordering.OrderStatusCase, note *string) shared.DomainEvent {
		return ordering.OrderStatusChanged{OrderId: "o1", OrderNumber: "ORD-o1", From: ordering.StatusOf(from), To: ordering.StatusOf(to), Actor: system, Note: note, At: now}
	}
	equal(t, []shared.DomainEvent{
		changed(ordering.AwaitingPayment{}, ordering.Confirmed{}, shared.Ptr("Payment confirmed (STRIPE-999)")),
		ordering.OrderPaymentStatusChanged{OrderId: "o1", OrderNumber: "ORD-o1", Method: ordering.PayByCard, From: ordering.PaymentPending, To: ordering.PaymentConfirmed, At: now},
		ordering.OrderConfirmed{OrderId: "o1", OrderNumber: "ORD-o1", Lines: done.Lines, At: now},
		changed(ordering.Confirmed{}, ordering.InProduction{}, nil),
		changed(ordering.InProduction{}, ordering.ReadyForDispatch{}, nil),
		changed(ordering.ReadyForDispatch{}, ordering.Dispatched{}, nil),
		changed(ordering.Dispatched{}, ordering.Completed{}, nil),
	}, events.Drain())
}

// allStatuses are in the order of the columns below.
var allStatuses = []ordering.OrderStatusCase{
	ordering.Placed{}, ordering.AwaitingPayment{}, ordering.Confirmed{}, ordering.Accepted{}, ordering.InProduction{},
	ordering.ReadyForDispatch{}, ordering.Dispatched{}, ordering.Completed{}, ordering.OnHold{Reason: "r"}, ordering.Cancelled{Reason: "r"},
}

func TestEveryStatusTransition(t *testing.T) {
	allowed := map[ordering.OrderStatusKind]string{ // to: Pl Aw Co Ac In Re Di Cm Ho Ca
		ordering.KindPlaced:           "...x....xx",
		ordering.KindAwaitingPayment:  "...x....xx",
		ordering.KindConfirmed:        "...xx...xx",
		ordering.KindAccepted:         "....xx..xx",
		ordering.KindInProduction:     ".....x..x.",
		ordering.KindReadyForDispatch: "......xxx.",
		ordering.KindDispatched:       ".......xx.",
		ordering.KindCompleted:        "..........",
		ordering.KindOnHold:           ".........x",
		ordering.KindCancelled:        "..........",
	}
	template := demoData(t).Orders[1]
	for _, from := range allStatuses {
		for i, to := range allStatuses {
			record := template
			record.Status = ordering.StatusOf(from)
			orders := memory.New(shared.NewEventBus(), ordering.InitialData{Orders: []ordering.OrderRecord{record}}).Orders
			got, err := orders.AdvanceStage(t.Context(), record.Id, ordering.StatusOf(to), staff, nil)
			want := allowed[ordering.KindOf(record.Status)][i] == 'x'
			if (err == nil) != want {
				t.Errorf("%T to %T: allowed %v, want %v", from, to, err == nil, want)
			}
			if err == nil {
				equal(t, ordering.StatusOf(to), got.Status)
				equal(t, &record.Status, lastEntry(got).From)
			} else {
				equal(t, error(ordering.InvalidStatusTransition{OrderId: record.Id, From: record.Status, To: ordering.StatusOf(to)}), err)
			}
		}
	}
}

func TestHoldRestoresTheEarlierStatus(t *testing.T) {
	b := newBench(t)
	b.order(b.Orders.PlaceOrder(b.ctx, placeCmd("o1", ordering.PayByBankTransferQR, cartLine("l1", shared.CZK, "1500"))))
	refused[*ordering.OrderView](t, ordering.OrderNotOnHold{OrderId: "o1", CurrentStatus: ordering.StatusOf(ordering.AwaitingPayment{})})(
		b.Orders.ResumeFromHold(b.ctx, "o1", staff, nil))
	held := b.order(b.Orders.PutOnHold(b.ctx, "o1", staff, "Waiting for bleed fix"))
	equal(t, ordering.StatusOf(ordering.OnHold{Reason: "Waiting for bleed fix"}), held.Status)
	equal(t, shared.Ptr("Waiting for bleed fix"), lastEntry(held).Note)
	resumed := b.order(b.Orders.ResumeFromHold(b.ctx, "o1", staff, shared.Ptr("Corrected PDF received")))
	equal(t, ordering.StatusOf(ordering.AwaitingPayment{}), resumed.Status)

	// An order whose earlier status is not known counts as accepted.
	record := demoData(t).Orders[0]
	record.Status = ordering.StatusOf(ordering.OnHold{Reason: "r"})
	orders := memory.New(b.bus, ordering.InitialData{Orders: []ordering.OrderRecord{record}}).Orders
	equal(t, ordering.StatusOf(ordering.Accepted{}), b.order(orders.ResumeFromHold(b.ctx, record.Id, staff, nil)).Status)
}

func TestStaffIntake(t *testing.T) {
	b := newBench(t)
	b.order(b.Orders.PlaceOrder(b.ctx, placeCmd("o1", ordering.PayByBankTransferQR, cartLine("l1", shared.CZK, "1500"))))
	accepted := b.order(b.Orders.AcceptOrder(b.ctx, "o1", staff, shared.Ptr("Checked artwork and stock")))
	equal(t, ordering.StatusOf(ordering.Accepted{}), accepted.Status)
	equal(t, ordering.OrderActor{V: staff}, lastEntry(accepted).Actor)

	events := b.bus.Record()
	paid := b.order(b.Orders.ConfirmPaymentByStaff(b.ctx, "o1", staff, nil))
	equal(t, accepted.Status, paid.Status)
	equal(t, ordering.PaymentConfirmed, paid.Payment.Status)
	equal(t, shared.Ptr("Payment confirmed"), lastEntry(paid).Note)
	if drained := events.Drain(); len(drained) != 1 {
		t.Errorf("a payment that keeps the status published %v", drained)
	}
	if _, err := b.Orders.ConfirmPaymentByStaff(b.ctx, "o1", staff, nil); err == nil {
		t.Error("paid twice")
	}

	b.clock.Advance(time.Hour)
	noted := b.order(b.Orders.AddInternalNote(b.ctx, "o1", staff, "Customer picks up after 16:00"))
	equal(t, []ordering.OrderInternalNote{{AuthorId: "emp-1", AuthorName: staff.Name, Text: "Customer picks up after 16:00", CreatedAt: b.clock.Now()}}, noted.InternalNotes)
	b.order(b.Orders.AdvanceStage(b.ctx, "o1", ordering.StatusOf(ordering.InProduction{}), staff, shared.Ptr("Press #2")))
	b.order(b.Orders.AdvanceStage(b.ctx, "o1", ordering.StatusOf(ordering.ReadyForDispatch{}), staff, nil))
	done := b.order(b.Orders.AdvanceStage(b.ctx, "o1", ordering.StatusOf(ordering.Completed{}), staff, nil))
	equal(t, 6, len(done.StatusHistory))
	equal(t, 1, len(accepted.InternalNotes)+len(noted.InternalNotes)) // earlier views stay as they were
}

func TestPaymentStatusCorrections(t *testing.T) {
	b := newBench(t)
	b.order(b.Orders.PlaceOrder(b.ctx, placeCmd("o1", ordering.PayByBankTransferQR, cartLine("l1", shared.CZK, "1500"))))
	mark := func(status ordering.PaymentStatus, reference *string) *ordering.OrderView {
		t.Helper()
		b.clock.Advance(time.Minute)
		return b.order(b.Orders.MarkPaymentStatus(b.ctx, "o1", status, staff, reference))
	}
	failed := mark(ordering.PaymentFailed, shared.Ptr("  "))
	equal(t, shared.Ptr("Payment marked as Failed"), lastEntry(failed).Note)
	equal(t, ordering.StatusOf(ordering.AwaitingPayment{}), failed.Status)

	events := b.bus.Record()
	paid := mark(ordering.PaymentConfirmed, shared.Ptr("TX-1"))
	paidAt := b.clock.Now()
	equal(t, ordering.StatusOf(ordering.Confirmed{}), paid.Status)
	equal(t, shared.Ptr("Payment marked as Paid (TX-1)"), lastEntry(paid).Note)
	equal(t, 1, len(shared.DrainOf[ordering.OrderConfirmed](events)))
	again := mark(ordering.PaymentConfirmed, nil)
	equal(t, ordering.PaymentRecord{Method: ordering.PayByBankTransferQR, Status: ordering.PaymentConfirmed, ExternalReference: shared.Ptr("TX-1"), ConfirmedAt: &paidAt}, again.Payment)
	equal(t, 0, len(events.Drain()))
	unpaid := mark(ordering.PaymentPending, nil)
	equal(t, (*shared.Instant)(nil), unpaid.Payment.ConfirmedAt)
	equal(t, ordering.StatusOf(ordering.Confirmed{}), unpaid.Status)

	cancelled := b.order(b.Orders.CancelByStaff(b.ctx, "o1", staff, "Duplicate"))
	equal(t, shared.Ptr("Duplicate"), lastEntry(cancelled).Note)
	refused[*ordering.OrderView](t, ordering.OrderAlreadyCancelled{OrderId: "o1"})(b.Orders.MarkPaymentStatus(b.ctx, "o1", ordering.PaymentConfirmed, staff, nil))
	equal(t, ordering.PaymentRefunded, mark(ordering.PaymentRefunded, nil).Payment.Status)
}

func TestEditingALine(t *testing.T) {
	b := newBench(t)
	cmd := placeCmd("o1", ordering.PayByBankTransferQR, cartLine("l1", shared.CZK, "100.10"), cartLine("l2", shared.CZK, "50"))
	cmd.AppliedPromo = &ordering.AppliedPromoSnapshot{CodeId: "p", Code: "P", DiscountNet: shared.MoneyInt(10)}
	cmd.Delivery.V = ordering.Courier{ServiceId: "ppl", ShippingFeeNet: shared.MoneyInt(100), ShippingTaxRate: shared.TaxCzStandard}
	placed := b.order(b.Orders.PlaceOrder(b.ctx, cmd))
	edit := func(e ordering.EditOrderLineCmd) *ordering.OrderView {
		t.Helper()
		e.OrderId, e.LineId = "o1", "l1"
		return b.order(b.Orders.EditOrderLine(b.ctx, e, staff))
	}
	o := edit(ordering.EditOrderLineCmd{
		RunQuantity: shared.Ptr(shared.Quantity(750)),
		Copies:      shared.Ptr(shared.Quantity(2)),
		Speed:       shared.Ptr(shared.SpeedExpress),
		SpecNote:    wire.OptOf[ordering.NoteEditCase](ordering.SetNote{Value: "  Matte "}),
	})
	money(t, "scaled net", "150.15", o.Lines[0].Price.NetAmount)
	money(t, "scaled tax", "31.53", o.Lines[0].Price.TaxAmount)
	money(t, "scaled gross", "181.68", o.Lines[0].Price.GrossAmount)
	money(t, "lines", "350.30", o.Totals.LinesNetTotal)
	money(t, "tax", "92.46", o.Totals.TaxTotal) // 71.46 + 21.00
	money(t, "gross", "532.76", o.Totals.GrandTotalGross)
	equal(t, shared.Ptr("Matte"), o.Lines[0].SpecNote)
	equal(t, shared.Ptr("Edited line Business Cards: qty 500→750, copies 1→2, speed Standard→Express, specification note updated"), lastEntry(o).Note)
	equal(t, shared.Quantity(500), placed.Lines[0].RunQuantity) // earlier views stay as they were

	o = edit(ordering.EditOrderLineCmd{Copies: shared.Ptr(shared.Quantity(2))})
	equal(t, shared.Ptr("Edited line Business Cards: no changes"), lastEntry(o).Note)
	equal(t, shared.Ptr("Matte"), o.Lines[0].SpecNote)
	o = edit(ordering.EditOrderLineCmd{SpecNote: wire.OptOf[ordering.NoteEditCase](ordering.ClearNote{})})
	equal(t, (*string)(nil), o.Lines[0].SpecNote)

	refused[*ordering.OrderView](t, ordering.OrderLineNotFound{OrderId: "o1", LineId: "nope"})(
		b.Orders.EditOrderLine(b.ctx, ordering.EditOrderLineCmd{OrderId: "o1", LineId: "nope"}, staff))
	b.order(b.Orders.Cancel(b.ctx, "o1", "Duplicate"))
	refused[*ordering.OrderView](t, ordering.OrderNotEditable{OrderId: "o1", Status: ordering.StatusOf(ordering.Cancelled{Reason: "Duplicate"})})(
		b.Orders.EditOrderLine(b.ctx, ordering.EditOrderLineCmd{OrderId: "o1", LineId: "l1"}, staff))
}

func TestProductionNoteIsLockedOnceAccepted(t *testing.T) {
	b := newBench(t)
	b.order(b.Orders.PlaceOrder(b.ctx, placeCmd("o1", ordering.PayByBankTransferQR, cartLine("l1", shared.CZK, "1"))))
	petra := ordering.OrderActor{V: ordering.CustomerActor{Name: "Petra"}}
	set := func(note *string) *ordering.OrderView {
		t.Helper()
		return b.order(b.Orders.UpdateLineProductionNote(b.ctx, "o1", "l1", note, petra))
	}
	o := set(shared.Ptr(" Logo first "))
	equal(t, shared.Ptr("Logo first"), o.Lines[0].ProductionNote)
	equal(t, shared.Ptr("Production instructions updated for line Business Cards"), lastEntry(o).Note)
	equal(t, petra, lastEntry(o).Actor)
	equal(t, 2, len(set(shared.Ptr("Logo first")).StatusHistory)) // nothing changed
	equal(t, shared.Ptr("Production instructions removed for line Business Cards"), lastEntry(set(nil)).Note)
	refused[*ordering.OrderView](t, ordering.OrderLineNotFound{OrderId: "o1", LineId: "nope"})(
		b.Orders.UpdateLineProductionNote(b.ctx, "o1", "nope", nil, petra))
	b.order(b.Orders.AcceptOrder(b.ctx, "o1", staff, nil))
	refused[*ordering.OrderView](t, ordering.ProductionNoteLocked{OrderId: "o1", Status: ordering.StatusOf(ordering.Accepted{})})(
		b.Orders.UpdateLineProductionNote(b.ctx, "o1", "l1", nil, petra))
}

func TestAttachArtwork(t *testing.T) {
	b := newBench(t)
	placed := b.order(b.Orders.PlaceOrder(b.ctx, placeCmd("o1", ordering.PayByCard, cartLine("l1", shared.CZK, "1"), withArtwork(cartLine("l2", shared.CZK, "1"), "a1"))))
	o := b.order(b.Orders.AttachArtwork(b.ctx, "o1", 1, shared.ComponentCover, "a2"))
	equal(t, map[shared.ComponentKey]shared.ArtworkId{shared.ComponentMain: "a1", shared.ComponentCover: "a2"}, o.Lines[1].ArtworkIds)
	equal(t, 1, len(placed.Lines[1].ArtworkIds))
	for index, id := range map[int]ordering.OrderLineId{-1: "index--1", 2: "index-2"} {
		refused[*ordering.OrderView](t, ordering.OrderLineNotFound{OrderId: "o1", LineId: id})(
			b.Orders.AttachArtwork(b.ctx, "o1", index, shared.ComponentMain, "a"))
	}
}

func TestGuestOrderLinks(t *testing.T) {
	b := newBench(t)
	guestCmd := func(id shared.OrderId) ordering.PlaceOrderCmd {
		cmd := placeCmd(id, ordering.PayByBankTransferQR, cartLine("l1", shared.CZK, "500"))
		cmd.Customer.CustomerId = nil
		return cmd
	}
	first, second := b.order(b.Orders.PlaceOrder(b.ctx, guestCmd("g1"))), b.order(b.Orders.PlaceOrder(b.ctx, guestCmd("g2")))
	if key := b.order(b.Orders.PlaceOrder(b.ctx, placeCmd("c1", ordering.PayByCard, cartLine("l1", shared.CZK, "1")))).AccessKey; key != nil {
		t.Error("a customer's order has a link")
	}
	key := *first.AccessKey
	if key == *second.AccessKey {
		t.Error("two orders share a key")
	}
	if _, err := ordering.NewOrderAccessKey(string(key)); err != nil {
		t.Error(err)
	}
	equal(t, first, b.order(b.Orders.GetOrderByAccessKey(b.ctx, key)))
	noLink := func() func(*ordering.OrderView, error) {
		return refused[*ordering.OrderView](t, ordering.OrderLinkNotFound{})
	}
	noLink()(b.Orders.GetOrderByAccessKey(b.ctx, "no-such-order-link-key"))

	target := shared.CustomerId("cust-target")
	actor := ordering.OrderActor{V: ordering.CustomerActor{CustomerId: &target, Name: "Target"}}
	linked := b.order(b.Orders.LinkGuestOrderToCustomer(b.ctx, key, target, actor))
	want := *first
	want.Customer.CustomerId, want.AccessKey, want.StatusHistory = &target, nil, linked.StatusHistory
	equal(t, &want, linked) // the contact details stay
	equal(t, ordering.OrderStatusEvent{From: &first.Status, To: first.Status, Actor: actor, Note: shared.Ptr("Order linked to customer account"), OccurredAt: b.clock.Now()}, lastEntry(linked))
	equal(t, []shared.OrderId{"g1"}, orderIds(ok[[]*ordering.OrderView](t)(b.Orders.ListOrdersByCustomer(b.ctx, target))))
	noLink()(b.Orders.GetOrderByAccessKey(b.ctx, key))
	noLink()(b.Orders.LinkGuestOrderToCustomer(b.ctx, key, target, actor))
}

func TestUnknownOrdersAreRefused(t *testing.T) {
	b := newBench(t)
	events := b.bus.Record()
	refused[*ordering.OrderView](t, ordering.OrderNotFound{OrderId: "nope"})(b.Orders.AcceptOrder(b.ctx, "nope", staff, nil))
	equal(t, 0, len(events.Drain()))
}
