package backoffice

import (
	"context"

	"mpbuilder/modules/identity"
	"mpbuilder/modules/ordering"
	"mpbuilder/shared"
)

func orderActor(e *identity.Employee) ordering.EmployeeActor {
	return ordering.EmployeeActor{EmployeeId: e.EmployeeId, Name: &e.DisplayName}
}

func textOf(note *shared.NonEmptyString) *string { return (*string)(note) }

// ListOrders returns the newest orders first.
func (f *Facade) ListOrders(ctx context.Context, token identity.SessionToken, filter ordering.OrderFilter) ([]*ordering.OrderView, error) {
	if _, err := f.authorize(ctx, token, anyStaff); err != nil {
		return nil, err
	}
	return f.deps.Orders.ListOrders(ctx, filter)
}

func (f *Facade) GetOrder(ctx context.Context, token identity.SessionToken, id shared.OrderId) (*ordering.OrderView, error) {
	if _, err := f.authorize(ctx, token, anyStaff); err != nil {
		return nil, err
	}
	return wrap(f.deps.Orders.GetOrder(ctx, id))
}

func (f *Facade) AcceptOrder(ctx context.Context, token identity.SessionToken, id shared.OrderId, note *shared.NonEmptyString) (*ordering.OrderView, error) {
	employee, err := f.authorize(ctx, token, intake)
	if err != nil {
		return nil, err
	}
	return wrap(f.deps.Orders.AcceptOrder(ctx, id, orderActor(employee), textOf(note)))
}

func (f *Facade) PutOrderOnHold(ctx context.Context, token identity.SessionToken, id shared.OrderId, reason shared.NonEmptyString) (*ordering.OrderView, error) {
	employee, err := f.authorize(ctx, token, intake)
	if err != nil {
		return nil, err
	}
	return wrap(f.deps.Orders.PutOnHold(ctx, id, orderActor(employee), reason))
}

func (f *Facade) ResumeOrderFromHold(ctx context.Context, token identity.SessionToken, id shared.OrderId, note *shared.NonEmptyString) (*ordering.OrderView, error) {
	employee, err := f.authorize(ctx, token, intake)
	if err != nil {
		return nil, err
	}
	return wrap(f.deps.Orders.ResumeFromHold(ctx, id, orderActor(employee), textOf(note)))
}

func (f *Facade) AdvanceOrderStage(ctx context.Context, token identity.SessionToken, id shared.OrderId, cmd AdvanceStageRequest) (*ordering.OrderView, error) {
	employee, err := f.authorize(ctx, token, intake)
	if err != nil {
		return nil, err
	}
	return wrap(f.deps.Orders.AdvanceStage(ctx, id, cmd.Target, orderActor(employee), textOf(cmd.Note)))
}

func (f *Facade) ConfirmOrderPayment(ctx context.Context, token identity.SessionToken, id shared.OrderId, note *shared.NonEmptyString) (*ordering.OrderView, error) {
	employee, err := f.authorize(ctx, token, intake)
	if err != nil {
		return nil, err
	}
	return wrap(f.deps.Orders.ConfirmPaymentByStaff(ctx, id, orderActor(employee), textOf(note)))
}

// MarkOrderPaymentStatus corrects the payment without moving the order.
func (f *Facade) MarkOrderPaymentStatus(ctx context.Context, token identity.SessionToken, id shared.OrderId, cmd PaymentStatusRequest) (*ordering.OrderView, error) {
	employee, err := f.authorize(ctx, token, managers)
	if err != nil {
		return nil, err
	}
	return wrap(f.deps.Orders.MarkPaymentStatus(ctx, id, cmd.Status, orderActor(employee), textOf(cmd.Note)))
}

func (f *Facade) EditOrderLine(ctx context.Context, token identity.SessionToken, cmd ordering.EditOrderLineCmd) (*ordering.OrderView, error) {
	employee, err := f.authorize(ctx, token, lineEditors)
	if err != nil {
		return nil, err
	}
	return wrap(f.deps.Orders.EditOrderLine(ctx, cmd, orderActor(employee)))
}

func (f *Facade) CancelOrder(ctx context.Context, token identity.SessionToken, id shared.OrderId, reason shared.NonEmptyString) (*ordering.OrderView, error) {
	employee, err := f.authorize(ctx, token, intake)
	if err != nil {
		return nil, err
	}
	return wrap(f.deps.Orders.CancelByStaff(ctx, id, orderActor(employee), reason))
}

func (f *Facade) AddOrderInternalNote(ctx context.Context, token identity.SessionToken, id shared.OrderId, text shared.NonEmptyString) (*ordering.OrderView, error) {
	employee, err := f.authorize(ctx, token, anyStaff)
	if err != nil {
		return nil, err
	}
	return wrap(f.deps.Orders.AddInternalNote(ctx, id, orderActor(employee), text))
}
