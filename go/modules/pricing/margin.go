package pricing

import (
	"encoding/json/jsontext"
	"encoding/json/v2"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

type CostEntry struct {
	Target Target    `json:"target"`
	Rate   RateModel `json:"rate"`
}

// ProductionCostSheet holds the shop's own costs in one currency. The direct cost is multiplied by OverheadFactor.
type ProductionCostSheet struct {
	Currency       shared.Currency `json:"currency"`
	Entries        []CostEntry     `json:"entries"`
	OverheadFactor shared.Decimal  `json:"overheadFactor" wire:"default"`
}

func (x *ProductionCostSheet) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain ProductionCostSheet
	v := plain{OverheadFactor: shared.One}
	if err := json.UnmarshalDecode(dec, &v); err != nil {
		return err
	}
	*x = ProductionCostSheet(v)
	return nil
}

type MarginWarning = wire.Sum[MarginWarningCase]

type MarginWarningCase interface{ marginWarning() }

type (
	BelowProductionCost struct {
		Shortfall shared.Money `json:"shortfall"`
	}
	LowMargin struct {
		ActualPercent    shared.Percentage `json:"actualPercent"`
		ThresholdPercent shared.Percentage `json:"thresholdPercent"`
	}
)

var _ = wire.Register(
	wire.Case[BelowProductionCost, MarginWarningCase]("BelowProductionCost"),
	wire.Case[LowMargin, MarginWarningCase]("LowMargin"),
)

func (BelowProductionCost) marginWarning() {}
func (LowMargin) marginWarning()           {}

// MarginAnalysis compares a quote with its production cost. MarginPercent is relative to the cost.
type MarginAnalysis struct {
	ProductionCostNet shared.Money    `json:"productionCostNet"`
	SellingPriceNet   shared.Money    `json:"sellingPriceNet"`
	MarginNet         shared.Money    `json:"marginNet"`
	MarginPercent     shared.Decimal  `json:"marginPercent"`
	IsBelowCost       bool            `json:"isBelowCost"`
	Warnings          []MarginWarning `json:"warnings"`
}
