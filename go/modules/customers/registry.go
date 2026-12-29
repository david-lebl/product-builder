package customers

import (
	"cmp"
	"context"
	"errors"
	"maps"
	"slices"
	"strings"
	"sync"
	"time"

	"mpbuilder/shared"
)

// RegisteredCompany is an entry of a public business registry (ARES in the Czech Republic). It pre-fills forms and is
// never a condition for registration or checkout.
type RegisteredCompany struct {
	RegistrationNumber shared.NonEmptyString `json:"registrationNumber"`
	LegalName          shared.NonEmptyString `json:"legalName"`
	// VatId is set for registered VAT payers.
	VatId *shared.NonEmptyString `json:"vatId,omitzero"`
	// Address is the registered seat, or nil when the registry has no structured address.
	Address *shared.Address `json:"address,omitzero"`
	// Active is false for a dissolved company, which is still found so a form can warn.
	Active bool `json:"active"`
}

// CompanyRegistry finds companies by IČO. Failures are [CompanyLookupError]s, except when ctx ends.
type CompanyRegistry interface {
	Lookup(ctx context.Context, ico Ico) (RegisteredCompany, error)
}

// ParseCompanyQuery accepts an IČO (27074358) or the DIČ of a legal entity (CZ27074358).
func ParseCompanyQuery(input string) (Ico, error) {
	s := CompactCompanyId(input)
	if strings.HasPrefix(s, "CZ") {
		dic, err := ValidateDic(s)
		if err != nil {
			return "", InvalidIdentifier{input, err.Error()}
		}
		s = dic[2:]
		if len(s) > 8 {
			return "", NotResolvable{dic}
		}
	}
	ico, err := NewIco(s)
	if err != nil {
		return "", InvalidIdentifier{input, err.Error()}
	}
	return ico, nil
}

// LookupCompany finds a company by an IČO or DIČ typed by a user.
func LookupCompany(ctx context.Context, registry CompanyRegistry, input string) (RegisteredCompany, error) {
	ico, err := ParseCompanyQuery(input)
	if err != nil {
		return RegisteredCompany{}, err
	}
	return registry.Lookup(ctx, ico)
}

type fixedRegistry map[Ico]RegisteredCompany

// FixedRegistry knows the given companies only (tests, offline demo).
func FixedRegistry(companies []RegisteredCompany) CompanyRegistry {
	r := fixedRegistry{}
	for _, c := range companies {
		r[Ico(c.RegistrationNumber)] = c
	}
	return r
}

func (r fixedRegistry) Lookup(_ context.Context, ico Ico) (RegisteredCompany, error) {
	if c, ok := r[ico]; ok {
		return c, nil
	}
	return RegisteredCompany{}, CompanyNotFound{string(ico)}
}

type fallbackRegistry struct{ primary, secondary CompanyRegistry }

// FallbackRegistry asks secondary for the companies primary does not know.
func FallbackRegistry(primary, secondary CompanyRegistry) CompanyRegistry {
	return fallbackRegistry{primary, secondary}
}

func (r fallbackRegistry) Lookup(ctx context.Context, ico Ico) (RegisteredCompany, error) {
	c, err := r.primary.Lookup(ctx, ico)
	if _, unknown := errors.AsType[CompanyNotFound](err); unknown {
		return r.secondary.Lookup(ctx, ico)
	}
	return c, err
}

const (
	DefaultRegistryCacheTtl  = 6 * time.Hour
	DefaultRegistryCacheSize = 1000
)

type cachedRegistry struct {
	underlying CompanyRegistry
	ttl        time.Duration
	maxEntries int

	mu      sync.Mutex
	entries map[Ico]registryAnswer
}

type registryAnswer struct {
	at      shared.Instant
	company RegisteredCompany
	err     error
}

// CachedRegistry remembers answers, including "not found", for ttl. Outages are not remembered. When maxEntries are
// held, the oldest makes room.
func CachedRegistry(underlying CompanyRegistry, ttl time.Duration, maxEntries int) CompanyRegistry {
	return &cachedRegistry{underlying: underlying, ttl: ttl, maxEntries: maxEntries, entries: map[Ico]registryAnswer{}}
}

func (r *cachedRegistry) Lookup(ctx context.Context, ico Ico) (RegisteredCompany, error) {
	now := shared.Now(ctx)
	if a, ok := r.cached(ico, now); ok {
		return a.company, a.err
	}
	company, err := r.underlying.Lookup(ctx, ico)
	if definitive(err) {
		r.store(ico, registryAnswer{now, company, err})
	}
	return company, err
}

func definitive(err error) bool {
	if err == nil {
		return true
	}
	typed, ok := errors.AsType[CompanyLookupError](err)
	if !ok {
		return false
	}
	_, outage := typed.(RegistryUnavailable)
	return !outage
}

func (r *cachedRegistry) fresh(a registryAnswer, now shared.Instant) bool {
	return now.Before(a.at.Plus(r.ttl))
}

func (r *cachedRegistry) cached(ico Ico, now shared.Instant) (registryAnswer, bool) {
	r.mu.Lock()
	defer r.mu.Unlock()
	a, ok := r.entries[ico]
	return a, ok && r.fresh(a, now)
}

func (r *cachedRegistry) store(ico Ico, answer registryAnswer) {
	r.mu.Lock()
	defer r.mu.Unlock()
	maps.DeleteFunc(r.entries, func(_ Ico, a registryAnswer) bool { return !r.fresh(a, answer.at) })
	if surplus := len(r.entries) - r.maxEntries + 1; surplus > 0 {
		oldest := slices.SortedFunc(maps.Keys(r.entries), func(a, b Ico) int {
			return cmp.Or(r.entries[a].at.Compare(r.entries[b].at), cmp.Compare(a, b))
		})
		for _, old := range oldest[:min(surplus, len(oldest))] {
			delete(r.entries, old)
		}
	}
	r.entries[ico] = answer
}
