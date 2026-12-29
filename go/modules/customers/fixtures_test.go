package customers_test

import (
	"os"
	"testing"

	"mpbuilder/modules/customers"
	"mpbuilder/testkit"
	"mpbuilder/wire"
)

func TestFixtures(t *testing.T) {
	testkit.RoundTrips(t, "customers", map[string]testkit.Codec{
		"AccountNote":                testkit.Of[customers.AccountNote](),
		"CompanyLookupError":         testkit.Of[wire.Sum[customers.CompanyLookupError]](),
		"CompanyProfile":             testkit.Of[customers.CompanyProfile](),
		"ContactPerson":              testkit.Of[customers.ContactPerson](),
		"CustomerActor":              testkit.Of[customers.Actor](),
		"CustomerAuditEntry":         testkit.Of[customers.AuditEntry](),
		"CustomerError":              testkit.Of[wire.Sum[customers.Error]](),
		"CustomerFilter":             testkit.Of[customers.Filter](),
		"CustomerIdentifier":         testkit.Of[customers.Identifier](),
		"CustomerStatus":             testkit.Of[customers.Status](),
		"CustomerView":               testkit.Of[customers.View](),
		"PaymentTerms":               testkit.Of[customers.PaymentTerms](),
		"RegisterCustomerCmd":        testkit.Of[customers.RegisterCmd](),
		"RegisteredCompany":          testkit.Of[customers.RegisteredCompany](),
		"UpdateCustomerAddressesCmd": testkit.Of[customers.UpdateAddressesCmd](),
		"UpdateCustomerProfileCmd":   testkit.Of[customers.UpdateProfileCmd](),
	})
}

func TestErrorMessages(t *testing.T) {
	testkit.Messages[customers.Error](t, "customers/CustomerError.messages.json")
	testkit.Messages[customers.CompanyLookupError](t, "customers/CompanyLookupError.messages.json")
}

func demoFile[T any](t *testing.T, name string) (T, []byte) {
	t.Helper()
	b, err := os.ReadFile("../../demodata/data/" + name)
	if err != nil {
		t.Fatal(err)
	}
	v, err := wire.Decode[T](b)
	if err != nil {
		t.Fatalf("%s: %v", name, err)
	}
	return v, b
}

func TestDemoDataRoundTrips(t *testing.T) {
	stored, storedJSON := demoFile[[]*customers.View](t, "customers.json")
	testkit.EqualJSON(t, "customers.json", storedJSON, testkit.Encode(t, stored))
	views, _ := demoFile[[]*customers.View](t, "customer-views.json")
	testkit.Equal(t, views, stored)
	for _, name := range []string{"company-registry.json", "company-registry-prospects.json"} {
		companies, b := demoFile[[]customers.RegisteredCompany](t, name)
		testkit.EqualJSON(t, name, b, testkit.Encode(t, companies))
	}
}

const requiredProfileFields = `"id":"c-1","contact":{"firstName":"A","lastName":"B","email":"a@b.cz"},
	"billingAddress":{"street":"A 1","city":"Praha","postalCode":"11000","countryCode":"CZ"}`

func TestAnOmittedActorIsTheSystem(t *testing.T) {
	profile, err := wire.Decode[customers.UpdateProfileCmd]([]byte("{" + requiredProfileFields + "}"))
	if err != nil {
		t.Fatal(err)
	}
	testkit.Equal(t, customers.SystemActor, profile.Actor)
	addresses, err := wire.Decode[customers.UpdateAddressesCmd]([]byte(`{"id":"c-1",
		"billingAddress":{"street":"A 1","city":"Praha","postalCode":"11000","countryCode":"CZ"}}`))
	if err != nil {
		t.Fatal(err)
	}
	testkit.Equal(t, customers.SystemActor, addresses.Actor)
}

func TestAnOmittedListDiffersFromAnEmptyOne(t *testing.T) {
	absent, err := wire.Decode[customers.UpdateProfileCmd]([]byte("{" + requiredProfileFields + "}"))
	if err != nil || absent.AdditionalContacts != nil || absent.ShippingAddresses != nil {
		t.Errorf("%+v, %v", absent, err)
	}
	empty, err := wire.Decode[customers.UpdateProfileCmd]([]byte("{" + requiredProfileFields + `,"additionalContacts":[],"shippingAddresses":[]}`))
	if err != nil || empty.AdditionalContacts == nil || empty.ShippingAddresses == nil {
		t.Errorf("%+v, %v", empty, err)
	}
}

func TestMalformedValuesAreRefused(t *testing.T) {
	if _, err := wire.Decode[customers.PaymentTerms]([]byte(`"PrepaidOnly"`)); err == nil {
		t.Error("a bare case name was accepted")
	}
	if _, err := wire.Decode[customers.Status]([]byte(`"Frozen"`)); err == nil {
		t.Error("an unknown status was accepted")
	}
}
