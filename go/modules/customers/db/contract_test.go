package db

import (
	"encoding/json/v2"
	"fmt"
	"os"
	"slices"
	"strings"
	"testing"

	"mpbuilder/modules/customers"
	"mpbuilder/modules/customers/internal/core"
	"mpbuilder/modules/customers/memory"
	"mpbuilder/shared"
	"mpbuilder/testkit"
)

func demoCustomers(t *testing.T) (all []*customers.View) {
	t.Helper()
	b, err := os.ReadFile("../../../demodata/data/customers.json")
	if err != nil {
		t.Fatal(err)
	}
	if err := json.Unmarshal(b, &all); err != nil {
		t.Fatal(err)
	}
	return all
}

func saveAll(t *testing.T, r core.Repository, all ...*customers.View) {
	t.Helper()
	for _, c := range all {
		if err := r.Save(t.Context(), c); err != nil {
			t.Fatal(err)
		}
	}
}

func get[T any](t *testing.T) func(T, error) T {
	return func(v T, err error) T {
		t.Helper()
		if err != nil {
			t.Fatal(err)
		}
		return v
	}
}

// same ignores the order of tags, which are a set, and whether an empty list is nil.
func same(t *testing.T, want, got *customers.View) {
	t.Helper()
	if got == nil {
		t.Fatalf("%s is missing", want.Id)
	}
	normal := func(c customers.View) []byte {
		c.Tags = slices.Sorted(slices.Values(c.Tags))
		return testkit.Encode(t, c)
	}
	testkit.EqualJSON(t, string(want.Id), normal(*want), normal(*got))
}

func ids(all []*customers.View) []shared.CustomerId {
	out := []shared.CustomerId{}
	for _, c := range all {
		out = append(out, c.Id)
	}
	return out
}

func TestContract(t *testing.T) {
	adapters := map[string]func(*testing.T) core.Repository{
		"memory":   func(*testing.T) core.Repository { return memory.Repository(nil) },
		"postgres": func(t *testing.T) core.Repository { return repository{testkit.Database(t, Migrations)} },
	}
	contract := map[string]func(*testing.T, core.Repository){
		"round trip":   roundTripContract,
		"all variants": variantsContract,
		"search":       searchContract,
		"lookups":      lookupContract,
		"replacement":  replacementContract,
	}
	for adapter, fresh := range adapters {
		for name, check := range contract {
			t.Run(adapter+"/"+name, func(t *testing.T) {
				t.Parallel()
				check(t, fresh(t))
			})
		}
	}
}

func roundTripContract(t *testing.T, r core.Repository) {
	all := demoCustomers(t)
	saveAll(t, r, all...)
	for _, c := range all {
		same(t, c, get[*customers.View](t)(r.FindById(t.Context(), c.Id)))
	}
	listed := get[[]*customers.View](t)(r.Search(t.Context(), customers.Filter{}))
	testkit.Equal(t, ids(core.Search(customers.Filter{}, all)), ids(listed))
	if !slices.IsSortedFunc(listed, func(a, b *customers.View) int { return b.CreatedAt.Compare(a.CreatedAt) }) {
		t.Error("not newest first")
	}
	if c := get[*customers.View](t)(r.FindById(t.Context(), "nobody")); c != nil {
		t.Errorf("found %+v", c)
	}
}

