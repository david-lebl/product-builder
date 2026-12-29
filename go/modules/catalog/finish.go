package catalog

import (
	"encoding/json/jsontext"
	"encoding/json/v2"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

type FinishSide string

const (
	SideFront FinishSide = "Front"
	SideBack  FinishSide = "Back"
	SideBoth  FinishSide = "Both"
)

var FinishSides = []FinishSide{SideFront, SideBack, SideBoth}

func (x *FinishSide) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "FinishSide", b, FinishSides)
}

// FinishSidePolicy says which sides a finish may be applied to.
type FinishSidePolicy = wire.Sum[FinishSidePolicyCase]

type FinishSidePolicyCase interface{ finishSidePolicy() }

type (
	SideNotApplicable struct{}
	SideFixed         struct {
		Side FinishSide `json:"side"`
	}
	SideSelectable struct {
		Allowed []FinishSide `json:"allowed"`
		Default FinishSide   `json:"default"`
	}
)

func (SideNotApplicable) finishSidePolicy() {}
func (SideFixed) finishSidePolicy()         {}
func (SideSelectable) finishSidePolicy()    {}

var _ = wire.Register(
	wire.Case[SideNotApplicable, FinishSidePolicyCase]("NotApplicable"),
	wire.Case[SideFixed, FinishSidePolicyCase]("Fixed"),
	wire.Case[SideSelectable, FinishSidePolicyCase]("Selectable"),
)

type FoilColor string

const (
	FoilGold        FoilColor = "Gold"
	FoilSilver      FoilColor = "Silver"
	FoilCopper      FoilColor = "Copper"
	FoilRoseGold    FoilColor = "RoseGold"
	FoilHolographic FoilColor = "Holographic"
)

var FoilColors = []FoilColor{FoilGold, FoilSilver, FoilCopper, FoilRoseGold, FoilHolographic}

func (x *FoilColor) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "FoilColor", b, FoilColors)
}

// FinishParamSchema says which [FinishParams] a finish requires. Bounds are inclusive.
type FinishParamSchema = wire.Sum[FinishParamSchemaCase]

type FinishParamSchemaCase interface{ finishParamSchema() }

type (
	NoParams           struct{}
	RoundCornersSchema struct {
		AllowedCornerCounts []int `json:"allowedCornerCounts"`
		MinRadiusMm         int   `json:"minRadiusMm"`
		MaxRadiusMm         int   `json:"maxRadiusMm"`
	}
	FoilColorSchema struct {
		AllowedColors []FoilColor `json:"allowedColors"`
	}
	GrommetSpacingSchema struct {
		AllowedSpacingsMm []int `json:"allowedSpacingsMm"`
	}
	PerforationSchema struct {
		MinPitchMm int `json:"minPitchMm"`
		MaxPitchMm int `json:"maxPitchMm"`
	}
	LinearLengthSchema struct {
		MinMeters shared.Decimal `json:"minMeters"`
		MaxMeters shared.Decimal `json:"maxMeters"`
	}
	CreaseCountSchema struct {
		MinCreases int `json:"minCreases"`
		MaxCreases int `json:"maxCreases"`
	}
)

func (NoParams) finishParamSchema()             {}
func (RoundCornersSchema) finishParamSchema()   {}
func (FoilColorSchema) finishParamSchema()      {}
func (GrommetSpacingSchema) finishParamSchema() {}
func (PerforationSchema) finishParamSchema()    {}
func (LinearLengthSchema) finishParamSchema()   {}
func (CreaseCountSchema) finishParamSchema()    {}

var _ = wire.Register(
	wire.Case[NoParams, FinishParamSchemaCase]("NoParams"),
	wire.Case[RoundCornersSchema, FinishParamSchemaCase]("RoundCornersSchema"),
	wire.Case[FoilColorSchema, FinishParamSchemaCase]("FoilColorSchema"),
	wire.Case[GrommetSpacingSchema, FinishParamSchemaCase]("GrommetSpacingSchema"),
	wire.Case[PerforationSchema, FinishParamSchemaCase]("PerforationSchema"),
	wire.Case[LinearLengthSchema, FinishParamSchemaCase]("LinearLengthSchema"),
	wire.Case[CreaseCountSchema, FinishParamSchemaCase]("CreaseCountSchema"),
)

