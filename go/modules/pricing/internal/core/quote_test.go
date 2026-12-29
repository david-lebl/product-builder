package core

import (
	"slices"
	"strings"
	"testing"
	"time"

	"mpbuilder/modules/pricing"
	"mpbuilder/shared"
	"mpbuilder/testkit"
	"mpbuilder/wire"
)

var (
	now  = shared.MustInstant("2026-03-10T12:00:00Z")
	idle = pricing.DefaultPricingContext()
	dec  = shared.MustDec
	czk  = shared.MoneyOf
	id   = shared.Ptr[shared.PrintingMethodId]
)

func variable(target pricing.TargetCase, rate pricing.RateModelCase) pricing.PriceEntry {
	return pricing.PriceEntry{Target: wire.Of(target), Phase: pricing.PhaseVariable, Rate: wire.Of(rate)}
}

func setup(target pricing.TargetCase, rate pricing.RateModelCase) pricing.PriceEntry {
	return pricing.PriceEntry{Target: wire.Of(target), Phase: pricing.PhaseSetup, Rate: wire.Of(rate)}
}

func ink(method, front, back string) pricing.InkRate {
	return pricing.InkRate{PrintingMethodId: shared.PrintingMethodId(method), InkKey: pricing.InkBillingKey{FrontNotation: front, BackNotation: back}}
}

func unitsCurve(scope pricing.Scope, multiplierFrom500 string) pricing.VolumeCurve {
	return pricing.VolumeCurve{Scope: scope, Basis: pricing.BasisFinishedUnits, Tiers: []pricing.VolumeTier{
		{MinThreshold: dec("1"), MaxThreshold: shared.Ptr(dec("499")), Multiplier: dec("1.00")},
		{MinThreshold: dec("500"), Multiplier: dec(multiplierFrom500)},
	}}
}

func basePricelist() *pricing.Pricelist {
	return &pricing.Pricelist{
		Id: "czk-2026", Version: "2026.1", Currency: shared.CZK,
		Entries: []pricing.PriceEntry{
			variable(pricing.MaterialRate{MaterialId: "art-300"}, pricing.PerSheet{Rate: czk("6.00")}),
			variable(pricing.MaterialRate{MaterialId: "frontlit-510"}, pricing.TieredArea{Basis: pricing.TotalJobArea, Tiers: []pricing.AreaTier{
				{MinArea: shared.UncheckedSquareMeters(dec("0")), RatePerSqM: czk("400.00")},
				{MinArea: shared.UncheckedSquareMeters(dec("10")), RatePerSqM: czk("300.00")},
			}}),
			variable(ink("uv-inkjet", "4+W", "0"), pricing.PerSqMeter{Rate: czk("150.00")}),
			variable(ink("uv-inkjet", "4", "1"), pricing.PerSqMeter{Rate: czk("90.00")}),
			variable(ink("digital", "4", "4"), pricing.PerSheet{Rate: czk("4.00")}),
			variable(ink("offset", "4", "4"), pricing.PerSheet{Rate: czk("2.00")}),
			setup(pricing.PrintingMethodRate{PrintingMethodId: "offset"}, pricing.FlatFee{Amount: czk("1200.00")}),
			variable(pricing.FinishRate{FinishId: "scoring"}, pricing.ByDiscreteParam{Rates: map[int]shared.Money{1: czk("1.00"), 2: czk("1.80")}}),
			variable(pricing.FinishRate{FinishId: "grommets"}, pricing.ByDiscreteParam{Rates: map[int]shared.Money{250: czk("60.00"), 500: czk("30.00")}, ScaleByArea: true}),
			variable(pricing.FinishRate{FinishId: "hem"}, pricing.PerPerimeterMeter{Rate: czk("20.00")}),
			variable(pricing.FinishRate{FinishId: "matte-lam", MultiplyBySides: true}, pricing.PerSheet{Rate: czk("5.00")}),
			setup(pricing.VersionChange{}, pricing.PerUnit{Rate: czk("150.00")}),
		},
		VolumeCurves: []pricing.VolumeCurve{
			unitsCurve(pricing.Scope{}, "0.85"),
			unitsCurve(pricing.Scope{PrintingMethodId: id("offset")}, "0.60"),
		},
		SpeedPolicies: map[shared.ManufacturingSpeed]pricing.SpeedSurchargePolicy{
			shared.SpeedStandard: {Speed: shared.SpeedStandard, BaseMultiplier: dec("1.00")},
			shared.SpeedEconomy:  {Speed: shared.SpeedEconomy, BaseMultiplier: dec("0.90")},
			shared.SpeedExpress: {Speed: shared.SpeedExpress, BaseMultiplier: dec("1.35"), SubjectToSurge: true,
				QueueThresholds: []pricing.QueueThreshold{{MinUtilisation: dec("0.80"), AdditionalMultiplier: dec("0.20")}}},
		},
		MinimumOrderNet: shared.Ptr(czk("250.00")),
		TaxPolicy:       pricing.TaxPolicy{DefaultRate: shared.TaxCzStandard},
	}
}

