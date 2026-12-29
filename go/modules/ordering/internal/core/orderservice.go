package core

import (
	"context"
	"crypto/rand"
	"encoding/hex"

	"mpbuilder/modules/ordering"
	"mpbuilder/shared"
)

type orderService struct {
	repo OrderRepository
	bus  *shared.EventBus
}

var system = ordering.OrderActor{V: ordering.SystemActor{}}

func employee(by ordering.EmployeeActor) ordering.OrderActor { return ordering.OrderActor{V: by} }

func newAccessKey() ordering.OrderAccessKey {
	var b [32]byte
	rand.Read(b[:]) // never fails
	return ordering.OrderAccessKey(hex.EncodeToString(b[:]))
}

func (s *orderService) PlaceOrder(ctx context.Context, cmd ordering.PlaceOrderCmd) (*ordering.OrderView, error) {
	now := shared.Now(ctx)
	order, err := placeOrder(cmd, now, newAccessKey())
	if err != nil {
		return nil, err
	}
	if err := s.repo.Save(ctx, order); err != nil {
		return nil, err
	}
	s.bus.Publish(ctx, ordering.OrderPlaced{
		OrderId:         order.Id,
		OrderNumber:     order.OrderNumber,
		CustomerId:      order.Customer.CustomerId,
		GrandTotalGross: order.Totals.GrandTotalGross,
		Currency:        order.Totals.Currency,
		At:              now,
	})
	if order.kind() == ordering.KindConfirmed {
		s.publishConfirmed(ctx, order, now)
	}
	return order.View(), nil
}

func (s *orderService) publishConfirmed(ctx context.Context, o *Order, now shared.Instant) {
	s.bus.Publish(ctx, ordering.OrderConfirmed{OrderId: o.Id, OrderNumber: o.OrderNumber, Lines: o.Lines, At: now})
}

// change applies f to a stored order and announces what changed. Every change of a status goes through here, so each is
// published exactly once.
func (s *orderService) change(ctx context.Context, id shared.OrderId, f func(*Order, shared.Instant) (*Order, error)) (*ordering.OrderView, error) {
	now := shared.Now(ctx)
	var before *Order
	after, err := s.repo.Update(ctx, id, func(o *Order) (*Order, error) {
		before = o
		return f(o, now)
	})
	if err != nil {
		return nil, err
	}
	if after == nil {
		return nil, ordering.OrderNotFound{OrderId: id}
	}
	s.publishChanges(ctx, before, after, now)
	return after.View(), nil
}

func (s *orderService) publishChanges(ctx context.Context, before, after *Order, now shared.Instant) {
	if before.Status != after.Status {
		entry := after.StatusHistory[len(after.StatusHistory)-1]
		s.bus.Publish(ctx, ordering.OrderStatusChanged{
			OrderId:     after.Id,
			OrderNumber: after.OrderNumber,
			From:        before.Status,
			To:          after.Status,
			Actor:       entry.Actor,
			Note:        entry.Note,
			At:          now,
		})
	}
	if before.Payment.Status != after.Payment.Status {
		s.bus.Publish(ctx, ordering.OrderPaymentStatusChanged{
			OrderId:     after.Id,
			OrderNumber: after.OrderNumber,
			Method:      after.Payment.Method,
			From:        before.Payment.Status,
			To:          after.Payment.Status,
			At:          now,
		})
	}
	if before.Status != after.Status && after.kind() == ordering.KindConfirmed {
		s.publishConfirmed(ctx, after, now)
	}
}

func (s *orderService) transition(ctx context.Context, id shared.OrderId, to ordering.OrderStatusCase, actor ordering.OrderActor, note *string) (*ordering.OrderView, error) {
	return s.change(ctx, id, func(o *Order, now shared.Instant) (*Order, error) {
		return o.transitionTo(ordering.StatusOf(to), actor, note, now)
	})
}

func (s *orderService) ConfirmPayment(ctx context.Context, id shared.OrderId, reference *string) (*ordering.OrderView, error) {
	return s.change(ctx, id, func(o *Order, now shared.Instant) (*Order, error) {
		return o.confirmPayment(reference, system, now)
	})
}

func (s *orderService) MarkInProduction(ctx context.Context, id shared.OrderId) (*ordering.OrderView, error) {
	return s.transition(ctx, id, ordering.InProduction{}, system, nil)
}

func (s *orderService) MarkReadyForDispatch(ctx context.Context, id shared.OrderId) (*ordering.OrderView, error) {
	return s.transition(ctx, id, ordering.ReadyForDispatch{}, system, nil)
}

func (s *orderService) MarkDispatched(ctx context.Context, id shared.OrderId) (*ordering.OrderView, error) {
	return s.transition(ctx, id, ordering.Dispatched{}, system, nil)
}

func (s *orderService) Complete(ctx context.Context, id shared.OrderId) (*ordering.OrderView, error) {
	return s.transition(ctx, id, ordering.Completed{}, system, nil)
}

func (s *orderService) Cancel(ctx context.Context, id shared.OrderId, reason shared.NonEmptyString) (*ordering.OrderView, error) {
	return s.transition(ctx, id, ordering.Cancelled{Reason: reason}, system, shared.Ptr(string(reason)))
}

func (s *orderService) GetOrder(ctx context.Context, id shared.OrderId) (*ordering.OrderView, error) {
	order, err := s.repo.FindById(ctx, id)
	if err != nil {
		return nil, err
	}
	if order == nil {
		return nil, ordering.OrderNotFound{OrderId: id}
	}
	return order.View(), nil
}

