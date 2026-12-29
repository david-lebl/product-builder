package pricing_test

import (
	"encoding/json/jsontext"
	"encoding/json/v2"
	"os"
	"slices"
	"testing"
	"time"

	"mpbuilder/modules/pricing"
	"mpbuilder/modules/pricing/memory"
	"mpbuilder/shared"
	"mpbuilder/testkit"
	"mpbuilder/wire"
)

func seed[T any](t testing.TB, file string) (items []T) {
	t.Helper()
	b, err := os.ReadFile("../../seed/data/" + file)
	if err != nil {
		t.Fatal(err)
	}
	if err := json.Unmarshal(b, &items); err != nil {
		t.Fatal(err)
	}
	return items
}

func seedData(t testing.TB) pricing.MasterData {
	return pricing.MasterData{
		Pricelists: seed[*pricing.Pricelist](t, "pricelists-sheet-czk.json"),
		Agreements: seed[*pricing.CustomerPriceAgreement](t, "agreements.json"),
		PromoCodes: seed[pricing.PromoCode](t, "promo-codes.json"),
		CostSheets: seed[*pricing.ProductionCostSheet](t, "cost-sheets.json"),
	}
}

func seeded(t testing.TB, load pricing.DynamicPricingContext) pricing.Service {
	return memory.New(shared.NewEventBus(), pricing.ConstantCapacity(load), seedData(t))
}

var (
	idle    = pricing.DefaultPricingContext()
	digital = shared.PrintingMethodId("pm-digital")
	solvent = shared.PrintingMethodId("pm-solvent-inkjet")
	money   = shared.MoneyOf
)

func inks(front, back string) *pricing.InkBillingKey {
	return &pricing.InkBillingKey{FrontNotation: front, BackNotation: back}
}

func component(key shared.ComponentKey, material shared.MaterialId, units int, size shared.Dimension2D) pricing.Component {
	return pricing.Component{
		Key: key, MaterialId: material, UnitsPerProduct: 1, TotalFlatUnits: units,
		AreaPerUnitSqM: size.AreaSqM(), PerimeterPerUnitM: size.PerimeterMeters(),
	}
}

func subject(category shared.CategoryId, qty int, components ...pricing.Component) pricing.Subject {
	return pricing.Subject{CategoryId: category, Quantity: shared.Quantity(qty), VersionCount: 1, Speed: shared.SpeedStandard, Components: components}
}

// cards are 85 × 55 mm, digitally printed on SRA3 sheets that take 20 cuts.
func cards(qty, sheets int, material shared.MaterialId, back string, finishes ...pricing.Finish) pricing.Subject {
	c := component(shared.ComponentMain, material, qty, shared.Dim(85, 55))
	c.StockFormatId = shared.Ptr(shared.StockFormatId("fmt-sra3"))
	c.PrintingMethodId, c.PrintingProcessKey, c.InkKey = &digital, shared.Ptr("Digital"), inks("4", back)
	c.SheetsUsed, c.GuillotineCutsPerSheet, c.Finishes = sheets, 20, finishes
	return subject("cat-business-cards", qty, c)
}

func premiumCards() pricing.Subject {
	return cards(250, 12, "mat-coated-matte-350gsm", "4",
		pricing.Finish{FinishId: "fin-matte-lamination", FinishTypeKey: "Lamination", SideMultiplier: 2},
		pricing.Finish{FinishId: "fin-round-corners", FinishTypeKey: "RoundCorners", SideMultiplier: 1, DiscreteParam: shared.Ptr(4)})
}

func command(s pricing.Subject) pricing.PriceQuoteCmd {
	return pricing.PriceQuoteCmd{QuoteId: "q", Subject: s, Currency: shared.CZK}
}

func quote(t *testing.T, s pricing.Service, cmd pricing.PriceQuoteCmd) *pricing.PriceQuote {
	t.Helper()
	q, err := s.Quote(t.Context(), cmd)
	if err != nil {
		t.Fatal(err)
	}
	return q
}

func amount(t *testing.T, what, want string, got interface{ String() string }) {
	t.Helper()
	if got.String() != want {
		t.Errorf("%s: want %s, got %s", what, want, got)
	}
}

