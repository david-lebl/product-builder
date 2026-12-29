package backoffice_test

import (
	"context"
	"errors"
	"net/http"
	"testing"

	"mpbuilder/apikernel"
	"mpbuilder/backoffice"
	"mpbuilder/modules/artwork"
	"mpbuilder/modules/identity"
	"mpbuilder/modules/notifications"
	"mpbuilder/shared"
	"mpbuilder/testkit/httpreplay"
	"mpbuilder/wire"
	"mpbuilder/wiring"
)

// recordingStart is when the recorded scenario began; it advanced the clock by a second per exchange.
var recordingStart = shared.MustInstant("2025-06-15T12:00:00Z")

type app struct {
	*wiring.Contexts
	facade *backoffice.Facade
	ctx    context.Context
	clock  *shared.ManualClock
}

func newApp(t *testing.T) *app {
	t.Helper()
	ctx, clock := shared.WithManualClock(t.Context(), recordingStart)
	policy := artwork.DefaultStoragePolicy()
	policy.UploadPartSize = httpreplay.UploadPartSize
	c, err := wiring.Memory(ctx, wiring.Options{ArtworkPolicy: &policy, Mail: noMail{}})
	if err != nil {
		t.Fatal(err)
	}
	return &app{Contexts: c, ctx: ctx, clock: clock, facade: backoffice.New(backoffice.Deps{
		Catalog:         c.Catalog,
		Pricing:         c.Pricing,
		Customers:       c.Customers,
		Registry:        c.Registry,
		Identity:        c.Identity,
		Orders:          c.Ordering.Orders,
		CheckoutOptions: c.Ordering.CheckoutOptions,
		Artwork:         c.Artwork,
		Designs:         c.Design.Designs,
		Production:      c.Design.Production,
		Ids:             c.Ids,
	})}
}

type noMail struct{}

func (noMail) Send(context.Context, notifications.OutboundNotification) error { return nil }

func handlerOf(register ...func(*http.ServeMux)) http.Handler {
	mux := http.NewServeMux()
	for _, r := range register {
		r(mux)
	}
	return apikernel.NewHandler(mux, apikernel.HandlerConfig{
		MaxRequestBytes: httpreplay.UploadPartSize + 1<<20,
		CorsOrigin:      "*",
		CorsHeaders:     []string{"Content-Type", "Authorization", "X-Order-Key"},
	})
}

func (a *app) routes(mux *http.ServeMux) { a.facade.Register(mux, nil) }

const (
	adminEmail    = "admin@printshop.cz"
	managerEmail  = "manager@printshop.cz"
	prepressEmail = "prepress@printshop.cz"
	staffPassword = "staff1234"

	customerEmail    = "jan@printshoppro.cz"
	customerPassword = "demo1234"
)

func (a *app) staff(t *testing.T, email shared.EmailAddress) identity.SessionToken {
	t.Helper()
	return must(a.facade.LoginStaff(a.ctx, backoffice.StaffLoginRequest{Email: email, Password: staffPassword}))(t).Session.Token
}

func (a *app) customer(t *testing.T) identity.SessionToken {
	t.Helper()
	return must(a.Identity.LoginWithPassword(a.ctx, customerEmail, customerPassword))(t).Token
}

func must[A any](v A, err error) func(*testing.T) A {
	return func(t *testing.T) A {
		t.Helper()
		if err != nil {
			t.Fatal(err)
		}
		return v
	}
}

// refusedWith checks the kind of a refusal and returns it.
func refusedWith[E backoffice.Error](t *testing.T, err error) E {
	t.Helper()
	e, ok := errors.AsType[E](err)
	if !ok {
		t.Fatalf("got %T (%v), want %T", err, err, e)
	}
	return e
}

func causeIs[C, I any](t *testing.T, cause wire.Sum[I]) {
	t.Helper()
	if _, ok := any(cause.V).(C); !ok {
		t.Errorf("caused by %T, want %T", cause.V, *new(C))
	}
}
