package artwork

import (
	"encoding/json/jsontext"
	"encoding/json/v2"
	"slices"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

type ColorSpace string

const (
	ColorSpaceCMYK         ColorSpace = "CMYK"
	ColorSpaceRGB          ColorSpace = "RGB"
	ColorSpaceGrayscale    ColorSpace = "Grayscale"
	ColorSpaceSpotPantone  ColorSpace = "SpotPantone"
	ColorSpaceCMYKWithSpot ColorSpace = "CMYKWithSpot"
)

var ColorSpaces = []ColorSpace{
	ColorSpaceCMYK, ColorSpaceRGB, ColorSpaceGrayscale, ColorSpaceSpotPantone, ColorSpaceCMYKWithSpot,
}

func (x *ColorSpace) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "ColorSpace", b, ColorSpaces)
}

type ExtractedFileSpecs struct {
	ResolutionDpi              int                  `json:"resolutionDpi"`
	TrimSize                   shared.Dimension2D   `json:"trimSize"`
	Bleed                      shared.NonNegativeMm `json:"bleed"`
	ColorSpace                 ColorSpace           `json:"colorSpace"`
	PageCount                  int                  `json:"pageCount"`
	FontsEmbedded              bool                 `json:"fontsEmbedded"`
	HasUnflattenedTransparency bool                 `json:"hasUnflattenedTransparency" wire:"default"`
}

// PreflightRequirement is what a file must satisfy to be printable. Build it with [NewPreflightRequirement].
type PreflightRequirement struct {
	ExpectedTrimSize     shared.Dimension2D   `json:"expectedTrimSize"`
	DimensionToleranceMm shared.NonNegativeMm `json:"dimensionToleranceMm" wire:"default"`
	RequiredBleed        shared.NonNegativeMm `json:"requiredBleed"`
	MinResolutionDpi     int                  `json:"minResolutionDpi" wire:"default"`
	ExpectedPageCount    *int                 `json:"expectedPageCount,omitzero"`
	AllowedColorSpaces   []ColorSpace         `json:"allowedColorSpaces"`
	RequireEmbeddedFonts bool                 `json:"requireEmbeddedFonts" wire:"default"`
}

var defaultColorSpaces = []ColorSpace{ColorSpaceCMYK, ColorSpaceGrayscale, ColorSpaceCMYKWithSpot}

// NewPreflightRequirement tolerates 1 mm of trim size and asks for 300 DPI, embedded fonts and a CMYK or gray color
// space.
func NewPreflightRequirement(expectedTrimSize shared.Dimension2D, requiredBleed shared.NonNegativeMm) PreflightRequirement {
	return PreflightRequirement{
		ExpectedTrimSize:     expectedTrimSize,
		DimensionToleranceMm: shared.UncheckedNonNegativeMm(shared.Dec(1)),
		RequiredBleed:        requiredBleed,
		MinResolutionDpi:     300,
		AllowedColorSpaces:   slices.Clone(defaultColorSpaces),
		RequireEmbeddedFonts: true,
	}
}

func (r *PreflightRequirement) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain PreflightRequirement
	v := plain(NewPreflightRequirement(shared.Dimension2D{}, shared.NonNegativeMm{}))
	v.AllowedColorSpaces = nil
	if err := json.UnmarshalDecode(dec, &v); err != nil {
		return err
	}
	// An empty list means the default too, not that nothing is allowed.
	if len(v.AllowedColorSpaces) == 0 {
		v.AllowedColorSpaces = slices.Clone(defaultColorSpaces)
	}
	*r = PreflightRequirement(v)
	return nil
}

type PreflightCheckKind string

const (
	CheckResolution     PreflightCheckKind = "Resolution"
	CheckBleed          PreflightCheckKind = "Bleed"
	CheckTrimDimensions PreflightCheckKind = "TrimDimensions"
	CheckColorSpace     PreflightCheckKind = "ColorSpace"
	CheckPageCount      PreflightCheckKind = "PageCount"
	CheckFontEmbedding  PreflightCheckKind = "FontEmbedding"
	CheckTransparency   PreflightCheckKind = "Transparency"
)

var PreflightCheckKinds = []PreflightCheckKind{
	CheckResolution, CheckBleed, CheckTrimDimensions, CheckColorSpace, CheckPageCount, CheckFontEmbedding, CheckTransparency,
}

func (x *PreflightCheckKind) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "PreflightCheckKind", b, PreflightCheckKinds)
}

type CheckOutcome = wire.Sum[CheckOutcomeCase]

type CheckOutcomeCase interface{ checkOutcome() }

type (
	OutcomePassed  struct{}
	OutcomeWarning struct {
		Detail string `json:"detail"`
	}
	OutcomeFailed struct {
		Detail string `json:"detail"`
	}
)

func (OutcomePassed) checkOutcome()  {}
func (OutcomeWarning) checkOutcome() {}
func (OutcomeFailed) checkOutcome()  {}

var _ = wire.Register(
	wire.Case[OutcomePassed, CheckOutcomeCase]("Passed"),
	wire.Case[OutcomeWarning, CheckOutcomeCase]("Warning"),
	wire.Case[OutcomeFailed, CheckOutcomeCase]("Failed"),
)

type PreflightCheckResult struct {
	Kind    PreflightCheckKind `json:"kind"`
	Outcome CheckOutcome       `json:"outcome"`
}

type PreflightReport struct {
	Checks      []PreflightCheckResult `json:"checks"`
	EvaluatedAt shared.Instant         `json:"evaluatedAt"`
}

func (r *PreflightReport) HasFailures() bool {
	return slices.ContainsFunc(r.Checks, func(c PreflightCheckResult) bool { _, ok := c.Outcome.V.(OutcomeFailed); return ok })
}

// HasWarnings is false for a report with failures.
func (r *PreflightReport) HasWarnings() bool { return !r.HasFailures() && !r.IsCleanPass() }

func (r *PreflightReport) IsCleanPass() bool {
	return !slices.ContainsFunc(r.Checks, func(c PreflightCheckResult) bool { return c.Outcome.V != OutcomePassed{} })
}
