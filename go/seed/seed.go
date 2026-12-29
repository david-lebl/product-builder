// Package seed is the catalog and pricing every new server starts with, production included.
//
// Each call decodes a new copy, which the caller may keep and change.
package seed

import (
	"embed"
	"encoding/json/v2"
	"fmt"

	"mpbuilder/modules/catalog"
	"mpbuilder/modules/manufacturing"
	"mpbuilder/modules/pricing"
)

//go:embed data
var files embed.FS

func load[A any](name string) (v A) {
	b, err := files.ReadFile("data/" + name)
	if err == nil {
		err = json.Unmarshal(b, &v)
	}
	if err != nil {
		panic(fmt.Sprintf("seed data %s: %v", name, err))
	}
	return v
}

func Catalog() *catalog.ProductCatalog { return load[*catalog.ProductCatalog]("catalog.json") }

func Ruleset() *catalog.CompatibilityRuleset {
	return load[*catalog.CompatibilityRuleset]("ruleset.json")
}

// Pricelists are the USD and the CZK pricelist. The usual CZK one prices press sheets; unitCzk selects the one that
// prices finished units instead.
func Pricelists(unitCzk bool) []*pricing.Pricelist {
	if unitCzk {
		return load[[]*pricing.Pricelist]("pricelists-unit-czk.json")
	}
	return load[[]*pricing.Pricelist]("pricelists-sheet-czk.json")
}

func Agreements() []*pricing.CustomerPriceAgreement {
	return load[[]*pricing.CustomerPriceAgreement]("agreements.json")
}

func PromoCodes() []pricing.PromoCode { return load[[]pricing.PromoCode]("promo-codes.json") }

func CostSheets() []*pricing.ProductionCostSheet {
	return load[[]*pricing.ProductionCostSheet]("cost-sheets.json")
}

// Pricing is everything the pricing context starts with; see [Pricelists] for unitCzk.
func Pricing(unitCzk bool) pricing.MasterData {
	return pricing.MasterData{
		Pricelists: Pricelists(unitCzk),
		Agreements: Agreements(),
		PromoCodes: PromoCodes(),
		CostSheets: CostSheets(),
	}
}

func SpeedPolicies() []manufacturing.SpeedAvailabilityPolicy {
	return load[[]manufacturing.SpeedAvailabilityPolicy]("speed-policies.json")
}
