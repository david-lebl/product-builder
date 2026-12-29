package customers_test

import (
	"context"
	"errors"
	"testing"
	"time"

	"mpbuilder/modules/customers"
	"mpbuilder/shared"
	"mpbuilder/testkit"
)

func TestIco(t *testing.T) {
	for _, valid := range []string{"27074358", "25596641", " 270 74\v358 ", "00000001"} {
		if _, err := customers.NewIco(valid); err != nil {
			t.Errorf("%q: %v", valid, err)
		}
	}
	for raw, want := range map[string]string{
		"27074359":   "IČO '27074359' has an invalid check digit",
		"2707435":    "IČO must have exactly 8 digits, got '2707435'",
		"CZ27074358": "IČO must have exactly 8 digits, got 'CZ27074358'",
	} {
		if _, err := customers.NewIco(raw); err == nil || err.Error() != want {
			t.Errorf("%q: %v", raw, err)
		}
	}
}

func TestDic(t *testing.T) {
	if dic, err := customers.ValidateDic("cz 27074358"); dic != "CZ27074358" || err != nil {
		t.Error(dic, err)
	}
	for _, raw := range []string{"SK2020123456", "CZ1234567", "CZ12345678901"} {
		_, err := customers.ValidateDic(raw)
		if want := "DIČ must be 'CZ' followed by 8–10 digits, got '" + raw + "'"; err == nil || err.Error() != want {
			t.Errorf("%q: %v", raw, err)
		}
	}
}

func TestParseCompanyQuery(t *testing.T) {
	for _, tc := range []struct {
		input string
		ico   customers.Ico
		err   error
	}{
		{input: " 270 74 358 ", ico: "27074358"},
		{input: "cz27074358", ico: "27074358"},
		{input: "CZ8001011234", err: customers.NotResolvable{Input: "CZ8001011234"}},
		{input: "cz 27074359", err: customers.InvalidIdentifier{
			Input: "cz 27074359", Reason: "IČO '27074359' has an invalid check digit"}},
		{input: "1234", err: customers.InvalidIdentifier{
			Input: "1234", Reason: "IČO must have exactly 8 digits, got '1234'"}},
		{input: "CZ12", err: customers.InvalidIdentifier{
			Input: "CZ12", Reason: "DIČ must be 'CZ' followed by 8–10 digits, got 'CZ12'"}},
	} {
		ico, err := customers.ParseCompanyQuery(tc.input)
		if ico != tc.ico || err != tc.err {
			t.Errorf("%q: %q, %v", tc.input, ico, err)
		}
	}
}

// countingRegistry answers with err, or an active company when err is nil.
type countingRegistry struct {
	calls int
	err   error
}

func (r *countingRegistry) Lookup(_ context.Context, ico customers.Ico) (customers.RegisteredCompany, error) {
	r.calls++
	if r.err != nil {
		return customers.RegisteredCompany{}, r.err
	}
	return customers.RegisteredCompany{RegistrationNumber: shared.NonEmptyString(ico), LegalName: "Found", Active: true}, nil
}

func TestCachedRegistryRemembersDefinitiveAnswersOnly(t *testing.T) {
	for _, tc := range []struct {
		name  string
		err   error
		calls int
	}{
		{"found", nil, 1},
		{"not found", customers.CompanyNotFound{RegistrationNumber: "87654326"}, 1},
		{"outage", customers.RegistryUnavailable{Detail: "down"}, 2},
		{"cancelled", context.Canceled, 2},
	} {
		t.Run(tc.name, func(t *testing.T) {
			underlying := &countingRegistry{err: tc.err}
			registry := customers.CachedRegistry(underlying, time.Hour, 10)
			for range 2 {
				if _, err := registry.Lookup(t.Context(), "87654326"); err != tc.err {
					t.Error(err)
				}
			}
			if underlying.calls != tc.calls {
				t.Errorf("%d calls", underlying.calls)
			}
		})
	}
}

func TestCachedRegistryForgetsAfterTheTtl(t *testing.T) {
	ctx, clock := shared.WithManualClock(t.Context(), shared.MustInstant("2026-01-01T00:00:00Z"))
	underlying := &countingRegistry{}
	registry := customers.CachedRegistry(underlying, time.Hour, 10)
	for i, want := range []int{1, 1, 2} {
		if _, err := registry.Lookup(ctx, "87654326"); err != nil || underlying.calls != want {
			t.Errorf("lookup %d: %d calls, %v", i, underlying.calls, err)
		}
		clock.Advance(30 * time.Minute)
	}
}

func TestCachedRegistryEvictsTheOldestEntry(t *testing.T) {
	ctx, clock := shared.WithManualClock(t.Context(), shared.MustInstant("2026-01-01T00:00:00Z"))
	underlying := &countingRegistry{}
	registry := customers.CachedRegistry(underlying, time.Hour, 2)
	lookup := func(ico customers.Ico, wantCalls int) {
		t.Helper()
		if _, err := registry.Lookup(ctx, ico); err != nil || underlying.calls != wantCalls {
			t.Errorf("%s: %d calls, want %d (%v)", ico, underlying.calls, wantCalls, err)
		}
		clock.Advance(time.Second)
	}
	lookup("9", 1)
	lookup("2", 2)
	lookup("3", 3)
	lookup("2", 3)
	lookup("3", 3)
	lookup("9", 4)
}

func TestFallbackRegistryAsksOnlyForUnknownCompanies(t *testing.T) {
	companies, _ := demoFile[[]customers.RegisteredCompany](t, "company-registry.json")
	outage := customers.RegistryUnavailable{Detail: "down"}
	secondary := &countingRegistry{err: outage}
	registry := customers.FallbackRegistry(customers.FixedRegistry(companies), secondary)

	found, err := customers.LookupCompany(t.Context(), registry, "CZ12345601")
	if err != nil || secondary.calls != 0 {
		t.Error(err, secondary.calls)
	}
	testkit.Equal(t, companies[0], found)
	if _, err := customers.LookupCompany(t.Context(), registry, "27074358"); err != outage {
		t.Error(err)
	}
	reversed := customers.FallbackRegistry(secondary, customers.FixedRegistry(companies))
	if _, err := reversed.Lookup(t.Context(), "12345601"); err != outage {
		t.Errorf("an outage was hidden: %v", err)
	}
	if _, err := customers.FixedRegistry(nil).Lookup(t.Context(), "1"); !errors.Is(err, customers.CompanyNotFound{RegistrationNumber: "1"}) {
		t.Error(err)
	}
}
