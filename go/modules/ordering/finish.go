package ordering

import (
	"encoding/json/jsontext"
	"encoding/json/v2"
	"slices"
	"strconv"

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
	return wire.DecodeEnum(x, "Side", b, FinishSides)
}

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

// FinishParams are the settings of a finish.
type FinishParams = wire.Sum[FinishParamsCase]

type FinishParamsCase interface{ finishParams() }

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

var _ = wire.Register(
	wire.Case[RoundCorners, FinishParamsCase]("RoundCorners"),
	wire.Case[FoilStamping, FinishParamsCase]("FoilStamping"),
	wire.Case[Grommets, FinishParamsCase]("Grommets"),
	wire.Case[Perforation, FinishParamsCase]("Perforation"),
	wire.Case[LinearLength, FinishParamsCase]("LinearLength"),
	wire.Case[Scoring, FinishParamsCase]("Scoring"),
)

// FinishSnapshot is a frozen finish selection of a component.
type FinishSnapshot struct {
	FinishId   shared.FinishId        `json:"finishId"`
	Name       shared.LocalizedString `json:"name"`
	FinishType string                 `json:"finishType"`      // the catalog's finish type key, such as "Lamination"
	Side       *FinishSide            `json:"side,omitzero"`   // nil for finishes without a side (die cut, grommets)
	Params     *FinishParams          `json:"params,omitzero"` // nil for finishes without settings
}

// InkProcess is the base ink set of one side.
type InkProcess = wire.Sum[InkProcessCase]

type InkProcessCase interface {
	inkProcess()
	ChannelCount() int
}

type (
	InkNone          struct{}
	InkGrayscale     struct{}
	InkCMYK          struct{}
	InkExtendedGamut struct {
		Channels int `json:"channels"`
	}
)

func (InkNone) inkProcess()          {}
func (InkGrayscale) inkProcess()     {}
func (InkCMYK) inkProcess()          {}
func (InkExtendedGamut) inkProcess() {}

func (InkNone) ChannelCount() int            { return 0 }
func (InkGrayscale) ChannelCount() int       { return 1 }
func (InkCMYK) ChannelCount() int            { return 4 }
func (i InkExtendedGamut) ChannelCount() int { return i.Channels }

var _ = wire.Register(
	wire.Case[InkNone, InkProcessCase]("None"),
	wire.Case[InkGrayscale, InkProcessCase]("Grayscale"),
	wire.Case[InkCMYK, InkProcessCase]("CMYK"),
	wire.Case[InkExtendedGamut, InkProcessCase]("ExtendedGamut"),
)

type SpecialInk string

const (
	SpecialWhite            SpecialInk = "White"
	SpecialMetallicGold     SpecialInk = "MetallicGold"
	SpecialMetallicSilver   SpecialInk = "MetallicSilver"
	SpecialClearSpotVarnish SpecialInk = "ClearSpotVarnish"
	SpecialFluorescent      SpecialInk = "Fluorescent"
)

// SpecialInks is also the order in which the notation lists them.
var SpecialInks = []SpecialInk{
	SpecialWhite, SpecialMetallicGold, SpecialMetallicSilver, SpecialClearSpotVarnish, SpecialFluorescent,
}

var specialInkCodes = map[SpecialInk]string{
	SpecialWhite: "W", SpecialMetallicGold: "Au", SpecialMetallicSilver: "Ag", SpecialClearSpotVarnish: "V",
	SpecialFluorescent: "Fl",
}

func (x *SpecialInk) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "SpecialInk", b, SpecialInks)
}

// SideInkSnapshot is the frozen ink of one printed side. It is structured because notations are ambiguous ("4" is CMYK
// or four spot colours) and a cart line must reopen in the configurator exactly as it was configured.
type SideInkSnapshot struct {
	Process     InkProcess   `json:"process"`
	SpotColors  int          `json:"spotColors" wire:"default"`
	SpecialInks []SpecialInk `json:"specialInks"` // a set: its size counts as channels
}

func (s *SideInkSnapshot) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain SideInkSnapshot
	var v plain
	err := json.UnmarshalDecode(dec, &v)
	inks := v.SpecialInks
	v.SpecialInks = nil
	for _, ink := range inks {
		if !slices.Contains(v.SpecialInks, ink) {
			v.SpecialInks = append(v.SpecialInks, ink)
		}
	}
	*s = SideInkSnapshot(v)
	return err
}

func (s SideInkSnapshot) baseChannels() int { return s.Process.V.ChannelCount() + max(0, s.SpotColors) }

func (s SideInkSnapshot) IsBlank() bool { return s.baseChannels()+len(s.SpecialInks) == 0 }

// Notation is the printers' shorthand for one side, for example "4+W".
func (s SideInkSnapshot) Notation() string {
	out := strconv.Itoa(s.baseChannels())
	for _, ink := range SpecialInks {
		if slices.Contains(s.SpecialInks, ink) {
			out += "+" + specialInkCodes[ink]
		}
	}
	return out
}

type InkSnapshot struct {
	Front SideInkSnapshot `json:"front"`
	Back  SideInkSnapshot `json:"back"`
}

// Notation is front/back, for example "4+W/0".
func (i InkSnapshot) Notation() string { return i.Front.Notation() + "/" + i.Back.Notation() }

func (i InkSnapshot) IsDoubleSided() bool { return !i.Back.IsBlank() }
