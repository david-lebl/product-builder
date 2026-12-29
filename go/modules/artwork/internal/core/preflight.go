package core

import (
	"fmt"
	"slices"
	"strings"

	"mpbuilder/modules/artwork"
	"mpbuilder/shared"
)

func evaluatePreflight(specs artwork.ExtractedFileSpecs, req artwork.PreflightRequirement, now shared.Instant) *artwork.PreflightReport {
	r := &artwork.PreflightReport{EvaluatedAt: now}
	add := func(kind artwork.PreflightCheckKind, outcome artwork.CheckOutcomeCase) {
		r.Checks = append(r.Checks, artwork.PreflightCheckResult{Kind: kind, Outcome: artwork.CheckOutcome{V: outcome}})
	}
	add(artwork.CheckResolution, checkResolution(specs.ResolutionDpi, req.MinResolutionDpi))
	add(artwork.CheckBleed, passedUnless(specs.Bleed.Cmp(req.RequiredBleed) < 0,
		"Bleed %smm is less than required %smm", specs.Bleed, req.RequiredBleed))
	add(artwork.CheckTrimDimensions, checkTrimSize(specs.TrimSize, req))
	add(artwork.CheckColorSpace, checkColorSpace(specs.ColorSpace, req.AllowedColorSpaces))
	add(artwork.CheckFontEmbedding, passedUnless(req.RequireEmbeddedFonts && !specs.FontsEmbedded,
		"Fonts are not embedded or converted to outlines"))
	if specs.HasUnflattenedTransparency {
		add(artwork.CheckTransparency, artwork.OutcomeWarning{
			Detail: "Unflattened transparency detected — verify overprint preview",
		})
	} else {
		add(artwork.CheckTransparency, artwork.OutcomePassed{})
	}
	if pages := req.ExpectedPageCount; pages != nil {
		add(artwork.CheckPageCount, passedUnless(specs.PageCount != *pages,
			"Expected %d page(s), found %d", *pages, specs.PageCount))
	}
	return r
}

func passedUnless(failed bool, format string, args ...any) artwork.CheckOutcomeCase {
	if failed {
		return artwork.OutcomeFailed{Detail: fmt.Sprintf(format, args...)}
	}
	return artwork.OutcomePassed{}
}

// checkResolution only warns down to two thirds of the minimum.
func checkResolution(dpi, minimum int) artwork.CheckOutcomeCase {
	switch {
	case dpi >= minimum:
		return artwork.OutcomePassed{}
	case dpi >= minimum*2/3:
		return artwork.OutcomeWarning{Detail: fmt.Sprintf("Resolution %d DPI is below recommended %d DPI", dpi, minimum)}
	}
	return artwork.OutcomeFailed{Detail: fmt.Sprintf("Resolution %d DPI is below minimum %d DPI", dpi, minimum)}
}

// checkTrimSize accepts either orientation.
func checkTrimSize(size shared.Dimension2D, req artwork.PreflightRequirement) artwork.CheckOutcomeCase {
	want, tolerance := req.ExpectedTrimSize, req.DimensionToleranceMm
	near := func(a, b shared.PositiveMm) bool {
		return a.Value().Sub(b.Value()).Abs().LessOrEqual(tolerance.Value())
	}
	matches := near(size.Width, want.Width) && near(size.Height, want.Height) ||
		near(size.Width, want.Height) && near(size.Height, want.Width)
	return passedUnless(!matches, "Trim size %s×%smm does not match expected %s×%smm (±%smm)",
		size.Width, size.Height, want.Width, want.Height, tolerance)
}

func checkColorSpace(c artwork.ColorSpace, allowed []artwork.ColorSpace) artwork.CheckOutcomeCase {
	switch {
	case slices.Contains(allowed, c):
		return artwork.OutcomePassed{}
	case c == artwork.ColorSpaceRGB:
		return artwork.OutcomeWarning{Detail: "RGB artwork will be auto-converted to CMYK; minor color shift possible"}
	}
	names := make([]string, len(allowed))
	for i, a := range allowed {
		names[i] = string(a)
	}
	return artwork.OutcomeFailed{
		Detail: fmt.Sprintf("Color space %s not allowed (expected one of %s)", c, strings.Join(names, ", ")),
	}
}
