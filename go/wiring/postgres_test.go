package wiring

import (
	"context"
	"errors"
	"strings"
	"testing"

	"mpbuilder/demodata"
	"mpbuilder/modules/customers"
	"mpbuilder/modules/identity"
	"mpbuilder/modules/notifications"
	"mpbuilder/modules/ordering"
	"mpbuilder/modules/pricing"
	"mpbuilder/platform/blob"
	"mpbuilder/platform/db"
	"mpbuilder/shared"
	"mpbuilder/testkit"
)

// server starts a server over the database, as after a restart.
func server(t *testing.T, config db.Config, blobs shared.BlobStorage, demo bool) (*Contexts, *mailbox, *db.Database) {
	t.Helper()
	d := must[*db.Database](t)(db.Connect(t.Context(), config, Migrations...))
	t.Cleanup(d.Close)
	mails := &mailbox{}
	c := must[*Contexts](t)(Postgres(t.Context(), d, Options{Blobs: blobs, Mail: mails}))
	if err := SeedPostgres(t.Context(), d, c, demo); err != nil {
		t.Fatal(err)
	}
	return c, mails, d
}

func TestPostgresKeepsEverythingOverARestart(t *testing.T) {
	ctx, config, dir := t.Context(), testkit.DatabaseConfig(t), t.TempDir()
	first, mails, d := server(t, config, blob.NewLocal(dir), true)
	testkit.Equal(t, 10, len(must[[]*customers.View](t)(first.Customers.ListCustomers(ctx, customers.Filter{}))))
	testkit.Equal(t, 4, len(must[[]*ordering.OrderView](t)(first.Ordering.Orders.ListOrders(ctx, ordering.OrderFilter{}))))
	if first.Otp != nil {
		t.Error("codes are recorded")
	}
	if id := must[int64](t)(first.Ids.Next(ctx)); id < 10000 {
		t.Errorf("id %d", id)
	}
	guest := must[identity.AuthSession](t)(first.Identity.StartGuestSession(ctx))
	if strings.HasPrefix(string(guest.Token), "sess-token-") {
		t.Error("predictable token")
	}
	must[*ordering.OrderView](t)(first.Ordering.Orders.AcceptOrder(ctx, "ord-seed-0901", admin, nil))
	testkit.Equal(t, 0, len(mails.drain())) // sending is background work
	d.Close()

	// The demo files come back even when the blob store was wiped.
	blobs := blob.NewLocal(t.TempDir())
	second, mails, _ := server(t, config, blobs, true)
	order := must[*ordering.OrderView](t)(second.Ordering.Orders.GetOrder(ctx, "ord-seed-0901"))
	testkit.Equal(t, ordering.KindAccepted, ordering.KindOf(order.Status))
	testkit.Equal(t, guest.Subject, must[identity.AuthSession](t)(second.Identity.ValidateSession(ctx, guest.Token)).Subject)
	must[identity.AuthSession](t)(second.Identity.LoginWithPassword(ctx, "jan@printshoppro.cz", demodata.CustomerPassword))
	for _, s := range demodata.ArtworkSubmissions() {
		if _, err := second.Artwork.GetById(ctx, s.Id); err != nil {
			t.Error(err)
		}
		if info, err := blobs.Stat(ctx, s.Revisions[0].File.Original.Key); info == nil || err != nil {
			t.Errorf("%s has no file: %v", s.Id, err)
		}
	}

	report := must[notifications.DispatchReport](t)(second.Notifications.DispatchDue(ctx))
	testkit.Equal(t, notifications.DispatchReport{Sent: 1}, report)
	testkit.Equal(t, []notifications.Kind{notifications.KindOrderAccepted}, kinds(mails.drain()))
}

func TestAProductionDatabaseHasNoDemoData(t *testing.T) {
	ctx := t.Context()
	c, _, _ := server(t, testkit.DatabaseConfig(t), shared.NewMemoryBlobs(), false)
	testkit.Equal(t, 2, len(must[[]*pricing.Pricelist](t)(c.Pricing.ListPricelists(ctx))))
	testkit.Equal(t, 0, len(must[[]*customers.View](t)(c.Customers.ListCustomers(ctx, customers.Filter{}))))
	testkit.Equal(t, 0, len(must[[]*ordering.OrderView](t)(c.Ordering.Orders.ListOrders(ctx, ordering.OrderFilter{}))))
	for _, cmd := range demodata.Credentials() {
		_, err := c.Identity.LoginWithPassword(ctx, cmd.Email, cmd.RawPassword)
		if _, refused := errors.AsType[identity.Error](err); !refused {
			t.Errorf("%s signs in: %v", cmd.Email, err)
		}
	}
	if info, _ := c.Blobs.Stat(ctx, demodata.ArtworkSubmissions()[0].Revisions[0].File.Original.Key); info != nil {
		t.Error("demo files stored")
	}
}

func TestReadinessAndShutdownOnPostgres(t *testing.T) {
	c, _, d := server(t, testkit.DatabaseConfig(t), shared.NewMemoryBlobs(), false)
	testkit.Equal(t, "postgres", c.Storage())
	if err := c.Ready(t.Context()); err != nil {
		t.Error(err)
	}
	ctx, cancel := context.WithCancel(t.Context())
	cancel()
	c.RunBackground(ctx)
	d.Close()
	if err := c.Ready(t.Context()); err == nil || !strings.HasPrefix(err.Error(), "database unavailable: ") {
		t.Error(err)
	}
}