// banner is 1.5 m² with a perimeter of 5 m.
func banner(qty int, front, back string) *pricing.Subject {
	return &pricing.Subject{
		CategoryId: "banners", Quantity: shared.Quantity(qty), VersionCount: 1, Speed: shared.SpeedStandard,
		Components: []pricing.Component{{
			Key: shared.ComponentMain, MaterialId: "frontlit-510", PrintingMethodId: id("uv-inkjet"),
			PrintingProcessKey: shared.Ptr("UVCurableInkjet"), InkKey: &pricing.InkBillingKey{FrontNotation: front, BackNotation: back},
			UnitsPerProduct: 1, TotalFlatUnits: qty,
			AreaPerUnitSqM: shared.UncheckedSquareMeters(dec("1.50")), PerimeterPerUnitM: dec("5.00"),
			Finishes: []pricing.Finish{
				{FinishId: "grommets", FinishTypeKey: "Grommets", SideMultiplier: 1, DiscreteParam: shared.Ptr(500)},
				{FinishId: "hem", FinishTypeKey: "Hem", SideMultiplier: 1},
			},
		}},
	}
}

func sheetComponent(method shared.PrintingMethodId, units, sheets, cuts int) pricing.Component {
	return pricing.Component{
		Key: shared.ComponentMain, MaterialId: "art-300", PrintingMethodId: &method,
		InkKey: &pricing.InkBillingKey{FrontNotation: "4", BackNotation: "4"}, UnitsPerProduct: 1, TotalFlatUnits: units,
		SheetsUsed: sheets, GuillotineCutsPerSheet: cuts,
		AreaPerUnitSqM: shared.SizeA5.AreaSqM(), PerimeterPerUnitM: shared.SizeA5.PerimeterMeters(),
	}
}

func request(s *pricing.Subject) quoteRequest {
	return quoteRequest{quoteId: "q", subject: s, book: newPriceBook(basePricelist()), load: idle, promoContext: promoContext{now: now}}
}

func mustQuote(t *testing.T, r quoteRequest) *pricing.PriceQuote {
	t.Helper()
	q, err := calculateQuote(r)
	if err != nil {
		t.Fatal(err)
	}
	return q
}

// amount compares including the scale, which clients see.
func amount(t *testing.T, what, want string, got interface{ String() string }) {
	t.Helper()
	if got.String() != want {
		t.Errorf("%s: want %s, got %s", what, want, got)
	}
}

func finishLine(t *testing.T, q *pricing.PriceQuote, finish shared.FinishId) pricing.ChargeLine {
	t.Helper()
	for _, l := range q.ComponentQuotes[0].FinishLines {
		if l.Kind.V.(pricing.FinishCharge).FinishId == finish {
			return l
		}
	}
	t.Fatalf("no line for finish %s", finish)
	return pricing.ChargeLine{}
}

func TestAreaTiersUseTheWholeJobAndInksAreBilledApart(t *testing.T) {
	white, plain := mustQuote(t, request(banner(10, "4+W", "0"))), mustQuote(t, request(banner(10, "4", "1")))
	// 15 m² reach the 10 m² tier of 300.
	amount(t, "material", "4500.00", white.ComponentQuotes[0].MaterialLine.Total)
	amount(t, "area", "15.00", white.ComponentQuotes[0].MaterialLine.Quantity)
	amount(t, "4+W/0 ink", "2250.00", white.ComponentQuotes[0].InkLine.Total)
	amount(t, "4/1 ink", "1350.00", plain.ComponentQuotes[0].InkLine.Total)
	amount(t, "grommets", "450.00", finishLine(t, white, "grommets").Total)
	amount(t, "hem", "1000.00", finishLine(t, white, "hem").Total)
	amount(t, "difference", "900.00", white.NetTotal.Sub(plain.NetTotal))
	amount(t, "tax", "1722.00", white.Tax.TaxAmount)
	amount(t, "gross", "9922.00", white.GrossTotal)
}

