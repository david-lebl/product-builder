package db

import (
	"cmp"
	"encoding/json/v2"
	"os"
	"slices"
	"strings"
	"sync"
	"testing"

	"mpbuilder/modules/pricing"
	"mpbuilder/modules/pricing/internal/core"
	"mpbuilder/modules/pricing/memory"
	"mpbuilder/shared"
	"mpbuilder/testkit"
	"mpbuilder/wire"
)

func seed[T any](t *testing.T, file string) (items []T) {
	t.Helper()
	b, err := os.ReadFile("../../../seed/data/" + file)
	if err != nil {
		t.Fatal(err)
	}
	if err := json.Unmarshal(b, &items); err != nil {
		t.Fatal(err)
	}
	return items
}

func seedData(t *testing.T) pricing.MasterData {
	return pricing.MasterData{
		Pricelists: seed[*pricing.Pricelist](t, "pricelists-sheet-czk.json"),
		Agreements: seed[*pricing.CustomerPriceAgreement](t, "agreements.json"),
		PromoCodes: seed[pricing.PromoCode](t, "promo-codes.json"),
		CostSheets: seed[*pricing.ProductionCostSheet](t, "cost-sheets.json"),
	}
}

func czkPricelist(t *testing.T, file string) *pricing.Pricelist {
	lists := seed[*pricing.Pricelist](t, file)
	return lists[slices.IndexFunc(lists, func(p *pricing.Pricelist) bool { return p.Currency == shared.CZK })]
}

func must(t *testing.T, err error) {
	t.Helper()
	if err != nil {
		t.Fatal(err)
	}
}

func get[T any](t *testing.T) func(T, error) T {
	return func(v T, err error) T {
		t.Helper()
		must(t, err)
		return v
	}
}

func TestContract(t *testing.T) {
	adapters := map[string]func(*testing.T) core.Repositories{
		"memory":   func(*testing.T) core.Repositories { return memory.Repositories(pricing.MasterData{}) },
		"postgres": func(t *testing.T) core.Repositories { return repositories(testkit.Database(t, Migrations)) },
		"cached postgres": func(t *testing.T) core.Repositories {
			return core.Cached(repositories(testkit.Database(t, Migrations)))
		},
	}
	contract := map[string]func(*testing.T, core.Repositories){
		"one pricelist per currency":  pricelistContract,
		"one cost sheet per currency": costSheetContract,
		"agreements":                  agreementContract,
		"promo code fields":           promoFieldsContract,
		"promo code changes":          promoChangesContract,
		"concurrent redemptions":      redemptionContract,
	}
	for adapter, fresh := range adapters {
		for name, check := range contract {
			t.Run(adapter+"/"+name, func(t *testing.T) {
				t.Parallel()
				check(t, fresh(t))
			})
		}
	}
}

func pricelistContract(t *testing.T, r core.Repositories) {
	ctx, one, all := t.Context(), get[*pricing.Pricelist](t), get[[]*pricing.Pricelist](t)
	if p := one(r.Pricelists.FindActive(ctx, shared.USD)); p != nil {
		t.Errorf("found %s", p.Id)
	}
	latest := czkPricelist(t, "pricelists-sheet-czk.json")
	must(t, r.Pricelists.Save(ctx, czkPricelist(t, "pricelists-unit-czk.json")))
	all(r.Pricelists.ListAll(ctx))
	must(t, r.Pricelists.Save(ctx, latest))
	for _, p := range seedData(t).Pricelists {
		must(t, r.Pricelists.Save(ctx, p))
	}
	stored := one(r.Pricelists.FindActive(ctx, shared.CZK))
	testkit.Equal(t, latest, stored)
	testkit.EqualJSON(t, "scales", testkit.Encode(t, latest), testkit.Encode(t, stored))
	if n := len(all(r.Pricelists.ListAll(ctx))); n != 2 {
		t.Errorf("%d pricelists", n)
	}
}

func costSheetContract(t *testing.T, r core.Repositories) {
	ctx, one := t.Context(), get[*pricing.ProductionCostSheet](t)
	if s := one(r.CostSheets.FindActive(ctx, shared.USD)); s != nil {
		t.Error("found a cost sheet")
	}
	sheets := seedData(t).CostSheets
	for _, s := range sheets {
		must(t, r.CostSheets.Save(ctx, s))
	}
	for _, s := range sheets {
		testkit.Equal(t, s, one(r.CostSheets.FindActive(ctx, s.Currency)))
	}
	if n := len(get[[]*pricing.ProductionCostSheet](t)(r.CostSheets.ListAll(ctx))); n != 2 {
		t.Errorf("%d cost sheets", n)
	}
}