func variantsContract(t *testing.T, r core.Repository) {
	for i, raw := range testkit.Samples(t, "customers/CustomerView.json") {
		var c customers.View
		if err := json.Unmarshal(raw, &c); err != nil {
			t.Fatal(err)
		}
		// The samples share ids and addresses.
		c.Id += shared.CustomerId(fmt.Sprintf("-%d", i))
		c.Contact.Email = shared.EmailAddress(c.Id + "@unique.cz")
		at := shared.MustInstant("2026-01-02T03:04:05.123456Z")
		for _, actor := range []customers.ActorCase{
			customers.System{},
			customers.CustomerSelf{CustomerId: "cust-1", Name: "Jan \"Honza\" Novák"},
			customers.Employee{EmployeeId: "emp-1", Name: shared.Ptr(shared.NonEmptyString("Eva"))},
			customers.Employee{EmployeeId: "emp-1"},
		} {
			c.AuditLog = append(c.AuditLog, customers.AuditEntry{Action: "A", Summary: "Line 1\nLine 2", Actor: customers.Actor{V: actor}, OccurredAt: at})
		}
		saveAll(t, r, &c)
		same(t, &c, get[*customers.View](t)(r.FindById(t.Context(), c.Id)))
	}
}

func companyWithVat(all []*customers.View) int {
	return slices.IndexFunc(all, func(c *customers.View) bool { return c.Company != nil && c.Company.VatId != nil })
}

func searchContract(t *testing.T, r core.Repository) {
	all := demoCustomers(t)
	i := companyWithVat(all)
	b2b := *all[i]
	b2b.Tags = []string{"Velkoodběratel", "vip"}
	b2b.AdditionalContacts = []customers.ContactPerson{{FirstName: "Zdeňka", LastName: "Šťastná", Email: "zdenka@tiskarna.cz"}}
	all[i] = &b2b
	twin := *all[len(all)-1]
	twin.Id, twin.Contact.Email = "cust-same-instant", "twin@example.cz"
	twin.Segment = shared.SegmentIndividual
	all = append(all, &twin)
	saveAll(t, r, all...)

	query := func(q string) customers.Filter { return customers.Filter{Query: &q} }
	id, email, name := string(b2b.Id), string(b2b.Contact.Email), b2b.Contact.FullName()
	for _, tc := range []struct {
		filter customers.Filter
		found  bool // b2b
	}{
		{customers.Filter{}, true},
		{customers.Filter{Status: shared.Ptr(customers.Active)}, b2b.Status == customers.Active},
		{customers.Filter{Status: shared.Ptr(customers.PendingApproval)}, false},
		{customers.Filter{Segment: &b2b.Segment}, true},
		{customers.Filter{Segment: shared.Ptr(shared.SegmentIndividual)}, false},
		{customers.Filter{Tier: &b2b.Tier}, true},
		{query("   "), true},
		{query(strings.ToUpper(id[len(id)-3:])), true},
		{query(" " + strings.ToUpper(email) + " "), true},
		{query(strings.ToLower(name)), true},
		{query("ZDEŇKA ŠŤ"), true},
		{query("zdenka@tiskarna"), true},
		{query(strings.ToUpper(string(b2b.Company.LegalName[1:]))), true},
		{query(string(b2b.Company.RegistrationNumber)), true},
		{query(strings.ToLower(string(*b2b.Company.VatId))), true},
		{query("odběr"), true},
		{query("%"), false},
		{query(email + name), false},
		{customers.Filter{Segment: &b2b.Segment, Tier: &b2b.Tier, Status: &b2b.Status, Query: shared.Ptr("vip")}, true},
		{customers.Filter{Status: shared.Ptr(customers.Deactivated), Query: shared.Ptr("vip")}, false},
	} {
		found := ids(get[[]*customers.View](t)(r.Search(t.Context(), tc.filter)))
		what := string(testkit.Encode(t, tc.filter))
		if want := ids(core.Search(tc.filter, all)); !slices.Equal(want, found) {
			t.Errorf("%s: want %v, got %v", what, want, found)
		}
		if slices.Contains(found, b2b.Id) != tc.found {
			t.Errorf("%s: %s found: %v", what, b2b.Id, !tc.found)
		}
	}
}