func TestAreaTiersByItemAreaIgnoreTheQuantity(t *testing.T) {
	r := request(banner(10, "4", "1"))
	p := basePricelist()
	tiered := p.Entries[1].Rate.V.(pricing.TieredArea)
	tiered.Basis = pricing.PerItemArea
	p.Entries[1].Rate = wire.Of[pricing.RateModelCase](tiered)
	r.book = newPriceBook(p)
	amount(t, "material", "6000.00", mustQuote(t, r).ComponentQuotes[0].MaterialLine.Total)
}

func TestGlobalDiscountAppliesToEveryVariableRateButNotToSetup(t *testing.T) {
	s := banner(10, "4+W", "0")
	s.VersionCount = 2
	r := request(s)
	base := mustQuote(t, r)
	r.agreement = &pricing.CustomerPriceAgreement{Currency: shared.CZK, GlobalDiscount: shared.Ptr(shared.UncheckedPercentage(dec("10")))}
	vip := mustQuote(t, r)
	amount(t, "material", "4050.00", vip.ComponentQuotes[0].MaterialLine.Total)
	amount(t, "grommets", "405.00", finishLine(t, vip, "grommets").Total)
	amount(t, "base version change", "150.00", base.SetupFees[0].Total)
	amount(t, "vip version change", "150.00", vip.SetupFees[0].Total)

	r.agreement.Currency = shared.EUR
	testkit.Equal(t, base, mustQuote(t, r))
}

func TestMostSpecificAgreementTermWins(t *testing.T) {
	pct := func(n int64) shared.Percentage { return shared.UncheckedPercentage(shared.Dec(n)) }
	agreement := func(change func(*pricing.CustomerPriceAgreement)) *pricing.CustomerPriceAgreement {
		a := &pricing.CustomerPriceAgreement{
			Currency:          shared.CZK,
			GlobalDiscount:    shared.Ptr(pct(10)),
			CategoryDiscounts: map[shared.CategoryId]shared.Percentage{"banners": pct(20)},
		}
		change(a)
		return a
	}
	cases := map[string]struct {
		agreement     *pricing.CustomerPriceAgreement
		material, hem string
	}{
		"category beats global": {agreement(func(*pricing.CustomerPriceAgreement) {}), "3600.00", "800.00"},
		"material and finish beat category": {agreement(func(a *pricing.CustomerPriceAgreement) {
			a.MaterialDiscounts = map[shared.MaterialId]shared.Percentage{"frontlit-510": pct(50)}
			a.FinishDiscounts = map[shared.FinishId]shared.Percentage{"hem": pct(0)}
		}), "2250.00", "1000.00"},
		"fixed rate beats the material discount": {agreement(func(a *pricing.CustomerPriceAgreement) {
			a.MaterialDiscounts = map[shared.MaterialId]shared.Percentage{"frontlit-510": pct(50)}
			a.FixedMaterialRates = map[shared.MaterialId]pricing.RateModel{"frontlit-510": {V: pricing.PerSqMeter{Rate: czk("100")}}}
		}), "1500.00", "800.00"},
	}
	for name, c := range cases {
		t.Run(name, func(t *testing.T) {
			r := request(banner(10, "4", "1"))
			r.agreement = c.agreement
			q := mustQuote(t, r)
			amount(t, "material", c.material, q.ComponentQuotes[0].MaterialLine.Total)
			amount(t, "hem", c.hem, finishLine(t, q, "hem").Total)
		})
	}
}

func TestAgreementReplacesCurvesAndMinimum(t *testing.T) {
	c := sheetComponent("digital", 500, 5, 0)
	r := request(&pricing.Subject{CategoryId: "flyers", Quantity: 500, VersionCount: 1, Components: []pricing.Component{c}})
	r.agreement = &pricing.CustomerPriceAgreement{
		Currency:             shared.CZK,
		CustomVolumeCurves:   []pricing.VolumeCurve{},
		MinimumOrderOverride: shared.Ptr(czk("20.00")),
	}
	q := mustQuote(t, r)
	amount(t, "volume multiplier", "1", q.VolumeMultiplier)
	amount(t, "net", "50.00", q.NetTotal)
	if q.MinimumAdjustment != nil {
		t.Error("the pricelist's minimum was applied")
	}
}

