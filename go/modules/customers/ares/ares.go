// Package ares looks companies up in ARES, the Czech register of economic subjects.
package ares

import (
	"context"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"regexp"
	"strings"
	"time"

	"mpbuilder/modules/customers"
	"mpbuilder/shared"
	"mpbuilder/wire"
)

const (
	DefaultBaseUrl = "https://ares.gov.cz/ekonomicke-subjekty-v-be/rest"
	DefaultTimeout = 5 * time.Second

	maxResponse = 1 << 20
)

// Registry asks ARES on every lookup; wrap it in [customers.CachedRegistry].
type Registry struct {
	BaseUrl string
	Client  *http.Client // its Timeout covers the whole exchange
}

func New() *Registry {
	return &Registry{BaseUrl: DefaultBaseUrl, Client: &http.Client{Timeout: DefaultTimeout}}
}

func (r *Registry) Lookup(ctx context.Context, ico customers.Ico) (customers.RegisteredCompany, error) {
	status, body, err := r.get(ctx, strings.TrimSuffix(r.BaseUrl, "/")+"/ekonomicke-subjekty/"+string(ico))
	if err != nil {
		if ctx.Err() != nil {
			return customers.RegisteredCompany{}, ctx.Err()
		}
		return customers.RegisteredCompany{}, customers.RegistryUnavailable{Detail: describe(err)}
	}
	switch status {
	case http.StatusOK:
		company, err := decode(body)
		if err != nil {
			return company, customers.RegistryUnavailable{Detail: "unexpected ARES response: " + err.Error()}
		}
		return company, nil
	case http.StatusNotFound:
		return customers.RegisteredCompany{}, customers.CompanyNotFound{RegistrationNumber: string(ico)}
	case http.StatusBadRequest:
		return customers.RegisteredCompany{}, customers.InvalidIdentifier{Input: string(ico), Reason: "rejected by ARES"}
	default:
		return customers.RegisteredCompany{}, customers.RegistryUnavailable{Detail: fmt.Sprintf("ARES answered HTTP %d", status)}
	}
}

func (r *Registry) get(ctx context.Context, target string) (int, []byte, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, target, nil)
	if err != nil {
		return 0, nil, err
	}
	req.Header.Set("Accept", "application/json")
	resp, err := r.Client.Do(req)
	if err != nil {
		return 0, nil, err
	}
	defer resp.Body.Close()
	body, err := io.ReadAll(io.LimitReader(resp.Body, maxResponse))
	return resp.StatusCode, body, err
}

func describe(err error) string {
	if t, ok := errors.AsType[interface {
		error
		Timeout() bool
	}](err); ok && t.Timeout() {
		return "ARES did not answer in time"
	}
	if u, ok := errors.AsType[*url.Error](err); ok {
		return u.Err.Error()
	}
	return err.Error()
}

// subject is the part of an ARES EkonomickySubjekt used here.
type subject struct {
	Ico           string  `json:"ico"`
	ObchodniJmeno string  `json:"obchodniJmeno"`
	Dic           *string `json:"dic,omitzero"`
	Sidlo         *seat   `json:"sidlo,omitzero"`
	DatumZaniku   *string `json:"datumZaniku,omitzero"`
}

// seat is an ARES AdresaEkonomickehoSubjektu.
type seat struct {
	KodStatu               *string `json:"kodStatu,omitzero"`
	NazevObce              *string `json:"nazevObce,omitzero"`
	NazevMestskehoObvodu   *string `json:"nazevMestskehoObvodu,omitzero"`
	NazevCastiObce         *string `json:"nazevCastiObce,omitzero"`
	NazevUlice             *string `json:"nazevUlice,omitzero"`
	CisloDomovni           *int    `json:"cisloDomovni,omitzero"`
	CisloOrientacni        *int    `json:"cisloOrientacni,omitzero"`
	CisloOrientacniPismeno *string `json:"cisloOrientacniPismeno,omitzero"`
	Psc                    *int    `json:"psc,omitzero"`
}

var whitespace = regexp.MustCompile(`[ \t\n\v\f\r]+`)

func decode(body []byte) (customers.RegisteredCompany, error) {
	s, err := wire.Decode[subject](body)
	if err != nil {
		return customers.RegisteredCompany{}, err
	}
	ico, err := shared.NewNonEmptyString(s.Ico)
	if err != nil {
		return customers.RegisteredCompany{}, err
	}
	name, err := shared.NewNonEmptyString(whitespace.ReplaceAllString(s.ObchodniJmeno, " "))
	if err != nil {
		return customers.RegisteredCompany{}, err
	}
	company := customers.RegisteredCompany{
		RegistrationNumber: ico,
		LegalName:          name,
		Active:             text(s.DatumZaniku) == "",
	}
	if dic := text(s.Dic); dic != "" {
		company.VatId = shared.Ptr(shared.NonEmptyString(dic))
	}
	if s.Sidlo != nil {
		company.Address = s.Sidlo.address()
	}
	return company, nil
}

// text is the trimmed value, "" when absent.
func text(s *string) string {
	if s == nil {
		return ""
	}
	return strings.TrimSpace(*s)
}

// address is nil when the city, the postal code or anything to name a street by is missing.
func (s *seat) address() *shared.Address {
	city := text(s.NazevObce)
	if city == "" || s.Psc == nil || *s.Psc <= 0 || *s.Psc > 99999 {
		return nil
	}
	// "Praha 4" instead of "Praha"
	if district := text(s.NazevMestskehoObvodu); strings.HasPrefix(district, city+" ") {
		city = district
	}
	// Villages without street names use the name of the village part.
	street := text(s.NazevUlice)
	if street == "" {
		street = text(s.NazevCastiObce)
	}
	if street == "" {
		street = city
	}
	if s.CisloDomovni != nil {
		street += fmt.Sprintf(" %d", *s.CisloDomovni)
		if s.CisloOrientacni != nil {
			street += fmt.Sprintf("/%d%s", *s.CisloOrientacni, text(s.CisloOrientacniPismeno))
		}
	}
	country := strings.ToUpper(text(s.KodStatu))
	if country == "" {
		country = "CZ"
	}
	return &shared.Address{
		Street:      shared.NonEmptyString(street),
		City:        shared.NonEmptyString(city),
		PostalCode:  shared.NonEmptyString(fmt.Sprintf("%05d", *s.Psc)),
		CountryCode: shared.NonEmptyString(country),
	}
}
