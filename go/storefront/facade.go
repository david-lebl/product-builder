// Package storefront is the backend of the customer-facing shop: it puts the contexts together for browsing and pricing
// products, the cart, checkout, order self-service, artwork uploads and the Design Studio.
package storefront

import (
	"context"
	"fmt"
	"sync/atomic"

	"mpbuilder/modules/artwork"
	"mpbuilder/modules/catalog"
	"mpbuilder/modules/customers"
	"mpbuilder/modules/design"
	"mpbuilder/modules/identity"
	"mpbuilder/modules/manufacturing"
	"mpbuilder/modules/ordering"
	"mpbuilder/modules/pricing"
	"mpbuilder/shared"
)

type Deps struct {
	Catalog         catalog.Service
	Pricing         pricing.Service
	Customers       customers.Service
	Registry        customers.CompanyRegistry
	Identity        identity.Service
	Carts           ordering.CartService
	CheckoutOptions ordering.CheckoutOptionsService
	Orders          ordering.OrderService
	Artwork         artwork.Service
	Manufacturing   manufacturing.Service // for the availability of speeds only
	Designs         design.Service
	Production      design.ProductionService
	Ids             shared.IdSequence
}

// Facade is what shoppers can do. Methods taking a session token act for the guest or customer of that session; refusals
// are [Error]s. Returned values are shared and must not be modified.
type Facade struct {
	deps      Deps
	showcases atomic.Pointer[publishedShowcases]
}

func New(deps Deps) *Facade { return &Facade{deps: deps} }

// shopper is the caller behind a session: who owns the cart and the drafts, and the account when signed in.
type shopper struct {
	id      shared.Shopper
	session ShopperSession
}

func (s *shopper) customer() *customers.View { return s.session.Customer }

func (s *shopper) uploader() artwork.Uploader {
	if c := s.customer(); c != nil && c.IsActiveB2b() {
		return artwork.UploaderB2b
	}
	return artwork.UploaderStandard
}

func (f *Facade) validSession(ctx context.Context, token identity.SessionToken) (identity.AuthSession, shared.Shopper, error) {
	session, err := f.deps.Identity.ValidateSession(ctx, token)
	if err != nil {
		return session, shared.Shopper{}, wrapError(err)
	}
	id := session.Shopper()
	if id == nil {
		return session, shared.Shopper{}, NotAShopperSession{}
	}
	return session, *id, nil
}

// shopperId is [Facade.shopper] without loading the customer account.
func (f *Facade) shopperId(ctx context.Context, token identity.SessionToken) (shared.Shopper, error) {
	_, id, err := f.validSession(ctx, token)
	return id, err
}

func (f *Facade) shopper(ctx context.Context, token identity.SessionToken) (*shopper, error) {
	session, id, err := f.validSession(ctx, token)
	if err != nil {
		return nil, err
	}
	customer, err := f.account(ctx, session)
	if err != nil {
		return nil, err
	}
	return &shopper{id, ShopperSession{session, customer}}, nil
}

// account is nil for a guest.
func (f *Facade) account(ctx context.Context, session identity.AuthSession) (*customers.View, error) {
	c := session.Customer()
	if c == nil {
		return nil, nil
	}
	return wrap(f.deps.Customers.GetById(ctx, c.CustomerId))
}

func (f *Facade) requireCustomer(ctx context.Context, token identity.SessionToken) (*customers.View, error) {
	s, err := f.shopper(ctx, token)
	if err != nil {
		return nil, err
	}
	if s.customer() == nil {
		return nil, NotACustomerSession{}
	}
	return s.customer(), nil
}

// optionalCustomer is nil without a token: prices need no session, one only personalises them.
func (f *Facade) optionalCustomer(ctx context.Context, token identity.SessionToken) (*customers.View, error) {
	if token == "" {
		return nil, nil
	}
	s, err := f.shopper(ctx, token)
	if err != nil {
		return nil, err
	}
	return s.customer(), nil
}

// nextId draws from the shared sequence: prefix "ord" makes "ord-42".
func nextId[T ~string](ctx context.Context, f *Facade, prefix string) (T, error) {
	n, err := f.deps.Ids.Next(ctx)
	return T(fmt.Sprintf("%s-%d", prefix, n)), err
}
