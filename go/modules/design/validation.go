package design

import (
	"fmt"
	"math"
	"slices"
)

const (
	maxPages           = 200
	maxElementsPerPage = 300
	maxTextLength      = 5000
	maxAssets          = 1000
	maxTrimMm          = 3000
	maxCutContours     = 200
	maxCutSegments     = 5000
)

// problems collects broken rules. Conditions are written so that NaN breaks them.
type problems []string

func (p *problems) check(ok bool, format string, args ...any) {
	if !ok {
		*p = append(*p, fmt.Sprintf(format, args...))
	}
}

func finite(values ...float64) bool {
	return !slices.ContainsFunc(values, func(v float64) bool { return math.IsNaN(v) || math.IsInf(v, 0) })
}

func unique[T any, K comparable](items []T, key func(T) K) bool {
	seen := make(map[K]bool, len(items))
	for _, item := range items {
		seen[key(item)] = true
	}
	return len(seen) == len(items)
}

// Validate returns every structural rule the document breaks.
func (d *Document) Validate() []string {
	var p problems
	p.check(d.FormatVersion >= 1 && d.FormatVersion <= CurrentFormatVersion, "Unsupported format version %d", d.FormatVersion)
	f := d.Format
	p.check(f.TrimWidthMm > 0 && f.TrimWidthMm <= maxTrimMm, "Trim width out of range")
	p.check(f.TrimHeightMm > 0 && f.TrimHeightMm <= maxTrimMm, "Trim height out of range")
	p.check(f.BleedMm >= 0 && f.BleedMm <= 25, "Bleed out of range")
	p.check(f.SafeMarginMm >= 0 && f.SafeMarginMm <= 50, "Safe margin out of range")
	if f.Cut != nil {
		p.checkCut(f.Cut)
	}

	policy := d.PagePolicy
	p.check(policy.MinPages >= 1 && policy.MaxPages >= policy.MinPages && policy.MaxPages <= maxPages && policy.Step >= 1,
		"Invalid page policy")
	p.check(len(d.Pages) > 0, "A design needs at least one page")
	p.check(len(d.Pages) <= maxPages, "At most %d pages", maxPages)
	p.check(unique(d.Pages, func(page Page) PageId { return page.Id }), "Duplicate page ids")
	p.check(len(d.Assets) <= maxAssets, "At most %d images", maxAssets)
	p.check(unique(d.Assets, func(a ImageAsset) AssetId { return a.Id }), "Duplicate asset ids")

	var elements []Element
	for _, page := range d.Pages {
		elements = append(elements, page.Elements...)
	}
	p.check(unique(elements, func(e Element) ElementId { return e.Id }), "Duplicate element ids")

	assets := make(map[AssetId]bool, len(d.Assets))
	for _, a := range d.Assets {
		assets[a.Id] = true
	}
	for _, page := range d.Pages {
		p.check(len(page.Elements) <= maxElementsPerPage, "Page %s has more than %d elements", page.Id, maxElementsPerPage)
		for _, e := range page.Elements {
			p.checkElement(e, assets)
		}
	}
	return p
}

func (p *problems) checkCut(cut *CutSpec) {
	p.check(cut.BackingPaddingMm >= 0 && cut.BackingPaddingMm <= 50, "Cut backing padding out of range")
	switch s := cut.Shape.V.(type) {
	case RectangleCut:
		p.check(finite(s.CornerRadiusMm) && s.CornerRadiusMm >= 0, "Cut corner radius must be non-negative")
	case PolygonCut:
		p.check(s.Sides >= 3 && s.Sides <= 32, "Cut polygon sides out of range")
		p.check(finite(s.CornerRadiusMm) && s.CornerRadiusMm >= 0, "Cut polygon corner radius must be non-negative")
	case StarCut:
		p.check(s.Points >= 3 && s.Points <= 32, "Cut star points out of range")
		p.check(s.InnerRatio > 0.1 && s.InnerRatio < 1, "Cut star inner ratio out of range")
	case ScallopedBadgeCut:
		p.check(s.Scallops >= 4 && s.Scallops <= 64, "Cut badge scallops out of range")
	case AutoContour:
		p.check(s.OffsetMm >= 0 && s.OffsetMm <= 30, "Auto-contour offset out of range")
		p.check(s.SmoothingMm >= 0.02 && s.SmoothingMm <= 10, "Auto-contour smoothing out of range")
		p.check(s.BridgeGapsMm >= 0 && s.BridgeGapsMm <= 30, "Auto-contour gap bridge out of range")
		p.check(len(s.CachedPath.Contours) <= maxCutContours, "At most %d cut contours", maxCutContours)
		p.check(s.CachedPath.SegmentCount() <= maxCutSegments, "At most %d cut segments", maxCutSegments)
		p.check(s.CachedPath.finite(), "Auto-contour contains non-finite coordinates")
	}
}

func (p VectorPath) finite() bool {
	for _, c := range p.Contours {
		if !finite(c.Start.X, c.Start.Y) {
			return false
		}
		for _, segment := range c.Segments {
			end := segment.V.end()
			if !finite(end.X, end.Y) {
				return false
			}
			if s, ok := segment.V.(CubicTo); ok && !finite(s.C1.X, s.C1.Y, s.C2.X, s.C2.Y) {
				return false
			}
		}
	}
	return true
}

func (p *problems) checkElement(e Element, assets map[AssetId]bool) {
	frame := e.Frame
	p.check(finite(frame.X, frame.Y, frame.Width, frame.Height, frame.Rotation) && frame.Width > 0 && frame.Height > 0,
		"Element %s has an invalid frame", e.Id)
	p.check(e.Opacity >= 0 && e.Opacity <= 1, "Element %s opacity out of range", e.Id)
	switch c := e.Content.V.(type) {
	case Text:
		p.check(textLength(c.Text) <= maxTextLength, "Element %s text too long", e.Id)
		p.check(c.Style.SizePt > 0 && c.Style.SizePt <= 1000, "Element %s font size out of range", e.Id)
		p.check(slices.Contains(FontKeys, c.Style.FontKey), "Element %s uses unknown font '%s'", e.Id, c.Style.FontKey)
	case Image:
		if c.Asset != nil {
			p.check(assets[*c.Asset], "Element %s references missing image %s", e.Id, *c.Asset)
		}
		p.check(c.Crop.Zoom >= 0.1 && c.Crop.Zoom <= 10, "Element %s zoom out of range", e.Id)
	case Calendar:
		p.check(c.Spec.Month >= 1 && c.Spec.Month <= 12 && c.Spec.Year >= 1900 && c.Spec.Year <= 2200,
			"Element %s has an invalid calendar month", e.Id)
		p.check(slices.Contains(FontKeys, c.Spec.FontKey), "Element %s uses unknown font '%s'", e.Id, c.Spec.FontKey)
	}
}
