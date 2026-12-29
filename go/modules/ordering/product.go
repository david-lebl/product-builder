package ordering

import (
	"mpbuilder/shared"
	"mpbuilder/wire"
)

// The snapshot types mirror the catalog's configuration model, so an order line carries its complete production
// specification without this context depending on the catalog.

type Orientation string

const (
	OrientationPortrait  Orientation = "Portrait"
	OrientationLandscape Orientation = "Landscape"
)

var Orientations = []Orientation{OrientationPortrait, OrientationLandscape}

func (x *Orientation) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "Orientation", b, Orientations)
}

type FoldType string

const (
	FoldHalf       FoldType = "Half"
	FoldTri        FoldType = "Tri"
	FoldGate       FoldType = "Gate"
	FoldAccordion  FoldType = "Accordion"
	FoldZFold      FoldType = "ZFold"
	FoldRollFold   FoldType = "RollFold"
	FoldFrenchFold FoldType = "FrenchFold"
	FoldCrossFold  FoldType = "CrossFold"
)

var FoldTypes = []FoldType{
	FoldHalf, FoldTri, FoldGate, FoldAccordion, FoldZFold, FoldRollFold, FoldFrenchFold, FoldCrossFold,
}

func (x *FoldType) UnmarshalText(b []byte) error { return wire.DecodeEnum(x, "FoldType", b, FoldTypes) }

type Dimensions = wire.Sum[DimensionsCase]

type DimensionsCase interface{ dimensions() }

type (
	Flat2D struct {
		Size shared.Dimension2D `json:"size"`
	}
	Folded2D struct {
		FinishedSize shared.Dimension2D `json:"finishedSize"`
		FoldType     FoldType           `json:"foldType"`
	}
	Box3D struct {
		Box             shared.Dimension3D  `json:"box"`
		CustomBlankSize *shared.Dimension2D `json:"customBlankSize,omitzero"`
	}
	Circular struct {
		Diameter shared.PositiveMm `json:"diameter"`
	}
	PrintArea struct {
		Area         shared.Dimension2D `json:"area"`
		VariantLabel *string            `json:"variantLabel,omitzero"`
	}
)

func (Flat2D) dimensions()    {}
func (Folded2D) dimensions()  {}
func (Box3D) dimensions()     {}
func (Circular) dimensions()  {}
func (PrintArea) dimensions() {}

var _ = wire.Register(
	wire.Case[Flat2D, DimensionsCase]("Flat2D"),
	wire.Case[Folded2D, DimensionsCase]("Folded2D"),
	wire.Case[Box3D, DimensionsCase]("Box3D"),
	wire.Case[Circular, DimensionsCase]("Circular"),
	wire.Case[PrintArea, DimensionsCase]("PrintArea"),
)

type BindingMethod string

const (
	SaddleStitch   BindingMethod = "SaddleStitch"
	PerfectBinding BindingMethod = "PerfectBinding"
	SpiralBinding  BindingMethod = "SpiralBinding"
	WireOBinding   BindingMethod = "WireOBinding"
	CaseBinding    BindingMethod = "CaseBinding"
)

var BindingMethods = []BindingMethod{SaddleStitch, PerfectBinding, SpiralBinding, WireOBinding, CaseBinding}

func (x *BindingMethod) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "BindingMethod", b, BindingMethods)
}

type Binding struct {
	Method     BindingMethod `json:"method"`
	TotalPages int           `json:"totalPages"`
	SelfCover  bool          `json:"selfCover"`
}

type DeliveryFormat = wire.Sum[DeliveryFormatCase]

type DeliveryFormatCase interface{ deliveryFormat() }

type (
	CutSingles    struct{}
	KissCutSheets struct{}
	RollLabels    struct {
		CoreDiameterMm  int `json:"coreDiameterMm"`
		UnwindDirection int `json:"unwindDirection"`
	}
	PackedUnits struct{}
)

func (CutSingles) deliveryFormat()    {}
func (KissCutSheets) deliveryFormat() {}
func (RollLabels) deliveryFormat()    {}
func (PackedUnits) deliveryFormat()   {}

