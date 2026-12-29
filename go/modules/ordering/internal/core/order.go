package core

import (
	"fmt"
	"maps"
	"slices"
	"strings"

	"mpbuilder/modules/ordering"
	"mpbuilder/shared"
	"mpbuilder/wire"
)

// Order guards the lifecycle of an order and keeps its audit trail. Its methods return a changed copy.
type Order ordering.OrderRecord

func (o *Order) View() *ordering.OrderView { return &o.OrderView }

// placeOrder gives the order accessKey as its link secret if the customer is a guest.
func placeOrder(cmd ordering.PlaceOrderCmd, now shared.Instant, accessKey ordering.OrderAccessKey) (*Order, error) {
	currency := cmd.Lines[0].Price.Currency
	for _, l := range cmd.Lines {
		if l.Price.Currency != currency {
			return nil, ordering.CurrencyMismatch{Expected: currency, Actual: l.Price.Currency}
		}
	}
	status := ordering.StatusOf(ordering.AwaitingPayment{})
	payment := ordering.PaymentRecord{Method: cmd.PaymentMethod, Status: ordering.PaymentPending}
	if cmd.PaymentMethod == ordering.PayByInvoiceOnAccount {
		if !cmd.InvoiceApproved {
			return nil, ordering.InvoiceNotAllowed{CustomerEmail: cmd.Customer.Email}
		}
		status = ordering.StatusOf(ordering.Confirmed{})
		payment.Status = ordering.PaymentAuthorized
	}
	order := &Order{OrderView: ordering.OrderView{
		Id:             cmd.OrderId,
		OrderNumber:    cmd.OrderNumber,
		Customer:       cmd.Customer,
		BillingAddress: cmd.BillingAddress,
		Delivery:       cmd.Delivery,
		Payment:        payment,
		Status:         status,
		Lines:          cmd.Lines,
		Totals:         orderTotals(cmd.Lines, cmd.Delivery, cmd.AppliedPromo),
		CustomerNote:   cmd.CustomerNote,
		PlacedAt:       now,
		AppliedPromo:   cmd.AppliedPromo,
		StatusHistory: []ordering.OrderStatusEvent{{
			To: status,
			Actor: ordering.OrderActor{V: ordering.CustomerActor{
				CustomerId: cmd.Customer.CustomerId, Name: cmd.Customer.FullName,
			}},
			Note:       cmd.CustomerNote,
			OccurredAt: now,
		}},
	}}
	if cmd.Customer.CustomerId == nil {
		order.AccessKey = &accessKey
	}
	return order, nil
}

func (o *Order) kind() ordering.OrderStatusKind { return ordering.KindOf(o.Status) }

// moved is a copy in status to, with an entry in the audit trail.
func (o *Order) moved(to ordering.OrderStatus, actor ordering.OrderActor, note *string, now shared.Instant) *Order {
	next, from := *o, o.Status
	next.Status = to
	next.StatusHistory = append(slices.Clip(o.StatusHistory), ordering.OrderStatusEvent{
		From: &from, To: to, Actor: actor, Note: note, OccurredAt: now,
	})
	return &next
}

// noted is a copy in the same status, with an entry in the audit trail.
func (o *Order) noted(actor ordering.OrderActor, note string, now shared.Instant) *Order {
	return o.moved(o.Status, actor, &note, now)
}

func (o *Order) refuse(to ordering.OrderStatusCase) error {
	return ordering.InvalidStatusTransition{OrderId: o.Id, From: o.Status, To: ordering.StatusOf(to)}
}

// confirmPayment also accepts payment of an order the staff already works on; its status then stays.
func (o *Order) confirmPayment(reference *string, actor ordering.OrderActor, now shared.Instant) (*Order, error) {
	var next *Order
	switch o.kind() {
	case ordering.KindPlaced, ordering.KindAwaitingPayment:
		var note *string
		if reference != nil {
			note = shared.Ptr(paymentNote("Payment confirmed", reference))
		}
		next = o.moved(ordering.StatusOf(ordering.Confirmed{}), actor, note, now)
	case ordering.KindAccepted, ordering.KindInProduction, ordering.KindReadyForDispatch, ordering.KindOnHold:
		if o.Payment.Status == ordering.PaymentConfirmed {
			return nil, o.refuse(ordering.Confirmed{})
		}
		next = o.noted(actor, paymentNote("Payment confirmed", reference), now)
	default:
		return nil, o.refuse(ordering.Confirmed{})
	}
	next.Payment.Status = ordering.PaymentConfirmed
	next.Payment.ConfirmedAt = &now
	if reference != nil {
		next.Payment.ExternalReference = reference
	}
	return next, nil
}

func paymentNote(label string, reference *string) string {
	if reference == nil {
		return label
	}
	return fmt.Sprintf("%s (%s)", label, *reference)
}

