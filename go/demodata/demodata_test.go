package demodata_test

import (
	"context"
	"errors"
	"io"
	"testing"

	"mpbuilder/demodata"
	"mpbuilder/modules/artwork"
	"mpbuilder/modules/customers"
	"mpbuilder/modules/identity"
	identitymemory "mpbuilder/modules/identity/memory"
	"mpbuilder/shared"
	"mpbuilder/testkit"
)

func TestLoginsBelongToDemoCustomers(t *testing.T) {
	known := map[shared.CustomerId]*customers.View{}
	for _, c := range demodata.Customers() {
		known[c.Id] = c
	}
	testkit.Equal(t, 10, len(known))
	for _, cmd := range demodata.Credentials() {
		switch p := cmd.Principal.V.(type) {
		case identity.Customer:
			testkit.Equal(t, demodata.CustomerPassword, cmd.RawPassword)
			if c := known[p.CustomerId]; c == nil || c.Contact.Email != cmd.Email || c.Status != customers.Active {
				t.Errorf("%s cannot be the login of %v", cmd.Email, c)
			}
		case identity.Employee:
			testkit.Equal(t, demodata.EmployeePassword, cmd.RawPassword)
		}
	}
}

func TestCompanyRegistryKnowsEveryDemoCompany(t *testing.T) {
	registry := demodata.CompanyRegistry()
	for _, c := range demodata.Customers() {
		if c.Company == nil {
			continue
		}
		found, err := customers.LookupCompany(t.Context(), registry, string(c.Company.RegistrationNumber))
		if err != nil || found.LegalName != c.Company.LegalName {
			t.Errorf("%s: %v, %v", c.Id, found, err)
		}
	}
}

func TestOrdersAndArtworkReferToEachOther(t *testing.T) {
	submissions := map[shared.ArtworkId]*artwork.Submission{}
	for _, s := range demodata.ArtworkSubmissions() {
		submissions[s.Id] = s
	}
	attached := 0
	for _, order := range demodata.Orders() {
		for i, line := range order.Lines {
			for component, id := range line.ArtworkIds {
				attached++
				s := submissions[id]
				if s == nil {
					t.Errorf("%s: unknown artwork %s", order.Id, id)
					continue
				}
				testkit.Equal(t, artwork.OrderLine(order.Id, i), s.Owner)
				testkit.Equal(t, component, s.ComponentKey)
			}
		}
	}
	testkit.Equal(t, 4, attached)
	testkit.Equal(t, 4, len(submissions))
}

func TestDeliveryHasNoOrders(t *testing.T) {
	d := demodata.Delivery()
	if len(d.Orders) != 0 || len(d.PickupLocations) == 0 {
		t.Errorf("%d orders, %d pickup locations", len(d.Orders), len(d.PickupLocations))
	}
	for _, currency := range []shared.Currency{shared.USD, shared.CZK} {
		if _, ok := d.BankAccounts[currency]; !ok || len(d.CourierOptions[currency]) == 0 {
			t.Errorf("nothing for %s", currency)
		}
	}
}

func TestStoredFilesAreThoseOfTheSubmissions(t *testing.T) {
	blobs := shared.NewMemoryBlobs()
	for range 2 {
		if err := demodata.StoreArtworkFiles(t.Context(), blobs); err != nil {
			t.Fatal(err)
		}
	}
	check := func(f artwork.StoredFile) {
		content, err := blobs.Open(t.Context(), f.Key)
		if err != nil {
			t.Error(err)
			return
		}
		defer content.Body.Close()
		b, err := io.ReadAll(content.Body)
		if err != nil {
			t.Error(err)
		}
		testkit.Equal(t, f.Size, shared.ByteSize(len(b)))
		testkit.Equal(t, f.Sha256, shared.Sha256Of(b))
	}
	for _, s := range demodata.ArtworkSubmissions() {
		for _, r := range s.Revisions {
			check(r.File.Original)
			if r.File.Preview != nil {
				check(*r.File.Preview)
			}
		}
	}
}

func TestCredentialsAreRegisteredOnce(t *testing.T) {
	nobody := func(context.Context, identity.LoginIdentifier) (*identity.ResolvedAccount, error) { return nil, nil }
	service := identitymemory.New(shared.NewEventBus(), nobody, func(context.Context, identity.OtpMessage) {}, identity.DefaultConfig())
	for _, want := range []int{7, 0} {
		added, err := demodata.RegisterCredentials(t.Context(), service)
		if err != nil {
			t.Fatal(err)
		}
		testkit.Equal(t, want, added)
	}

	down := errors.New("database down")
	if _, err := demodata.RegisterCredentials(t.Context(), failing{service, down}); !errors.Is(err, down) {
		t.Error(err)
	}
}

type failing struct {
	identity.Service
	err error
}

func (f failing) RegisterPasswordCredential(context.Context, identity.RegisterPasswordCmd) error {
	return f.err
}