// The recorded quotes came from the same seed data; only their subjects have to be described here.
func TestQuotesEqualRecordedOnes(t *testing.T) {
	flyer := component(shared.ComponentMain, "mat-coated-glossy-170gsm", 500, shared.SizeA5)
	flyer.StockFormatId = shared.Ptr(shared.StockFormatId("fmt-sra3"))
	flyer.PrintingMethodId, flyer.PrintingProcessKey, flyer.InkKey = &digital, shared.Ptr("Digital"), inks("4", "4")
	flyer.SheetsUsed, flyer.GuillotineCutsPerSheet = 125, 3
	cover := component(shared.ComponentCover, "mat-coated-300gsm", 100, shared.SizeA3)
	body := component(shared.ComponentBody, "mat-coated-glossy-130gsm", 300, shared.SizeA3)
	for _, c := range []*pricing.Component{&cover, &body} {
		c.StockFormatId = shared.Ptr(shared.StockFormatId("fmt-sra3"))
		c.PrintingMethodId, c.PrintingProcessKey, c.InkKey = &digital, shared.Ptr("Digital"), inks("4", "4")
		c.SheetsUsed = c.TotalFlatUnits
	}
	cover.Finishes = []pricing.Finish{{FinishId: "fin-matte-lamination", FinishTypeKey: "Lamination", SideMultiplier: 1}}
	booklet := subject("cat-booklets", 100, cover, body)
	booklet.BindingKey, booklet.Speed = shared.Ptr("SaddleStitch"), shared.SpeedEconomy
	silver := command(cards(100, 5, "mat-coated-300gsm", "0"))
	silver.CustomerId = shared.Ptr(shared.CustomerId("cust-print-shop-pro"))
	recorded := map[string]pricing.PriceQuoteCmd{
		"q-1":  command(subject("cat-flyers", 500, flyer)),
		"q-4":  command(cards(100, 5, "mat-coated-300gsm", "0")),
		"q-6":  command(booklet),
		"q-21": silver,
	}
	s := seeded(t, idle)
	for _, sample := range testkit.Samples(t, "pricing/PriceQuote.json") {
		want, err := wire.Decode[pricing.PriceQuote](sample)
		if err != nil {
			t.Fatal(err)
		}
		cmd, ok := recorded[string(want.QuoteId)]
		if !ok {
			continue
		}
		delete(recorded, string(want.QuoteId))
		cmd.QuoteId = want.QuoteId
		ctx, _ := shared.WithManualClock(t.Context(), want.CalculatedAt)
		got, err := s.Quote(ctx, cmd)
		if err != nil {
			t.Fatal(err)
		}
		testkit.EqualJSON(t, string(want.QuoteId), sample, testkit.Encode(t, got))
	}
	if len(recorded) > 0 {
		t.Errorf("not recorded: %v", recorded)
	}
}

// The expected quotes in testdata were computed by an independent implementation from the same seed data.
func TestQuotesOfFoldedBoundMultiComponentAndRollProducts(t *testing.T) {
	b, err := os.ReadFile("testdata/quotes.json")
	if err != nil {
		t.Fatal(err)
	}
	var cases []struct {
		Name    string          `json:"name"`
		Subject pricing.Subject `json:"subject"`
		Quote   jsontext.Value  `json:"quote"`
	}
	if err := json.Unmarshal(b, &cases); err != nil {
		t.Fatal(err)
	}
	s := seeded(t, idle)
	ctx, _ := shared.WithManualClock(t.Context(), shared.MustInstant("2026-06-01T10:00:00Z"))
	for _, c := range cases {
		t.Run(c.Name, func(t *testing.T) {
			got, err := s.Quote(ctx, command(c.Subject))
			if err != nil {
				t.Fatal(err)
			}
			testkit.EqualJSON(t, "quote", c.Quote, testkit.Encode(t, got))
		})
	}
}

func TestLaminationIsBilledPerSide(t *testing.T) {
	s := seeded(t, idle)
	for sides, want := range map[int]string{1: "30.00", 2: "60.00"} {
		q := quote(t, s, command(cards(100, 5, "mat-coated-300gsm", "0",
			pricing.Finish{FinishId: "fin-matte-lamination", FinishTypeKey: "Lamination", SideMultiplier: sides})))
		amount(t, "lamination", want, q.ComponentQuotes[0].FinishLines[0].Total)
	}
}

