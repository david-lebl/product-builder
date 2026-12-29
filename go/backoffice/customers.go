package backoffice

import (
	"context"
	"slices"

	"mpbuilder/modules/artwork"
	"mpbuilder/modules/customers"
	"mpbuilder/modules/identity"
	"mpbuilder/modules/pricing"
	"mpbuilder/shared"
	"mpbuilder/wire"
)

func customerEmployee(e *identity.Employee) customers.Employee {
	return customers.Employee{EmployeeId: e.EmployeeId, Name: &e.DisplayName}
}

func customerActor(e *identity.Employee) customers.Actor {
	return wire.Of[customers.ActorCase](customerEmployee(e))
}

// ListCustomers sorts the newest first.
func (f *Facade) ListCustomers(ctx context.Context, token identity.SessionToken, filter customers.Filter) ([]*customers.View, error) {
	if _, err := f.authorize(ctx, token, anyStaff); err != nil {
		return nil, err
	}
	return f.deps.Customers.ListCustomers(ctx, filter)
}

// GetCustomerDetail returns the account with its orders, own agreements (not those of its tier) and ordered artwork.
func (f *Facade) GetCustomerDetail(ctx context.Context, token identity.SessionToken, id shared.CustomerId) (*CustomerDetailView, error) {
	if _, err := f.authorize(ctx, token, anyStaff); err != nil {
		return nil, err
	}
	customer, err := f.deps.Customers.GetById(ctx, id)
	if err != nil {
		return nil, wrapError(err)
	}
	orders, err := f.deps.Orders.ListOrdersByCustomer(ctx, id)
	if err != nil {
		return nil, err
	}
	agreements, err := f.deps.Pricing.ListAgreements(ctx)
	if err != nil {
		return nil, err
	}
	detail := &CustomerDetailView{Customer: customer, Orders: orders}
	for _, a := range agreements {
		if a.Target.V == (pricing.SpecificCustomer{CustomerId: id}) {
			detail.Agreements = append(detail.Agreements, a)
		}
	}
	for _, order := range orders {
		for i, line := range order.Lines {
			ofLine, err := f.deps.Artwork.ListByOwner(ctx, artwork.OrderLine(order.Id, i))
			if err != nil {
				return nil, err
			}
			for _, a := range ofLine {
				detail.Artworks = append(detail.Artworks, CustomerArtworkEntry{
					Artwork:     a,
					OrderId:     order.Id,
					OrderNumber: order.OrderNumber,
					OrderStatus: order.Status,
					LineIndex:   i,
					ProductName: line.Product.CategoryName,
				})
			}
		}
	}
	slices.SortStableFunc(detail.Artworks, func(a, b CustomerArtworkEntry) int {
		return b.Artwork.CreatedAt.Compare(a.Artwork.CreatedAt)
	})
	return detail, nil
}

func (f *Facade) RegisterCustomer(ctx context.Context, token identity.SessionToken, cmd customers.RegisterCmd) (*customers.View, error) {
	if _, err := f.authorize(ctx, token, managers); err != nil {
		return nil, err
	}
	return wrap(f.deps.Customers.Register(ctx, cmd))
}

// LookupCompany finds a company in the public business registry by IČO or the DIČ of a legal entity.
func (f *Facade) LookupCompany(ctx context.Context, token identity.SessionToken, query string) (customers.RegisteredCompany, error) {
	if _, err := f.authorize(ctx, token, anyStaff); err != nil {
		return customers.RegisteredCompany{}, err
	}
	return wrap(customers.LookupCompany(ctx, f.deps.Registry, query))
}

func (f *Facade) ApproveCustomer(ctx context.Context, token identity.SessionToken, id shared.CustomerId) (*customers.View, error) {
	employee, err := f.authorize(ctx, token, managers)
	if err != nil {
		return nil, err
	}
	return wrap(f.deps.Customers.Approve(ctx, id, customerActor(employee)))
}

func (f *Facade) SuspendCustomer(ctx context.Context, token identity.SessionToken, id shared.CustomerId, reason shared.NonEmptyString) (*customers.View, error) {
	employee, err := f.authorize(ctx, token, managers)
	if err != nil {
		return nil, err
	}
	return wrap(f.deps.Customers.Suspend(ctx, id, reason, shared.Ptr(customerEmployee(employee))))
}

func (f *Facade) DeactivateCustomer(ctx context.Context, token identity.SessionToken, id shared.CustomerId, reason shared.NonEmptyString) (*customers.View, error) {
	employee, err := f.authorize(ctx, token, managers)
	if err != nil {
		return nil, err
	}
	return wrap(f.deps.Customers.Deactivate(ctx, id, reason, shared.Ptr(customerEmployee(employee))))
}

func (f *Facade) ChangeCustomerTier(ctx context.Context, token identity.SessionToken, id shared.CustomerId, tier shared.CustomerTier) (*customers.View, error) {
	employee, err := f.authorize(ctx, token, managers)
	if err != nil {
		return nil, err
	}
	return wrap(f.deps.Customers.ChangeTier(ctx, id, tier, customerActor(employee)))
}

func (f *Facade) GrantCustomerPaymentTerms(ctx context.Context, token identity.SessionToken, id shared.CustomerId, terms customers.PaymentTerms) (*customers.View, error) {
	employee, err := f.authorize(ctx, token, managers)
	if err != nil {
		return nil, err
	}
	return wrap(f.deps.Customers.GrantPaymentTerms(ctx, id, terms, customerActor(employee)))
}

// UpdateCustomerProfile records the caller as the actor, whatever cmd says.
func (f *Facade) UpdateCustomerProfile(ctx context.Context, token identity.SessionToken, cmd customers.UpdateProfileCmd) (*customers.View, error) {
	employee, err := f.authorize(ctx, token, managers)
	if err != nil {
		return nil, err
	}
	cmd.Actor = customerActor(employee)
	return wrap(f.deps.Customers.UpdateProfile(ctx, cmd))
}

func (f *Facade) AddCustomerNote(ctx context.Context, token identity.SessionToken, id shared.CustomerId, text shared.NonEmptyString) (*customers.View, error) {
	employee, err := f.authorize(ctx, token, anyStaff)
	if err != nil {
		return nil, err
	}
	return wrap(f.deps.Customers.AddNote(ctx, id, text, shared.Ptr(customerEmployee(employee))))
}
