package wiring

import (
	"context"
	"strings"
	"sync"
	"testing"
	"time"

	"mpbuilder/demodata"
	"mpbuilder/modules/catalog"
	"mpbuilder/modules/customers"
	"mpbuilder/modules/identity"
	"mpbuilder/modules/manufacturing"
	"mpbuilder/modules/notifications"
	"mpbuilder/modules/notifications/templates"
	"mpbuilder/modules/ordering"
	"mpbuilder/modules/pricing"
	"mpbuilder/shared"
	"mpbuilder/testkit"
)

// mailbox records what is sent.
type mailbox struct {
	mu   sync.Mutex
	sent []notifications.OutboundNotification
}

func (m *mailbox) Send(_ context.Context, n notifications.OutboundNotification) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.sent = append(m.sent, n)
	return nil
}

// drain returns the mails and forgets them.
func (m *mailbox) drain() []notifications.OutboundNotification {
	m.mu.Lock()
	defer m.mu.Unlock()
	sent := m.sent
	m.sent = nil
	return sent
}

func kinds(sent []notifications.OutboundNotification) (kinds []notifications.Kind) {
	for _, n := range sent {
		kinds = append(kinds, n.Kind)
	}
	return kinds
}

func email(n notifications.OutboundNotification) notifications.EmailMessage {
	return n.Message.V.(notifications.EmailMessage)
}

func must[A any](t *testing.T) func(A, error) A {
	return func(v A, err error) A {
		t.Helper()
		if err != nil {
			t.Fatal(err)
		}
		return v
	}
}

func showcase(t *testing.T, o Options) (*Contexts, *mailbox) {
	t.Helper()
	mails := &mailbox{}
	o.Mail = mails
	return must[*Contexts](t)(Memory(t.Context(), o)), mails
}

var admin = ordering.EmployeeActor{EmployeeId: "emp-1"}

func TestTheShowcaseHasTheDemoData(t *testing.T) {
	ctx := t.Context()
	c := must[*Contexts](t)(Memory(ctx, Options{}))
	testkit.Equal(t, 15, len(must[*catalog.ProductCatalog](t)(c.Catalog.GetCatalog(ctx)).Categories))
	testkit.Equal(t, 10, len(must[[]*customers.View](t)(c.Customers.ListCustomers(ctx, customers.Filter{}))))
	testkit.Equal(t, 4, len(must[[]*ordering.OrderView](t)(c.Ordering.Orders.ListOrders(ctx, ordering.OrderFilter{}))))
	for _, s := range demodata.ArtworkSubmissions() {
		if _, err := c.Artwork.GetById(ctx, s.Id); err != nil {
			t.Error(err)
		}
		info, err := c.Blobs.Stat(ctx, s.Revisions[0].File.Original.Key)
		if info == nil || err != nil {
			t.Errorf("%s has no file: %v", s.Id, err)
		}
	}
	if _, err := customers.LookupCompany(ctx, c.Registry, "12345628"); err != nil {
		t.Error(err)
	}
	if _, err := c.Identity.LoginWithPassword(ctx, "admin@printshop.cz", demodata.EmployeePassword); err != nil {
		t.Error(err)
	}
	testkit.Equal(t, "memory", c.Storage())
	if err := c.Ready(ctx); err != nil {
		t.Error(err)
	}
}

func TestTheShowcaseWithoutSampleOrders(t *testing.T) {
	ctx := t.Context()
	c, _ := showcase(t, Options{NoSampleOrders: true, UnitPricelist: true})
	testkit.Equal(t, 0, len(must[[]*ordering.OrderView](t)(c.Ordering.Orders.ListOrders(ctx, ordering.OrderFilter{}))))
	if locations := must[[]ordering.ShopPickupLocation](t)(c.Ordering.CheckoutOptions.ListAllPickupLocations(ctx)); len(locations) == 0 {
		t.Error("no pickup locations")
	}
	for _, s := range demodata.ArtworkSubmissions() {
		if info, _ := c.Blobs.Stat(ctx, s.Revisions[0].File.Original.Key); info != nil {
			t.Errorf("%s has a file", s.Id)
		}
	}
	testkit.Equal(t, shared.PricelistId("pl-czk-unit"), must[[]*pricing.Pricelist](t)(c.Pricing.ListPricelists(ctx))[0].Id)
}