func TestBannerTiersGrommetsAndRope(t *testing.T) {
	s := seeded(t, idle)
	banner := func(width, height int64, qty, spacing int, rope string) pricing.ComponentQuote {
		c := component(shared.ComponentMain, "mat-pvc-510g", qty, shared.Dim(width, height))
		c.PrintingMethodId, c.PrintingProcessKey, c.InkKey = &solvent, shared.Ptr("SolventInkjet"), inks("4", "0")
		c.Finishes = []pricing.Finish{
			{FinishId: "fin-grommets", FinishTypeKey: "Grommets", SideMultiplier: 1, DiscreteParam: &spacing},
			{FinishId: "fin-gum-rope", FinishTypeKey: "RopeAccessory", SideMultiplier: 1, LinearMeters: shared.Ptr(shared.MustDec(rope))},
		}
		return quote(t, s, command(subject("cat-banners", qty, c))).ComponentQuotes[0]
	}
	small, dense, large := banner(1000, 1000, 1, 500, "4"), banner(1000, 1000, 1, 300, "4"), banner(4000, 1500, 2, 500, "6")
	amount(t, "rate for 1 m²", "555.00", small.MaterialLine.UnitPrice)
	amount(t, "rate for 12 m²", "355.00", large.MaterialLine.UnitPrice)
	amount(t, "12 m²", "4260.00", large.MaterialLine.Total)
	amount(t, "grommets every 500 mm", "40.00", small.FinishLines[0].Total)
	amount(t, "grommets every 300 mm", "60.00", dense.FinishLines[0].Total)
	amount(t, "rope", "72.00", small.FinishLines[1].Total)
}

func TestRollUpStandHasNoInkAndCupsUseTheirOwnInkRate(t *testing.T) {
	s := seeded(t, idle)
	graphic := component(shared.ComponentMain, "mat-rollup-banner-film", 1, shared.Dim(850, 2000))
	graphic.PrintingMethodId, graphic.PrintingProcessKey, graphic.InkKey = &solvent, shared.Ptr("SolventInkjet"), inks("4", "0")
	stand := component(shared.ComponentStand, "mat-rollup-stand-economy", 1, shared.Dim(850, 2000))
	parts := quote(t, s, command(subject("cat-roll-ups", 1, graphic, stand))).ComponentQuotes
	amount(t, "graphic", "399.50", parts[0].MaterialLine.Total)
	amount(t, "stand", "590.00", parts[1].MaterialLine.Total)
	if parts[0].InkLine == nil || parts[1].InkLine != nil {
		t.Error("only the graphic is printed")
	}

	mug := component(shared.ComponentMain, "mat-stainless-travel-mug", 20, shared.Dim(180, 100))
	mug.PrintingMethodId, mug.PrintingProcessKey = shared.Ptr(shared.PrintingMethodId("pm-uv-inkjet")), shared.Ptr("UVCurableInkjet")
	mug.InkKey = inks("4+W", "0")
	line := quote(t, s, command(subject("cat-cups", 20, mug))).ComponentQuotes[0].InkLine
	amount(t, "ink per mug", "28.00", line.UnitPrice)
	amount(t, "ink", "560.00", line.Total)
}

