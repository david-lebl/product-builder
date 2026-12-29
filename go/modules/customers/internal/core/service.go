package core

import (
	"context"
	"fmt"

	"mpbuilder/modules/customers"
	"mpbuilder/shared"
)

type service struct {
	repo Repository
	bus  *shared.EventBus
}

func NewService(repo Repository, bus *shared.EventBus) customers.Service {
	return &service{repo: repo, bus: bus}
}

func (s *service) Register(ctx context.Context, cmd customers.RegisterCmd) (*customers.View, error) {
	if existing, err := s.repo.FindById(ctx, cmd.Id); err != nil {
		return nil, err
	} else if existing != nil {
		return nil, customers.CustomerIdAlreadyExists{Id: cmd.Id}
	}
	if err := s.checkEmail(ctx, cmd.Contact.Email, cmd.Id); err != nil {
		return nil, err
	}
	now := shared.Now(ctx)
	c, err := newCustomer(cmd, now)
	if err != nil {
		return nil, err
	}
	if err := s.repo.Save(ctx, c); err != nil {
		return nil, err
	}
	s.bus.Publish(ctx, customers.Registered{CustomerId: c.Id, Segment: c.Segment, Tier: c.Tier, At: now})
	return c, nil
}

// checkEmail refuses an address used by a customer other than owner.
func (s *service) checkEmail(ctx context.Context, email shared.EmailAddress, owner shared.CustomerId) error {
	existing, err := s.repo.FindByEmail(ctx, email)
	if err != nil {
		return err
	}
	if existing != nil && existing.Id != owner {
		return customers.EmailAlreadyRegistered{Email: email}
	}
	return nil
}

func (s *service) GetById(ctx context.Context, id shared.CustomerId) (*customers.View, error) {
	c, err := s.repo.FindById(ctx, id)
	if err == nil && c == nil {
		err = customers.NotFound{Id: id}
	}
	return c, err
}

func (s *service) FindByIdentifier(ctx context.Context, identifier customers.Identifier) (c *customers.View, err error) {
	switch i := identifier.V.(type) {
	case customers.Email:
		c, err = s.repo.FindByEmail(ctx, i.Email)
	case customers.CompanyRegNo:
		c, err = s.repo.FindByRegistrationNumber(ctx, i.RegistrationNumber)
	case customers.VatId:
		c, err = s.repo.FindByVatId(ctx, i.VatId)
	default:
		panic(fmt.Sprintf("unknown customer identifier %T", i))
	}
	if err == nil && c == nil {
		err = customers.NotFoundByIdentifier{Identifier: identifier}
	}
	return c, err
}

func (s *service) ListCustomers(ctx context.Context, filter customers.Filter) ([]*customers.View, error) {
	return s.repo.Search(ctx, filter)
}

// change loads a customer, applies f to a copy and stores the result.
func (s *service) change(ctx context.Context, id shared.CustomerId, f func(customers.View) (*customers.View, error)) (*customers.View, error) {
	current, err := s.GetById(ctx, id)
	if err != nil {
		return nil, err
	}
	updated, err := f(*current)
	if err != nil {
		return nil, err
	}
	if err := s.repo.Save(ctx, updated); err != nil {
		return nil, err
	}
	return updated, nil
}

func (s *service) Approve(ctx context.Context, id shared.CustomerId, actor customers.Actor) (*customers.View, error) {
	now := shared.Now(ctx)
	updated, err := s.change(ctx, id, func(c customers.View) (*customers.View, error) { return approve(c, actor, now) })
	if err != nil {
		return nil, err
	}
	s.bus.Publish(ctx, customers.Approved{CustomerId: id, At: now})
	return updated, nil
}

func (s *service) Suspend(ctx context.Context, id shared.CustomerId, reason shared.NonEmptyString, by *customers.Employee) (*customers.View, error) {
	return s.change(ctx, id, func(c customers.View) (*customers.View, error) {
		return suspend(c, reason, by, shared.Now(ctx))
	})
}

func (s *service) Deactivate(ctx context.Context, id shared.CustomerId, reason shared.NonEmptyString, by *customers.Employee) (*customers.View, error) {
	return s.change(ctx, id, func(c customers.View) (*customers.View, error) {
		return deactivate(c, reason, by, shared.Now(ctx))
	})
}

func (s *service) ChangeTier(ctx context.Context, id shared.CustomerId, tier shared.CustomerTier, actor customers.Actor) (*customers.View, error) {
	now := shared.Now(ctx)
	var previous shared.CustomerTier
	updated, err := s.change(ctx, id, func(c customers.View) (*customers.View, error) {
		previous = c.Tier
		return changeTier(c, tier, actor, now), nil
	})
	if err != nil {
		return nil, err
	}
	if previous != tier {
		s.bus.Publish(ctx, customers.TierChanged{CustomerId: id, PreviousTier: previous, NewTier: tier, At: now})
	}
	return updated, nil
}

func (s *service) GrantPaymentTerms(ctx context.Context, id shared.CustomerId, terms customers.PaymentTerms, actor customers.Actor) (*customers.View, error) {
	return s.change(ctx, id, func(c customers.View) (*customers.View, error) {
		return grantPaymentTerms(c, terms, actor, shared.Now(ctx))
	})
}

func (s *service) UpdateProfile(ctx context.Context, cmd customers.UpdateProfileCmd) (*customers.View, error) {
	return s.change(ctx, cmd.Id, func(c customers.View) (*customers.View, error) {
		if cmd.Contact.Email != c.Contact.Email {
			if err := s.checkEmail(ctx, cmd.Contact.Email, cmd.Id); err != nil {
				return nil, err
			}
		}
		return updateProfile(c, cmd, shared.Now(ctx))
	})
}

func (s *service) UpdateAddresses(ctx context.Context, cmd customers.UpdateAddressesCmd) (*customers.View, error) {
	return s.change(ctx, cmd.Id, func(c customers.View) (*customers.View, error) {
		return updateAddresses(c, cmd, shared.Now(ctx)), nil
	})
}

func (s *service) AddNote(ctx context.Context, id shared.CustomerId, text shared.NonEmptyString, by *customers.Employee) (*customers.View, error) {
	return s.change(ctx, id, func(c customers.View) (*customers.View, error) {
		return addNote(c, text, by, shared.Now(ctx)), nil
	})
}
