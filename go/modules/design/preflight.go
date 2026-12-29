package design

import (
	"math"

	"mpbuilder/wire"
)

type IssueSeverity string

const (
	SeverityError   IssueSeverity = "Error"
	SeverityWarning IssueSeverity = "Warning"
	SeverityInfo    IssueSeverity = "Info"
)

var IssueSeverities = []IssueSeverity{SeverityError, SeverityWarning, SeverityInfo}

func (x *IssueSeverity) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "IssueSeverity", b, IssueSeverities)
}

type IssueKind = wire.Sum[IssueKindCase]

type IssueKindCase interface{ issueKind() }

type (
	// VeryLowResolution is below the acceptable minimum, LowResolution below the recommendation.
	VeryLowResolution struct {
		Dpi int `json:"dpi"`
	}
	LowResolution struct {
		Dpi int `json:"dpi"`
	}
	EmptyPhotoSlot struct{}
	// OutsideSafeArea: text might be trimmed off.
	OutsideSafeArea struct{}
	// ExtendToBleed: the element ends at the trim edge, so cutting may leave a white hairline.
	ExtendToBleed struct{}
	// InBindingZone: content lies under the binding holes.
	InBindingZone struct{}
	TextTooSmall  struct {
		SizePt float64 `json:"sizePt"`
	}
	EmptyText struct{}
	// MissingImage: the document has no metadata of a placed image.
	MissingImage struct{}
	NotUploaded  struct{}
	// EmptyCutPath: an automatic contour has not been traced yet.
	EmptyCutPath struct{}
	// DisconnectedCutIslands: a through-cut would fall apart into pieces.
	DisconnectedCutIslands struct {
		Count int `json:"count"`
	}
	// SharpCutCorners may tear the vinyl.
	SharpCutCorners struct {
		MinAngleDeg int `json:"minAngleDeg"`
	}
)

func (VeryLowResolution) issueKind()      {}
func (LowResolution) issueKind()          {}
func (EmptyPhotoSlot) issueKind()         {}
func (OutsideSafeArea) issueKind()        {}
func (ExtendToBleed) issueKind()          {}
func (InBindingZone) issueKind()          {}
func (TextTooSmall) issueKind()           {}
func (EmptyText) issueKind()              {}
func (MissingImage) issueKind()           {}
func (NotUploaded) issueKind()            {}
func (EmptyCutPath) issueKind()           {}
func (DisconnectedCutIslands) issueKind() {}
func (SharpCutCorners) issueKind()        {}

var _ = wire.Register(
	wire.Case[VeryLowResolution, IssueKindCase]("VeryLowResolution"),
	wire.Case[LowResolution, IssueKindCase]("LowResolution"),
	wire.Case[EmptyPhotoSlot, IssueKindCase]("EmptyPhotoSlot"),
	wire.Case[OutsideSafeArea, IssueKindCase]("OutsideSafeArea"),
	wire.Case[ExtendToBleed, IssueKindCase]("ExtendToBleed"),
	wire.Case[InBindingZone, IssueKindCase]("InBindingZone"),
	wire.Case[TextTooSmall, IssueKindCase]("TextTooSmall"),
	wire.Case[EmptyText, IssueKindCase]("EmptyText"),
	wire.Case[MissingImage, IssueKindCase]("MissingImage"),
	wire.Case[NotUploaded, IssueKindCase]("NotUploaded"),
	wire.Case[EmptyCutPath, IssueKindCase]("EmptyCutPath"),
	wire.Case[DisconnectedCutIslands, IssueKindCase]("DisconnectedCutIslands"),
	wire.Case[SharpCutCorners, IssueKindCase]("SharpCutCorners"),
)

type Issue struct {
	Severity  IssueSeverity
	Kind      IssueKind
	PageId    PageId
	ElementId *ElementId // nil when the issue concerns the page
}

const (
	minDpi         = 150
	recommendedDpi = 250
	minTextPt      = 6
	minCutAngleDeg = 30
	toleranceMm    = 0.05
	nearEdgeMm     = 1.5 // an edge this close to the trim is meant to touch it
)

// Preflight finds what would spoil the print, page by page: the cut line first, then the elements from the bottom up.
// includeUploadState also reports images that are still on the customer's device only.
func Preflight(d *Document, includeUploadState bool) []Issue {
	check := preflight{doc: d, cut: d.Format.CutPath(), uploads: includeUploadState}
	for _, page := range d.Pages {
		check.page, check.element = page.Id, nil
		check.cutLine()
		for _, e := range page.Elements {
			check.element = &e.Id
			check.content(e)
			check.position(e)
		}
	}
	return check.issues
}

