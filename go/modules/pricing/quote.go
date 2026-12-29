package pricing

import (
	"mpbuilder/shared"
	"mpbuilder/wire"
)

// ChargeKind classifies a line of a quote; clients turn it into text.
type ChargeKind = wire.Sum[ChargeKindCase]

type ChargeKindCase interface{ chargeKind() }

type (
	MaterialCharge struct {
		MaterialId    shared.MaterialId     `json:"materialId"`
		StockFormatId *shared.StockFormatId `json:"stockFormatId,omitzero"`
	}
	CuttingCharge struct {
		CutsPerSheet int `json:"cutsPerSheet"`
	}
	InkCharge struct {
		PrintingMethodId shared.PrintingMethodId `json:"printingMethodId"`
		InkKey           InkBillingKey           `json:"inkKey"`
	}
	FinishCharge struct {
		FinishId      shared.FinishId `json:"finishId"`
		FinishTypeKey string          `json:"finishTypeKey"`
	}
	PrintingMethodCharge struct {
		PrintingMethodId shared.PrintingMethodId `json:"printingMethodId"`
	}
	PrintingProcessCharge struct {
		ProcessKey string `json:"processKey"`
	}
	CategoryCharge struct {
		CategoryId shared.CategoryId `json:"categoryId"`
	}
	FoldCharge struct {
		FoldKey string `json:"foldKey"`
	}
	BindingCharge struct {
		BindingKey string `json:"bindingKey"`
	}
	VersionChangeCharge struct {
		ExtraVersions int `json:"extraVersions"`
	}
	SpeedAdjustment struct {
		Speed               shared.ManufacturingSpeed `json:"speed"`
		EffectiveMultiplier shared.Decimal            `json:"effectiveMultiplier"`
	}
	SetupFee struct {
		Target Target `json:"target"`
	}
	MinimumOrderAdjustment struct {
		FloorNet      shared.Money `json:"floorNet"`
		CalculatedNet shared.Money `json:"calculatedNet"`
	}
	PromoDiscount struct {
		CodeId shared.DiscountCodeId `json:"codeId"`
		Code   string                `json:"code"`
	}
)

var _ = wire.Register(
	wire.Case[MaterialCharge, ChargeKindCase]("MaterialCharge"),
	wire.Case[CuttingCharge, ChargeKindCase]("CuttingCharge"),
	wire.Case[InkCharge, ChargeKindCase]("InkCharge"),
	wire.Case[FinishCharge, ChargeKindCase]("FinishCharge"),
	wire.Case[PrintingMethodCharge, ChargeKindCase]("PrintingMethodCharge"),
	wire.Case[PrintingProcessCharge, ChargeKindCase]("PrintingProcessCharge"),
	wire.Case[CategoryCharge, ChargeKindCase]("CategoryCharge"),
	wire.Case[FoldCharge, ChargeKindCase]("FoldCharge"),
	wire.Case[BindingCharge, ChargeKindCase]("BindingCharge"),
	wire.Case[VersionChangeCharge, ChargeKindCase]("VersionChangeCharge"),
	wire.Case[SpeedAdjustment, ChargeKindCase]("SpeedAdjustment"),
	wire.Case[SetupFee, ChargeKindCase]("SetupFee"),
	wire.Case[MinimumOrderAdjustment, ChargeKindCase]("MinimumOrderAdjustment"),
	wire.Case[PromoDiscount, ChargeKindCase]("PromoDiscount"),
)

func (MaterialCharge) chargeKind()         {}
func (CuttingCharge) chargeKind()          {}
func (InkCharge) chargeKind()              {}
func (FinishCharge) chargeKind()           {}
func (PrintingMethodCharge) chargeKind()   {}
func (PrintingProcessCharge) chargeKind()  {}
func (CategoryCharge) chargeKind()         {}
func (FoldCharge) chargeKind()             {}
func (BindingCharge) chargeKind()          {}
func (VersionChangeCharge) chargeKind()    {}
func (SpeedAdjustment) chargeKind()        {}
func (SetupFee) chargeKind()               {}
func (MinimumOrderAdjustment) chargeKind() {}
func (PromoDiscount) chargeKind()          {}

type ChargeLine struct {
	Kind         ChargeKind           `json:"kind"`
	ComponentKey *shared.ComponentKey `json:"componentKey,omitzero"`
	UnitPrice    shared.Money         `json:"unitPrice"`
	Quantity     shared.Decimal       `json:"quantity"`
	Total        shared.Money         `json:"total"`
}

type ComponentQuote struct {
	Key          shared.ComponentKey `json:"key"`
	MaterialLine ChargeLine          `json:"materialLine"`
	CuttingLine  *ChargeLine         `json:"cuttingLine,omitzero"`
	InkLine      *ChargeLine         `json:"inkLine,omitzero"`
	FinishLines  []ChargeLine        `json:"finishLines"`
	SheetsUsed   int                 `json:"sheetsUsed"`
}

func (q ComponentQuote) TotalNet() shared.Money {
	total := q.MaterialLine.Total
	if q.CuttingLine != nil {
		total = total.Add(q.CuttingLine.Total)
	}
	if q.InkLine != nil {
		total = total.Add(q.InkLine.Total)
	}
	for _, l := range q.FinishLines {
		total = total.Add(l.Total)
	}
	return total.Rounded()
}

type TaxSummary struct {
	Rate        shared.TaxRate `json:"rate"`
	NetAmount   shared.Money   `json:"netAmount"`
	TaxAmount   shared.Money   `json:"taxAmount"`
	GrossAmount shared.Money   `json:"grossAmount"`
}

// PriceQuote is a price with every step that led to it.
type PriceQuote struct {
	QuoteId               shared.QuoteId                `json:"quoteId"`
	PricelistId           shared.PricelistId            `json:"pricelistId"`
	PricelistVersion      shared.Version                `json:"pricelistVersion"`
	Currency              shared.Currency               `json:"currency"`
	Quantity              shared.Quantity               `json:"quantity"`
	VersionCount          shared.VersionCount           `json:"versionCount"`
	ComponentQuotes       wire.NonEmpty[ComponentQuote] `json:"componentQuotes"`
	OrderCharges          []ChargeLine                  `json:"orderCharges"`
	VariableSubtotalNet   shared.Money                  `json:"variableSubtotalNet"`
	VolumeMultiplier      shared.Decimal                `json:"volumeMultiplier"`
	DiscountedSubtotalNet shared.Money                  `json:"discountedSubtotalNet"`
	SpeedAdjustment       *ChargeLine                   `json:"speedAdjustment,omitzero"`
	SetupFees             []ChargeLine                  `json:"setupFees"`
	MinimumAdjustment     *ChargeLine                   `json:"minimumAdjustment,omitzero"`
	PromoDiscount         *ChargeLine                   `json:"promoDiscount,omitzero"`
	Tax                   TaxSummary                    `json:"tax"`
	NetTotal              shared.Money                  `json:"netTotal"`
	GrossTotal            shared.Money                  `json:"grossTotal"`
	CalculatedAt          shared.Instant                `json:"calculatedAt"`
}

// SpeedMultiplierSummary is the current price effect of a speed tier, including the capacity surge.
type SpeedMultiplierSummary struct {
	Speed               shared.ManufacturingSpeed `json:"speed"`
	BaseMultiplier      shared.Decimal            `json:"baseMultiplier"`
	EffectiveMultiplier shared.Decimal            `json:"effectiveMultiplier"`
	SurchargePercent    shared.Decimal            `json:"surchargePercent"`
}
