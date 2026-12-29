package catalog

import (
	"encoding/json/jsontext"
	"encoding/json/v2"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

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

// PanelLayout is the number of panels along the width and the height of the unfolded sheet.
func (x FoldType) PanelLayout() (columns, rows int) {
	switch x {
	case FoldHalf:
		return 2, 1
	case FoldFrenchFold, FoldCrossFold:
		return 2, 2
	default:
		return 3, 1
	}
}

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

type BindingSpec struct {
	Method     BindingMethod `json:"method"`
	TotalPages int           `json:"totalPages"`
	SelfCover  bool          `json:"selfCover" wire:"default"`
}

type ProductDimensions = wire.Sum[ProductDimensionsCase]

type ProductDimensionsCase interface {
	productDimensions()
	FinishedBoundingBox() shared.Dimension2D
}

type (
	Flat2D struct {
		Size shared.Dimension2D `json:"size"`
	}
	// Folded2D has the size of the folded piece; the flat size follows from the fold type.
	Folded2D struct {
		FinishedSize shared.Dimension2D `json:"finishedSize"`
		FoldType     FoldType           `json:"foldType"`
	}
	// Box3D may carry the exact flat size of a custom dieline.
	Box3D struct {
		Box             shared.Dimension3D  `json:"box"`
		CustomBlankSize *shared.Dimension2D `json:"customBlankSize,omitzero"`
	}
	Circular struct {
		Diameter shared.PositiveMm `json:"diameter"`
	}
	// PrintArea is the printed area of a promotional item (T-shirt, mug).
	PrintArea struct {
		Area         shared.Dimension2D `json:"area"`
		VariantLabel *string            `json:"variantLabel,omitzero"`
	}
)

func (Flat2D) productDimensions()    {}
func (Folded2D) productDimensions()  {}
func (Box3D) productDimensions()     {}
func (Circular) productDimensions()  {}
func (PrintArea) productDimensions() {}

func (d Flat2D) FinishedBoundingBox() shared.Dimension2D   { return d.Size }
func (d Folded2D) FinishedBoundingBox() shared.Dimension2D { return d.FinishedSize }
func (d Box3D) FinishedBoundingBox() shared.Dimension2D {
	if d.CustomBlankSize != nil {
		return *d.CustomBlankSize
	}
	return d.Box.ApproximateBlank2D()
}
func (d Circular) FinishedBoundingBox() shared.Dimension2D {
	return shared.Dimension2D{Width: d.Diameter, Height: d.Diameter}
}
func (d PrintArea) FinishedBoundingBox() shared.Dimension2D { return d.Area }

var _ = wire.Register(
	wire.Case[Flat2D, ProductDimensionsCase]("Flat2D"),
	wire.Case[Folded2D, ProductDimensionsCase]("Folded2D"),
	wire.Case[Box3D, ProductDimensionsCase]("Box3D"),
	wire.Case[Circular, ProductDimensionsCase]("Circular"),
	wire.Case[PrintArea, ProductDimensionsCase]("PrintArea"),
)

// FoldOf is the fold type of a folded piece; false for all other dimensions.
func FoldOf(d ProductDimensions) (FoldType, bool) {
	folded, ok := d.V.(Folded2D)
	return folded.FoldType, ok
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

// ProductSpecs are the physical specifications of a product, without speed or delivery.
type ProductSpecs struct {
	Dimensions     ProductDimensions     `json:"dimensions"`
	Quantity       shared.Quantity       `json:"quantity"`
	VersionCount   shared.VersionCount   `json:"versionCount" wire:"default"`
	Orientation    *Orientation          `json:"orientation,omitzero"`
	Bleed          *shared.NonNegativeMm `json:"bleed,omitzero"` // overrides the bleed of the stock format
	Binding        *BindingSpec          `json:"binding,omitzero"`
	DeliveryFormat DeliveryFormat        `json:"deliveryFormat" wire:"default"`
}

// NewProductSpecs is a single version delivered as cut singles.
func NewProductSpecs(dimensions ProductDimensionsCase, quantity shared.Quantity) ProductSpecs {
	return ProductSpecs{
		Dimensions:     ProductDimensions{V: dimensions},
		Quantity:       quantity,
		VersionCount:   1,
		DeliveryFormat: DeliveryFormat{V: CutSingles{}},
	}
}

func (s *ProductSpecs) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain ProductSpecs
	v := plain(NewProductSpecs(nil, 0))
	err := json.UnmarshalDecode(dec, &v)
	*s = ProductSpecs(v)
	return err
}
