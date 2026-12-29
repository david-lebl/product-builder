package catalog_test

import (
	"encoding/json/v2"
	"os"
	"path/filepath"
	"testing"

	. "mpbuilder/modules/catalog"
	"mpbuilder/testkit"
	"mpbuilder/wire"
)

func TestFixtures(t *testing.T) {
	testkit.RoundTrips(t, "catalog", map[string]testkit.Codec{
		"BindingMethod": testkit.Of[BindingMethod](), "BindingPredicate": testkit.Of[BindingPredicate](),
		"CatalogError": testkit.Of[wire.Sum[Error]](), "CatalogGroup": testkit.Of[CatalogGroup](),
		"CompatibilityRule": testkit.Of[CompatibilityRule](), "CompatibilityRuleset": testkit.Of[CompatibilityRuleset](),
		"ComponentPredicate": testkit.Of[ComponentPredicate](), "ComponentPreset": testkit.Of[ComponentPreset](),
		"ComponentSelection": testkit.Of[ComponentSelection](), "ComponentTemplate": testkit.Of[ComponentTemplate](),
		"ComponentWeight": testkit.Of[ComponentWeight](), "ConfigPredicate": testkit.Of[ConfigPredicate](),
		"ConfigurationId": testkit.Of[ConfigurationId](), "ConfigurationResult": testkit.Of[ConfigurationResult](),
		"ConfigureProductCmd": testkit.Of[ConfigureProductCmd](), "ConfiguredComponent": testkit.Of[ConfiguredComponent](),
		"ConfiguredProduct": testkit.Of[ConfiguredProduct](), "DeliveryFormat": testkit.Of[DeliveryFormat](),
		"DimensionPredicate": testkit.Of[DimensionPredicate](), "Finish": testkit.Of[Finish](),
		"FinishCategory": testkit.Of[FinishCategory](), "FinishParamSchema": testkit.Of[FinishParamSchema](),
		"FinishParams": testkit.Of[FinishParams](), "FinishSide": testkit.Of[FinishSide](),
		"FinishSidePolicy": testkit.Of[FinishSidePolicy](), "FinishType": testkit.Of[FinishType](),
		"FoilColor": testkit.Of[FoilColor](), "FoldPredicate": testkit.Of[FoldPredicate](),
		"FoldType": testkit.Of[FoldType](), "ImpositionResult": testkit.Of[ImpositionResult](),
		"Material": testkit.Of[Material](), "MaterialFamily": testkit.Of[MaterialFamily](),
		"MaterialProperty": testkit.Of[MaterialProperty](), "MaterialWeight": testkit.Of[MaterialWeight](),
		"MediaFormat": testkit.Of[MediaFormat](), "Orientation": testkit.Of[Orientation](),
		"PresetId": testkit.Of[PresetId](), "PrintingMethod": testkit.Of[PrintingMethod](),
		"PrintingProcessType": testkit.Of[PrintingProcessType](), "ProcessInk": testkit.Of[ProcessInk](),
		"ProductCatalog": testkit.Of[ProductCatalog](), "ProductCategory": testkit.Of[ProductCategory](),
		"ProductDimensions": testkit.Of[ProductDimensions](), "ProductSpecs": testkit.Of[ProductSpecs](),
		"QuantityPredicate": testkit.Of[QuantityPredicate](), "RuleId": testkit.Of[RuleId](),
		"RuleScope": testkit.Of[RuleScope](), "RuleSeverity": testkit.Of[RuleSeverity](),
		"ShowcaseListing": testkit.Of[ShowcaseListing](), "SpecialInk": testkit.Of[SpecialInk](),
		"SurfaceCoating": testkit.Of[SurfaceCoating](),
	})
}

func TestErrorMessages(t *testing.T) {
	testkit.Messages[Error](t, "catalog/CatalogError.messages.json")
}

func TestSeedDocumentsRoundTrip(t *testing.T) {
	c, r := seedCatalog(t), seedRuleset(t)
	testkit.EqualJSON(t, "catalog.json", seedFile(t, "catalog.json"), testkit.Encode(t, c))
	testkit.EqualJSON(t, "ruleset.json", seedFile(t, "ruleset.json"), testkit.Encode(t, r))
}

func seedCatalog(t testing.TB) *ProductCatalog { return seed[ProductCatalog](t, "catalog.json") }
func seedRuleset(t testing.TB) *CompatibilityRuleset {
	return seed[CompatibilityRuleset](t, "ruleset.json")
}

func seed[Doc any](t testing.TB, name string) *Doc {
	t.Helper()
	var doc Doc
	if err := json.Unmarshal(seedFile(t, name), &doc); err != nil {
		t.Fatal(err)
	}
	return &doc
}

func seedFile(t testing.TB, name string) []byte {
	t.Helper()
	b, err := os.ReadFile(filepath.Join(testkit.FixtureDir(), "../seed/data", name))
	if err != nil {
		t.Fatal(err)
	}
	return b
}