func lookupContract(t *testing.T, r core.Repository) {
	all := demoCustomers(t)
	b2b := all[companyWithVat(all)]
	colleague := *b2b
	colleague.Id, colleague.Contact.Email = b2b.Id+"-2", "second@example.cz"
	saveAll(t, r, append([]*customers.View{&colleague}, all...)...)
	ctx, one := t.Context(), get[*customers.View](t)
	spaced := shared.NonEmptyString(" " + strings.Join(strings.Split(string(b2b.Company.RegistrationNumber), ""), " \t"))
	for what, c := range map[string]*customers.View{
		"email": one(r.FindByEmail(ctx, b2b.Contact.Email)),
		"IČO":   one(r.FindByRegistrationNumber(ctx, spaced)),
		"DIČ":   one(r.FindByVatId(ctx, shared.NonEmptyString(strings.ToLower(string(*b2b.Company.VatId))))),
	} {
		if c == nil || c.Id != b2b.Id {
			t.Errorf("by %s: %v", what, c)
		}
	}
	for _, c := range []*customers.View{
		one(r.FindByEmail(ctx, "missing@nowhere.cz")),
		one(r.FindByRegistrationNumber(ctx, "00000000")),
		one(r.FindByVatId(ctx, "CZ00000000")),
	} {
		if c != nil {
			t.Errorf("found %s", c.Id)
		}
	}
}

func replacementContract(t *testing.T, r core.Repository) {
	c := demoCustomers(t)[0]
	saveAll(t, r, c)
	changed := *c
	changed.Tier = shared.TierPlatinum
	changed.Tags = []string{"vip"}
	changed.Company, changed.Notes, changed.AdditionalContacts = nil, nil, nil
	changed.PaymentTerms = customers.PaymentTerms{V: customers.PrepaidOnly{}}
	changed.ShippingAddresses = c.ShippingAddresses[1:]
	changed.DefaultShippingIndex = nil
	changed.AuditLog = append(slices.Clone(c.AuditLog), customers.AuditEntry{
		Action: "TierChanged", Summary: "s", Actor: customers.SystemActor, OccurredAt: c.CreatedAt,
	})
	saveAll(t, r, &changed)
	same(t, &changed, get[*customers.View](t)(r.FindById(t.Context(), c.Id)))
	if n := len(get[[]*customers.View](t)(r.Search(t.Context(), customers.Filter{}))); n != 1 {
		t.Errorf("%d customers", n)
	}
}

func TestServiceOverPostgres(t *testing.T) {
	ctx := t.Context()
	d := testkit.Database(t, Migrations)
	s := New(d, shared.NewEventBus())
	cmd := customers.RegisterCmd{
		Id: "c-1", Segment: shared.SegmentIndividual,
		Contact:        customers.ContactPerson{FirstName: "Jan", LastName: "Novák", Email: "jan@example.cz"},
		BillingAddress: shared.Address{Street: "A 1", City: "Praha", PostalCode: "11000", CountryCode: "CZ"},
	}
	view := get[*customers.View](t)
	view(s.Register(ctx, cmd))
	view(s.ChangeTier(ctx, "c-1", shared.TierGold, customers.SystemActor))
	before := d.Blocks()
	stored := view(s.GetById(ctx, "c-1"))
	if n := d.Blocks() - before; n != 1 {
		t.Errorf("%d round trips for one customer", n)
	}
	if stored.Tier != shared.TierGold || len(stored.AuditLog) != 2 {
		t.Errorf("%+v", stored)
	}
	cmd.Id = "c-2"
	if _, err := s.Register(ctx, cmd); err != (customers.EmailAlreadyRegistered{Email: "jan@example.cz"}) {
		t.Error(err)
	}
}

func TestSeedIfEmpty(t *testing.T) {
	d := testkit.Database(t, Migrations)
	demo := demoCustomers(t)
	for _, want := range []bool{true, false} {
		seeded, err := SeedIfEmpty(t.Context(), d, demo)
		if err != nil {
			t.Fatal(err)
		}
		testkit.Equal(t, want, seeded)
	}
	for _, c := range demo {
		same(t, c, get[*customers.View](t)(repository{d}.FindById(t.Context(), c.Id)))
	}
}