func agreementContract(t *testing.T, r core.Repositories) {
	ctx, all := t.Context(), get[[]*pricing.CustomerPriceAgreement](t)
	samples := seedData(t).Agreements
	for _, a := range samples {
		must(t, r.Agreements.Save(ctx, a))
	}
	testkit.Equal(t, samples, all(r.Agreements.ListAll(ctx)))
	for _, a := range samples {
		testkit.Equal(t, a, get[*pricing.CustomerPriceAgreement](t)(r.Agreements.Find(ctx, a.Target, a.Currency)))
	}

	changed := *samples[0]
	changed.GlobalDiscount = shared.Ptr(shared.UncheckedPercentage(shared.Dec(42)))
	changed.CustomVolumeCurves = []pricing.VolumeCurve{}
	changed.MinimumOrderOverride = &shared.Money{}
	must(t, r.Agreements.Save(ctx, &changed))
	testkit.Equal(t, &changed, get[*pricing.CustomerPriceAgreement](t)(r.Agreements.Find(ctx, changed.Target, changed.Currency)))
	if n := len(all(r.Agreements.ListAll(ctx))); n != len(samples) {
		t.Errorf("%d agreements after a replacement", n)
	}

	must(t, r.Agreements.Delete(ctx, changed.Target, changed.Currency))
	testkit.Equal(t, samples[1:], all(r.Agreements.ListAll(ctx)))
}

func promoFieldsContract(t *testing.T, r core.Repositories) {
	ctx := t.Context()
	from := shared.MustInstant("2026-05-01T00:00:00Z")
	restricted := pricing.PromoCode{
		Id: "promo-full", Code: "B2B-ONLY", CreatedAt: from,
		Benefit: wire.Of[pricing.PromoBenefitCase](pricing.FixedAmountOff{Amount: shared.NewPrice(shared.MoneyOf("250.00"), shared.CZK)}),
		Constraints: pricing.PromoConstraints{
			ValidFrom:          &from,
			ValidUntil:         shared.Ptr(shared.MustInstant("2026-05-02T00:00:00Z")),
			MaxUses:            shared.Ptr(50),
			CurrentUses:        7,
			MinimumOrderNet:    shared.Ptr(shared.MoneyOf("1000")),
			AllowedCategories:  []shared.CategoryId{"cat-cards", "cat-flyers"},
			AllowedSegments:    []shared.CustomerSegment{shared.SegmentAgency, shared.SegmentBusiness},
			AllowedCustomerIds: []shared.CustomerId{"cust-1"},
		},
	}
	promos := append(seedData(t).PromoCodes, restricted)
	for _, p := range promos {
		must(t, r.PromoCodes.Save(ctx, p))
	}
	for _, p := range promos {
		// Lists stand for sets; PostgreSQL returns them sorted.
		slices.Sort(p.Constraints.AllowedCategories)
		slices.Sort(p.Constraints.AllowedSegments)
		slices.Sort(p.Constraints.AllowedCustomerIds)
		stored := get[*pricing.PromoCode](t)(r.PromoCodes.FindById(ctx, p.Id))
		testkit.EqualJSON(t, string(p.Id), testkit.Encode(t, p), testkit.Encode(t, stored))
	}
	listed := get[[]pricing.PromoCode](t)(r.PromoCodes.ListAll(ctx))
	byId := func(a, b pricing.PromoCode) int { return cmp.Compare(a.Id, b.Id) }
	slices.SortFunc(listed, byId)
	slices.SortFunc(promos, byId)
	testkit.EqualJSON(t, "all", testkit.Encode(t, promos), testkit.Encode(t, listed))
}

