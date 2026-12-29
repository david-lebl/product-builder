package shared

import (
	"encoding/json/jsontext"
	"fmt"

	"mpbuilder/wire"
)

// Mm is an unchecked whole-millimetre literal.
func Mm(n int64) PositiveMm { return PositiveMm{Dec(n)} }

func (a PositiveMm) Times(f Decimal) PositiveMm      { return PositiveMm{a.v.Mul(f)} }
func (a PositiveMm) TimesInt(n int) PositiveMm       { return PositiveMm{a.v.MulInt(n)} }
func (a PositiveMm) Plus(b NonNegativeMm) PositiveMm { return PositiveMm{a.v.Add(b.v)} }
func (a NonNegativeMm) TimesInt(n int) NonNegativeMm { return NonNegativeMm{a.v.MulInt(n)} }

func (a SquareMeters) Add(b SquareMeters) SquareMeters { return SquareMeters{a.v.Add(b.v)} }
func (a SquareMeters) TimesInt(n int) SquareMeters     { return SquareMeters{a.v.MulInt(n)} }

func (a Grams) Add(b Grams) Grams    { return Grams{a.v.Add(b.v)} }
func (a Grams) TimesInt(n int) Grams { return Grams{a.v.MulInt(n)} }
func (a Grams) ToKilograms() Decimal { return a.v.Div(Dec(1000)) }

// PaperWeight is a grammage in g/m², 1 to 2000.
type PaperWeight int

func NewPaperWeight(gsm int) (PaperWeight, error) {
	if gsm <= 0 || gsm > 2000 {
		return 0, fmt.Errorf("PaperWeight must be between 1 and 2000 gsm, got %d", gsm)
	}
	return PaperWeight(gsm), nil
}

func (x *PaperWeight) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	return wire.DecodeInt(dec, x, "PaperWeight", NewPaperWeight)
}

// Quantity is a positive number of finished items.
type Quantity int

func NewQuantity(n int) (Quantity, error) {
	if n <= 0 {
		return 0, fmt.Errorf("Quantity must be positive, got %d", n)
	}
	return Quantity(n), nil
}

func (x *Quantity) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	return wire.DecodeInt(dec, x, "Quantity", NewQuantity)
}

// VersionCount is the number of distinct artwork versions sharing a print run.
type VersionCount int

func NewVersionCount(n int) (VersionCount, error) {
	if n <= 0 {
		return 0, fmt.Errorf("VersionCount must be positive, got %d", n)
	}
	return VersionCount(n), nil
}

func (x VersionCount) ExtraVersions() int { return max(int(x)-1, 0) }

func (x *VersionCount) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	return wire.DecodeInt(dec, x, "VersionCount", NewVersionCount)
}

type Dimension2D struct {
	Width  PositiveMm `json:"width"`
	Height PositiveMm `json:"height"`
}

// Dim is an unchecked whole-millimetre literal.
func Dim(width, height int64) Dimension2D { return Dimension2D{Mm(width), Mm(height)} }

var (
	SizeA6   = Dim(105, 148)
	SizeA5   = Dim(148, 210)
	SizeA4   = Dim(210, 297)
	SizeA3   = Dim(297, 420)
	SizeDL   = Dim(99, 210)
	SizeSRA3 = Dim(320, 450)
	SizeB2   = Dim(500, 707)
)

func (d Dimension2D) Equal(o Dimension2D) bool {
	return d.Width.Equal(o.Width) && d.Height.Equal(o.Height)
}

func (d Dimension2D) AreaSqM() SquareMeters {
	return SquareMeters{d.Width.v.Mul(d.Height.v).Div(Dec(1_000_000))}
}

func (d Dimension2D) PerimeterMeters() Decimal {
	return Dec(2).Mul(d.Width.v.Add(d.Height.v)).Div(Dec(1000))
}

func (d Dimension2D) IsSquare() bool { return d.Width.Equal(d.Height) }

// FitsInside allows rotation.
func (d Dimension2D) FitsInside(c Dimension2D) bool {
	return (d.Width.Cmp(c.Width) <= 0 && d.Height.Cmp(c.Height) <= 0) ||
		(d.Height.Cmp(c.Width) <= 0 && d.Width.Cmp(c.Height) <= 0)
}

func (d Dimension2D) Rotated() Dimension2D { return Dimension2D{d.Height, d.Width} }

type Dimension3D struct {
	Length PositiveMm `json:"length"`
	Width  PositiveMm `json:"width"`
	Height PositiveMm `json:"height"`
}

// ApproximateBlank2D is the flat die-cut footprint assumed when there is no custom dieline.
func (d Dimension3D) ApproximateBlank2D() Dimension2D {
	thirty := Dec(30)
	return Dimension2D{
		Width:  PositiveMm{Dec(2).Mul(d.Length.v.Add(d.Width.v)).Add(thirty)},
		Height: PositiveMm{d.Height.v.Add(Dec(2).Mul(d.Width.v)).Add(thirty)},
	}
}
