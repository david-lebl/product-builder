package customers_test

import (
	"slices"
	"testing"
	"time"

	"mpbuilder/modules/customers"
	"mpbuilder/modules/customers/memory"
	"mpbuilder/shared"
	"mpbuilder/testkit"
)

var (
	start   = shared.MustInstant("2026-03-10T10:00:00Z")
	address = shared.Address{Street: "Václavské náměstí 1", City: "Praha", PostalCode: "11000", CountryCode: "CZ"}
	company = customers.CompanyProfile{
		LegalName:          "PrintStudio s.r.o.",
		RegistrationNumber: "12345601",
		VatId:              shared.Ptr(shared.NonEmptyString("CZ12345601")),
		ContactPerson:      "Jan Novák",
	}
	boss = &customers.Employee{EmployeeId: "emp-1", Name: shared.Ptr(shared.NonEmptyString("Boss"))}
)

func contact(email shared.EmailAddress) customers.ContactPerson {
	return customers.ContactPerson{FirstName: "Jan", LastName: "Novák", Email: email}
}

func business(id shared.CustomerId) customers.RegisterCmd {
	return customers.RegisterCmd{
		Id: id, Segment: shared.SegmentBusiness, Company: &company, BillingAddress: address,
		Contact: contact(shared.EmailAddress(id + "@co.cz")),
	}
}

func individual(id shared.CustomerId) customers.RegisterCmd {
	cmd := business(id)
	cmd.Segment, cmd.Company = shared.SegmentIndividual, nil
	return cmd
}

func netInvoice(days int, limit string) customers.PaymentTerms {
	return customers.PaymentTerms{V: customers.NetInvoice{DueDays: days, CreditLimit: shared.NewPrice(shared.MoneyOf(limit), shared.CZK)}}
}

func newService(initial ...*customers.View) (customers.Service, *shared.EventBus) {
	bus := shared.NewEventBus()
	return memory.New(bus, initial), bus
}

func ok(t *testing.T) func(*customers.View, error) *customers.View {
	return func(v *customers.View, err error) *customers.View {
		t.Helper()
		if err != nil {
			t.Fatal(err)
		}
		return v
	}
}

func refused(t *testing.T) func(want customers.Error) func(*customers.View, error) {
	return func(want customers.Error) func(*customers.View, error) {
		return func(v *customers.View, err error) {
			t.Helper()
			if v != nil || err != want {
				t.Errorf("got %v, %v; want %v", v, err, want)
			}
		}
	}
}

func lastSummary(v *customers.View) string { return v.AuditLog[len(v.AuditLog)-1].Summary }

func TestRegistration(t *testing.T) {
	ctx, _ := shared.WithManualClock(t.Context(), start)
	s, bus := newService()
	events := bus.Record()

	v := ok(t)(s.Register(ctx, business("c-b2b")))
	if v.Status != customers.PendingApproval || v.Tier != shared.TierStandard || !v.CreatedAt.Equal(start) {
		t.Errorf("%+v", v)
	}
	if got := lastSummary(v); got != "Account registered (Business, initial status PendingApproval)" {
		t.Error(got)
	}
	if v := ok(t)(s.Register(ctx, individual("c-ind"))); v.Status != customers.Active {
		t.Error(v.Status)
	}
	testkit.Equal(t, []shared.DomainEvent{
		customers.Registered{CustomerId: "c-b2b", Segment: shared.SegmentBusiness, Tier: shared.TierStandard, At: start},
		customers.Registered{CustomerId: "c-ind", Segment: shared.SegmentIndividual, Tier: shared.TierStandard, At: start},
	}, events.Drain())

	refuse := refused(t)
	noCompany := business("c-3")
	noCompany.Company = nil
	refuse(customers.CompanyProfileRequired{Segment: shared.SegmentBusiness})(s.Register(ctx, noCompany))
	contacts := individual("c-3")
	contacts.AdditionalContacts = []customers.ContactPerson{contact("x@co.cz")}
	refuse(customers.MultipleContactsNotAllowed{Segment: shared.SegmentIndividual})(s.Register(ctx, contacts))
	sameEmail := business("c-3")
	sameEmail.Contact.Email = "c-b2b@co.cz"
	refuse(customers.EmailAlreadyRegistered{Email: "c-b2b@co.cz"})(s.Register(ctx, sameEmail))
	sameId := business("c-b2b")
	sameId.Contact.Email = "other@co.cz"
	refuse(customers.CustomerIdAlreadyExists{Id: "c-b2b"})(s.Register(ctx, sameId))
	if events := events.Drain(); len(events) > 0 {
		t.Errorf("events of refused registrations: %v", events)
	}
}

