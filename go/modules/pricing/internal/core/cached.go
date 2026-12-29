package core

import (
	"context"

	"mpbuilder/modules/pricing"
	"mpbuilder/shared"
)

// Cached keeps the pricelists, agreements and cost sheets of r in memory, so a quote does not read and decode them
// again. Every write through it drops the copy, even a failed one, whose outcome is unknown.
//
// The copies are per process: all writes must go through this process. Promo codes are not cached, because their usage
// counters change with every redemption.
func Cached(r Repositories) Repositories {
	return Repositories{
		Pricelists: cachedDocuments(r.Pricelists, func(p *pricing.Pricelist) shared.Currency { return p.Currency }),
		Agreements: &cachedAgreements{r.Agreements, shared.NewCached(r.Agreements.ListAll)},
		PromoCodes: r.PromoCodes,
		CostSheets: cachedDocuments(r.CostSheets, func(s *pricing.ProductionCostSheet) shared.Currency { return s.Currency }),
	}
}

type cachedDocs[D any] struct {
	stored   DocumentRepository[D]
	currency func(*D) shared.Currency
	all      *shared.Cached[[]*D]
}

func cachedDocuments[D any](stored DocumentRepository[D], currency func(*D) shared.Currency) *cachedDocs[D] {
	return &cachedDocs[D]{stored, currency, shared.NewCached(stored.ListAll)}
}

func (c *cachedDocs[D]) FindActive(ctx context.Context, currency shared.Currency) (*D, error) {
	all, err := c.all.Get(ctx)
	if err != nil {
		return nil, err
	}
	for _, d := range all {
		if c.currency(d) == currency {
			return d, nil
		}
	}
	return nil, nil
}

func (c *cachedDocs[D]) ListAll(ctx context.Context) ([]*D, error) { return c.all.Get(ctx) }

func (c *cachedDocs[D]) Save(ctx context.Context, doc *D) error {
	defer c.all.Invalidate()
	return c.stored.Save(ctx, doc)
}

type cachedAgreements struct {
	stored AgreementRepository
	all    *shared.Cached[[]*pricing.CustomerPriceAgreement]
}

func (c *cachedAgreements) Find(ctx context.Context, target pricing.AgreementTarget, currency shared.Currency) (*pricing.CustomerPriceAgreement, error) {
	all, err := c.all.Get(ctx)
	if err != nil {
		return nil, err
	}
	for _, a := range all {
		if a.Currency == currency && a.Target == target {
			return a, nil
		}
	}
	return nil, nil
}

func (c *cachedAgreements) ListAll(ctx context.Context) ([]*pricing.CustomerPriceAgreement, error) {
	return c.all.Get(ctx)
}

func (c *cachedAgreements) Save(ctx context.Context, a *pricing.CustomerPriceAgreement) error {
	defer c.all.Invalidate()
	return c.stored.Save(ctx, a)
}

func (c *cachedAgreements) Delete(ctx context.Context, target pricing.AgreementTarget, currency shared.Currency) error {
	defer c.all.Invalidate()
	return c.stored.Delete(ctx, target, currency)
}
