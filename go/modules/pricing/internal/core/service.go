package core

import (
	"cmp"
	"context"
	"slices"
	"sync"

	"mpbuilder/modules/pricing"
	"mpbuilder/shared"
)

type service struct {
	Repositories
	capacity pricing.Capacity
	bus      *shared.EventBus
	books    sync.Map // shared.Currency → *priceBook of the last pricelist seen
}

func NewService(r Repositories, capacity pricing.Capacity, bus *shared.EventBus) pricing.Service {
	return &service{Repositories: r, capacity: capacity, bus: bus}
}

func (s *service) Quote(ctx context.Context, cmd pricing.PriceQuoteCmd) (*pricing.PriceQuote, error) {
	r := quoteRequest{quoteId: cmd.QuoteId, subject: &cmd.Subject}
	r.promoContext = promoContext{shared.Now(ctx), cmd.CustomerId, cmd.CustomerSegment}
	var err error
	if r.book, r.load, err = s.activePrices(ctx, cmd.Currency); err != nil {
		return nil, err
	}
	if r.agreement, err = s.agreement(ctx, cmd); err != nil {
		return nil, err
	}
	if cmd.PromoCode != nil {
		if r.promo, err = s.promoByCode(ctx, *cmd.PromoCode); err != nil {
			return nil, err
		}
	}
	q, err := calculateQuote(r)
	if err != nil {
		return nil, err
	}
	s.bus.Publish(ctx, pricing.QuoteIssued{
		QuoteId:     q.QuoteId,
		PricelistId: q.PricelistId,
		Currency:    q.Currency,
		NetTotal:    q.NetTotal,
		GrossTotal:  q.GrossTotal,
		At:          r.now,
	})
	return q, nil
}

func (s *service) AnalyzeMargin(ctx context.Context, cmd pricing.PriceQuoteCmd, lowMarginThreshold shared.Percentage) (*pricing.MarginAnalysis, error) {
	q, err := s.Quote(ctx, cmd)
	if err != nil {
		return nil, err
	}
	costs, err := s.CostSheets.FindActive(ctx, cmd.Currency)
	if err != nil {
		return nil, err
	}
	if costs == nil {
		return nil, pricing.PricelistNotFound{Currency: cmd.Currency}
	}
	return analyzeMargin(&cmd.Subject, q, costs, lowMarginThreshold)
}

func (s *service) EvaluatePromoCode(ctx context.Context, cmd pricing.EvaluatePromoCmd) (*pricing.PromoEvaluation, error) {
	pc := promoContext{shared.Now(ctx), cmd.CustomerId, cmd.CustomerSegment}
	promo, err := s.promoByCode(ctx, cmd.Code)
	if err != nil {
		return nil, err
	}
	return evaluatePromo(promo, cmd.CategoryIds, cmd.OrderNetTotal, cmd.Currency, pc)
}

func (s *service) RedeemPromoCode(ctx context.Context, id shared.DiscountCodeId) error {
	return s.PromoCodes.IncrementUsage(ctx, id)
}

func (s *service) SpeedMultipliers(ctx context.Context, currency shared.Currency) ([]pricing.SpeedMultiplierSummary, error) {
	book, load, err := s.activePrices(ctx, currency)
	if err != nil {
		return nil, err
	}
	summaries := make([]pricing.SpeedMultiplierSummary, len(shared.ManufacturingSpeeds))
	for i, speed := range shared.ManufacturingSpeeds {
		summaries[i] = speedMultiplier(speed, book.Pricelist, load)
	}
	return summaries, nil
}

func (s *service) activePrices(ctx context.Context, currency shared.Currency) (*priceBook, pricing.DynamicPricingContext, error) {
	p, err := s.Pricelists.FindActive(ctx, currency)
	if err == nil && p == nil {
		err = pricing.PricelistNotFound{Currency: currency}
	}
	if err != nil {
		return nil, pricing.DynamicPricingContext{}, err
	}
	load, err := s.capacity(ctx)
	return s.book(p), load, err
}

// book indexes a pricelist once: a saved pricelist is always a new pointer.
func (s *service) book(p *pricing.Pricelist) *priceBook {
	if b, ok := s.books.Load(p.Currency); ok && b.(*priceBook).Pricelist == p {
		return b.(*priceBook)
	}
	b := newPriceBook(p)
	s.books.Store(p.Currency, b)
	return b
}