func TestVolumeCurvesAreScopedAndVersionsAddSetupFees(t *testing.T) {
	flyers := func(method shared.PrintingMethodId) *pricing.Subject {
		c := sheetComponent(method, 500, 125, 3)
		c.StockFormatId = shared.Ptr(shared.StockFormatId("sra3")) // falls back to the rate for any format
		c.Finishes = []pricing.Finish{
			{FinishId: "scoring", FinishTypeKey: "Scoring", SideMultiplier: 1, DiscreteParam: shared.Ptr(2)},
			{FinishId: "matte-lam", FinishTypeKey: "Lamination", SideMultiplier: 2},
		}
		return &pricing.Subject{CategoryId: "flyers", Quantity: 500, VersionCount: 5, Components: []pricing.Component{c}}
	}
	digital, offset := mustQuote(t, request(flyers("digital"))), mustQuote(t, request(flyers("offset")))
	amount(t, "digital volume", "0.85", digital.VolumeMultiplier)
	amount(t, "offset volume", "0.60", offset.VolumeMultiplier)
	amount(t, "lamination of both sides", "1250.00", finishLine(t, digital, "matte-lam").Total)
	testkit.Equal(t, []pricing.ChargeLine{{
		Kind: wire.Of[pricing.ChargeKindCase](pricing.VersionChangeCharge{ExtraVersions: 4}), UnitPrice: czk("150"), Quantity: dec("4"), Total: czk("600"),
	}}, digital.SetupFees)
	testkit.Equal(t, singleLine(pricing.SetupFee{Target: wire.Of[pricing.TargetCase](pricing.PrintingMethodRate{PrintingMethodId: "offset"})}, czk("1200")), offset.SetupFees[0])
}

func TestSetupFeeOfAFinishCoversItsType(t *testing.T) {
	p := basePricelist()
	p.Entries = append(p.Entries,
		setup(pricing.FinishRate{FinishId: "matte-lam"}, pricing.FlatFee{Amount: czk("300")}),
		setup(pricing.FinishTypeRate{FinishTypeKey: "Lamination"}, pricing.FlatFee{Amount: czk("99")}),
		setup(pricing.FinishTypeRate{FinishTypeKey: "Scoring"}, pricing.FlatFee{Amount: czk("50")}),
	)
	finishes := []pricing.Finish{
		{FinishId: "score-a", FinishTypeKey: "Scoring"}, {FinishId: "gloss-lam", FinishTypeKey: "Lamination"},
		{FinishId: "matte-lam", FinishTypeKey: "Lamination"}, {FinishId: "score-b", FinishTypeKey: "Scoring"},
	}
	cover, body := sheetComponent("digital", 1, 1, 0), sheetComponent("digital", 1, 1, 0)
	cover.Finishes, body.Finishes = finishes, finishes
	r := request(&pricing.Subject{CategoryId: "flyers", Quantity: 1, Components: []pricing.Component{cover, body}})
	r.book = newPriceBook(p)
	testkit.Equal(t, []string{"FinishRate(matte-lam,false) 300.00", "FinishTypeRate(Scoring,false) 50.00"}, setupTotals(mustQuote(t, r)))
}

