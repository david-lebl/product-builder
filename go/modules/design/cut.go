package design

import (
	"encoding/json/jsontext"
	"encoding/json/v2"

	"mpbuilder/wire"
)

// PathSegment is one piece of a contour, starting where the previous one ends.
type PathSegment = wire.Sum[PathSegmentCase]

type PathSegmentCase interface{ end() Point }

type (
	LineTo struct {
		To Point `json:"to"`
	}
	// CubicTo is a cubic Bézier curve.
	CubicTo struct {
		C1 Point `json:"c1"`
		C2 Point `json:"c2"`
		To Point `json:"to"`
	}
)

func (s LineTo) end() Point  { return s.To }
func (s CubicTo) end() Point { return s.To }

var _ = wire.Register(
	wire.Case[LineTo, PathSegmentCase]("LineTo"),
	wire.Case[CubicTo, PathSegmentCase]("CubicTo"),
)

// VectorContour is a closed loop.
type VectorContour struct {
	Start    Point         `json:"start"`
	Segments []PathSegment `json:"segments"`
}

type VectorPath struct {
	Contours []VectorContour `json:"contours"`
}

func (p VectorPath) IsEmpty() bool {
	return p.SegmentCount() == 0
}

func (p VectorPath) SegmentCount() (n int) {
	for _, c := range p.Contours {
		n += len(c.Segments)
	}
	return n
}

type CutKind string

const (
	// ThruCut cuts the sticker and its backing.
	ThruCut CutKind = "ThruCut"
	// KissCut cuts only the sticker film and leaves a rectangular backing.
	KissCut CutKind = "KissCut"
)

var CutKinds = []CutKind{ThruCut, KissCut}

func (x *CutKind) UnmarshalText(b []byte) error { return wire.DecodeEnum(x, "CutKind", b, CutKinds) }

// ContourSource is what an automatic contour is traced around.
type ContourSource = wire.Sum[ContourSourceCase]

type ContourSourceCase interface{ contourSource() }

type (
	WholePage     struct{}
	SourceElement struct {
		ElementId ElementId `json:"elementId"`
	}
)

func (WholePage) contourSource()     {}
func (SourceElement) contourSource() {}

var _ = wire.Register(
	wire.Case[WholePage, ContourSourceCase]("WholePage"),
	wire.Case[SourceElement, ContourSourceCase]("Element"),
)

// BorderFill is what shows between the artwork and the cut line.
type BorderFill = wire.Sum[BorderFillCase]

type BorderFillCase interface{ borderFill() }

type (
	MaterialBorder struct{}
	SolidBorder    struct {
		Color Color `json:"color"`
	}
	FullBleedBorder struct{}
)

func (MaterialBorder) borderFill()  {}
func (SolidBorder) borderFill()     {}
func (FullBleedBorder) borderFill() {}

var _ = wire.Register(
	wire.Case[MaterialBorder, BorderFillCase]("Material"),
	wire.Case[SolidBorder, BorderFillCase]("Solid"),
	wire.Case[FullBleedBorder, BorderFillCase]("FullBleed"),
)

type CutShape = wire.Sum[CutShapeCase]

type CutShapeCase interface{ cutShape() }

type (
	RectangleCut struct {
		CornerRadiusMm float64 `json:"cornerRadiusMm" wire:"default"`
	}
	EllipseCut struct{}
	PillCut    struct{}
	PolygonCut struct {
		Sides          int     `json:"sides" wire:"default"`
		CornerRadiusMm float64 `json:"cornerRadiusMm" wire:"default"`
	}
	StarCut struct {
		Points     int     `json:"points" wire:"default"`
		InnerRatio float64 `json:"innerRatio" wire:"default"`
	}
	HeartCut          struct{}
	ArchCut           struct{}
	ScallopedBadgeCut struct {
		Scallops int `json:"scallops" wire:"default"`
	}
	// AutoContour is traced around the artwork by the editor. CachedPath is the line the customer approved; nothing
	// traces it again.
	AutoContour struct {
		Source       ContourSource `json:"source" wire:"default"`
		OffsetMm     float64       `json:"offsetMm" wire:"default"`
		SmoothingMm  float64       `json:"smoothingMm" wire:"default"`
		BridgeGapsMm float64       `json:"bridgeGapsMm" wire:"default"`
		IncludeHoles bool          `json:"includeHoles" wire:"default"`
		CachedPath   VectorPath    `json:"cachedPath" wire:"default"`
	}
)

func (RectangleCut) cutShape()      {}
func (EllipseCut) cutShape()        {}
func (PillCut) cutShape()           {}
func (PolygonCut) cutShape()        {}
func (StarCut) cutShape()           {}
func (HeartCut) cutShape()          {}
func (ArchCut) cutShape()           {}
func (ScallopedBadgeCut) cutShape() {}
func (AutoContour) cutShape()       {}

var _ = wire.Register(
	wire.Case[RectangleCut, CutShapeCase]("Rectangle"),
	wire.Case[EllipseCut, CutShapeCase]("Ellipse"),
	wire.Case[PillCut, CutShapeCase]("Pill"),
	wire.Case[PolygonCut, CutShapeCase]("Polygon"),
	wire.Case[StarCut, CutShapeCase]("Star"),
	wire.Case[HeartCut, CutShapeCase]("Heart"),
	wire.Case[ArchCut, CutShapeCase]("Arch"),
	wire.Case[ScallopedBadgeCut, CutShapeCase]("ScallopedBadge"),
	wire.Case[AutoContour, CutShapeCase]("AutoContour"),
)

func (x *PolygonCut) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain PolygonCut
	*x = PolygonCut{Sides: 6}
	return json.UnmarshalDecode(dec, (*plain)(x))
}

func (x *StarCut) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain StarCut
	*x = StarCut{Points: 5, InnerRatio: 0.5}
	return json.UnmarshalDecode(dec, (*plain)(x))
}

func (x *ScallopedBadgeCut) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain ScallopedBadgeCut
	*x = ScallopedBadgeCut{Scallops: 12}
	return json.UnmarshalDecode(dec, (*plain)(x))
}

// NewAutoContour has the default tracing options.
func NewAutoContour(path VectorPath) AutoContour {
	return AutoContour{
		Source: wire.Of[ContourSourceCase](WholePage{}), OffsetMm: 2.5, SmoothingMm: 0.25, BridgeGapsMm: 2, CachedPath: path,
	}
}

func (x *AutoContour) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain AutoContour
	*x = NewAutoContour(VectorPath{})
	return json.UnmarshalDecode(dec, (*plain)(x))
}

// CutSpec is the die-cut or kiss-cut of a shaped product (stickers, labels, tags).
type CutSpec struct {
	Kind             CutKind    `json:"kind" wire:"default"`
	Shape            CutShape   `json:"shape" wire:"default"`
	BorderFill       BorderFill `json:"borderFill" wire:"default"`
	BackingPaddingMm float64    `json:"backingPaddingMm" wire:"default"`
}

// NewCutSpec is a through-cut without a border.
func NewCutSpec(shape CutShapeCase) CutSpec {
	return CutSpec{ThruCut, wire.Of(shape), wire.Of[BorderFillCase](MaterialBorder{}), 4}
}

func (x *CutSpec) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain CutSpec
	*x = NewCutSpec(RectangleCut{})
	return json.UnmarshalDecode(dec, (*plain)(x))
}
