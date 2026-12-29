package pricing_test

import (
	"os"
	"testing"

	"mpbuilder/modules/pricing"
	"mpbuilder/testkit"
	"mpbuilder/wire"
)

func TestFixtures(t *testing.T) {
	testkit.RoundTrips(t, "pricing", map[string]testkit.Codec{
		"AgreementTarget":        testkit.Of[pricing.AgreementTarget](),
		"AreaTier":               testkit.Of[pricing.AreaTier](),
		"AreaTierBasis":          testkit.Of[pricing.AreaTierBasis](),
		"ChargeKind":             testkit.Of[pricing.ChargeKind](),
		"ChargePhase":            testkit.Of[pricing.ChargePhase](),
		"ComponentQuote":         testkit.Of[pricing.ComponentQuote](),
		"CustomerPriceAgreement": testkit.Of[pricing.CustomerPriceAgreement](),
		"DynamicPricingContext":  testkit.Of[pricing.DynamicPricingContext](),
		"MarginAnalysis":         testkit.Of[pricing.MarginAnalysis](),
		"MarginWarning":          testkit.Of[pricing.MarginWarning](),
		"PriceEntryId":           testkit.Of[pricing.PriceEntryId](),
		"PriceQuote":             testkit.Of[pricing.PriceQuote](),
		"Pricelist":              testkit.Of[pricing.Pricelist](),
		"PricingComponent":       testkit.Of[pricing.Component](),
		"PricingError":           testkit.Of[wire.Sum[pricing.Error]](),
		"PricingSubject":         testkit.Of[pricing.Subject](),
		"PricingTarget":          testkit.Of[pricing.Target](),
		"ProductionCostSheet":    testkit.Of[pricing.ProductionCostSheet](),
		"PromoBenefit":           testkit.Of[pricing.PromoBenefit](),
		"PromoCode":              testkit.Of[pricing.PromoCode](),
		"PromoLifecycleStatus":   testkit.Of[pricing.PromoLifecycleStatus](),
		"RateModel":              testkit.Of[pricing.RateModel](),
		"VolumeBasis":            testkit.Of[pricing.VolumeBasis](),
		"VolumeTier":             testkit.Of[pricing.VolumeTier](),
	})
}

func TestErrorMessages(t *testing.T) {
	testkit.Messages[pricing.Error](t, "pricing/PricingError.messages.json")
}

func roundTrip[T any](t *testing.T, name string, in []byte, want string) {
	t.Helper()
	v, err := wire.Decode[T](in)
	if err != nil {
		t.Errorf("%s: %v", name, err)
		return
	}
	testkit.EqualJSON(t, name, []byte(want), testkit.Encode(t, v))
}

func TestSeedFilesRoundTrip(t *testing.T) {
	check := func(file string, rt func(t *testing.T, name string, in []byte, want string)) {
		b, err := os.ReadFile("../../seed/data/" + file)
		if err != nil {
			t.Fatal(err)
		}
		rt(t, file, b, string(b))
	}
	check("pricelists-sheet-czk.json", roundTrip[[]pricing.Pricelist])
	check("pricelists-unit-czk.json", roundTrip[[]pricing.Pricelist])
	check("agreements.json", roundTrip[[]pricing.CustomerPriceAgreement])
	check("promo-codes.json", roundTrip[[]pricing.PromoCode])
	check("cost-sheets.json", roundTrip[[]pricing.ProductionCostSheet])
}

func TestMissingFieldsTakeTheirDefaults(t *testing.T) {
	roundTrip[pricing.PriceEntry](t, "price entry",
		[]byte(`{"id":"e1","target":{"FinishRate":{"finishId":"f"}},"rate":{"TieredArea":{"tiers":[{"minArea":"0","ratePerSqM":"10"}]}}}`),
		`{"id":"e1","target":{"FinishRate":{"finishId":"f","multiplyBySides":false}},"scope":{},"phase":"VariableDiscountable",
		  "rate":{"TieredArea":{"tiers":[{"minArea":"0","ratePerSqM":"10"}],"basis":"TotalJobArea"}}}`)
	roundTrip[pricing.DynamicPricingContext](t, "context", []byte(`{}`),
		`{"globalUtilisation":"0","busyPeriods":[],"expressMultiplierCap":"2"}`)
	roundTrip[pricing.SpeedSurchargePolicy](t, "speed policy", []byte(`{"speed":"Express","baseMultiplier":"1.3"}`),
		`{"speed":"Express","baseMultiplier":"1.3","queueThresholds":[],"subjectToSurge":true}`)
	roundTrip[pricing.ProductionCostSheet](t, "cost sheet", []byte(`{"currency":"CZK","entries":[]}`),
		`{"currency":"CZK","entries":[],"overheadFactor":"1"}`)
	roundTrip[pricing.Finish](t, "finish", []byte(`{"finishId":"f","finishTypeKey":"Hem"}`),
		`{"finishId":"f","finishTypeKey":"Hem","sideMultiplier":1}`)
	roundTrip[pricing.PromoCode](t, "promo", []byte(`{"id":"p","code":"P","benefit":{"FreeDelivery":{}},"constraints":{},"isActive":true}`),
		`{"id":"p","code":"P","benefit":{"FreeDelivery":{}},"isActive":true,"createdAt":"1970-01-01T00:00:00Z",
		  "constraints":{"currentUses":0,"allowedCategories":[],"allowedSegments":[],"allowedCustomerIds":[]}}`)
	component := `{"key":"main","materialId":"m","unitsPerProduct":1,"totalFlatUnits":1,"sheetsUsed":0,"guillotineCutsPerSheet":0,"areaPerUnitSqM":"1","perimeterPerUnitM":"4","finishes":[]}`
	roundTrip[pricing.Subject](t, "subject", []byte(`{"categoryId":"c","quantity":5,"components":[`+component+`]}`),
		`{"categoryId":"c","quantity":5,"versionCount":1,"components":[`+component+`],"speed":"Standard"}`)
}

func TestOptionalAmountsOfZeroAreWritten(t *testing.T) {
	roundTrip[pricing.VolumeTier](t, "tier", []byte(`{"minThreshold":"0","maxThreshold":"0","multiplier":"1"}`),
		`{"minThreshold":"0","maxThreshold":"0","multiplier":"1"}`)
	roundTrip[pricing.Finish](t, "finish", []byte(`{"finishId":"f","finishTypeKey":"Rope","sideMultiplier":1,"discreteParam":0,"linearMeters":"0.0"}`),
		`{"finishId":"f","finishTypeKey":"Rope","sideMultiplier":1,"discreteParam":0,"linearMeters":"0.0"}`)
}

func TestMalformedValuesAreRefused(t *testing.T) {
	if _, err := wire.Decode[pricing.RateModel]([]byte(`{"TieredArea":{"tiers":[]}}`)); err == nil {
		t.Error("a tiered rate without tiers was accepted")
	}
	if _, err := wire.Decode[pricing.Target]([]byte(`"GuillotineCutting"`)); err == nil {
		t.Error("a bare case name was accepted")
	}
}
