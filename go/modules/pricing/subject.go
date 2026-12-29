package pricing

import (
	"encoding/json/jsontext"
	"encoding/json/v2"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

// Finish is a finish as far as billing cares. SideMultiplier is 1 or, for both sides, 2; the zero value bills nothing.
type Finish struct {
	FinishId       shared.FinishId `json:"finishId"`
	FinishTypeKey  string          `json:"finishTypeKey"`
	SideMultiplier int             `json:"sideMultiplier" wire:"default"`
	DiscreteParam  *int            `json:"discreteParam,omitzero"`
	LinearMeters   *shared.Decimal `json:"linearMeters,omitzero"`
}

func (x *Finish) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain Finish
	v := plain{SideMultiplier: 1}
	if err := json.UnmarshalDecode(dec, &v); err != nil {
		return err
	}
	*x = Finish(v)
	return nil
}

// Component is one physical part of the product. SheetsUsed is 0 for parts that are not printed on press sheets.
type Component struct {
	Key                    shared.ComponentKey      `json:"key"`
	MaterialId             shared.MaterialId        `json:"materialId"`
	StockFormatId          *shared.StockFormatId    `json:"stockFormatId,omitzero"`
	PrintingMethodId       *shared.PrintingMethodId `json:"printingMethodId,omitzero"`
	PrintingProcessKey     *string                  `json:"printingProcessKey,omitzero"`
	InkKey                 *InkBillingKey           `json:"inkKey,omitzero"`
	UnitsPerProduct        int                      `json:"unitsPerProduct"`
	TotalFlatUnits         int                      `json:"totalFlatUnits"`
	SheetsUsed             int                      `json:"sheetsUsed"`
	GuillotineCutsPerSheet int                      `json:"guillotineCutsPerSheet"`
	AreaPerUnitSqM         shared.SquareMeters      `json:"areaPerUnitSqM"`
	PerimeterPerUnitM      shared.Decimal           `json:"perimeterPerUnitM"`
	Finishes               []Finish                 `json:"finishes"`
}

// Subject is everything that is billed on one quote.
type Subject struct {
	CategoryId   shared.CategoryId         `json:"categoryId"`
	Quantity     shared.Quantity           `json:"quantity"`
	VersionCount shared.VersionCount       `json:"versionCount" wire:"default"`
	Components   wire.NonEmpty[Component]  `json:"components"`
	FoldKey      *string                   `json:"foldKey,omitzero"`
	BindingKey   *string                   `json:"bindingKey,omitzero"`
	Speed        shared.ManufacturingSpeed `json:"speed" wire:"default"`
}

func (x *Subject) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain Subject
	v := plain{VersionCount: 1, Speed: shared.SpeedStandard}
	if err := json.UnmarshalDecode(dec, &v); err != nil {
		return err
	}
	*x = Subject(v)
	return nil
}

type BusyPeriodMultiplier struct {
	Name                 string         `json:"name"`
	AdditionalMultiplier shared.Decimal `json:"additionalMultiplier"`
}

// DynamicPricingContext is the current load of the shop floor. Start from [DefaultPricingContext]: the zero value caps
// every multiplier at 0.
type DynamicPricingContext struct {
	GlobalUtilisation    shared.Decimal         `json:"globalUtilisation" wire:"default"`
	BusyPeriods          []BusyPeriodMultiplier `json:"busyPeriods"`
	ExpressMultiplierCap shared.Decimal         `json:"expressMultiplierCap" wire:"default"`
}

// DefaultPricingContext is an idle shop.
func DefaultPricingContext() DynamicPricingContext {
	return DynamicPricingContext{ExpressMultiplierCap: shared.Dec(2)}
}

func (x *DynamicPricingContext) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain DynamicPricingContext
	v := plain(DefaultPricingContext())
	if err := json.UnmarshalDecode(dec, &v); err != nil {
		return err
	}
	*x = DynamicPricingContext(v)
	return nil
}