func TestDefaultShippingIndexIsKeptInRange(t *testing.T) {
	two := []shared.Address{address, address}
	for _, tc := range []struct {
		addresses []shared.Address
		wanted    *int
		want      *int
	}{
		{nil, shared.Ptr(0), nil},
		{two, nil, shared.Ptr(0)},
		{two, shared.Ptr(1), shared.Ptr(1)},
		{two, shared.Ptr(2), shared.Ptr(0)},
		{two, shared.Ptr(-1), shared.Ptr(0)},
	} {
		s, _ := newService()
		cmd := business("c-1")
		cmd.ShippingAddresses, cmd.DefaultShippingIndex = tc.addresses, tc.wanted
		testkit.Equal(t, tc.want, ok(t)(s.Register(t.Context(), cmd)).DefaultShippingIndex)
		updated := ok(t)(s.UpdateAddresses(t.Context(), customers.UpdateAddressesCmd{
			Id: "c-1", BillingAddress: address, ShippingAddresses: tc.addresses, DefaultShippingIndex: tc.wanted,
		}))
		testkit.Equal(t, tc.want, updated.DefaultShippingIndex)
	}
}

func TestCompanyIdentifiersAreNormalized(t *testing.T) {
	for _, tc := range []struct {
		country           shared.NonEmptyString
		regNo, vatId      shared.NonEmptyString
		wantReg, wantVat  shared.NonEmptyString
		invalidIdentifier bool
	}{
		{country: "CZ", regNo: " 270 74 358 ", vatId: "cz 27074358", wantReg: "27074358", wantVat: "CZ27074358"},
		{country: "cz", regNo: "27074359", vatId: "CZ27074358", invalidIdentifier: true},
		{country: "CZ", regNo: "27074358", vatId: "DE123", invalidIdentifier: true},
		{country: "DE", regNo: "HRB 1234", vatId: "de 123456789", wantReg: "HRB1234", wantVat: "DE123456789"},
	} {
		co := company
		co.RegistrationNumber, co.VatId = tc.regNo, &tc.vatId
		billing := address
		billing.CountryCode = tc.country

		s, _ := newService()
		register := business("c-1")
		register.Company, register.BillingAddress = &co, billing
		registered, registerErr := s.Register(t.Context(), register)
		s, _ = newService()
		ok(t)(s.Register(t.Context(), business("c-1")))
		edited, editErr := s.UpdateProfile(t.Context(), customers.UpdateProfileCmd{
			Id: "c-1", Company: &co, Contact: contact("c-1@co.cz"), BillingAddress: billing,
		})
		if tc.invalidIdentifier {
			for _, err := range []error{registerErr, editErr} {
				if _, ok := err.(customers.InvalidCompanyIdentifier); !ok {
					t.Errorf("%s/%s: %v", tc.regNo, tc.vatId, err)
				}
			}
			continue
		}
		for _, v := range []*customers.View{ok(t)(registered, registerErr), ok(t)(edited, editErr)} {
			if v.Company.RegistrationNumber != tc.wantReg || *v.Company.VatId != tc.wantVat {
				t.Errorf("%+v", v.Company)
			}
		}
	}
}