func promoChangesContract(t *testing.T, r core.Repositories) {
	ctx, one := t.Context(), get[*pricing.PromoCode](t)
	promos := seedData(t).PromoCodes
	for _, p := range promos {
		must(t, r.PromoCodes.Save(ctx, p))
	}
	promo := promos[0]
	found := one(r.PromoCodes.FindByCode(ctx, "  "+strings.ToLower(string(promo.Code))+" "))
	if found == nil || found.Id != promo.Id {
		t.Errorf("by code: %v", found)
	}

	renamed := promo
	renamed.Code = "RENAMED-CODE"
	must(t, r.PromoCodes.Save(ctx, renamed))
	if p := one(r.PromoCodes.FindByCode(ctx, string(promo.Code))); p != nil {
		t.Error("the old code still works")
	}
	if p := one(r.PromoCodes.FindByCode(ctx, "renamed-code")); p == nil || p.Id != promo.Id {
		t.Errorf("by new code: %v", p)
	}

	takesOver := promo
	takesOver.Id, takesOver.Code = "other-id", "renamed-code"
	must(t, r.PromoCodes.Save(ctx, takesOver))
	if p := one(r.PromoCodes.FindById(ctx, promo.Id)); p != nil {
		t.Error("two promos share a code")
	}

	must(t, r.PromoCodes.Delete(ctx, takesOver.Id))
	if p := one(r.PromoCodes.FindById(ctx, takesOver.Id)); p != nil {
		t.Error("not deleted")
	}
	if n := len(get[[]pricing.PromoCode](t)(r.PromoCodes.ListAll(ctx))); n != len(promos)-1 {
		t.Errorf("%d promos left", n)
	}
}

func redemptionContract(t *testing.T, r core.Repositories) {
	ctx, promo := t.Context(), seedData(t).PromoCodes[0]
	must(t, r.PromoCodes.Save(ctx, promo))
	var wg sync.WaitGroup
	for range 10 {
		wg.Go(func() {
			if err := r.PromoCodes.IncrementUsage(ctx, promo.Id); err != nil {
				t.Error(err)
			}
		})
	}
	wg.Wait()
	must(t, r.PromoCodes.IncrementUsage(ctx, "unknown"))
	stored := get[*pricing.PromoCode](t)(r.PromoCodes.FindById(ctx, promo.Id))
	if want := promo.Constraints.CurrentUses + 10; stored.Constraints.CurrentUses != want {
		t.Errorf("%d uses, want %d", stored.Constraints.CurrentUses, want)
	}
}

func TestCachedDocumentsAreReadOnceUntilAWrite(t *testing.T) {
	ctx, d := t.Context(), testkit.Database(t, Migrations)
	r, find := core.Cached(repositories(d)), get[*pricing.Pricelist](t)
	must(t, r.Pricelists.Save(ctx, czkPricelist(t, "pricelists-unit-czk.json")))
	first := find(r.Pricelists.FindActive(ctx, shared.CZK))
	before := d.Blocks()
	for range 5 {
		if find(r.Pricelists.FindActive(ctx, shared.CZK)) != first {
			t.Error("the document was copied")
		}
	}
	if n := d.Blocks() - before; n != 0 {
		t.Errorf("%d statements for cached reads", n)
	}
	replacement := czkPricelist(t, "pricelists-sheet-czk.json")
	must(t, r.Pricelists.Save(ctx, replacement))
	testkit.Equal(t, replacement, find(r.Pricelists.FindActive(ctx, shared.CZK)))
}

func TestSeedingAndServingFromPostgres(t *testing.T) {
	ctx, d, data := t.Context(), testkit.Database(t, Migrations), seedData(t)
	for _, want := range []bool{true, false} {
		if seeded, err := SeedIfEmpty(ctx, d, data); err != nil || seeded != want {
			t.Fatal(seeded, err)
		}
	}
	bus, capacity := shared.NewEventBus(), pricing.ConstantCapacity(pricing.DefaultPricingContext())
	cmd := pricing.PriceQuoteCmd{
		QuoteId: "q", Currency: shared.CZK, PromoCode: shared.Ptr("save10"), CustomerTier: shared.Ptr(shared.TierSilver),
		Subject: pricing.Subject{CategoryId: "cat-flyers", Quantity: 500, VersionCount: 1, Components: []pricing.Component{{
			Key: shared.ComponentMain, MaterialId: "mat-coated-300gsm", TotalFlatUnits: 500, SheetsUsed: 125, GuillotineCutsPerSheet: 3,
		}}},
	}
	ctx, _ = shared.WithManualClock(ctx, shared.MustInstant("2026-06-01T10:00:00Z"))
	want, err := memory.New(bus, capacity, data).Quote(ctx, cmd)
	must(t, err)
	got, err := New(d, bus, capacity).Quote(ctx, cmd)
	must(t, err)
	testkit.EqualJSON(t, "quote", testkit.Encode(t, want), testkit.Encode(t, got))
}
