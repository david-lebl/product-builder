// Package memory keeps the pricing data in process memory (demo and showcase servers, tests).
package memory

import (
	"context"
	"maps"
	"slices"
	"sync"

	"mpbuilder/modules/pricing"
	"mpbuilder/modules/pricing/internal/core"
	"mpbuilder/shared"
)

// New is a pricing service starting with data.
func New(bus *shared.EventBus, capacity pricing.Capacity, data pricing.MasterData) pricing.Service {
	return core.NewService(Repositories(data), capacity, bus)
}

func Repositories(data pricing.MasterData) core.Repositories {
	promos := &promoCodes{byCode: map[string]pricing.PromoCode{}}
	for _, p := range data.PromoCodes {
		promos.byCode[core.NormalizeCode(string(p.Code))] = p
	}
	return core.Repositories{
		Pricelists: newCurrencyDocs(data.Pricelists, func(p *pricing.Pricelist) shared.Currency { return p.Currency }),
		Agreements: &agreements{all: slices.Clone(data.Agreements)},
		PromoCodes: promos,
		CostSheets: newCurrencyDocs(data.CostSheets, func(s *pricing.ProductionCostSheet) shared.Currency { return s.Currency }),
	}
}

// currencyDocs holds one document per currency.
type currencyDocs[D any] struct {
	currency func(*D) shared.Currency
	mu       sync.RWMutex
	docs     map[shared.Currency]*D
}

func newCurrencyDocs[D any](docs []*D, currency func(*D) shared.Currency) *currencyDocs[D] {
	r := &currencyDocs[D]{currency: currency, docs: map[shared.Currency]*D{}}
	for _, d := range docs {
		r.docs[currency(d)] = d
	}
	return r
}

func (r *currencyDocs[D]) FindActive(_ context.Context, currency shared.Currency) (*D, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	return r.docs[currency], nil
}

func (r *currencyDocs[D]) ListAll(context.Context) ([]*D, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	return slices.Collect(maps.Values(r.docs)), nil
}

func (r *currencyDocs[D]) Save(_ context.Context, doc *D) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.docs[r.currency(doc)] = doc
	return nil
}

// agreements replaces its slice on every write, so readers keep the slice they got.
type agreements struct {
	mu  sync.RWMutex
	all []*pricing.CustomerPriceAgreement
}

func (r *agreements) Find(ctx context.Context, target pricing.AgreementTarget, currency shared.Currency) (*pricing.CustomerPriceAgreement, error) {
	all, _ := r.ListAll(ctx) // never fails
	for _, a := range all {
		if a.Currency == currency && a.Target == target {
			return a, nil
		}
	}
	return nil, nil
}

func (r *agreements) ListAll(context.Context) ([]*pricing.CustomerPriceAgreement, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	return r.all, nil
}

func (r *agreements) Save(_ context.Context, a *pricing.CustomerPriceAgreement) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.all = append(r.without(a.Target, a.Currency), a)
	return nil
}

func (r *agreements) Delete(_ context.Context, target pricing.AgreementTarget, currency shared.Currency) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.all = r.without(target, currency)
	return nil
}

func (r *agreements) without(target pricing.AgreementTarget, currency shared.Currency) []*pricing.CustomerPriceAgreement {
	kept := make([]*pricing.CustomerPriceAgreement, 0, len(r.all)+1)
	for _, a := range r.all {
		if a.Target != target || a.Currency != currency {
			kept = append(kept, a)
		}
	}
	return kept
}

type promoCodes struct {
	mu     sync.RWMutex
	byCode map[string]pricing.PromoCode // by normalized code
}

func (r *promoCodes) FindByCode(_ context.Context, code string) (*pricing.PromoCode, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	if p, ok := r.byCode[core.NormalizeCode(code)]; ok {
		return &p, nil
	}
	return nil, nil
}

func (r *promoCodes) FindById(_ context.Context, id shared.DiscountCodeId) (*pricing.PromoCode, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	for _, p := range r.byCode {
		if p.Id == id {
			return &p, nil
		}
	}
	return nil, nil
}

func (r *promoCodes) ListAll(context.Context) ([]pricing.PromoCode, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	return slices.Collect(maps.Values(r.byCode)), nil
}

func (r *promoCodes) Save(_ context.Context, promo pricing.PromoCode) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.delete(promo.Id)
	r.byCode[core.NormalizeCode(string(promo.Code))] = promo
	return nil
}

func (r *promoCodes) Delete(_ context.Context, id shared.DiscountCodeId) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.delete(id)
	return nil
}

func (r *promoCodes) delete(id shared.DiscountCodeId) {
	maps.DeleteFunc(r.byCode, func(_ string, p pricing.PromoCode) bool { return p.Id == id })
}

func (r *promoCodes) IncrementUsage(_ context.Context, id shared.DiscountCodeId) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	for code, p := range r.byCode {
		if p.Id == id {
			p.Constraints.CurrentUses++
			r.byCode[code] = p
		}
	}
	return nil
}