func TestStatusTransitions(t *testing.T) {
	type action string
	const approve, suspend, deactivate action = "approve", "suspend", "deactivate"
	allowed := map[customers.Status][]action{
		customers.PendingApproval: {approve, deactivate},
		customers.Active:          {suspend, deactivate},
		customers.Suspended:       {approve, deactivate},
		customers.Deactivated:     {},
	}
	target := map[action]customers.Status{
		approve: customers.Active, suspend: customers.Suspended, deactivate: customers.Deactivated,
	}
	for _, from := range customers.Statuses {
		for act, to := range target {
			t.Run(string(from)+"/"+string(act), func(t *testing.T) {
				ctx, _ := shared.WithManualClock(t.Context(), start)
				initial := customers.View{
					Id: "c-1", Segment: shared.SegmentBusiness, Status: from, Company: &company, PaymentTerms: netInvoice(14, "1000"),
				}
				s, bus := newService(&initial)
				events := bus.Record()
				run := map[action]func() (*customers.View, error){
					approve:    func() (*customers.View, error) { return s.Approve(ctx, "c-1", customers.Actor{V: *boss}) },
					suspend:    func() (*customers.View, error) { return s.Suspend(ctx, "c-1", "Overdue", boss) },
					deactivate: func() (*customers.View, error) { return s.Deactivate(ctx, "c-1", "Gone", nil) },
				}[act]
				if !slices.Contains(allowed[from], act) {
					refused(t)(customers.InvalidStatusTransition{Id: "c-1", From: from, To: to})(run())
					if n := len(events.Drain()); n != 0 {
						t.Errorf("%d events", n)
					}
					return
				}
				v := ok(t)(run())
				stored := ok(t)(s.GetById(ctx, "c-1"))
				testkit.Equal(t, v, stored)
				if v.Status != to || initial.Status != from {
					t.Errorf("status %s, the original has %s", v.Status, initial.Status)
				}
				bossId := boss.EmployeeId
				wantTerms := customers.PaymentTerms{V: customers.PrepaidOnly{}}
				var wantEntry customers.AuditEntry
				var wantNotes []customers.AccountNote
				var wantEvents []shared.DomainEvent
				switch act {
				case approve:
					wantTerms = initial.PaymentTerms
					wantEntry = customers.AuditEntry{Action: "Approved", Actor: customers.Actor{V: *boss},
						Summary: "Status changed from " + string(from) + " to Active"}
					wantEvents = []shared.DomainEvent{customers.Approved{CustomerId: "c-1", At: start}}
				case suspend:
					wantEntry = customers.AuditEntry{Action: "Suspended", Actor: customers.Actor{V: *boss}, Summary: "Account suspended: Overdue"}
					wantNotes = []customers.AccountNote{{Text: "Overdue", CreatedAt: start, AuthorId: &bossId}}
				case deactivate:
					wantEntry = customers.AuditEntry{Action: "Deactivated", Actor: customers.SystemActor, Summary: "Account deactivated: Gone"}
					wantNotes = []customers.AccountNote{{Text: "Gone", CreatedAt: start}}
				}
				wantEntry.OccurredAt = start
				testkit.Equal(t, wantTerms, v.PaymentTerms)
				testkit.Equal(t, []customers.AuditEntry{wantEntry}, v.AuditLog)
				testkit.Equal(t, wantNotes, v.Notes)
				testkit.Equal(t, wantEvents, events.Drain())
			})
		}
	}
}

func TestPaymentTerms(t *testing.T) {
	ctx, refuse := t.Context(), refused(t)
	s, _ := newService()
	ok(t)(s.Register(ctx, business("c-b2b")))
	ok(t)(s.Register(ctx, individual("c-ind")))
	grant := func(id shared.CustomerId, terms customers.PaymentTerms) (*customers.View, error) {
		return s.GrantPaymentTerms(ctx, id, terms, customers.SystemActor)
	}
	refuse(customers.NetInvoiceNotEligible{Id: "c-b2b", Reason: "Customer status is PendingApproval (must be Active)"})(
		grant("c-b2b", netInvoice(30, "50000")))
	refuse(customers.NetInvoiceNotEligible{Id: "c-ind", Reason: "Individual customers cannot use NetInvoice terms"})(
		grant("c-ind", netInvoice(30, "50000")))
	ok(t)(s.Approve(ctx, "c-b2b", customers.SystemActor))
	for _, days := range []int{-1, 0, 91} {
		_, err := grant("c-b2b", netInvoice(days, "1"))
		if _, ok := err.(customers.InvalidCreditTerms); !ok {
			t.Errorf("%d days: %v", days, err)
		}
	}
	refuse(customers.InvalidCreditTerms{Detail: "creditLimit must be positive, got 0.00"})(grant("c-b2b", netInvoice(30, "0.00")))
	for _, days := range []int{1, 90} {
		ok(t)(grant("c-b2b", netInvoice(days, "1")))
	}
	granted := ok(t)(grant("c-b2b", netInvoice(14, "100000")))
	testkit.Equal(t, netInvoice(14, "100000"), granted.PaymentTerms)
	if got := lastSummary(granted); got != "Granted Net-14 invoice terms (limit 100000 CZK)" {
		t.Error(got)
	}
	revoked := ok(t)(grant("c-b2b", customers.PaymentTerms{V: customers.PrepaidOnly{}}))
	if got := lastSummary(revoked); got != "Payment terms set to PrepaidOnly" || revoked.PaymentTerms.CaseName() != "PrepaidOnly" {
		t.Error(got, revoked.PaymentTerms)
	}
}