func TestPromoCodes(t *testing.T) {
	s := seeded(t, idle)
	ctx, _ := shared.WithManualClock(t.Context(), shared.MustInstant("2026-06-01T10:00:00Z"))
	flyer := component(shared.ComponentMain, "mat-coated-glossy-130gsm", 500, shared.SizeA5)
	flyer.SheetsUsed = 125
	flyers := subject("cat-flyers", 500, flyer)
	basic := cards(100, 5, "mat-coated-300gsm", "0")
	accepted, refused := pricing.Error(nil), func(code, reason string) pricing.Error {
		return pricing.PromoCodeNotEligible{Code: code, Reason: reason}
	}
	cases := []struct {
		code     string
		subject  pricing.Subject
		customer shared.CustomerId
		want     pricing.Error
	}{
		{"save10", premiumCards(), "", accepted},
		{"FLAT100", premiumCards(), "", accepted},
		{"FLAT100", basic, "", refused("FLAT100", "Order net total below minimum")},
		{"CARDS10", premiumCards(), "", accepted},
		{"CARDS10", flyers, "", refused("CARDS10", "Categories 'cat-flyers' not eligible")},
		{"VIP25", premiumCards(), "cust-print-shop-pro", accepted},
		{"VIP25", premiumCards(), "cust-local-print", refused("VIP25", "Customer not eligible")},
		{"OLDCODE", premiumCards(), "", pricing.PromoCodeExpired{Code: "OLDCODE"}},
		{"UPCOMING", premiumCards(), "", pricing.PromoCodeExpired{Code: "UPCOMING"}},
		{"USED100", premiumCards(), "", pricing.PromoCodeUsageLimitReached{Code: "USED100"}},
		{"DISABLED", premiumCards(), "", pricing.PromoCodeInactive{Code: "DISABLED"}},
		{"nope", premiumCards(), "", pricing.PromoCodeNotFound{Code: "nope"}},
	}
	for _, c := range cases {
		t.Run(c.code+" "+string(c.subject.CategoryId)+" "+string(c.customer), func(t *testing.T) {
			cmd := command(c.subject)
			cmd.PromoCode = &c.code
			if c.customer != "" {
				cmd.CustomerId = &c.customer
			}
			q, err := s.Quote(ctx, cmd)
			if c.want != nil {
				testkit.Equal(t, error(c.want), err)
			} else if err != nil {
				t.Error(err)
			} else if q.PromoDiscount == nil {
				t.Error("no discount")
			}
		})
	}
}

func TestAgreementsSurgeAndMargin(t *testing.T) {
	s := seeded(t, pricing.DynamicPricingContext{
		GlobalUtilisation:    shared.MustDec("0.75"),
		BusyPeriods:          []pricing.BusyPeriodMultiplier{{Name: "Pre-Christmas", AdditionalMultiplier: shared.MustDec("0.10")}},
		ExpressMultiplierCap: shared.Dec(2),
	})
	walkIn := quote(t, s, command(premiumCards()))
	cmd := command(premiumCards())
	cmd.CustomerId, cmd.CustomerTier = shared.Ptr(shared.CustomerId("cust-mega-corp")), shared.Ptr(shared.TierPlatinum)
	if megaCorp := quote(t, s, cmd); !megaCorp.NetTotal.Less(walkIn.NetTotal) {
		t.Error("the customer's agreement was not applied")
	}
	cmd.CustomerId, cmd.CustomerTier = shared.Ptr(shared.CustomerId("cust-unknown")), shared.Ptr(shared.TierSilver)
	if silver := quote(t, s, cmd); !silver.NetTotal.Less(walkIn.NetTotal) {
		t.Error("the tier's agreement was not applied")
	}

	cmd = command(premiumCards())
	cmd.Subject.Speed = shared.SpeedExpress
	kind := quote(t, s, cmd).SpeedAdjustment.Kind.V.(pricing.SpeedAdjustment)
	amount(t, "1.35 + 0.10 + 0.15 + 0.10", "1.70", kind.EffectiveMultiplier)

	margin, err := s.AnalyzeMargin(t.Context(), command(premiumCards()), pricing.DefaultLowMarginThreshold)
	if err != nil {
		t.Fatal(err)
	}
	if margin.IsBelowCost || !margin.MarginNet.IsPositive() {
		t.Errorf("%+v", margin)
	}
}

func TestQuotePublishesAnEventAndReportsProblems(t *testing.T) {
	bus := shared.NewEventBus()
	events := bus.Record()
	defer events.Close()
	s := memory.New(bus, pricing.ConstantCapacity(idle), seedData(t))
	q := quote(t, s, command(cards(100, 5, "mat-coated-300gsm", "0")))
	testkit.Equal(t, []pricing.QuoteIssued{{
		QuoteId: "q", PricelistId: "pl-czk-sheet", Currency: shared.CZK, NetTotal: money("290"), GrossTotal: money("350.9"), At: q.CalculatedAt,
	}}, shared.DrainOf[pricing.QuoteIssued](events))

	euro := command(cards(100, 5, "mat-coated-300gsm", "0"))
	euro.Currency = shared.EUR
	_, err := s.Quote(t.Context(), euro)
	testkit.Equal(t, error(pricing.PricelistNotFound{Currency: shared.EUR}), err)

	_, err = s.Quote(t.Context(), command(subject("cat-business-cards", 10,
		component("main", "mat-nope", 10, shared.SizeA6), component("cover", "mat-nope-2", 10, shared.SizeA6))))
	want := "Pricing failed with 2 error(s): No rate found for material 'mat-nope' on component 'main'; No rate found for material 'mat-nope-2' on component 'cover'"
	if err == nil || err.Error() != want {
		t.Error(err)
	}
	if n := len(events.Drain()); n != 0 {
		t.Errorf("%d events for failed quotes", n)
	}
}