func TestOrderPricesAreLookedUpByThePrimaryMethod(t *testing.T) {
	scoped := func(e pricing.PriceEntry, method string) pricing.PriceEntry {
		e.Scope.PrintingMethodId = id(shared.PrintingMethodId(method))
		return e
	}
	fold, binding := pricing.FoldRate{FoldKey: "Half"}, pricing.BindingRate{BindingKey: "Wire"}
	p := basePricelist()
	p.Entries = append(p.Entries,
		scoped(variable(fold, pricing.PerUnit{Rate: czk("1.005")}), "digital"), scoped(variable(fold, pricing.PerUnit{Rate: czk("9")}), "offset"),
		scoped(variable(binding, pricing.FlatFee{Amount: czk("7")}), "digital"), scoped(variable(binding, pricing.FlatFee{Amount: czk("9")}), "offset"),
		scoped(setup(fold, pricing.FlatFee{Amount: czk("80")}), "digital"), scoped(setup(fold, pricing.FlatFee{Amount: czk("9")}), "offset"),
		scoped(setup(binding, pricing.PerSheet{Rate: czk("50")}), "digital"), scoped(setup(binding, pricing.FlatFee{Amount: czk("9")}), "offset"),
	)
	stand := pricing.Component{Key: "stand", MaterialId: "art-300", TotalFlatUnits: 1}
	r := request(&pricing.Subject{
		CategoryId: "flyers", Quantity: 10, VersionCount: 1, FoldKey: shared.Ptr("Half"), BindingKey: shared.Ptr("Wire"),
		Components: []pricing.Component{stand, sheetComponent("digital", 10, 5, 0), sheetComponent("offset", 10, 5, 0)},
	})
	r.book = newPriceBook(p)
	q := mustQuote(t, r)
	// The unit price is rounded for display only: 10 × 1.005, not 10 × 1.01.
	testkit.Equal(t, []string{"FoldCharge 1.01 10 10.05", "BindingCharge 7.00 1 7.00"}, describe(q.OrderCharges))
	testkit.Equal(t, []string{"PrintingMethodRate(offset) 1200.00", "FoldRate(Half) 80.00", "BindingRate(Wire) 50.00"}, setupTotals(q))
}

func TestEveryProcessAndMethodIsChargedOnce(t *testing.T) {
	digitalSetup := setup(pricing.PrintingMethodRate{PrintingMethodId: "digital"}, pricing.FlatFee{Amount: czk("200")})
	digitalSetup.Scope.PrintingMethodId = id("digital") // looked up by its own method, not by the primary one
	p := basePricelist()
	p.Entries = append(p.Entries, digitalSetup,
		variable(pricing.PrintingProcessRate{ProcessKey: "Offset"}, pricing.PerUnit{Rate: czk("2")}),
		variable(pricing.PrintingProcessRate{ProcessKey: "Digital"}, pricing.PerSheet{Rate: czk("3")}),
		variable(pricing.VersionChange{}, pricing.PerUnit{Rate: czk("25")}),
	)
	part := func(method shared.PrintingMethodId, process string) pricing.Component {
		c := sheetComponent(method, 10, 5, 0)
		c.PrintingProcessKey = &process
		return c
	}
	r := request(&pricing.Subject{CategoryId: "flyers", Quantity: 10, VersionCount: 3, Components: []pricing.Component{
		part("offset", "Offset"), part("digital", "Digital"), part("offset", "Offset"),
	}})
	r.book = newPriceBook(p)
	q := mustQuote(t, r)
	testkit.Equal(t, []string{
		"PrintingProcessCharge 2.00 10 20.00", "PrintingProcessCharge 3.00 10 30.00", "VersionChangeCharge 25.00 2 50.00",
	}, describe(q.OrderCharges))
	testkit.Equal(t, []string{"SetupFee 1200.00 1 1200.00", "SetupFee 200.00 1 200.00", "VersionChangeCharge 150.00 2 300.00"}, describe(q.SetupFees))
}

func TestSetupFeeOfARateWithoutAnAmountIsABareZero(t *testing.T) {
	p := basePricelist()
	p.Entries = []pricing.PriceEntry{
		p.Entries[0],
		setup(pricing.FoldRate{FoldKey: "Half"}, pricing.PerSqMeter{Rate: czk("5.00")}),
		setup(pricing.BindingRate{BindingKey: "Wire"}, pricing.FlatFee{Amount: czk("0")}),
		setup(pricing.VersionChange{}, pricing.PerLinearMeter{Rate: czk("5.00")}),
	}
	r := request(&pricing.Subject{
		CategoryId: "flyers", Quantity: 1, VersionCount: 3, FoldKey: shared.Ptr("Half"), BindingKey: shared.Ptr("Wire"),
		Components: []pricing.Component{sheetComponent("digital", 1, 1, 0)},
	})
	r.book = newPriceBook(p)
	testkit.Equal(t, []string{"SetupFee 0 1 0", "SetupFee 0.00 1 0.00", "VersionChangeCharge 0 2 0.00"}, describe(mustQuote(t, r).SetupFees))
}

// describe renders lines as "kind unit-price quantity total", with scales.
func describe(lines []pricing.ChargeLine) (out []string) {
	for _, l := range lines {
		out = append(out, l.Kind.CaseName()+" "+l.UnitPrice.String()+" "+l.Quantity.String()+" "+l.Total.String())
	}
	return out
}