type preflight struct {
	doc     *Document
	cut     *VectorPath
	uploads bool
	page    PageId
	element *ElementId
	issues  []Issue
}

func (p *preflight) report(severity IssueSeverity, kind IssueKindCase) {
	p.issues = append(p.issues, Issue{severity, wire.Of(kind), p.page, p.element})
}

func (p *preflight) cutLine() {
	if p.cut == nil {
		return
	}
	if p.cut.IsEmpty() {
		p.report(SeverityError, EmptyCutPath{})
		return
	}
	if p.doc.Format.Cut.Kind == ThruCut {
		if n := islands(*p.cut); n > 1 {
			p.report(SeverityWarning, DisconnectedCutIslands{n})
		}
	}
	sharpest := 180.0
	for _, c := range p.cut.Contours {
		sharpest = min(sharpest, sharpestCorner(c))
	}
	if sharpest < minCutAngleDeg {
		p.report(SeverityWarning, SharpCutCorners{int(round(sharpest))})
	}
}

func (p *preflight) content(e Element) {
	switch c := e.Content.V.(type) {
	case Image:
		if c.Asset == nil {
			p.report(SeverityWarning, EmptyPhotoSlot{})
			return
		}
		asset := p.doc.asset(*c.Asset)
		if asset == nil {
			p.report(SeverityError, MissingImage{})
			return
		}
		dpi := effectiveDpi(e.Frame, c.Crop, asset.PixelWidth, asset.PixelHeight)
		if dpi < minDpi {
			p.report(SeverityError, VeryLowResolution{dpi})
		} else if dpi < recommendedDpi {
			p.report(SeverityWarning, LowResolution{dpi})
		}
		if _, local := asset.Storage.V.(DeviceOnly); local && p.uploads {
			p.report(SeverityInfo, NotUploaded{})
		}
	case Text:
		if trim(c.Text) == "" {
			p.report(SeverityInfo, EmptyText{})
		}
		if c.Style.SizePt < minTextPt {
			p.report(SeverityWarning, TextTooSmall{c.Style.SizePt})
		}
	}
}

// position checks an element against the trim. Text must keep clear of the edge; pictures may touch it, but then they
// must reach into the bleed.
func (p *preflight) position(e Element) {
	f := p.doc.Format
	bounds := e.Frame.Bounds()
	onPage := bounds.Intersects(f.TrimBox())
	switch e.Content.V.(type) {
	case Text, Calendar:
		if onPage && !p.insideSafeArea(e.Frame) {
			p.report(SeverityWarning, OutsideSafeArea{})
		}
		if zone := f.BindingZone(); zone != nil && bounds.Intersects(*zone) {
			p.report(SeverityWarning, InBindingZone{})
		}
	case Image, Shape:
		if f.Cut == nil && onPage && f.BleedMm > 0 && e.Frame.Rotation == 0 && endsAtTrim(bounds, f) {
			p.report(SeverityWarning, ExtendToBleed{})
		}
	}
}

func (p *preflight) insideSafeArea(frame Placement) bool {
	if p.cut != nil && !p.cut.IsEmpty() {
		return frameInsideCut(*p.cut, frame, max(0, p.doc.Format.SafeMarginMm-toleranceMm))
	}
	b, safe := frame.Bounds(), p.doc.Format.SafeBox()
	return b.X >= safe.X-toleranceMm && b.Y >= safe.Y-toleranceMm &&
		b.Right() <= safe.Right()+toleranceMm && b.Bottom() <= safe.Bottom()+toleranceMm
}

func endsAtTrim(b Rect, f Format) bool {
	trim, bleed := f.TrimBox(), f.BleedBox()
	near := func(a, b float64) bool { return math.Abs(a-b) <= nearEdgeMm }
	return near(b.X, trim.X) && b.X > bleed.X+toleranceMm ||
		near(b.Y, trim.Y) && b.Y > bleed.Y+toleranceMm ||
		near(b.Right(), trim.Right()) && b.Right() < bleed.Right()-toleranceMm ||
		near(b.Bottom(), trim.Bottom()) && b.Bottom() < bleed.Bottom()-toleranceMm
}

// MinimumDpi is the lowest resolution of any placed image, or nil without images.
func (d *Document) MinimumDpi() *int {
	var lowest *int
	for _, page := range d.Pages {
		for _, e := range page.Elements {
			img, ok := e.Content.V.(Image)
			if !ok || img.Asset == nil {
				continue
			}
			if a := d.asset(*img.Asset); a != nil {
				dpi := effectiveDpi(e.Frame, img.Crop, a.PixelWidth, a.PixelHeight)
				if lowest == nil || dpi < *lowest {
					lowest = &dpi
				}
			}
		}
	}
	return lowest
}