func TestQuotesUseASavedPricelist(t *testing.T) {
	s := seeded(t, idle)
	cmd := command(cards(100, 5, "mat-coated-300gsm", "0"))
	quote(t, s, cmd)
	unit := seed[*pricing.Pricelist](t, "pricelists-unit-czk.json")
	i := slices.IndexFunc(unit, func(p *pricing.Pricelist) bool { return p.Currency == shared.CZK })
	if _, err := s.SavePricelist(t.Context(), unit[i]); err != nil {
		t.Fatal(err)
	}
	if q := quote(t, s, cmd); q.PricelistId != unit[i].Id {
		t.Errorf("quoted from %s", q.PricelistId)
	}
}

func TestEvaluatePromoCodeReportsEveryProblem(t *testing.T) {
	s := seeded(t, idle)
	promo := pricing.PromoCode{
		Id: "p", Code: "STRICT", Benefit: wire.Of[pricing.PromoBenefitCase](pricing.FixedAmountOff{Amount: shared.NewPrice(money("50"), shared.EUR)}),
		Constraints: pricing.PromoConstraints{
			MaxUses: shared.Ptr(0), MinimumOrderNet: shared.Ptr(money("100")),
			AllowedCategories: []shared.CategoryId{"cat-x"}, AllowedSegments: []shared.CustomerSegment{shared.SegmentAgency},
		},
	}
	save := func() {
		t.Helper()
		if _, err := s.SavePromoCode(t.Context(), promo); err != nil {
			t.Fatal(err)
		}
	}
	cmd := pricing.EvaluatePromoCmd{Code: " strict ", OrderNetTotal: money("30"), Currency: shared.CZK, CategoryIds: []shared.CategoryId{"cat-b", "cat-a", "cat-b"}}
	save()
	_, err := s.EvaluatePromoCode(t.Context(), cmd)
	notEligible := func(reason string) wire.Sum[pricing.Error] {
		return wire.Of[pricing.Error](pricing.PromoCodeNotEligible{Code: "STRICT", Reason: reason})
	}
	testkit.Equal(t, error(pricing.ValidationFailed{Errors: []wire.Sum[pricing.Error]{
		{V: pricing.PromoCodeInactive{Code: "STRICT"}},
		{V: pricing.PromoCodeUsageLimitReached{Code: "STRICT"}},
		notEligible("Order net total below minimum"),
		notEligible("Categories 'cat-b, cat-a' not eligible"),
		notEligible("Customer segment not eligible"),
	}}), err)

	promo.IsActive, promo.Constraints = true, pricing.PromoConstraints{}
	save()
	_, err = s.EvaluatePromoCode(t.Context(), cmd)
	testkit.Equal(t, error(pricing.CurrencyMismatch{Expected: shared.CZK, Actual: shared.EUR}), err)

	cmd.Currency = shared.EUR
	e, err := s.EvaluatePromoCode(t.Context(), cmd)
	if err != nil {
		t.Fatal(err)
	}
	amount(t, "discount limited to the total", "30.00", e.DiscountNet)

	promo.Benefit = wire.Of[pricing.PromoBenefitCase](pricing.FreeDelivery{})
	save()
	e, err = s.EvaluatePromoCode(t.Context(), cmd)
	if err != nil || !e.FreeDelivery || e.DiscountNet.Sign() != 0 {
		t.Error(e, err)
	}
}