func setupTotals(q *pricing.PriceQuote) (out []string) {
	for _, l := range q.SetupFees {
		out = append(out, l.Kind.V.(pricing.SetupFee).Target.V.String()+" "+l.Total.String())
	}
	return out
}

func TestCategoriesOfARefusedPromoAreListedOnceInSetOrder(t *testing.T) {
	for want, categories := range map[string][]shared.CategoryId{
		"":           nil,
		"b, a":       {"b", "a", "b"},
		"d, c, b, a": {"d", "d", "c", "b", "a", "a"},
		"cat-flyers": {"cat-flyers", "cat-flyers", "cat-flyers", "cat-flyers", "cat-flyers"},
	} {
		if got := categoryNames(categories); got != want {
			t.Errorf("want %q, got %q", want, got)
		}
	}
	// Five or more follow their hashes, in whatever order they are given.
	five := []shared.CategoryId{"cat-cups", "cat-flyers", "cat-tshirts", "cat-stickers", "cat-banners"}
	reversed := slices.Clone(five)
	slices.Reverse(reversed)
	want := strings.Join(shared.HashOrder([]string{"cat-cups", "cat-flyers", "cat-tshirts", "cat-stickers", "cat-banners"}), ", ")
	for _, given := range [][]shared.CategoryId{five, reversed, append(five, five...)} {
		if got := categoryNames(given); got != want {
			t.Errorf("want %q, got %q", want, got)
		}
	}
}

func TestMostSpecificScopeWins(t *testing.T) {
	scoped := func(rate string, s pricing.Scope) pricing.PriceEntry {
		e := variable(pricing.MaterialRate{MaterialId: "art-300"}, pricing.PerSheet{Rate: czk(rate)})
		e.Scope = s
		return e
	}
	category, other := shared.Ptr(shared.CategoryId("flyers")), shared.Ptr(shared.CategoryId("banners"))
	entries := []pricing.PriceEntry{
		scoped("1.00", pricing.Scope{}),
		scoped("2.00", pricing.Scope{CategoryId: category}),
		scoped("3.00", pricing.Scope{PrintingMethodId: id("digital")}),
		scoped("9.00", pricing.Scope{CategoryId: other, PrintingMethodId: id("digital")}),
		scoped("4.00", pricing.Scope{CategoryId: category, PrintingMethodId: id("digital")}),
		scoped("5.00", pricing.Scope{CategoryId: category, PrintingMethodId: id("digital")}), // on a tie the first wins
	}
	for n, want := range map[int]string{1: "1.00", 2: "2.00", 3: "3.00", 4: "3.00", 6: "4.00"} {
		o := newOffer(newPriceBook(&pricing.Pricelist{Entries: entries[:n]}), "flyers", nil)
		p, ok := o.find(pricing.PhaseVariable, id("digital"), pricing.MaterialRate{MaterialId: "art-300"})
		if !ok {
			t.Fatal("no price")
		}
		amount(t, "rate", want, simpleRate(p.rate))
	}
}

func TestSurgeIsCappedThenMinimumOrderThenPromo(t *testing.T) {
	r := request(&pricing.Subject{
		CategoryId: "flyers", Quantity: 10, VersionCount: 1, Speed: shared.SpeedExpress,
		Components: []pricing.Component{sheetComponent("digital", 10, 5, 2)},
	})
	r.load = pricing.DynamicPricingContext{
		GlobalUtilisation:    dec("0.90"),
		BusyPeriods:          []pricing.BusyPeriodMultiplier{{Name: "Christmas", AdditionalMultiplier: dec("0.80")}},
		ExpressMultiplierCap: dec("1.80"), // 1.35 + 0.20 + 0.80 = 2.35
	}
	promo := pricing.PromoCode{
		Id: "save10", Code: "SAVE10", IsActive: true,
		Benefit:     wire.Of[pricing.PromoBenefitCase](pricing.PercentageOff{Percent: shared.UncheckedPercentage(dec("10"))}),
		Constraints: pricing.PromoConstraints{ValidUntil: shared.Ptr(now.Plus(time.Hour))},
	}
	r.promo = &promo
	q := mustQuote(t, r)
	// 5 × (6 + 4) = 50, × 1.80 = 90, raised to 250, less 10 %.
	testkit.Equal(t, singleLine(pricing.SpeedAdjustment{Speed: shared.SpeedExpress, EffectiveMultiplier: dec("1.80")}, czk("40")), *q.SpeedAdjustment)
	testkit.Equal(t, singleLine(pricing.MinimumOrderAdjustment{FloorNet: czk("250"), CalculatedNet: czk("90")}, czk("160")), *q.MinimumAdjustment)
	amount(t, "promo", "-25.00", q.PromoDiscount.Total)
	amount(t, "net", "225.00", q.NetTotal)

	promo.Constraints.ValidUntil = shared.Ptr(now.Plus(-time.Minute))
	_, err := calculateQuote(r)
	testkit.Equal(t, error(pricing.PromoCodeExpired{Code: "SAVE10"}), err)
}

