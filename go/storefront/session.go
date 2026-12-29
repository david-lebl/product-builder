package storefront

import (
	"context"
	"errors"

	"mpbuilder/modules/customers"
	"mpbuilder/modules/identity"
	"mpbuilder/modules/ordering"
	"mpbuilder/shared"
)

// StartSession starts a guest session. Every client holds exactly one session; signing in replaces it.
func (f *Facade) StartSession(ctx context.Context) (ShopperSession, error) {
	session, err := f.deps.Identity.StartGuestSession(ctx)
	return ShopperSession{Session: session}, wrapError(err)
}

func (f *Facade) CurrentSession(ctx context.Context, token identity.SessionToken) (ShopperSession, error) {
	s, err := f.shopper(ctx, token)
	if err != nil {
		return ShopperSession{}, err
	}
	return s.session, nil
}

func (f *Facade) LoginWithPassword(ctx context.Context, token identity.SessionToken, r PasswordLoginRequest) (*SignedIn, error) {
	return f.upgradeSession(ctx, token, func() (identity.AuthSession, error) {
		return f.deps.Identity.LoginWithPassword(ctx, r.Email, r.Password)
	})
}

func (f *Facade) RequestCustomerOtp(ctx context.Context, r OtpRequest) (identity.OtpChallengeView, error) {
	return wrap(f.deps.Identity.RequestCustomerOtp(ctx, r.Identifier, r.Language))
}

func (f *Facade) VerifyOtp(ctx context.Context, token identity.SessionToken, r OtpVerifyRequest) (*SignedIn, error) {
	return f.upgradeSession(ctx, token, func() (identity.AuthSession, error) {
		return f.deps.Identity.VerifyOtp(ctx, r.ChallengeId, r.Code)
	})
}

// upgradeSession replaces the caller's session by the one signIn issues, and moves the drafts, designs and cart of a
// guest to the customer. The previous session is revoked last, so a failed sign-in leaves the caller as they were. An
// expired previous session is no error: there is nothing to carry over.
func (f *Facade) upgradeSession(ctx context.Context, previous identity.SessionToken, signIn func() (identity.AuthSession, error)) (*SignedIn, error) {
	before, err := f.deps.Identity.ValidateSession(ctx, previous)
	if _, invalid := errors.AsType[identity.Error](err); err != nil && !invalid {
		return nil, err
	}
	_, wasGuest := before.Subject.V.(identity.Guest)

	session, err := signIn()
	if err != nil {
		return nil, wrapError(err)
	}
	if session.Customer() == nil { // staff cannot sign in here
		if err := f.deps.Identity.Logout(ctx, session.Token); err != nil {
			return nil, wrapError(err)
		}
		return nil, NotAShopperSession{}
	}
	customer, err := f.account(ctx, session)
	if err != nil {
		return nil, err
	}
	var dropped []ordering.CartLine
	if wasGuest {
		if dropped, err = f.transfer(ctx, *before.Shopper(), *session.Shopper()); err != nil {
			return nil, wrapError(err)
		}
	}
	if err := f.deps.Identity.Logout(ctx, previous); err != nil {
		return nil, wrapError(err)
	}
	return &SignedIn{Session: ShopperSession{session, customer}, DroppedCartLines: dropped}, nil
}

func (f *Facade) transfer(ctx context.Context, from, to shared.Shopper) (dropped []ordering.CartLine, err error) {
	if _, err := f.deps.Artwork.TransferDrafts(ctx, from, to); err != nil {
		return nil, err
	}
	if _, err := f.deps.Designs.TransferDesigns(ctx, from, to); err != nil {
		return nil, err
	}
	return f.deps.Carts.TransferCart(ctx, from, to)
}

// Logout ends the session, if there still is one, and starts a new guest session.
func (f *Facade) Logout(ctx context.Context, token identity.SessionToken) (ShopperSession, error) {
	if err := f.deps.Identity.Logout(ctx, token); err != nil {
		return ShopperSession{}, wrapError(err)
	}
	return f.StartSession(ctx)
}

// LookupCompany finds a company by IČO or DIČ to fill in a form. It needs a session, so that it is no open relay to the
// registry.
func (f *Facade) LookupCompany(ctx context.Context, token identity.SessionToken, query string) (customers.RegisteredCompany, error) {
	if _, err := f.shopperId(ctx, token); err != nil {
		return customers.RegisteredCompany{}, err
	}
	return wrap(customers.LookupCompany(ctx, f.deps.Registry, query))
}
