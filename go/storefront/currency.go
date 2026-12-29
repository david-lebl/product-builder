package storefront

import (
	"context"

	"mpbuilder/modules/pricing"
	"mpbuilder/shared"
)

var czkPerEur = shared.MustDec("25.00")

func exchangeRate(from, to shared.Currency) (shared.Decimal, error) {
	switch {
	case from == to:
		return shared.One, nil
	case from == shared.CZK && to == shared.EUR:
		return shared.One.Div(czkPerEur), nil
	case from == shared.EUR && to == shared.CZK:
		return czkPerEur, nil
	}
	return shared.Decimal{}, UnsupportedCurrencyConversion{from, to}
}

func (f *Facade) GetExchangeRate(_ context.Context, from, to shared.Currency) (ExchangeRateQuote, error) {
	rate, err := exchangeRate(from, to)
	return ExchangeRateQuote{from, to, rate}, err
}

// pricedIn is the currency of the pricelist behind prices in c. Euro prices are converted from the CZK pricelist.
func pricedIn(c shared.Currency) shared.Currency {
	if c == shared.EUR {
		return shared.CZK
	}
	return c
}

type converter struct {
	to   shared.Currency
	rate shared.Decimal
}

func (c converter) money(m shared.Money) shared.Money { return m.Times(c.rate).Rounded() }

func (c converter) line(l pricing.ChargeLine) pricing.ChargeLine {
	l.UnitPrice, l.Total = c.money(l.UnitPrice), c.money(l.Total)
	return l
}

func (c converter) optional(l *pricing.ChargeLine) *pricing.ChargeLine {
	if l == nil {
		return nil
	}
	return shared.Ptr(c.line(*l))
}

func (c converter) lines(ls []pricing.ChargeLine) []pricing.ChargeLine {
	out := make([]pricing.ChargeLine, len(ls))
	for i, l := range ls {
		out[i] = c.line(l)
	}
	return out
}

// quote computes the tax anew from the converted net total, so that the converted totals add up.
func (c converter) quote(q *pricing.PriceQuote) *pricing.PriceQuote {
	if q == nil {
		return nil
	}
	out := *q
	out.Currency = c.to
	out.ComponentQuotes = make([]pricing.ComponentQuote, len(q.ComponentQuotes))
	for i, cq := range q.ComponentQuotes {
		cq.MaterialLine = c.line(cq.MaterialLine)
		cq.CuttingLine = c.optional(cq.CuttingLine)
		cq.InkLine = c.optional(cq.InkLine)
		cq.FinishLines = c.lines(cq.FinishLines)
		out.ComponentQuotes[i] = cq
	}
	out.OrderCharges = c.lines(q.OrderCharges)
	out.VariableSubtotalNet = c.money(q.VariableSubtotalNet)
	out.DiscountedSubtotalNet = c.money(q.DiscountedSubtotalNet)
	out.SpeedAdjustment = c.optional(q.SpeedAdjustment)
	out.SetupFees = c.lines(q.SetupFees)
	out.MinimumAdjustment = c.optional(q.MinimumAdjustment)
	out.PromoDiscount = c.optional(q.PromoDiscount)
	out.NetTotal = c.money(q.NetTotal)
	tax := q.Tax.Rate.TaxOnNet(out.NetTotal)
	out.GrossTotal = out.NetTotal.Add(tax).Rounded()
	out.Tax = pricing.TaxSummary{Rate: q.Tax.Rate, NetAmount: out.NetTotal, TaxAmount: tax, GrossAmount: out.GrossTotal}
	return &out
}

// convertQuote returns r itself when it is in the currency already.
func convertQuote(r *ProductBuilderQuoteResult, to shared.Currency) (*ProductBuilderQuoteResult, error) {
	from := r.Pricing.EffectiveQuote.Currency
	if from == to {
		return r, nil
	}
	rate, err := exchangeRate(from, to)
	if err != nil {
		return nil, err
	}
	c := converter{to, rate}
	out := *r
	out.Pricing.EffectiveQuote = c.quote(r.Pricing.EffectiveQuote)
	if walkIn := c.quote(r.Pricing.WalkInBaseQuote); walkIn != nil {
		out.Pricing.WalkInBaseQuote = walkIn
		out.Pricing.SavingsNet = shared.Ptr(walkIn.NetTotal.Sub(out.Pricing.EffectiveQuote.NetTotal).Rounded())
	}
	out.LocalizedBreakdown = make([]LocalizedChargeLine, len(r.LocalizedBreakdown))
	for i, l := range r.LocalizedBreakdown {
		l.UnitPrice, l.Total = c.money(l.UnitPrice), c.money(l.Total)
		out.LocalizedBreakdown[i] = l
	}
	return &out, nil
}

// convertMatrix changes m in place.
func convertMatrix(m *PriceMatrix, to shared.Currency) (*PriceMatrix, error) {
	if m.Currency == to {
		return m, nil
	}
	rate, err := exchangeRate(m.Currency, to)
	if err != nil {
		return nil, err
	}
	c := converter{to, rate}
	m.Currency = to
	for _, row := range m.Rows {
		for i := range row.Cells {
			cell := &row.Cells[i]
			cell.NetTotal, cell.GrossTotal = c.money(cell.NetTotal), c.money(cell.GrossTotal)
			cell.UnitNet = cell.NetTotal.DivInt(int(row.Quantity)).Rounded()
			cell.UnitGross = cell.GrossTotal.DivInt(int(row.Quantity)).Rounded()
		}
	}
	return m, nil
}