var paymentLabels = map[ordering.PaymentStatus]string{
	ordering.PaymentConfirmed:  "Payment marked as Paid",
	ordering.PaymentPending:    "Payment marked as Unpaid (Pending)",
	ordering.PaymentAuthorized: "Payment marked as Authorized",
	ordering.PaymentFailed:     "Payment marked as Failed",
	ordering.PaymentRefunded:   "Payment marked as Refunded",
}

func (o *Order) setPaymentStatus(status ordering.PaymentStatus, reference *string, actor ordering.OrderActor, now shared.Instant) (*Order, error) {
	if o.kind() == ordering.KindCancelled && status != ordering.PaymentRefunded {
		return nil, ordering.OrderAlreadyCancelled{OrderId: o.Id}
	}
	if reference != nil && wire.Trim(*reference) == "" {
		reference = nil
	}
	to := o.Status
	if status == ordering.PaymentConfirmed && o.kind() == ordering.KindAwaitingPayment {
		to = ordering.StatusOf(ordering.Confirmed{})
	}
	next := o.moved(to, actor, shared.Ptr(paymentNote(paymentLabels[status], reference)), now)
	next.Payment.Status = status
	if reference != nil {
		next.Payment.ExternalReference = reference
	}
	switch {
	case status != ordering.PaymentConfirmed:
		next.Payment.ConfirmedAt = nil
	case next.Payment.ConfirmedAt == nil:
		next.Payment.ConfirmedAt = &now
	}
	return next, nil
}

func (o *Order) accept(actor ordering.OrderActor, note *string, now shared.Instant) (*Order, error) {
	switch o.kind() {
	case ordering.KindPlaced, ordering.KindAwaitingPayment, ordering.KindConfirmed:
		return o.moved(ordering.StatusOf(ordering.Accepted{}), actor, note, now), nil
	}
	return nil, o.refuse(ordering.Accepted{})
}

func (o *Order) putOnHold(reason shared.NonEmptyString, actor ordering.OrderActor, now shared.Instant) (*Order, error) {
	if o.kind().IsTerminal() || o.kind() == ordering.KindOnHold {
		return nil, o.refuse(ordering.OnHold{Reason: reason})
	}
	next := o.moved(ordering.StatusOf(ordering.OnHold{Reason: reason}), actor, shared.Ptr(string(reason)), now)
	next.PreviousStatusBeforeHold = shared.Ptr(o.Status)
	return next, nil
}

func (o *Order) resumeFromHold(actor ordering.OrderActor, note *string, now shared.Instant) (*Order, error) {
	if o.kind() != ordering.KindOnHold {
		return nil, ordering.OrderNotOnHold{OrderId: o.Id, CurrentStatus: o.Status}
	}
	restored := ordering.StatusOf(ordering.Accepted{})
	if o.PreviousStatusBeforeHold != nil {
		restored = *o.PreviousStatusBeforeHold
	}
	next := o.moved(restored, actor, note, now)
	next.PreviousStatusBeforeHold = nil
	return next, nil
}

// nextStages are the moves of transitionTo. Confirming a payment, accepting, holding and resuming have methods and rules
// of their own.
var nextStages = map[ordering.OrderStatusKind][]ordering.OrderStatusKind{
	ordering.KindPlaced:           {ordering.KindCancelled},
	ordering.KindAwaitingPayment:  {ordering.KindCancelled},
	ordering.KindConfirmed:        {ordering.KindInProduction, ordering.KindCancelled},
	ordering.KindAccepted:         {ordering.KindInProduction, ordering.KindReadyForDispatch, ordering.KindCancelled},
	ordering.KindInProduction:     {ordering.KindReadyForDispatch},
	ordering.KindReadyForDispatch: {ordering.KindDispatched, ordering.KindCompleted},
	ordering.KindDispatched:       {ordering.KindCompleted},
	ordering.KindOnHold:           {ordering.KindCancelled},
}

func (o *Order) transitionTo(to ordering.OrderStatus, actor ordering.OrderActor, note *string, now shared.Instant) (*Order, error) {
	if !slices.Contains(nextStages[o.kind()], ordering.KindOf(to)) {
		return nil, o.refuse(to.V)
	}
	next := o.moved(to, actor, note, now)
	next.PreviousStatusBeforeHold = nil
	return next, nil
}

func (o *Order) indexOfLine(id ordering.OrderLineId) (int, error) {
	i := slices.IndexFunc(o.Lines, func(l ordering.OrderLine) bool { return l.LineId == id })
	if i < 0 {
		return i, ordering.OrderLineNotFound{OrderId: o.Id, LineId: id}
	}
	return i, nil
}