type FinishParams = wire.Sum[FinishParamsCase]

type FinishParamsCase interface {
	finishParams()
	// NumericMetric is the number a [FinishParamMax] rule limits, if the parameters have one.
	NumericMetric() (shared.Decimal, bool)
}

type (
	RoundCorners struct {
		CornerCount int `json:"cornerCount"`
		RadiusMm    int `json:"radiusMm"`
	}
	FoilStamping struct {
		Color FoilColor `json:"color"`
	}
	Grommets struct {
		SpacingMm int `json:"spacingMm"`
	}
	Perforation struct {
		PitchMm int `json:"pitchMm"`
	}
	LinearLength struct {
		LengthMeters shared.Decimal `json:"lengthMeters"`
	}
	Scoring struct {
		CreaseCount int `json:"creaseCount"`
	}
)

func (RoundCorners) finishParams() {}
func (FoilStamping) finishParams() {}
func (Grommets) finishParams()     {}
func (Perforation) finishParams()  {}
func (LinearLength) finishParams() {}
func (Scoring) finishParams()      {}

func (p RoundCorners) NumericMetric() (shared.Decimal, bool) { return metric(p.CornerCount), true }
func (FoilStamping) NumericMetric() (shared.Decimal, bool)   { return shared.Decimal{}, false }
func (p Grommets) NumericMetric() (shared.Decimal, bool)     { return metric(p.SpacingMm), true }
func (p Perforation) NumericMetric() (shared.Decimal, bool)  { return metric(p.PitchMm), true }
func (p LinearLength) NumericMetric() (shared.Decimal, bool) { return p.LengthMeters, true }
func (p Scoring) NumericMetric() (shared.Decimal, bool)      { return metric(p.CreaseCount), true }

func metric(n int) shared.Decimal { return shared.Dec(int64(n)) }

var _ = wire.Register(
	wire.Case[RoundCorners, FinishParamsCase]("RoundCorners"),
	wire.Case[FoilStamping, FinishParamsCase]("FoilStamping"),
	wire.Case[Grommets, FinishParamsCase]("Grommets"),
	wire.Case[Perforation, FinishParamsCase]("Perforation"),
	wire.Case[LinearLength, FinishParamsCase]("LinearLength"),
	wire.Case[Scoring, FinishParamsCase]("Scoring"),
)

type Finish struct {
	Id          shared.FinishId         `json:"id"`
	Name        shared.LocalizedString  `json:"name"`
	FinishType  FinishType              `json:"finishType"`
	SidePolicy  FinishSidePolicy        `json:"sidePolicy"`
	ParamSchema FinishParamSchema       `json:"paramSchema" wire:"default"`
	Description *shared.LocalizedString `json:"description,omitzero"`
	Enabled     bool                    `json:"enabled" wire:"default"`
}

func (f *Finish) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain Finish
	v := plain{ParamSchema: FinishParamSchema{V: NoParams{}}, Enabled: true}
	err := json.UnmarshalDecode(dec, &v)
	*f = Finish(v)
	return err
}

// FinishSelection is a finish as the customer asks for it.
type FinishSelection struct {
	FinishId      shared.FinishId `json:"finishId"`
	RequestedSide *FinishSide     `json:"requestedSide,omitzero"`
	Params        *FinishParams   `json:"params,omitzero"`
}

// SelectedFinish is a validated selection with its side resolved.
type SelectedFinish struct {
	Finish      Finish        `json:"finish"`
	AppliedSide *FinishSide   `json:"appliedSide,omitzero"`
	Params      *FinishParams `json:"params,omitzero"`
}

func (s SelectedFinish) SideMultiplier() int {
	if s.AppliedSide != nil && *s.AppliedSide == SideBoth {
		return 2
	}
	return 1
}