// The recorded HTTP exchanges contain these numbers.
func TestShowcaseNumbersStartWhereTheRecordedOnesDo(t *testing.T) {
	c, _ := showcase(t, Options{})
	testkit.Equal(t, int64(1), must[int64](t)(c.Ids.Next(t.Context())))
	session := must[identity.AuthSession](t)(c.Identity.StartGuestSession(t.Context()))
	testkit.Equal(t, identity.SessionToken("sess-token-1009"), session.Token)
	testkit.Equal(t, identity.SessionSubject{V: identity.Guest{GuestId: "guest-1008"}}, session.Subject)
}

func TestOrderAndArtworkChangesReachTheirCustomers(t *testing.T) {
	ctx := t.Context()
	c, mails := showcase(t, Options{Branding: templates.Branding{StorefrontUrl: "https://shop.test"}})
	orders := c.Ordering.Orders
	advance := func(id shared.OrderId, to ordering.OrderStatusCase) {
		t.Helper()
		must[*ordering.OrderView](t)(orders.AdvanceStage(ctx, id, ordering.StatusOf(to), admin, nil))
	}
	advance("ord-seed-0904", ordering.ReadyForDispatch{})
	must[*ordering.OrderView](t)(orders.AddInternalNote(ctx, "ord-seed-0901", admin, "Check the paper stock"))
	testkit.Equal(t, 0, len(mails.drain()))

	advance("ord-seed-0904", ordering.Dispatched{})
	must[*ordering.OrderView](t)(orders.CancelByStaff(ctx, "ord-seed-0903", admin, "Duplicate of ORD-2026-0902"))
	if _, err := c.Artwork.RequestChanges(ctx, "art-seed-0901", "Please add 3 mm bleed."); err != nil {
		t.Fatal(err)
	}
	if _, err := c.Artwork.Reject(ctx, "art-seed-0902", "emp-2", "This is a different product."); err != nil {
		t.Fatal(err)
	}
	sent := mails.drain()
	for i, want := range []struct{ to, subject, text string }{
		{"marie@graphicdesign.cz", "is on its way", "https://shop.test/#/account"},
		{"petr@megacorp.cz", "byla zrušena", "Duplicate of ORD-2026-0902"},
		{"lukas.dvorak@email.cz", "", "Nahrát upravený soubor: https://shop.test/#/order/demo-guest-order-0901"},
		{"jan@printshoppro.cz", "| PrintCraft Studio", "This is a different product."},
	} {
		if len(sent) != 4 {
			t.Fatal(kinds(sent))
		}
		got := email(sent[i])
		if sent[i].Recipient.Address.V.Raw() != want.to || !strings.Contains(got.Subject, want.subject) || !strings.Contains(got.Text, want.text) {
			t.Errorf("mail %d to %s: %s\n%s", i, sent[i].Recipient.Address.V.Raw(), got.Subject, got.Text)
		}
	}
	log := must[[]notifications.Notification](t)(c.Notifications.ListRecent(ctx, 50))
	testkit.Equal(t, 4, len(log))
	for _, n := range log {
		testkit.Equal(t, notifications.Sent, n.Status)
	}
}

func TestSignInCodesAreMailedAndNeverStored(t *testing.T) {
	ctx := t.Context()
	c, mails := showcase(t, Options{})
	identifier := identity.LoginIdentifier{V: identity.Email{Email: "jan@printshoppro.cz"}}
	for lang, subject := range map[shared.Language]string{shared.Cs: "přihlašovací kód", shared.En: "sign-in code"} {
		challenge := must[identity.OtpChallengeView](t)(c.Identity.RequestCustomerOtp(ctx, identifier, lang))
		code, ok := c.Otp.CodeFor(challenge.ChallengeId)
		sent := mails.drain()
		if !ok || len(sent) != 1 {
			t.Fatalf("code recorded: %t, %d mails", ok, len(sent))
		}
		testkit.Equal(t, notifications.KindLoginOtp, sent[0].Kind)
		testkit.Equal(t, notifications.Id("otp/"+string(challenge.ChallengeId)+"/email"), sent[0].Id)
		if m := email(sent[0]); !strings.Contains(m.Subject, subject) || !strings.Contains(m.Text, string(code)) {
			t.Errorf("%s\n%s", m.Subject, m.Text)
		}
		must[identity.AuthSession](t)(c.Identity.VerifyOtp(ctx, challenge.ChallengeId, code))
	}
	testkit.Equal(t, 0, len(must[[]notifications.Notification](t)(c.Notifications.ListRecent(ctx, 50))))
}