// agreement prefers the customer's own agreement to that of the tier.
func (s *service) agreement(ctx context.Context, cmd pricing.PriceQuoteCmd) (*pricing.CustomerPriceAgreement, error) {
	if cmd.CustomerId != nil {
		target := pricing.AgreementTarget{V: pricing.SpecificCustomer{CustomerId: *cmd.CustomerId}}
		if a, err := s.Agreements.Find(ctx, target, cmd.Currency); a != nil || err != nil {
			return a, err
		}
	}
	if cmd.CustomerTier != nil {
		return s.Agreements.Find(ctx, pricing.AgreementTarget{V: pricing.TierDefault{Tier: *cmd.CustomerTier}}, cmd.Currency)
	}
	return nil, nil
}

func (s *service) promoByCode(ctx context.Context, code string) (*pricing.PromoCode, error) {
	promo, err := s.PromoCodes.FindByCode(ctx, code)
	if err == nil && promo == nil {
		err = pricing.PromoCodeNotFound{Code: code}
	}
	return promo, err
}

func (s *service) ListPricelists(ctx context.Context) ([]*pricing.Pricelist, error) {
	all, err := s.Pricelists.ListAll(ctx)
	return slices.SortedStableFunc(slices.Values(all), func(a, b *pricing.Pricelist) int {
		return cmp.Compare(a.Currency, b.Currency)
	}), err
}

func (s *service) SavePricelist(ctx context.Context, p *pricing.Pricelist) (*pricing.Pricelist, error) {
	return p, s.Pricelists.Save(ctx, p)
}

func (s *service) ListAgreements(ctx context.Context) ([]*pricing.CustomerPriceAgreement, error) {
	return s.Agreements.ListAll(ctx)
}

func (s *service) SaveAgreement(ctx context.Context, a *pricing.CustomerPriceAgreement) (*pricing.CustomerPriceAgreement, error) {
	return a, s.Agreements.Save(ctx, a)
}

func (s *service) DeleteAgreement(ctx context.Context, target pricing.AgreementTarget, currency shared.Currency) error {
	return s.Agreements.Delete(ctx, target, currency)
}

func (s *service) ListPromoCodes(ctx context.Context) ([]pricing.PromoCode, error) {
	all, err := s.PromoCodes.ListAll(ctx)
	return slices.SortedStableFunc(slices.Values(all), func(a, b pricing.PromoCode) int {
		return cmp.Or(b.CreatedAt.Compare(a.CreatedAt), cmp.Compare(a.Code, b.Code))
	}), err
}

func (s *service) SavePromoCode(ctx context.Context, promo pricing.PromoCode) (pricing.PromoCode, error) {
	if promo.CreatedAt.IsZero() || promo.CreatedAt.Equal(pricing.Epoch) {
		existing, err := s.PromoCodes.FindById(ctx, promo.Id)
		if err != nil {
			return pricing.PromoCode{}, err
		}
		promo.CreatedAt = shared.Now(ctx)
		if existing != nil {
			promo.CreatedAt = existing.CreatedAt
		}
	}
	return promo, s.PromoCodes.Save(ctx, promo)
}

func (s *service) SetPromoCodeActive(ctx context.Context, id shared.DiscountCodeId, active bool) (pricing.PromoCode, error) {
	existing, err := s.PromoCodes.FindById(ctx, id)
	if err != nil {
		return pricing.PromoCode{}, err
	}
	if existing == nil {
		return pricing.PromoCode{}, pricing.PromoCodeNotFound{Code: string(id)}
	}
	updated := *existing
	updated.IsActive = active
	return updated, s.PromoCodes.Save(ctx, updated)
}

func (s *service) DeletePromoCode(ctx context.Context, id shared.DiscountCodeId) error {
	return s.PromoCodes.Delete(ctx, id)
}

func (s *service) ListCostSheets(ctx context.Context) ([]*pricing.ProductionCostSheet, error) {
	all, err := s.CostSheets.ListAll(ctx)
	return slices.SortedStableFunc(slices.Values(all), func(a, b *pricing.ProductionCostSheet) int {
		return cmp.Compare(a.Currency, b.Currency)
	}), err
}

func (s *service) SaveCostSheet(ctx context.Context, sheet *pricing.ProductionCostSheet) (*pricing.ProductionCostSheet, error) {
	return sheet, s.CostSheets.Save(ctx, sheet)
}