func (s *orderService) findByAccessKey(ctx context.Context, key ordering.OrderAccessKey) (*Order, error) {
	order, err := s.repo.FindByAccessKey(ctx, key)
	if err == nil && order == nil {
		err = ordering.OrderLinkNotFound{}
	}
	return order, err
}

func (s *orderService) GetOrderByAccessKey(ctx context.Context, key ordering.OrderAccessKey) (*ordering.OrderView, error) {
	order, err := s.findByAccessKey(ctx, key)
	if err != nil {
		return nil, err
	}
	return order.View(), nil
}

func (s *orderService) LinkGuestOrderToCustomer(ctx context.Context, key ordering.OrderAccessKey, customerId shared.CustomerId, actor ordering.OrderActor) (*ordering.OrderView, error) {
	found, err := s.findByAccessKey(ctx, key)
	if err != nil {
		return nil, err
	}
	return s.change(ctx, found.Id, func(o *Order, now shared.Instant) (*Order, error) {
		// Another request may have used the link since it was looked up.
		if o.AccessKey == nil || *o.AccessKey != key {
			return nil, ordering.OrderLinkNotFound{}
		}
		return o.linkToCustomer(customerId, actor, now)
	})
}

func (s *orderService) ListOrdersByCustomer(ctx context.Context, customerId shared.CustomerId) ([]*ordering.OrderView, error) {
	return s.ListOrders(ctx, ordering.OrderFilter{CustomerId: &customerId})
}

func (s *orderService) ListOrders(ctx context.Context, filter ordering.OrderFilter) ([]*ordering.OrderView, error) {
	orders, err := s.repo.Search(ctx, filter)
	if err != nil {
		return nil, err
	}
	views := make([]*ordering.OrderView, len(orders))
	for i, o := range orders {
		views[i] = o.View()
	}
	return views, nil
}

func (s *orderService) AcceptOrder(ctx context.Context, id shared.OrderId, by ordering.EmployeeActor, note *string) (*ordering.OrderView, error) {
	return s.change(ctx, id, func(o *Order, now shared.Instant) (*Order, error) {
		return o.accept(employee(by), note, now)
	})
}

func (s *orderService) PutOnHold(ctx context.Context, id shared.OrderId, by ordering.EmployeeActor, reason shared.NonEmptyString) (*ordering.OrderView, error) {
	return s.change(ctx, id, func(o *Order, now shared.Instant) (*Order, error) {
		return o.putOnHold(reason, employee(by), now)
	})
}

func (s *orderService) ResumeFromHold(ctx context.Context, id shared.OrderId, by ordering.EmployeeActor, note *string) (*ordering.OrderView, error) {
	return s.change(ctx, id, func(o *Order, now shared.Instant) (*Order, error) {
		return o.resumeFromHold(employee(by), note, now)
	})
}

func (s *orderService) AdvanceStage(ctx context.Context, id shared.OrderId, target ordering.OrderStatus, by ordering.EmployeeActor, note *string) (*ordering.OrderView, error) {
	switch to := target.V.(type) {
	case ordering.Accepted:
		return s.AcceptOrder(ctx, id, by, note)
	case ordering.OnHold:
		return s.PutOnHold(ctx, id, by, to.Reason)
	case ordering.Cancelled:
		return s.CancelByStaff(ctx, id, by, to.Reason)
	default:
		return s.transition(ctx, id, to, employee(by), note)
	}
}

func (s *orderService) ConfirmPaymentByStaff(ctx context.Context, id shared.OrderId, by ordering.EmployeeActor, reference *string) (*ordering.OrderView, error) {
	return s.change(ctx, id, func(o *Order, now shared.Instant) (*Order, error) {
		return o.confirmPayment(reference, employee(by), now)
	})
}

func (s *orderService) MarkPaymentStatus(ctx context.Context, id shared.OrderId, status ordering.PaymentStatus, by ordering.EmployeeActor, reference *string) (*ordering.OrderView, error) {
	return s.change(ctx, id, func(o *Order, now shared.Instant) (*Order, error) {
		return o.setPaymentStatus(status, reference, employee(by), now)
	})
}

func (s *orderService) EditOrderLine(ctx context.Context, cmd ordering.EditOrderLineCmd, by ordering.EmployeeActor) (*ordering.OrderView, error) {
	return s.change(ctx, cmd.OrderId, func(o *Order, now shared.Instant) (*Order, error) {
		return o.editLine(cmd, employee(by), now)
	})
}

func (s *orderService) CancelByStaff(ctx context.Context, id shared.OrderId, by ordering.EmployeeActor, reason shared.NonEmptyString) (*ordering.OrderView, error) {
	return s.transition(ctx, id, ordering.Cancelled{Reason: reason}, employee(by), shared.Ptr(string(reason)))
}

func (s *orderService) AddInternalNote(ctx context.Context, id shared.OrderId, by ordering.EmployeeActor, text shared.NonEmptyString) (*ordering.OrderView, error) {
	return s.change(ctx, id, func(o *Order, now shared.Instant) (*Order, error) {
		return o.addNote(by, text, now), nil
	})
}

func (s *orderService) AttachArtwork(ctx context.Context, id shared.OrderId, lineIndex int, component shared.ComponentKey, artworkId shared.ArtworkId) (*ordering.OrderView, error) {
	return s.change(ctx, id, func(o *Order, _ shared.Instant) (*Order, error) {
		return o.attachArtwork(lineIndex, component, artworkId)
	})
}

func (s *orderService) UpdateLineProductionNote(ctx context.Context, id shared.OrderId, lineId ordering.OrderLineId, note *string, actor ordering.OrderActor) (*ordering.OrderView, error) {
	return s.change(ctx, id, func(o *Order, now shared.Instant) (*Order, error) {
		return o.updateProductionNote(lineId, note, actor, now)
	})
}