func TestCodeLifetimeIsRoundedDownToMinutesButAtLeastOne(t *testing.T) {
	mails := &mailbox{}
	deliver := otpByMail(templates.New(templates.Branding{ShopName: "Shop"}), mails)
	for ttl, text := range map[time.Duration]string{
		30 * time.Second: "expires in 1 minute.", 5 * time.Minute: "expires in 5 minutes.",
		10*time.Minute + 59*time.Second: "expires in 10 minutes.",
	} {
		deliver(t.Context(), identity.OtpMessage{
			ChallengeId: "otp-1", Code: "123456", Language: shared.En, Ttl: ttl,
			Principal: identity.Principal{V: identity.Customer{CustomerId: "c-1", DisplayName: "Jan", Email: "jan@x.cz"}},
		})
		if got := email(mails.drain()[0]).Text; !strings.Contains(got, text) {
			t.Errorf("%s: %s", ttl, got)
		}
	}
}

func TestCustomersSignInWithTheirAccount(t *testing.T) {
	c, _ := showcase(t, Options{})
	lookup := customerAccounts(c.Customers)
	find := func(identifier identity.LoginIdentifierCase) *identity.ResolvedAccount {
		t.Helper()
		return must[*identity.ResolvedAccount](t)(lookup(t.Context(), identity.LoginIdentifier{V: identifier}))
	}
	jan := &identity.ResolvedAccount{IsActive: true, Principal: identity.Principal{V: identity.Customer{
		CustomerId: "cust-print-shop-pro", DisplayName: "Print Shop Pro s.r.o.", Email: "jan@printshoppro.cz",
	}}}
	testkit.Equal(t, jan, find(identity.Email{Email: "jan@printshoppro.cz"}))
	testkit.Equal(t, jan, find(identity.CompanyRegNo{RegistrationNumber: "12345601"}))
	testkit.Equal(t, jan, find(identity.VatId{VatId: "CZ12345601"}))
	if got := find(identity.Email{Email: "nobody@example.com"}); got != nil {
		t.Error(got)
	}
	for _, view := range demodata.Customers() {
		account := find(identity.Email{Email: view.Contact.Email})
		reason := ""
		if view.Status != customers.Active {
			reason = "Customer account is " + string(view.Status)
		}
		testkit.Equal(t, view.Status == customers.Active, account.IsActive)
		testkit.Equal(t, reason, account.InactiveReason)
		if view.Company == nil {
			testkit.Equal(t, view.Contact.FullName(), string(identity.PrincipalName(account.Principal)))
		}
	}
}

type loadedShop struct{ manufacturing.Service }

func (loadedShop) CurrentCapacity(context.Context) (manufacturing.CapacitySnapshot, error) {
	return manufacturing.CapacitySnapshot{GlobalUtilisation: shared.MustDec("0.85")}, nil
}

func TestPricesFollowTheShopFloor(t *testing.T) {
	busy := []pricing.BusyPeriodMultiplier{{Name: "Christmas", AdditionalMultiplier: shared.MustDec("0.15")}}
	testkit.Equal(t, pricing.DynamicPricingContext{
		GlobalUtilisation: shared.MustDec("0.85"), BusyPeriods: busy, ExpressMultiplierCap: shared.Dec(2),
	}, must[pricing.DynamicPricingContext](t)(shopFloorCapacity(loadedShop{}, busy)(t.Context())))

	express := func(o Options) shared.Decimal {
		c, _ := showcase(t, o)
		for _, s := range must[[]pricing.SpeedMultiplierSummary](t)(c.Pricing.SpeedMultipliers(t.Context(), shared.CZK)) {
			if s.Speed == shared.SpeedExpress {
				return s.EffectiveMultiplier
			}
		}
		t.Fatal("no express")
		return shared.Decimal{}
	}
	if quiet, christmas := express(Options{}), express(Options{BusyPeriods: busy}); !quiet.Less(christmas) {
		t.Errorf("express costs %v, at Christmas %v", quiet, christmas)
	}
}
