package catalog

import (
	"encoding/json/jsontext"
	"encoding/json/v2"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

type MaterialFamily string

const (
	FamilyPaper      MaterialFamily = "Paper"
	FamilySynthetic  MaterialFamily = "Synthetic"
	FamilyAdhesive   MaterialFamily = "Adhesive"
	FamilyVinyl      MaterialFamily = "Vinyl"
	FamilyCardboard  MaterialFamily = "Cardboard"
	FamilyRigidBoard MaterialFamily = "RigidBoard"
	FamilyFabric     MaterialFamily = "Fabric"
	FamilyCeramic    MaterialFamily = "Ceramic"
	FamilyMetal      MaterialFamily = "Metal"
	FamilyWood       MaterialFamily = "Wood"
	FamilyHardware   MaterialFamily = "Hardware"
)

var MaterialFamilies = []MaterialFamily{
	FamilyPaper, FamilySynthetic, FamilyAdhesive, FamilyVinyl, FamilyCardboard, FamilyRigidBoard, FamilyFabric,
	FamilyCeramic, FamilyMetal, FamilyWood, FamilyHardware,
}

func (x *MaterialFamily) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "MaterialFamily", b, MaterialFamilies)
}

// SurfaceCoating is the coating the substrate is bought with, as opposed to a finish applied after printing.
type SurfaceCoating string

const (
	CoatingUncoated        SurfaceCoating = "Uncoated"
	CoatingCoatedGloss     SurfaceCoating = "CoatedGloss"
	CoatingCoatedSilk      SurfaceCoating = "CoatedSilk"
	CoatingCoatedMatte     SurfaceCoating = "CoatedMatte"
	CoatingNaturalTextured SurfaceCoating = "NaturalTextured"
	CoatingTransparentFilm SurfaceCoating = "TransparentFilm"
	CoatingMetallic        SurfaceCoating = "Metallic"
	CoatingGlazed          SurfaceCoating = "Glazed"
)

var SurfaceCoatings = []SurfaceCoating{
	CoatingUncoated, CoatingCoatedGloss, CoatingCoatedSilk, CoatingCoatedMatte, CoatingNaturalTextured,
	CoatingTransparentFilm, CoatingMetallic, CoatingGlazed,
}

func (x *SurfaceCoating) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "SurfaceCoating", b, SurfaceCoatings)
}

type MaterialProperty string

const (
	PropertyRecyclable     MaterialProperty = "Recyclable"
	PropertyWaterResistant MaterialProperty = "WaterResistant"
	PropertyTearResistant  MaterialProperty = "TearResistant"
	PropertySelfAdhesive   MaterialProperty = "SelfAdhesive"
	PropertyTransparent    MaterialProperty = "Transparent"
	PropertySmoothSurface  MaterialProperty = "SmoothSurface"
	PropertyTextured       MaterialProperty = "Textured"
	PropertyWritable       MaterialProperty = "Writable"
	PropertyOutdoorRated   MaterialProperty = "OutdoorRated"
	PropertyFoodSafe       MaterialProperty = "FoodSafe"
	PropertyCarbonless     MaterialProperty = "Carbonless"
)

var MaterialProperties = []MaterialProperty{
	PropertyRecyclable, PropertyWaterResistant, PropertyTearResistant, PropertySelfAdhesive, PropertyTransparent,
	PropertySmoothSurface, PropertyTextured, PropertyWritable, PropertyOutdoorRated, PropertyFoodSafe,
	PropertyCarbonless,
}

func (x *MaterialProperty) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "MaterialProperty", b, MaterialProperties)
}

// MaterialWeight is the weight or thickness in the terms the substrate is sold by.
type MaterialWeight = wire.Sum[MaterialWeightCase]

type MaterialWeightCase interface {
	materialWeight()
	// GrammageGsm is false for materials without a known area density.
	GrammageGsm() (shared.PaperWeight, bool)
}

type (
	// Grammage describes paper, fabric and banner vinyl.
	Grammage struct {
		Weight shared.PaperWeight `json:"weight"`
	}
	// Thickness describes rigid boards and plastic sheets; without a density the weight of a product is unknown.
	Thickness struct {
		ThicknessMm shared.PositiveMm   `json:"thicknessMm"`
		DensityGsm  *shared.PaperWeight `json:"densityGsm,omitzero"`
	}
	// UnitWeight is the weight of one discrete blank (a mug, a stand).
	UnitWeight struct {
		Grams shared.Grams `json:"grams"`
	}
)

func (Grammage) materialWeight()   {}
func (Thickness) materialWeight()  {}
func (UnitWeight) materialWeight() {}

func (w Grammage) GrammageGsm() (shared.PaperWeight, bool) { return w.Weight, true }
func (w Thickness) GrammageGsm() (shared.PaperWeight, bool) {
	if w.DensityGsm == nil {
		return 0, false
	}
	return *w.DensityGsm, true
}
func (UnitWeight) GrammageGsm() (shared.PaperWeight, bool) { return 0, false }

var _ = wire.Register(
	wire.Case[Grammage, MaterialWeightCase]("Grammage"),
	wire.Case[Thickness, MaterialWeightCase]("Thickness"),
	wire.Case[UnitWeight, MaterialWeightCase]("UnitWeight"),
)

// MediaFormat is a stock format a material is available in.
type MediaFormat = wire.Sum[MediaFormatCase]

type MediaFormatCase interface{ mediaFormat() }

type (
	SheetStock struct {
		FormatId      shared.StockFormatId `json:"formatId"`
		SheetSize     shared.Dimension2D   `json:"sheetSize"`
		DefaultBleed  shared.NonNegativeMm `json:"defaultBleed"`
		DefaultGutter shared.NonNegativeMm `json:"defaultGutter"`
	}
	RollStock struct {
		FormatId       shared.StockFormatId `json:"formatId"`
		RollWidth      shared.PositiveMm    `json:"rollWidth"`
		PrintableWidth shared.PositiveMm    `json:"printableWidth"`
		MaxLength      *shared.PositiveMm   `json:"maxLength,omitzero"`
	}
	DiscreteBlank struct {
		BlankSize *shared.Dimension2D `json:"blankSize,omitzero"`
	}
)

func (SheetStock) mediaFormat()    {}
func (RollStock) mediaFormat()     {}
func (DiscreteBlank) mediaFormat() {}

var _ = wire.Register(
	wire.Case[SheetStock, MediaFormatCase]("SheetStock"),
	wire.Case[RollStock, MediaFormatCase]("RollStock"),
	wire.Case[DiscreteBlank, MediaFormatCase]("DiscreteBlank"),
)

type Material struct {
	Id             shared.MaterialId          `json:"id"`
	Name           shared.LocalizedString     `json:"name"`
	Family         MaterialFamily             `json:"family"`
	SurfaceCoating SurfaceCoating             `json:"surfaceCoating"`
	Weight         MaterialWeight             `json:"weight"`
	StockFormats   wire.NonEmpty[MediaFormat] `json:"stockFormats"`
	Properties     []MaterialProperty         `json:"properties"`
	Description    *shared.LocalizedString    `json:"description,omitzero"`
	Enabled        bool                       `json:"enabled" wire:"default"`
}

func (m *Material) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain Material
	v := plain{Enabled: true}
	err := json.UnmarshalDecode(dec, &v)
	*m = Material(v)
	return err
}