var _ = wire.Register(
	wire.Case[CutSingles, DeliveryFormatCase]("CutSingles"),
	wire.Case[KissCutSheets, DeliveryFormatCase]("KissCutSheets"),
	wire.Case[RollLabels, DeliveryFormatCase]("RollLabels"),
	wire.Case[PackedUnits, DeliveryFormatCase]("PackedUnits"),
)

// ProductSpecSnapshot is the physical specification; quantity and versions are on the line itself.
type ProductSpecSnapshot struct {
	Dimensions     Dimensions           `json:"dimensions"`
	Orientation    *Orientation         `json:"orientation,omitzero"` // nil for circular products, packaging, …
	Bleed          shared.NonNegativeMm `json:"bleed"`                // the effective one: chosen or the process default
	Binding        *Binding             `json:"binding,omitzero"`
	DeliveryFormat DeliveryFormat       `json:"deliveryFormat"`
}

type ComponentSnapshot struct {
	Key              shared.ComponentKey      `json:"key"`
	MaterialId       shared.MaterialId        `json:"materialId"`
	MaterialName     shared.LocalizedString   `json:"materialName"`
	PrintingMethodId *shared.PrintingMethodId `json:"printingMethodId,omitzero"`
	Ink              *InkSnapshot             `json:"ink,omitzero"` // nil for unprinted components
	Finishes         []FinishSnapshot         `json:"finishes"`
	FlatSize         shared.Dimension2D       `json:"flatSize"`
	FinishedSize     shared.Dimension2D       `json:"finishedSize"`
	SheetsUsed       int                      `json:"sheetsUsed"`
}

// ProductSnapshot is the frozen product specification of a cart or order line.
type ProductSnapshot struct {
	CategoryId     shared.CategoryId                `json:"categoryId"`
	CategoryName   shared.LocalizedString           `json:"categoryName"`
	CatalogVersion shared.Version                   `json:"catalogVersion"`
	Components     wire.NonEmpty[ComponentSnapshot] `json:"components"`
	Specs          ProductSpecSnapshot              `json:"specs"`
	SummaryNotes   *string                          `json:"summaryNotes,omitzero"`
}

// Component is the component with the key, else the first one.
func (p *ProductSnapshot) Component(key shared.ComponentKey) ComponentSnapshot {
	for _, c := range p.Components {
		if c.Key == key {
			return c
		}
	}
	return p.Components[0]
}

// ExpectedArtworkPages is the number of pages the artwork for a component must have: the bound pages for the body of a
// booklet (without a separate four-page cover), else one per printed side.
func (p *ProductSnapshot) ExpectedArtworkPages(key shared.ComponentKey) int {
	c := p.Component(key)
	if b := p.Specs.Binding; b != nil && c.Key == shared.ComponentBody {
		if b.SelfCover {
			return max(1, b.TotalPages)
		}
		return max(1, b.TotalPages-4)
	}
	if c.Ink != nil && c.Ink.IsDoubleSided() {
		return 2
	}
	return 1
}

// LinePriceSnapshot is the frozen price of one copy of a line.
type LinePriceSnapshot struct {
	QuoteId          shared.QuoteId     `json:"quoteId"`
	PricelistId      shared.PricelistId `json:"pricelistId"`
	PricelistVersion shared.Version     `json:"pricelistVersion"`
	Currency         shared.Currency    `json:"currency"`
	NetAmount        shared.Money       `json:"netAmount"`
	TaxRate          shared.TaxRate     `json:"taxRate"`
	TaxAmount        shared.Money       `json:"taxAmount"`
	GrossAmount      shared.Money       `json:"grossAmount"`
}

// AppliedPromoSnapshot is the frozen discount of a whole cart or order, as evaluated by pricing.
type AppliedPromoSnapshot struct {
	CodeId       shared.DiscountCodeId `json:"codeId"`
	Code         shared.NonEmptyString `json:"code"`
	DiscountNet  shared.Money          `json:"discountNet"`
	FreeDelivery bool                  `json:"freeDelivery" wire:"default"`
}