func TestTierChanges(t *testing.T) {
	ctx, _ := shared.WithManualClock(t.Context(), start)
	s, bus := newService()
	ok(t)(s.Register(ctx, business("c-1")))
	events := bus.Record()
	same := ok(t)(s.ChangeTier(ctx, "c-1", shared.TierStandard, customers.SystemActor))
	if len(same.AuditLog) != 1 || len(events.Drain()) != 0 {
		t.Error("an unchanged tier was recorded")
	}
	gold := ok(t)(s.ChangeTier(ctx, "c-1", shared.TierGold, customers.Actor{}))
	if got := lastSummary(gold); got != "Tier changed from Standard to Gold" || gold.Tier != shared.TierGold {
		t.Error(got, gold.Tier)
	}
	testkit.Equal(t, customers.SystemActor, gold.AuditLog[1].Actor)
	testkit.Equal(t, []shared.DomainEvent{customers.TierChanged{
		CustomerId: "c-1", PreviousTier: shared.TierStandard, NewTier: shared.TierGold, At: start,
	}}, events.Drain())
}

func TestProfileUpdates(t *testing.T) {
	ctx, refuse := t.Context(), refused(t)
	s, _ := newService()
	register := business("c-1")
	register.ShippingAddresses = []shared.Address{address, address}
	register.DefaultShippingIndex = shared.Ptr(1)
	ok(t)(s.Register(ctx, register))
	ok(t)(s.Register(ctx, individual("c-ind")))

	unchanged := customers.UpdateProfileCmd{Id: "c-1", Company: &company, Contact: contact("c-1@co.cz"), BillingAddress: address}
	update := func(change func(*customers.UpdateProfileCmd)) (*customers.View, error) {
		cmd := unchanged
		change(&cmd)
		return s.UpdateProfile(ctx, cmd)
	}
	v := ok(t)(update(func(*customers.UpdateProfileCmd) {}))
	if got := lastSummary(v); got != "Profile saved (no field changes)" {
		t.Error(got)
	}
	testkit.Equal(t, shared.Ptr(1), v.DefaultShippingIndex)
	if len(v.ShippingAddresses) != 2 {
		t.Error("the shipping addresses were not kept")
	}

	refuse(customers.EmailAlreadyRegistered{Email: "c-ind@co.cz"})(update(func(c *customers.UpdateProfileCmd) { c.Contact = contact("c-ind@co.cz") }))
	refuse(customers.CompanyProfileRequired{Segment: shared.SegmentBusiness})(update(func(c *customers.UpdateProfileCmd) { c.Company = nil }))
	refuse(customers.NotFound{Id: "nope"})(update(func(c *customers.UpdateProfileCmd) { c.Id = "nope" }))
	refuse(customers.MultipleContactsNotAllowed{Segment: shared.SegmentIndividual})(s.UpdateProfile(ctx, customers.UpdateProfileCmd{
		Id: "c-ind", Contact: contact("c-ind@co.cz"), BillingAddress: address, AdditionalContacts: []customers.ContactPerson{contact("x@co.cz")},
	}))

	v = ok(t)(update(func(c *customers.UpdateProfileCmd) {
		c.Company = &customers.CompanyProfile{LegalName: "New", RegistrationNumber: "12345601", ContactPerson: "Eva"}
		c.Contact = contact("new@co.cz")
		c.AdditionalContacts = []customers.ContactPerson{contact("extra@co.cz")}
		c.BillingAddress.City = "Brno"
		c.ShippingAddresses = []shared.Address{address}
		c.Tags = []string{"vip", "agency", "vip"}
	}))
	if got := lastSummary(v); got != "Updated company details, primary contact, additional contacts (1), billing address, delivery addresses (1), tags" {
		t.Error(got)
	}
	testkit.Equal(t, []string{"vip", "agency"}, v.Tags)
	testkit.Equal(t, shared.Ptr(0), v.DefaultShippingIndex)

	unchanged.Tags = []string{"agency", "vip"}
	v = ok(t)(update(func(c *customers.UpdateProfileCmd) {
		c.Contact = contact("new@co.cz")
		c.Company = v.Company
		c.BillingAddress.City = "Brno"
		c.AdditionalContacts = []customers.ContactPerson{}
	}))
	if got := lastSummary(v); got != "Updated additional contacts (0)" || len(v.AdditionalContacts) != 0 {
		t.Error(got, v.AdditionalContacts)
	}
}