func TestAllProblemsAreReportedInOrder(t *testing.T) {
	component := func(key shared.ComponentKey, material shared.MaterialId) pricing.Component {
		return pricing.Component{Key: key, MaterialId: material, TotalFlatUnits: 1, Finishes: []pricing.Finish{{FinishId: "scoring", FinishTypeKey: "Scoring"}}}
	}
	_, err := calculateQuote(request(&pricing.Subject{CategoryId: "flyers", Quantity: 1, Components: []pricing.Component{
		component("main", "nope-1"), component("cover", "nope-2"),
	}}))
	scoring := wire.Of[pricing.TargetCase](pricing.FinishRate{FinishId: "scoring"})
	testkit.Equal(t, error(pricing.ValidationFailed{Errors: []wire.Sum[pricing.Error]{
		{V: pricing.MissingMaterialRate{MaterialId: "nope-1", ComponentKey: "main"}},
		{V: pricing.MissingDiscreteParam{Target: scoring, ComponentKey: "main"}},
		{V: pricing.MissingMaterialRate{MaterialId: "nope-2", ComponentKey: "cover"}},
		{V: pricing.MissingDiscreteParam{Target: scoring, ComponentKey: "cover"}},
	}}), err)
}

func TestSpeedMultiplierScales(t *testing.T) {
	load := idle
	load.GlobalUtilisation = dec("0.90")
	s := speedMultiplier(shared.SpeedExpress, basePricelist(), load)
	amount(t, "effective", "1.55", s.EffectiveMultiplier)
	amount(t, "percent", "55", s.SurchargePercent)
	s = speedMultiplier(shared.SpeedEconomy, basePricelist(), load) // not subject to surge
	amount(t, "economy", "0.90", s.EffectiveMultiplier)
	amount(t, "economy percent", "-10", s.SurchargePercent)
	s = speedMultiplier(shared.SpeedExpress, &pricing.Pricelist{}, load)
	amount(t, "without a policy", "1", s.EffectiveMultiplier)
	amount(t, "percent without a policy", "0", s.SurchargePercent)
}

func TestMarginWarnings(t *testing.T) {
	s := banner(10, "4", "1")
	q := mustQuote(t, request(s)) // net 7300.00
	analyze := func(rate string) *pricing.MarginAnalysis {
		t.Helper()
		a, err := analyzeMargin(s, q, &pricing.ProductionCostSheet{
			Currency:       shared.CZK,
			OverheadFactor: dec("1.10"),
			Entries: []pricing.CostEntry{{
				Target: wire.Of[pricing.TargetCase](pricing.MaterialRate{MaterialId: "frontlit-510"}),
				Rate:   wire.Of[pricing.RateModelCase](pricing.PerSqMeter{Rate: czk(rate)}),
			}},
		}, pricing.DefaultLowMarginThreshold)
		if err != nil {
			t.Fatal(err)
		}
		return a
	}
	below := analyze("500.00") // 15 m² × 500 × 1.10 = 8250
	amount(t, "margin", "-950.00", below.MarginNet)
	amount(t, "percent", "-11.52", below.MarginPercent)
	testkit.Equal(t, []pricing.MarginWarning{{V: pricing.BelowProductionCost{Shortfall: czk("950")}}}, below.Warnings)

	low := analyze("400.00") // 6600
	testkit.Equal(t, []pricing.MarginWarning{{V: pricing.LowMargin{
		ActualPercent: shared.UncheckedPercentage(dec("10.61")), ThresholdPercent: pricing.DefaultLowMarginThreshold,
	}}}, low.Warnings)

	if healthy := analyze("100.00"); healthy.IsBelowCost || len(healthy.Warnings) > 0 {
		t.Errorf("%+v", healthy)
	}
}
