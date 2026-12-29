package catalog

import (
	"encoding/json/jsontext"
	"encoding/json/v2"
	"slices"
	"strconv"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

type PrintingProcessType string

const (
	ProcessOffset          PrintingProcessType = "Offset"
	ProcessDigital         PrintingProcessType = "Digital"
	ProcessLetterpress     PrintingProcessType = "Letterpress"
	ProcessScreenPrint     PrintingProcessType = "ScreenPrint"
	ProcessUVCurableInkjet PrintingProcessType = "UVCurableInkjet"
	ProcessLatexInkjet     PrintingProcessType = "LatexInkjet"
	ProcessSolventInkjet   PrintingProcessType = "SolventInkjet"
	ProcessDTG             PrintingProcessType = "DTG"
	ProcessSublimation     PrintingProcessType = "Sublimation"
	ProcessHeatTransfer    PrintingProcessType = "HeatTransfer"
)

var PrintingProcessTypes = []PrintingProcessType{
	ProcessOffset, ProcessDigital, ProcessLetterpress, ProcessScreenPrint, ProcessUVCurableInkjet, ProcessLatexInkjet,
	ProcessSolventInkjet, ProcessDTG, ProcessSublimation, ProcessHeatTransfer,
}

func (x *PrintingProcessType) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "PrintingProcessType", b, PrintingProcessTypes)
}

// ProcessInk is the base ink set of one side.
type ProcessInk = wire.Sum[ProcessInkCase]

type ProcessInkCase interface {
	processInk()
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

func (InkNone) processInk()          {}
func (InkGrayscale) processInk()     {}
func (InkCMYK) processInk()          {}
func (InkExtendedGamut) processInk() {}

func (InkNone) ChannelCount() int            { return 0 }
func (InkGrayscale) ChannelCount() int       { return 1 }
func (InkCMYK) ChannelCount() int            { return 4 }
func (i InkExtendedGamut) ChannelCount() int { return i.Channels }

var _ = wire.Register(
	wire.Case[InkNone, ProcessInkCase]("None"),
	wire.Case[InkGrayscale, ProcessInkCase]("Grayscale"),
	wire.Case[InkCMYK, ProcessInkCase]("CMYK"),
	wire.Case[InkExtendedGamut, ProcessInkCase]("ExtendedGamut"),
)

type SpecialInk string

const (
	SpecialWhite            SpecialInk = "White"
	SpecialMetallicGold     SpecialInk = "MetallicGold"
	SpecialMetallicSilver   SpecialInk = "MetallicSilver"
	SpecialClearSpotVarnish SpecialInk = "ClearSpotVarnish"
	SpecialFluorescent      SpecialInk = "Fluorescent"
)

var SpecialInks = []SpecialInk{
	SpecialWhite, SpecialMetallicGold, SpecialMetallicSilver, SpecialClearSpotVarnish, SpecialFluorescent,
}

var specialInkSymbols = map[SpecialInk]string{
	SpecialWhite: "W", SpecialMetallicGold: "Au", SpecialMetallicSilver: "Ag", SpecialClearSpotVarnish: "V",
	SpecialFluorescent: "Fl",
}

func (x *SpecialInk) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "SpecialInk", b, SpecialInks)
}

// SideInk is the ink printed on one side of a substrate.
type SideInk struct {
	Process     ProcessInk   `json:"process"`
	SpotColors  int          `json:"spotColors" wire:"default"`
	SpecialInks []SpecialInk `json:"specialInks"` // a set: its size counts as channels
}

func (s *SideInk) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain SideInk
	var v plain
	err := json.UnmarshalDecode(dec, &v)
	*s = SideInk(v)
	s.SpecialInks = union(s.SpecialInks, nil)
	return err
}

var (
	BlankSide     = SideInk{Process: ProcessInk{V: InkNone{}}}
	GrayscaleSide = SideInk{Process: ProcessInk{V: InkGrayscale{}}}
	CmykSide      = SideInk{Process: ProcessInk{V: InkCMYK{}}}
	CmykWhiteSide = SideInk{Process: ProcessInk{V: InkCMYK{}}, SpecialInks: []SpecialInk{SpecialWhite}}
)

func (s SideInk) baseChannels() int { return s.Process.V.ChannelCount() + max(0, s.SpotColors) }

func (s SideInk) TotalChannels() int { return s.baseChannels() + len(s.SpecialInks) }

func (s SideInk) IsBlank() bool { return s.TotalChannels() == 0 }

// Notation is the printers' shorthand for one side, for example "4+W". Special inks follow their declaration order.
func (s SideInk) Notation() string {
	out := strconv.Itoa(s.baseChannels())
	for _, ink := range SpecialInks {
		if slices.Contains(s.SpecialInks, ink) {
			out += "+" + specialInkSymbols[ink]
		}
	}
	return out
}

type InkConfiguration struct {
	Front SideInk `json:"front"`
	Back  SideInk `json:"back"`
}

var (
	Cmyk4_0  = InkConfiguration{CmykSide, BlankSide}
	Cmyk4_1  = InkConfiguration{CmykSide, GrayscaleSide}
	Cmyk4_4  = InkConfiguration{CmykSide, CmykSide}
	Cmyk4W_0 = InkConfiguration{CmykWhiteSide, BlankSide}
)

// Notation is front/back, for example "4+W/0".
func (c InkConfiguration) Notation() string { return c.Front.Notation() + "/" + c.Back.Notation() }

func (c InkConfiguration) IsSingleSided() bool { return c.Back.IsBlank() }
func (c InkConfiguration) IsDoubleSided() bool { return !c.Back.IsBlank() }

func (c InkConfiguration) MaxChannelsPerSide() int {
	return max(c.Front.TotalChannels(), c.Back.TotalChannels())
}

// AllSpecialInks is the set of special inks on either side.
func (c InkConfiguration) AllSpecialInks() []SpecialInk {
	return union(c.Front.SpecialInks, c.Back.SpecialInks)
}

// union keeps the order of first occurrence and does not modify its arguments.
func union[T comparable](a, b []T) []T {
	var out []T
	for _, items := range [][]T{a, b} {
		for _, item := range items {
			if !slices.Contains(out, item) {
				out = append(out, item)
			}
		}
	}
	return out
}

type PrintingMethod struct {
	Id                   shared.PrintingMethodId `json:"id"`
	Name                 shared.LocalizedString  `json:"name"`
	ProcessType          PrintingProcessType     `json:"processType"`
	MaxColorsPerSide     *int                    `json:"maxColorsPerSide,omitzero"`
	SupportsDoubleSided  bool                    `json:"supportsDoubleSided"`
	SupportedSpecialInks []SpecialInk            `json:"supportedSpecialInks"`
	Description          *shared.LocalizedString `json:"description,omitzero"`
	Enabled              bool                    `json:"enabled" wire:"default"`
}

func (m *PrintingMethod) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain PrintingMethod
	v := plain{Enabled: true}
	err := json.UnmarshalDecode(dec, &v)
	*m = PrintingMethod(v)
	return err
}