func TestAddressesAndNotes(t *testing.T) {
	ctx, _ := shared.WithManualClock(t.Context(), start)
	s, _ := newService()
	before := ok(t)(s.Register(ctx, business("c-1")))
	self := customers.Actor{V: customers.CustomerSelf{CustomerId: "c-1", Name: "Jan"}}
	v := ok(t)(s.UpdateAddresses(ctx, customers.UpdateAddressesCmd{
		Id: "c-1", BillingAddress: address, ShippingAddresses: []shared.Address{address, address}, Actor: self,
	}))
	testkit.Equal(t, customers.AuditEntry{
		Action: "AddressesUpdated", Summary: "Billing: Václavské náměstí 1, Praha; 2 delivery address(es)", Actor: self, OccurredAt: start,
	}, v.AuditLog[1])
	v = ok(t)(s.AddNote(ctx, "c-1", "Hello", &customers.Employee{EmployeeId: "emp-2"}))
	testkit.Equal(t, []customers.AccountNote{{Text: "Hello", CreatedAt: start, AuthorId: shared.Ptr(shared.EmployeeId("emp-2"))}}, v.Notes)
	testkit.Equal(t, customers.AuditEntry{
		Action: "NoteAdded", Summary: "Internal note added", Actor: customers.Actor{V: customers.Employee{EmployeeId: "emp-2"}}, OccurredAt: start,
	}, v.AuditLog[2])
	if len(before.AuditLog) != 1 || len(before.Notes) != 0 {
		t.Error("an earlier view changed")
	}
}

func TestFindingCustomers(t *testing.T) {
	ctx, clock := shared.WithManualClock(t.Context(), start)
	s, _ := newService()
	ok(t)(s.Register(ctx, business("c-1")))
	clock.Advance(time.Minute)
	ok(t)(s.Register(ctx, individual("c-2")))
	for _, by := range []customers.IdentifierCase{
		customers.Email{Email: "c-1@co.cz"},
		customers.CompanyRegNo{RegistrationNumber: "123 456 01"},
		customers.VatId{VatId: "cz12345601"},
	} {
		if v := ok(t)(s.FindByIdentifier(ctx, customers.Identifier{V: by})); v.Id != "c-1" {
			t.Errorf("%v: %s", by, v.Id)
		}
	}
	unknown := customers.Identifier{V: customers.CompanyRegNo{RegistrationNumber: "99999999"}}
	refused(t)(customers.NotFoundByIdentifier{Identifier: unknown})(s.FindByIdentifier(ctx, unknown))
	refused(t)(customers.NotFound{Id: "nope"})(s.GetById(ctx, "nope"))

	for query, want := range map[string][]shared.CustomerId{"": {"c-2", "c-1"}, "  C-1@CO ": {"c-1"}} {
		found, err := s.ListCustomers(ctx, customers.Filter{Query: &query})
		if err != nil {
			t.Fatal(err)
		}
		var ids []shared.CustomerId
		for _, v := range found {
			ids = append(ids, v.Id)
		}
		testkit.Equal(t, want, ids)
	}
}

func TestViewHelpers(t *testing.T) {
	brno := address
	brno.City = "Brno"
	v := customers.View{Segment: shared.SegmentAgency, Status: customers.PendingApproval}
	if v.IsActiveB2b() || v.DefaultShippingAddress() != nil {
		t.Errorf("%+v", v)
	}
	v.Status = customers.Active
	v.ShippingAddresses = []shared.Address{address, brno}
	if !v.IsActiveB2b() || *v.DefaultShippingAddress() != address {
		t.Errorf("%+v", v)
	}
	v.DefaultShippingIndex = shared.Ptr(1)
	if *v.DefaultShippingAddress() != brno {
		t.Error("the default index was ignored")
	}
	v.Segment = shared.SegmentIndividual
	if v.IsActiveB2b() {
		t.Error("an individual has B2B terms")
	}
}
