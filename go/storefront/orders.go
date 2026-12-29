package storefront

import (
	"context"
	"fmt"

	"mpbuilder/modules/customers"
	"mpbuilder/modules/identity"
	"mpbuilder/modules/ordering"
	"mpbuilder/shared"
)

// OrderAccess says how the caller reaches an order. It is [Mine] or [Link].
type OrderAccess interface{ orderAccess() }

type (
	// Mine is an order of the signed-in customer.
	Mine struct{ OrderId shared.OrderId }
	// Link is the guest order whose e-mailed link holds the key. The key is the credential: any session may use it.
	// Guest orders are never matched to an account by e-mail address, which nobody has verified.
	Link struct{ Key ordering.OrderAccessKey }
)

func (Mine) orderAccess() {}
func (Link) orderAccess() {}

func (f *Facade) openOrder(ctx context.Context, token identity.SessionToken, access OrderAccess) (*shopper, *ordering.OrderView, error) {
	s, err := f.shopper(ctx, token)
	if err != nil {
		return nil, nil, err
	}
	switch a := access.(type) {
	case Mine:
		if s.customer() == nil {
			return nil, nil, NotACustomerSession{}
		}
		order, err := f.deps.Orders.GetOrder(ctx, a.OrderId)
		if err != nil {
			return nil, nil, wrapError(err)
		}
		if !placedBy(order, s.customer()) {
			return nil, nil, OrderNotOwned{a.OrderId}
		}
		return s, order, nil
	case Link:
		order, err := f.deps.Orders.GetOrderByAccessKey(ctx, a.Key)
		return s, order, wrapError(err)
	default:
		panic(fmt.Sprintf("unknown order access %T", a))
	}
}

func placedBy(o *ordering.OrderView, c *customers.View) bool {
	return c != nil && o.Customer.CustomerId != nil && *o.Customer.CustomerId == c.Id
}

func (f *Facade) ListMyOrders(ctx context.Context, token identity.SessionToken) ([]*ordering.OrderView, error) {
	customer, err := f.requireCustomer(ctx, token)
	if err != nil {
		return nil, err
	}
	return wrap(f.deps.Orders.ListOrdersByCustomer(ctx, customer.Id))
}

func (f *Facade) GetOrder(ctx context.Context, token identity.SessionToken, access OrderAccess) (*ordering.OrderView, error) {
	_, order, err := f.openOrder(ctx, token, access)
	return order, err
}

func (f *Facade) GetOrderPaymentInstructions(ctx context.Context, token identity.SessionToken, access OrderAccess) (ordering.PaymentInstructions, error) {
	s, order, err := f.openOrder(ctx, token, access)
	if err != nil {
		return ordering.PaymentInstructions{}, err
	}
	var dueDays *int
	if placedBy(order, s.customer()) { // not when a customer merely follows a guest's link
		dueDays, _ = invoiceTerms(s.customer())
	}
	return wrap(f.deps.CheckoutOptions.GeneratePaymentInstructions(ctx, order.OrderNumber, order.Payment.Method,
		order.Totals.GrandTotalGross, order.Totals.Currency, dueDays))
}

// UpdateOrderLineProductionNote changes the instructions of a line until the order is accepted.
func (f *Facade) UpdateOrderLineProductionNote(ctx context.Context, token identity.SessionToken, access OrderAccess, lineId ordering.OrderLineId, r ProductionNoteRequest) (*ordering.OrderView, error) {
	_, order, err := f.openOrder(ctx, token, access)
	if err != nil {
		return nil, err
	}
	actor := ordering.OrderActor{V: ordering.CustomerActor{CustomerId: order.Customer.CustomerId, Name: order.Customer.FullName}}
	return wrap(f.deps.Orders.UpdateLineProductionNote(ctx, order.Id, lineId, r.Note, actor))
}

// LinkGuestOrderToAccount moves the guest order of a link into the customer's account and revokes the link.
func (f *Facade) LinkGuestOrderToAccount(ctx context.Context, token identity.SessionToken, link Link) (*ordering.OrderView, error) {
	customer, err := f.requireCustomer(ctx, token)
	if err != nil {
		return nil, err
	}
	actor := ordering.OrderActor{V: ordering.CustomerActor{
		CustomerId: &customer.Id, Name: shared.NonEmptyString(customer.Contact.FullName()),
	}}
	return wrap(f.deps.Orders.LinkGuestOrderToCustomer(ctx, link.Key, customer.Id, actor))
}

func (f *Facade) UpdateMyAddresses(ctx context.Context, token identity.SessionToken, r UpdateAddressesRequest) (*customers.View, error) {
	customer, err := f.requireCustomer(ctx, token)
	if err != nil {
		return nil, err
	}
	return wrap(f.deps.Customers.UpdateAddresses(ctx, customers.UpdateAddressesCmd{
		Id: customer.Id, BillingAddress: r.BillingAddress, ShippingAddresses: r.ShippingAddresses,
		DefaultShippingIndex: r.DefaultShippingIndex,
		Actor: customers.Actor{V: customers.CustomerSelf{
			CustomerId: customer.Id, Name: shared.NonEmptyString(customer.Contact.FullName()),
		}},
	}))
}