func (o *Order) editLine(cmd ordering.EditOrderLineCmd, actor ordering.OrderActor, now shared.Instant) (*Order, error) {
	switch o.kind() {
	case ordering.KindDispatched, ordering.KindCompleted, ordering.KindCancelled:
		return nil, ordering.OrderNotEditable{OrderId: o.Id, Status: o.Status}
	}
	i, err := o.indexOfLine(cmd.LineId)
	if err != nil {
		return nil, err
	}
	line := o.Lines[i]
	var changes []string
	if q := cmd.RunQuantity; q != nil && *q != line.RunQuantity {
		changes = append(changes, fmt.Sprintf("qty %d→%d", line.RunQuantity, *q))
		line.Price = scaledPrice(line.Price, line.RunQuantity, *q)
		line.RunQuantity = *q
	}
	if c := cmd.Copies; c != nil && *c != line.Copies {
		changes = append(changes, fmt.Sprintf("copies %d→%d", line.Copies, *c))
		line.Copies = *c
	}
	if s := cmd.Speed; s != nil && *s != line.Speed {
		changes = append(changes, fmt.Sprintf("speed %s→%s", line.Speed, *s))
		line.Speed = *s
	}
	if cmd.SpecNote != nil {
		if note := editedNote(*cmd.SpecNote); !sameText(note, line.SpecNote) {
			changes = append(changes, "specification note updated")
			line.SpecNote = note
		}
	}
	summary := "no changes"
	if len(changes) > 0 {
		summary = strings.Join(changes, ", ")
	}
	next := o.noted(actor, fmt.Sprintf("Edited line %s: %s", line.Product.CategoryName.In(shared.En), summary), now)
	next.Lines = slices.Clone(o.Lines)
	next.Lines[i] = line
	next.Totals = orderTotals(next.Lines, o.Delivery, o.AppliedPromo)
	return next, nil
}

// scaledPrice assumes a price proportional to the run quantity.
func scaledPrice(p ordering.LinePriceSnapshot, from, to shared.Quantity) ordering.LinePriceSnapshot {
	factor := shared.Dec(int64(to)).Div(shared.Dec(int64(from)))
	p.NetAmount = p.NetAmount.Times(factor).Rounded()
	p.TaxAmount = p.TaxRate.TaxOnNet(p.NetAmount)
	p.GrossAmount = p.NetAmount.Add(p.TaxAmount).Rounded()
	return p
}

func editedNote(edit ordering.NoteEdit) *string {
	if set, ok := edit.V.(ordering.SetNote); ok {
		if text := wire.Trim(set.Value); text != "" {
			return &text
		}
	}
	return nil
}

func sameText(a, b *string) bool {
	return a == b || a != nil && b != nil && *a == *b
}

func (o *Order) addNote(by ordering.EmployeeActor, text shared.NonEmptyString, now shared.Instant) *Order {
	next := *o
	next.InternalNotes = append(slices.Clip(o.InternalNotes), ordering.OrderInternalNote{
		AuthorId: by.EmployeeId, AuthorName: by.Name, Text: text, CreatedAt: now,
	})
	return &next
}

func (o *Order) updateProductionNote(id ordering.OrderLineId, note *string, actor ordering.OrderActor, now shared.Instant) (*Order, error) {
	if !o.kind().AllowsCustomerArtworkUpload() {
		return nil, ordering.ProductionNoteLocked{OrderId: o.Id, Status: o.Status}
	}
	i, err := o.indexOfLine(id)
	if err != nil {
		return nil, err
	}
	note = ordering.NormalizeProductionNote(note)
	if sameText(note, o.Lines[i].ProductionNote) {
		return o, nil
	}
	verb := "updated"
	if note == nil {
		verb = "removed"
	}
	summary := fmt.Sprintf("Production instructions %s for line %s", verb, o.Lines[i].Product.CategoryName.In(shared.En))
	next := o.noted(actor, summary, now)
	next.Lines = slices.Clone(o.Lines)
	next.Lines[i].ProductionNote = note
	return next, nil
}

func (o *Order) attachArtwork(lineIndex int, component shared.ComponentKey, artworkId shared.ArtworkId) (*Order, error) {
	if lineIndex < 0 || lineIndex >= len(o.Lines) {
		id := ordering.OrderLineId(fmt.Sprintf("index-%d", lineIndex))
		return nil, ordering.OrderLineNotFound{OrderId: o.Id, LineId: id}
	}
	artworks := map[shared.ComponentKey]shared.ArtworkId{}
	maps.Copy(artworks, o.Lines[lineIndex].ArtworkIds)
	artworks[component] = artworkId
	next := *o
	next.Lines = slices.Clone(o.Lines)
	next.Lines[lineIndex].ArtworkIds = artworks
	return &next, nil
}

// linkToCustomer attaches a guest order to an account and revokes its link. The contact details stay as they were at
// checkout.
func (o *Order) linkToCustomer(id shared.CustomerId, actor ordering.OrderActor, now shared.Instant) (*Order, error) {
	if o.Customer.CustomerId != nil {
		return nil, ordering.OrderAlreadyLinked{OrderId: o.Id}
	}
	next := o.noted(actor, "Order linked to customer account", now)
	next.Customer.CustomerId = &id
	next.AccessKey = nil
	return next, nil
}
