package pricing

import (
	"encoding/json/jsontext"
	"encoding/json/v2"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

// AreaTierBasis is the area compared with the tier thresholds.
type AreaTierBasis string

const (
	PerItemArea  AreaTierBasis = "PerItemArea"
	TotalJobArea AreaTierBasis = "TotalJobArea"
)

var AreaTierBases = []AreaTierBasis{PerItemArea, TotalJobArea}

func (x *AreaTierBasis) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "AreaTierBasis", b, AreaTierBases)
}

type AreaTier struct {
	MinArea    shared.SquareMeters `json:"minArea"`
	RatePerSqM shared.Money        `json:"ratePerSqM"`
}

// RateModel is how a charge scales, whatever is charged.
type RateModel = wire.Sum[RateModelCase]

type RateModelCase interface{ rateModel() }

type (
	PerUnit struct {
		Rate shared.Money `json:"rate"`
	}
	PerSheet struct {
		Rate shared.Money `json:"rate"`
	}
	PerSqMeter struct {
		Rate            shared.Money         `json:"rate"`
		MinBillableArea *shared.SquareMeters `json:"minBillableArea,omitzero"`
	}
	TieredArea struct {
		Tiers wire.NonEmpty[AreaTier] `json:"tiers"`
		Basis AreaTierBasis           `json:"basis" wire:"default"`
	}
	PerLinearMeter struct {
		Rate shared.Money `json:"rate"`
	}
	PerPerimeterMeter struct {
		Rate shared.Money `json:"rate"`
	}
	// ByDiscreteParam looks the rate up by a finish parameter (crease count, grommet spacing in mm).
	ByDiscreteParam struct {
		Rates       map[int]shared.Money `json:"rates"`
		ScaleByArea bool                 `json:"scaleByArea" wire:"default"`
	}
	FlatFee struct {
		Amount shared.Money `json:"amount"`
	}
)

var _ = wire.Register(
	wire.Case[PerUnit, RateModelCase]("PerUnit"),
	wire.Case[PerSheet, RateModelCase]("PerSheet"),
	wire.Case[PerSqMeter, RateModelCase]("PerSqMeter"),
	wire.Case[TieredArea, RateModelCase]("TieredArea"),
	wire.Case[PerLinearMeter, RateModelCase]("PerLinearMeter"),
	wire.Case[PerPerimeterMeter, RateModelCase]("PerPerimeterMeter"),
	wire.Case[ByDiscreteParam, RateModelCase]("ByDiscreteParam"),
	wire.Case[FlatFee, RateModelCase]("FlatFee"),
)

func (x *TieredArea) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain TieredArea
	v := plain{Basis: TotalJobArea}
	if err := json.UnmarshalDecode(dec, &v); err != nil {
		return err
	}
	*x = TieredArea(v)
	return nil
}

func (PerUnit) rateModel()           {}
func (PerSheet) rateModel()          {}
func (PerSqMeter) rateModel()        {}
func (TieredArea) rateModel()        {}
func (PerLinearMeter) rateModel()    {}
func (PerPerimeterMeter) rateModel() {}
func (ByDiscreteParam) rateModel()   {}
func (FlatFee) rateModel()           {}
