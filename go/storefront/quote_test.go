package storefront_test

import (
	"slices"
	"testing"

	"mpbuilder/modules/catalog"
	"mpbuilder/shared"
	"mpbuilder/storefront"
	"mpbuilder/testkit"
	"mpbuilder/wiring"
)

func TestQuoteOfAContractCustomer(t *testing.T) {
	a := newApp(t, wiring.Options{})
	token := a.signIn(t, "petr@megacorp.cz").Token()
	r := quoteRequest(flyers(500))
	english := must(a.shop.ConfigureAndQuote(a.ctx, token, r))(t)
	r.Lang = shared.Cs
	czech := must(a.shop.ConfigureAndQuote(a.ctx, token, r))(t)

	p := czech.Pricing
	if p.WalkInBaseQuote == nil || !p.EffectiveQuote.NetTotal.Less(p.WalkInBaseQuote.NetTotal) {
		t.Errorf("no better than the walk-in price: %+v", p)
	}
	if !p.SavingsNet.IsPositive() || p.SavingsPercent.Sign() <= 0 {
		t.Errorf("saves %v, %v %%", p.SavingsNet, p.SavingsPercent)
	}
	signs := map[shared.ManufacturingSpeed]int{}
	for _, o := range czech.SpeedOptions {
		signs[o.Speed] = o.SurchargePercent.Sign()
	}
	testkit.Equal(t, map[shared.ManufacturingSpeed]int{
		shared.SpeedExpress: 1, shared.SpeedStandard: 0, shared.SpeedEconomy: -1,
	}, signs)
	if czech.LocalizedBreakdown[0].Label == english.LocalizedBreakdown[0].Label {
		t.Errorf("not translated: %q", czech.LocalizedBreakdown[0].Label)
	}
}

func TestFinishLimits(t *testing.T) {
	a := emptyShop(t)
	limits := must(a.shop.FinishParameterLimits(a.ctx, storefront.FinishLimitsRequest{
		CategoryId: "cat-brochures", ComponentKey: shared.ComponentMain, MaterialId: "mat-coated-glossy-350gsm",
		PrintingMethodId: shared.Ptr[shared.PrintingMethodId]("pm-digital"),
	}))(t)
	testkit.Equal(t, shared.Dec(4), limits[catalog.FinishType("Scoring")])
}

func TestShowcaseFollowsTheCatalog(t *testing.T) {
	a := emptyShop(t)
	before := must(a.shop.ListShowcaseListings(a.ctx))(t)
	if len(before) == 0 {
		t.Fatal("no listings")
	}
	must(a.staff.DeleteShowcaseListing(a.ctx, a.admin(t), before[0].CategoryId))(t)
	testkit.Equal(t, before[1:], must(a.shop.ListShowcaseListings(a.ctx))(t))
}

func TestEuroQuotesAreConvertedFromCrowns(t *testing.T) {
	a := emptyShop(t)
	rate := must(a.shop.GetExchangeRate(a.ctx, shared.CZK, shared.EUR))(t).Rate
	testkit.Equal(t, shared.MustDec("0.04"), rate)
	testkit.Equal(t, shared.Dec(25), must(a.shop.GetExchangeRate(a.ctx, shared.EUR, shared.CZK))(t).Rate)
	_, err := a.shop.GetExchangeRate(a.ctx, shared.CZK, shared.GBP)
	refused(t, storefront.UnsupportedCurrencyConversion{From: shared.CZK, To: shared.GBP}, err)

	r := quoteRequest(flyers(500))
	crowns := must(a.shop.ConfigureAndQuote(a.ctx, "", r))(t)
	r.Currency = shared.EUR
	euros := must(a.shop.ConfigureAndQuote(a.ctx, "", r))(t)
	czk, eur := crowns.Pricing.EffectiveQuote, euros.Pricing.EffectiveQuote
	testkit.Equal(t, shared.EUR, eur.Currency)
	testkit.Equal(t, czk.NetTotal.Times(rate).Rounded(), eur.NetTotal)
	testkit.Equal(t, eur.NetTotal.Add(eur.Tax.TaxAmount).Rounded(), eur.GrossTotal)
	testkit.Equal(t, len(crowns.LocalizedBreakdown), len(euros.LocalizedBreakdown))
	testkit.Equal(t, crowns.LocalizedBreakdown[0].Total.Times(rate).Rounded(), euros.LocalizedBreakdown[0].Total)
}

