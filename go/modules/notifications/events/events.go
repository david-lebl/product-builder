// Package events turns what happens to orders and their artwork into customer notifications. It is the only code that
// knows both sides.
package events

import (
	"context"
	"fmt"

	"mpbuilder/modules/artwork"
	"mpbuilder/modules/notifications"
	"mpbuilder/modules/ordering"
	"mpbuilder/shared"
)

// HandlerName is the name of the handler on the bus.
const HandlerName = "customer-notifications"

// DispatchMode is when a notification is sent.
type DispatchMode int

const (
	// Background only stores it; [notifications.RunDispatcher] sends it.
	Background DispatchMode = iota
	// Inline sends it before the event has been handled (demo, tests).
	Inline
)

type handler struct {
	notifications notifications.Service
	orders        ordering.OrderService
	checkout      ordering.CheckoutOptionsService
	dispatch      DispatchMode
}

// Register subscribes to the events customers hear about. It fails when bus has such a handler already.
func Register(bus *shared.EventBus, service notifications.Service, orders ordering.Services, dispatch DispatchMode) error {
	h := handler{service, orders.Orders, orders.CheckoutOptions, dispatch}
	return bus.Register(shared.EventHandler{Name: HandlerName, Applies: consumed, Handle: h.handle})
}

func consumed(e shared.DomainEvent) bool {
	switch e.(type) {
	case ordering.OrderPlaced, ordering.OrderStatusChanged, ordering.OrderPaymentStatusChanged,
		artwork.ChangesRequested, artwork.Rejected:
		return true
	}
	return false
}

func (h handler) handle(ctx context.Context, e shared.DomainEvent) error {
	switch e := e.(type) {
	case ordering.OrderPlaced:
		return h.orderPlaced(ctx, e)
	case ordering.OrderStatusChanged:
		return h.statusChanged(ctx, e)
	case ordering.OrderPaymentStatusChanged:
		return h.paymentStatusChanged(ctx, e)
	case artwork.ChangesRequested:
		return h.artworkRefused(ctx, e, e.Owner, e.ComponentKey, fmt.Sprintf("artwork/%s/changes", e.ArtworkId),
			func(order notifications.OrderRef, item string) notifications.ContentCase {
				return notifications.ArtworkChangesRequested{Order: order, Item: item, Notes: string(e.Notes)}
			})
	case artwork.Rejected:
		return h.artworkRefused(ctx, e, e.Owner, e.ComponentKey, fmt.Sprintf("artwork/%s/rejected", e.ArtworkId),
			func(order notifications.OrderRef, item string) notifications.ContentCase {
				return notifications.ArtworkRejected{Order: order, Item: item, Reason: string(e.Reason)}
			})
	default:
		panic(fmt.Sprintf("unexpected event %T", e))
	}
}

func (h handler) orderPlaced(ctx context.Context, e ordering.OrderPlaced) error {
	order, err := h.order(ctx, e.OrderId)
	if err != nil {
		return err
	}
	content, err := h.orderReceived(ctx, order)
	if err != nil {
		return err
	}
	return h.notify(ctx, order, e, "placed", content)
}

func (h handler) statusChanged(ctx context.Context, e ordering.OrderStatusChanged) error {
	order, err := h.order(ctx, e.OrderId)
	if err != nil {
		return err
	}
	content, err := h.statusContent(ctx, order, e.From, e.To)
	if err != nil || content == nil {
		return err
	}
	return h.notify(ctx, order, e, fmt.Sprintf("status/%s-%s", ordering.KindOf(e.From), ordering.KindOf(e.To)), content)
}

func (h handler) paymentStatusChanged(ctx context.Context, e ordering.OrderPaymentStatusChanged) error {
	if e.To != ordering.PaymentConfirmed {
		return nil
	}
	order, err := h.order(ctx, e.OrderId)
	if err != nil {
		return err
	}
	return h.notify(ctx, order, e, fmt.Sprintf("payment/%s-%s", e.From, e.To), notifications.PaymentReceived{
		Order: orderRef(order), Amount: order.Totals.GrandTotalGross, Currency: order.Totals.Currency,
	})
}

// artworkRefused ignores drafts: nobody has ordered them yet, so there is no recipient.
func (h handler) artworkRefused(ctx context.Context, e shared.DomainEvent, owner artwork.Owner, component shared.ComponentKey,
	change string, content func(order notifications.OrderRef, item string) notifications.ContentCase) error {
	ref, ok := owner.V.(artwork.OrderLineRef)
	if !ok {
		return nil
	}
	order, err := h.order(ctx, ref.OrderId)
	if err != nil {
		return err
	}
	if ref.LineIndex < 0 || ref.LineIndex >= len(order.Lines) {
		return fmt.Errorf("customer notification skipped, order %s has no line %d", ref.OrderId, ref.LineIndex)
	}
	item := itemName(&order.Lines[ref.LineIndex], component, order.Customer.Language)
	return h.notify(ctx, order, e, change, content(orderRef(order), item))
}

func (h handler) order(ctx context.Context, id shared.OrderId) (*ordering.OrderView, error) {
	order, err := h.orders.GetOrder(ctx, id)
	if err != nil {
		return nil, fmt.Errorf("customer notification skipped, order %s unavailable: %w", id, err)
	}
	return order, nil
}

// notify stores a notification once per event: change and the time of the event make up its id. The kind of change
// keeps two changes within one millisecond apart.
func (h handler) notify(ctx context.Context, order *ordering.OrderView, e shared.DomainEvent, change string,
	content notifications.ContentCase) error {
	id := notifications.Id(fmt.Sprintf("order/%s/%s/%d/email", order.Id, change, e.OccurredAt().Time().UnixMilli()))
	added, err := h.notifications.Enqueue(ctx, notifications.NotifyCmd{
		Id: id,
		Recipient: notifications.Recipient{
			Name:     string(order.Customer.FullName),
			Language: order.Customer.Language,
			Address:  notifications.EmailTo(order.Customer.Email),
		},
		OrderId: &order.Id,
		Content: notifications.Content{V: content},
	})
	if err != nil {
		return fmt.Errorf("customer notification %s failed to enqueue: %w", id, err)
	}
	if added && h.dispatch == Inline {
		_, err = h.notifications.DispatchDue(ctx)
	}
	return err
}
