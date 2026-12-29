package catalog

import (
	"mpbuilder/shared"
	"mpbuilder/wire"
)

type ComponentSelection struct {
	Key              shared.ComponentKey      `json:"key"`
	MaterialId       shared.MaterialId        `json:"materialId"`
	PrintingMethodId *shared.PrintingMethodId `json:"printingMethodId,omitzero"`
	InkConfiguration *InkConfiguration        `json:"inkConfiguration,omitzero"`
	Finishes         []FinishSelection        `json:"finishes"`
}

type ConfigureProductCmd struct {
	ConfigurationId ConfigurationId                   `json:"configurationId"`
	CategoryId      shared.CategoryId                 `json:"categoryId"`
	Components      wire.NonEmpty[ComponentSelection] `json:"components"`
	Specs           ProductSpecs                      `json:"specs"`
}

// ImpositionResult says how the flat units of a component are laid out on its stock.
type ImpositionResult = wire.Sum[ImpositionResultCase]

type ImpositionResultCase interface{ impositionResult() }

type (
	SheetImposition struct {
		StockFormatId          shared.StockFormatId `json:"stockFormatId"`
		SheetSize              shared.Dimension2D   `json:"sheetSize"`
		PiecesPerSheet         int                  `json:"piecesPerSheet"`
		SheetsNeeded           int                  `json:"sheetsNeeded"`
		GuillotineCutsPerSheet int                  `json:"guillotineCutsPerSheet"`
		WasteRatio             shared.Decimal       `json:"wasteRatio"`
	}
	RollImposition struct {
		StockFormatId    shared.StockFormatId `json:"stockFormatId"`
		RollWidth        shared.PositiveMm    `json:"rollWidth"`
		PiecesAcrossRoll int                  `json:"piecesAcrossRoll"`
		LinearMetersUsed shared.Decimal       `json:"linearMetersUsed"`
		TotalAreaSqM     shared.SquareMeters  `json:"totalAreaSqM"`
	}
	DiscreteUnit struct {
		TotalUnits int `json:"totalUnits"`
	}
)

func (SheetImposition) impositionResult() {}
func (RollImposition) impositionResult()  {}
func (DiscreteUnit) impositionResult()    {}

var _ = wire.Register(
	wire.Case[SheetImposition, ImpositionResultCase]("SheetImposition"),
	wire.Case[RollImposition, ImpositionResultCase]("RollImposition"),
	wire.Case[DiscreteUnit, ImpositionResultCase]("DiscreteUnit"),
)

type ComponentGeometry struct {
	FinishedSize      shared.Dimension2D  `json:"finishedSize"`
	FlatSize          shared.Dimension2D  `json:"flatSize"` // unfolded, as printed
	UnitsPerProduct   int                 `json:"unitsPerProduct"`
	TotalFlatUnits    int                 `json:"totalFlatUnits"`
	AreaPerUnitSqM    shared.SquareMeters `json:"areaPerUnitSqM"`
	PerimeterPerUnitM shared.Decimal      `json:"perimeterPerUnitM"`
	Imposition        ImpositionResult    `json:"imposition"`
}

type ComponentWeight struct {
	Key              shared.ComponentKey `json:"key"`
	WeightPerProduct shared.Grams        `json:"weightPerProduct"`
	TotalWeight      shared.Grams        `json:"totalWeight"`
}

type WeightSummary struct {
	Components       wire.NonEmpty[ComponentWeight] `json:"components"`
	WeightPerProduct shared.Grams                   `json:"weightPerProduct"`
	TotalWeight      shared.Grams                   `json:"totalWeight"`
}

type PrintSpec struct {
	PrintingMethod PrintingMethod   `json:"printingMethod"`
	Ink            InkConfiguration `json:"ink"`
}

type ConfiguredComponent struct {
	Key      shared.ComponentKey `json:"key"`
	Material Material            `json:"material"`
	Print    *PrintSpec          `json:"print,omitzero"` // nil for unprinted components
	Finishes []SelectedFinish    `json:"finishes"`
	Geometry ComponentGeometry   `json:"geometry"`
}

type ConfiguredProduct struct {
	Id             ConfigurationId                    `json:"id"`
	CatalogVersion shared.Version                     `json:"catalogVersion"`
	RulesetVersion shared.Version                     `json:"rulesetVersion"`
	CategoryId     shared.CategoryId                  `json:"categoryId"`
	CategoryName   shared.LocalizedString             `json:"categoryName"`
	Components     wire.NonEmpty[ConfiguredComponent] `json:"components"`
	Specs          ProductSpecs                       `json:"specs"`
	Weight         *WeightSummary                     `json:"weight,omitzero"` // nil when a component's weight is unknown
}

type ConfigurationWarning struct {
	RuleId RuleId                 `json:"ruleId"`
	Reason shared.LocalizedString `json:"reason"`
}

type ConfigurationResult struct {
	Product  ConfiguredProduct      `json:"product"`
	Warnings []ConfigurationWarning `json:"warnings"`
}