func TestPromoCodeAdministration(t *testing.T) {
	s := seeded(t, idle)
	created := shared.MustInstant("2026-06-01T10:00:00Z")
	ctx, clock := shared.WithManualClock(t.Context(), created)
	fresh := pricing.PromoCode{Id: "dc-new", Code: "NEW5", IsActive: true, CreatedAt: pricing.Epoch,
		Benefit: wire.Of[pricing.PromoBenefitCase](pricing.PercentageOff{Percent: shared.UncheckedPercentage(shared.Dec(5))})}
	for range 2 { // saving again keeps the first time
		saved, err := s.SavePromoCode(ctx, fresh)
		if err != nil {
			t.Fatal(err)
		}
		testkit.Equal(t, created, saved.CreatedAt)
		clock.Advance(time.Hour)
	}

	all, err := s.ListPromoCodes(ctx)
	if err != nil {
		t.Fatal(err)
	}
	if all[0].Id != fresh.Id {
		t.Errorf("newest first, got %s", all[0].Id)
	}
	if !slices.IsSortedFunc(all, func(a, b pricing.PromoCode) int { return b.CreatedAt.Compare(a.CreatedAt) }) {
		t.Error("not sorted")
	}

	off, err := s.SetPromoCodeActive(ctx, fresh.Id, false)
	if err != nil || off.LifecycleStatus(clock.Now()) != pricing.PromoInactive {
		t.Error(off, err)
	}
	_, err = s.SetPromoCodeActive(ctx, "nope", true)
	testkit.Equal(t, error(pricing.PromoCodeNotFound{Code: "nope"}), err)

	if err := s.RedeemPromoCode(ctx, "dc-single-use"); err != nil {
		t.Fatal(err)
	}
	_, err = s.EvaluatePromoCode(ctx, pricing.EvaluatePromoCmd{Code: "oneuse", OrderNetTotal: money("100"), Currency: shared.CZK, CategoryIds: []shared.CategoryId{"cat-flyers"}})
	testkit.Equal(t, error(pricing.PromoCodeUsageLimitReached{Code: "ONEUSE"}), err)
}

func TestLifecycleStatus(t *testing.T) {
	now := shared.MustInstant("2026-06-01T10:00:00Z")
	past := shared.Ptr(now.Plus(-time.Second))
	for want, p := range map[pricing.PromoLifecycleStatus]pricing.PromoCode{
		pricing.PromoActive:    {IsActive: true, Constraints: pricing.PromoConstraints{ValidUntil: &now, MaxUses: shared.Ptr(1)}},
		pricing.PromoExpired:   {IsActive: true, Constraints: pricing.PromoConstraints{ValidUntil: past, MaxUses: shared.Ptr(0)}},
		pricing.PromoExhausted: {IsActive: true, Constraints: pricing.PromoConstraints{MaxUses: shared.Ptr(2), CurrentUses: 2}},
		pricing.PromoInactive:  {Constraints: pricing.PromoConstraints{ValidUntil: past}},
	} {
		if got := p.LifecycleStatus(now); got != want {
			t.Errorf("want %s, got %s", want, got)
		}
	}
}

func TestSpeedMultipliersAndListOrder(t *testing.T) {
	s, ctx := seeded(t, idle), t.Context()
	speeds, err := s.SpeedMultipliers(ctx, shared.CZK)
	if err != nil {
		t.Fatal(err)
	}
	if speeds[0].Speed != shared.SpeedExpress || len(speeds) != 3 {
		t.Errorf("%v", speeds)
	}
	amount(t, "express", "1.35", speeds[0].EffectiveMultiplier)
	amount(t, "express percent", "35", speeds[0].SurchargePercent)
	_, err = s.SpeedMultipliers(ctx, shared.EUR)
	testkit.Equal(t, error(pricing.PricelistNotFound{Currency: shared.EUR}), err)

	lists, err := s.ListPricelists(ctx)
	if err != nil || len(lists) != 2 || lists[0].Currency != shared.CZK {
		t.Error(lists, err)
	}
	sheets, err := s.ListCostSheets(ctx)
	if err != nil || len(sheets) != 2 || sheets[0].Currency != shared.CZK {
		t.Error(sheets, err)
	}
}

func BenchmarkQuote(b *testing.B) {
	s, ctx, cmd := seeded(b, idle), b.Context(), command(premiumCards())
	cmd.CustomerId = shared.Ptr(shared.CustomerId("cust-mega-corp"))
	b.ReportAllocs()
	for b.Loop() {
		if _, err := s.Quote(ctx, cmd); err != nil {
			b.Fatal(err)
		}
	}
}