func cell(t *testing.T, m *storefront.PriceMatrix, q shared.Quantity, s shared.ManufacturingSpeed) storefront.PriceMatrixCell {
	t.Helper()
	row := slices.IndexFunc(m.Rows, func(r storefront.PriceMatrixRow) bool { return r.Quantity == q })
	column := slices.Index(m.Speeds, s)
	if row < 0 || column < 0 {
		t.Fatalf("no cell %d, %s", q, s)
	}
	return m.Rows[row].Cells[column]
}

func TestPriceMatrix(t *testing.T) {
	a := emptyShop(t)
	r := storefront.PriceMatrixRequest{Cmd: flyers(250), Currency: shared.CZK}
	crowns := must(a.shop.QuotePriceMatrix(a.ctx, "", r))(t)
	b2b := must(a.shop.QuotePriceMatrix(a.ctx, a.signIn(t, b2bEmail).Token(), r))(t)
	r.Currency = shared.EUR
	euros := must(a.shop.QuotePriceMatrix(a.ctx, "", r))(t)
	quote := must(a.shop.ConfigureAndQuote(a.ctx, "", quoteRequest(flyers(500))))(t).Pricing.EffectiveQuote

	var tiers []shared.Quantity
	for _, row := range crowns.Rows {
		tiers = append(tiers, row.Quantity)
	}
	testkit.Equal(t, []shared.Quantity{100, 250, 500, 1000, 2500}, tiers)
	testkit.Equal(t, []shared.ManufacturingSpeed{shared.SpeedEconomy, shared.SpeedStandard, shared.SpeedExpress}, crowns.Speeds)
	if crowns.Rows[0].SavingsVsSmallestPercent != nil || crowns.Rows[4].SavingsVsSmallestPercent.Sign() <= 0 {
		t.Error("savings must grow from the smallest run")
	}
	if !cell(t, crowns, 2500, shared.SpeedStandard).UnitNet.Less(cell(t, crowns, 100, shared.SpeedStandard).UnitNet) {
		t.Error("a large run is not cheaper per piece")
	}

	standard := cell(t, crowns, 500, shared.SpeedStandard)
	testkit.Equal(t, quote.NetTotal, standard.NetTotal)
	testkit.Equal(t, quote.GrossTotal, standard.GrossTotal)
	if standard.NetTotal.Less(cell(t, crowns, 500, shared.SpeedEconomy).NetTotal) ||
		cell(t, crowns, 500, shared.SpeedExpress).NetTotal.Less(standard.NetTotal) {
		t.Error("faster must not be cheaper")
	}
	if !cell(t, b2b, 500, shared.SpeedStandard).NetTotal.Less(standard.NetTotal) {
		t.Error("the contract customer pays the walk-in price")
	}
	testkit.Equal(t, shared.EUR, euros.Currency)
	if !cell(t, euros, 500, shared.SpeedStandard).NetTotal.Less(standard.NetTotal) {
		t.Error("not converted to euros")
	}
}

func TestPriceMatrixTiersFollowTheRun(t *testing.T) {
	a := emptyShop(t)
	for run, want := range map[shared.Quantity][]shared.Quantity{
		1:    {1, 2, 5, 10, 25},
		50:   {10, 25, 50, 100, 250},
		3000: {1000, 2500, 3000, 5000, 10000},
	} {
		m := must(a.shop.QuotePriceMatrix(a.ctx, "", storefront.PriceMatrixRequest{Cmd: flyers(run), Currency: shared.CZK}))(t)
		var got []shared.Quantity
		for _, row := range m.Rows {
			got = append(got, row.Quantity)
		}
		testkit.Equal(t, want, got)
	}
}
