package core

import (
	"mpbuilder/modules/pricing"
	"mpbuilder/shared"
	"mpbuilder/wire"
)

// quoteRequest is everything a price depends on.
type quoteRequest struct {
	quoteId   shared.QuoteId
	subject   *pricing.Subject
	book      *priceBook
	load      pricing.DynamicPricingContext
	agreement *pricing.CustomerPriceAgreement // optional
	promo     *pricing.PromoCode              // optional
	promoContext
}

// calculateQuote prices a subject. The order of the steps is part of the business rules: component and order charges,
// volume discount, speed multiplier, setup fees (never discounted or multiplied), minimum order, promo code, tax.
func calculateQuote(r quoteRequest) (*pricing.PriceQuote, error) {
	s := r.subject
	o := newOffer(r.book, s.CategoryId, r.agreement)

	var errs []pricing.Error
	components := make([]pricing.ComponentQuote, len(s.Components))
	for i := range s.Components {
		var problems []pricing.Error
		components[i], problems = o.component(&s.Components[i], s.Quantity)
		errs = append(errs, problems...)
	}
	if len(errs) > 0 {
		return nil, combine(errs)
	}

	method := primaryMethod(s)
	orderCharges := o.orderCharges(s, method)
	var subtotal shared.Money
	for _, c := range components {
		subtotal = subtotal.Add(c.TotalNet())
	}
	for _, l := range orderCharges {
		subtotal = subtotal.Add(l.Total)
	}
	subtotal = subtotal.Rounded()

	volume := o.volumeMultiplier(s, method)
	discountedNet := subtotal.Times(volume).Rounded()
	speedLine, net := speedAdjustment(s.Speed, o.Pricelist, r.load, discountedNet)

	setupFees := o.setupFees(s, method)
	for _, l := range setupFees {
		net = net.Add(l.Total)
	}
	net = net.Rounded()

	var minimumLine *pricing.ChargeLine
	if floor := o.minimumOrderNet(); floor != nil && net.Less(*floor) {
		line := singleLine(pricing.MinimumOrderAdjustment{FloorNet: *floor, CalculatedNet: net}, floor.Sub(net).Rounded())
		minimumLine, net = &line, floor.Rounded()
	}

	var promoLine *pricing.ChargeLine
	if r.promo != nil {
		var err error
		if promoLine, net, err = promoDiscount(r.promo, s.CategoryId, net, o.Currency, r.promoContext); err != nil {
			return nil, err
		}
	}

	rate := o.TaxPolicy.RateFor(s.CategoryId)
	tax := rate.TaxOnNet(net)
	gross := net.Add(tax).Rounded()
	return &pricing.PriceQuote{
		QuoteId:               r.quoteId,
		PricelistId:           o.Id,
		PricelistVersion:      o.Version,
		Currency:              o.Currency,
		Quantity:              s.Quantity,
		VersionCount:          s.VersionCount,
		ComponentQuotes:       components,
		OrderCharges:          orderCharges,
		VariableSubtotalNet:   subtotal,
		VolumeMultiplier:      volume,
		DiscountedSubtotalNet: discountedNet,
		SpeedAdjustment:       speedLine,
		SetupFees:             setupFees,
		MinimumAdjustment:     minimumLine,
		PromoDiscount:         promoLine,
		Tax:                   pricing.TaxSummary{Rate: rate, NetAmount: net, TaxAmount: tax, GrossAmount: gross},
		NetTotal:              net,
		GrossTotal:            gross,
		CalculatedAt:          r.now,
	}, nil
}

// combine returns a single problem as is and wraps several.
func combine(errs []pricing.Error) pricing.Error {
	if len(errs) == 1 {
		return errs[0]
	}
	wrapped := make([]wire.Sum[pricing.Error], len(errs))
	for i, e := range errs {
		wrapped[i] = wire.Of(e)
	}
	return pricing.ValidationFailed{Errors: wrapped}
}
