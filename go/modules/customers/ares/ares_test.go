package ares

import (
	"context"
	"errors"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"mpbuilder/modules/customers"
	"mpbuilder/shared"
	"mpbuilder/testkit"
)

// A trimmed real answer; the unknown fields are there on purpose.
const pragueCompany = `{"ico":"27074358","obchodniJmeno":"Asseco Central Europe, a.s.",
	"sidlo":{"kodStatu":"CZ","nazevStatu":"Česká republika","kodKraje":19,"nazevKraje":"Hlavní město Praha",
	  "nazevObce":"Praha","nazevMestskehoObvodu":"Praha 4","nazevMestskeCastiObvodu":"Praha 4","nazevUlice":"Budějovická",
	  "cisloDomovni":778,"nazevCastiObce":"Michle","cisloOrientacni":3,"cisloOrientacniPismeno":"a","psc":14000,
	  "textovaAdresa":"Budějovická 778/3a, Michle, 14000 Praha 4","standardizaceAdresy":true,"typCisloDomovni":1},
	"pravniForma":"121","financniUrad":"004","datumVzniku":"2003-08-06","dic":"CZ27074358","icoId":"27074358",
	"czNace":["62"],"seznamRegistraci":{"stavZdrojeDph":"AKTIVNI"}}`

const dissolvedVillageCompany = `{"ico":"11009900","obchodniJmeno":"Statek   Dolní Lhota s.r.o.","datumZaniku":"2024-01-31",
	"sidlo":{"kodStatu":"CZ","nazevObce":"Dolní Lhota","nazevCastiObce":"Horní Lhota","cisloDomovni":12,"psc":7901}}`

func registry(t *testing.T, h http.HandlerFunc) *Registry {
	server := httptest.NewServer(h)
	t.Cleanup(server.Close)
	r := New()
	r.BaseUrl = server.URL + "/rest/"
	return r
}

func answering(t *testing.T, status int, body string) *Registry {
	return registry(t, func(w http.ResponseWriter, _ *http.Request) {
		w.WriteHeader(status)
		_, _ = w.Write([]byte(body))
	})
}

func TestLookup(t *testing.T) {
	r := registry(t, func(w http.ResponseWriter, req *http.Request) {
		if req.Method != http.MethodGet || req.URL.Path != "/rest/ekonomicke-subjekty/27074358" || req.Header.Get("Accept") != "application/json" {
			t.Errorf("%s %s %v", req.Method, req.URL, req.Header)
		}
		_, _ = w.Write([]byte(pragueCompany))
	})
	want := customers.RegisteredCompany{
		RegistrationNumber: "27074358",
		LegalName:          "Asseco Central Europe, a.s.",
		VatId:              shared.Ptr(shared.NonEmptyString("CZ27074358")),
		Address:            &shared.Address{Street: "Budějovická 778/3a", City: "Praha 4", PostalCode: "14000", CountryCode: "CZ"},
		Active:             true,
	}
	for _, input := range []string{" 270 74 358 ", "cz27074358"} {
		found, err := customers.LookupCompany(t.Context(), r, input)
		if err != nil {
			t.Fatal(err)
		}
		testkit.Equal(t, want, found)
	}
}

func TestDissolvedCompanyInAVillage(t *testing.T) {
	found, err := answering(t, 200, dissolvedVillageCompany).Lookup(t.Context(), "11009900")
	if err != nil {
		t.Fatal(err)
	}
	testkit.Equal(t, customers.RegisteredCompany{
		RegistrationNumber: "11009900",
		LegalName:          "Statek Dolní Lhota s.r.o.",
		Address:            &shared.Address{Street: "Horní Lhota 12", City: "Dolní Lhota", PostalCode: "07901", CountryCode: "CZ"},
	}, found)
}

func TestSeats(t *testing.T) {
	for _, tc := range []struct{ name, seat, want string }{
		{"street without number", `{"nazevObce":"Brno","nazevUlice":"Dlouhá","psc":60200}`, "Dlouhá|Brno|60200|CZ"},
		{"only the town", `{"nazevObce":"Lhota","cisloDomovni":5,"psc":100,"kodStatu":"sk"}`, "Lhota 5|Lhota|00100|SK"},
		{"district named after another town", `{"nazevObce":"Brno","nazevMestskehoObvodu":"Brnosever 1","nazevUlice":"D","psc":60200}`, "D|Brno|60200|CZ"},
		{"no town", `{"nazevUlice":"Dlouhá","psc":60200}`, ""},
		{"no postal code", `{"nazevObce":"Brno","nazevUlice":"Dlouhá"}`, ""},
		{"postal code out of range", `{"nazevObce":"Brno","psc":100000}`, ""},
	} {
		company, err := decode([]byte(`{"ico":"1","obchodniJmeno":"X","dic":" ","sidlo":` + tc.seat + `}`))
		if err != nil {
			t.Errorf("%s: %v", tc.name, err)
			continue
		}
		got := ""
		if a := company.Address; a != nil {
			got = strings.Join([]string{string(a.Street), string(a.City), string(a.PostalCode), string(a.CountryCode)}, "|")
		}
		if got != tc.want || company.VatId != nil || !company.Active {
			t.Errorf("%s: %q, %+v", tc.name, got, company)
		}
	}
}

func TestRefusalsAndOutages(t *testing.T) {
	for _, tc := range []struct {
		status int
		body   string
		want   error
	}{
		{404, "{}", customers.CompanyNotFound{RegistrationNumber: "87654326"}},
		{400, "{}", customers.InvalidIdentifier{Input: "87654326", Reason: "rejected by ARES"}},
		{500, "oops", customers.RegistryUnavailable{Detail: "ARES answered HTTP 500"}},
		{204, "", customers.RegistryUnavailable{Detail: "ARES answered HTTP 204"}},
	} {
		if _, err := answering(t, tc.status, tc.body).Lookup(t.Context(), "87654326"); err != tc.want {
			t.Errorf("HTTP %d: %v", tc.status, err)
		}
	}
	for _, body := range []string{"<html>", `{"ico":"87654326"}`, `{"ico":" ","obchodniJmeno":"X"}`} {
		_, err := answering(t, 200, body).Lookup(t.Context(), "87654326")
		outage, ok := errors.AsType[customers.RegistryUnavailable](err)
		if !ok || !strings.HasPrefix(outage.Detail, "unexpected ARES response: ") {
			t.Errorf("%s: %v", body, err)
		}
	}
}

func TestUnreachableServer(t *testing.T) {
	server := httptest.NewServer(http.NotFoundHandler())
	server.Close()
	r := New()
	r.BaseUrl = server.URL
	_, err := r.Lookup(t.Context(), "27074358")
	outage, ok := errors.AsType[customers.RegistryUnavailable](err)
	if !ok || !strings.Contains(outage.Detail, "refused") {
		t.Error(err)
	}
}

func TestSlowServer(t *testing.T) {
	done := make(chan struct{})
	r := registry(t, func(http.ResponseWriter, *http.Request) { <-done })
	defer close(done)
	r.Client.Timeout = 20 * time.Millisecond
	if _, err := r.Lookup(t.Context(), "27074358"); err != (customers.RegistryUnavailable{Detail: "ARES did not answer in time"}) {
		t.Error(err)
	}
	r.Client.Timeout = 0
	ctx, cancel := context.WithCancel(t.Context())
	cancel()
	if _, err := r.Lookup(ctx, "27074358"); err != context.Canceled {
		t.Errorf("a cancelled request: %v", err)
	}
}
