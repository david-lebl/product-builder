package storefront_test

import (
	"context"
	"errors"
	"net/http"
	"testing"

	"mpbuilder/apikernel"
	"mpbuilder/backoffice"
	"mpbuilder/modules/artwork"
	"mpbuilder/modules/notifications"
	"mpbuilder/shared"
	"mpbuilder/storefront"
	"mpbuilder/testkit/httpreplay"
	"mpbuilder/wiring"
)

// recordingStart is when the recorded scenario began.
var recordingStart = shared.MustInstant("2025-06-15T12:00:00Z")

type app struct {
	*wiring.Contexts
	shop  *storefront.Facade
	staff *backoffice.Facade
	ctx   context.Context
	clock *shared.ManualClock
}

func newApp(t *testing.T, o wiring.Options) *app {
	t.Helper()
	ctx, clock := shared.WithManualClock(t.Context(), recordingStart)
	o.Mail = noMail{}
	c, err := wiring.Memory(ctx, o)
	if err != nil {
		t.Fatal(err)
	}
	return &app{
		Contexts: c, ctx: ctx, clock: clock,
		shop: storefront.New(storefront.Deps{
			Catalog:         c.Catalog,
			Pricing:         c.Pricing,
			Customers:       c.Customers,
			Registry:        c.Registry,
			Identity:        c.Identity,
			Carts:           c.Ordering.Carts,
			CheckoutOptions: c.Ordering.CheckoutOptions,
			Orders:          c.Ordering.Orders,
			Artwork:         c.Artwork,
			Manufacturing:   c.Manufacturing,
			Designs:         c.Design.Designs,
			Production:      c.Design.Production,
			Ids:             c.Ids,
		}),
		staff: backoffice.New(backoffice.Deps{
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
		}),
	}
}

type noMail struct{}

func (noMail) Send(context.Context, notifications.OutboundNotification) error { return nil }

// recordedApp is configured like the recorded server.
func recordedApp(t *testing.T) *app {
	policy := artwork.DefaultStoragePolicy()
	policy.UploadPartSize = httpreplay.UploadPartSize
	return newApp(t, wiring.Options{ArtworkPolicy: &policy})
}

func (a *app) handler(uploads, guestSessions *apikernel.RateLimiter) http.Handler {
	mux := http.NewServeMux()
	a.shop.Register(mux, uploads, guestSessions)
	a.staff.Register(mux, nil)
	return apikernel.NewHandler(mux, apikernel.HandlerConfig{
		MaxRequestBytes: httpreplay.UploadPartSize + 1<<20,
		CorsOrigin:      "*",
		CorsHeaders:     []string{"Content-Type", "Authorization", storefront.OrderKeyHeader},
	})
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

// refused checks that err is exactly want, whose case holds only comparable fields.
func refused(t *testing.T, want storefront.Error, err error) {
	t.Helper()
	got, ok := errors.AsType[storefront.Error](err)
	if !ok || got != want {
		t.Errorf("got %T (%v), want %T (%v)", err, err, want, want)
	}
}

// refusedWith checks only the kind of a refusal.
func refusedWith[E storefront.Error](t *testing.T, err error) E {
	t.Helper()
	e, ok := errors.AsType[E](err)
	if !ok {
		t.Errorf("got %T (%v), want %T", err, err, e)
	}
	return e
}
