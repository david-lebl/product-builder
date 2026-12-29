// Code generated once from a template; the validated decimal types share one shape: New<T> validates, Unchecked<T> does
// not (fixtures, results of closed arithmetic), and JSON is a decimal string validated on decode.

package shared

import (
	"encoding/json/jsontext"
	"fmt"
)

// PositiveMm is a strictly positive length in millimetres.
type PositiveMm struct{ v Decimal }

func NewPositiveMm(d Decimal) (PositiveMm, error) {
	if !(d.Sign() > 0) {
		return PositiveMm{}, fmt.Errorf("Measurement must be positive (> 0 mm), got %s", d)
	}
	return PositiveMm{d}, nil
}

func UncheckedPositiveMm(d Decimal) PositiveMm { return PositiveMm{d} }

func (a PositiveMm) Value() Decimal          { return a.v }
func (a PositiveMm) DecimalValue() Decimal   { return a.v }
func (a PositiveMm) Equal(b PositiveMm) bool { return a.v.Equal(b.v) }
func (a PositiveMm) Cmp(b PositiveMm) int    { return a.v.Cmp(b.v) }
func (a PositiveMm) String() string          { return a.v.String() }

func (a *PositiveMm) SetDecimal(d Decimal) error {
	v, err := NewPositiveMm(d)
	if err == nil {
		*a = v
	}
	return err
}

func (a PositiveMm) MarshalJSONTo(enc *jsontext.Encoder) error { return encodeDecimal(enc, &a.v) }

func (a *PositiveMm) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	return decodeDecimal(dec, "PositiveMm", a.SetDecimal)
}

// NonNegativeMm is a non-negative length in millimetres.
type NonNegativeMm struct{ v Decimal }

func NewNonNegativeMm(d Decimal) (NonNegativeMm, error) {
	if !(d.Sign() >= 0) {
		return NonNegativeMm{}, fmt.Errorf("Measurement must be non-negative (>= 0 mm), got %s", d)
	}
	return NonNegativeMm{d}, nil
}

func UncheckedNonNegativeMm(d Decimal) NonNegativeMm { return NonNegativeMm{d} }

func (a NonNegativeMm) Value() Decimal             { return a.v }
func (a NonNegativeMm) DecimalValue() Decimal      { return a.v }
func (a NonNegativeMm) Equal(b NonNegativeMm) bool { return a.v.Equal(b.v) }
func (a NonNegativeMm) Cmp(b NonNegativeMm) int    { return a.v.Cmp(b.v) }
func (a NonNegativeMm) String() string             { return a.v.String() }

func (a *NonNegativeMm) SetDecimal(d Decimal) error {
	v, err := NewNonNegativeMm(d)
	if err == nil {
		*a = v
	}
	return err
}

func (a NonNegativeMm) MarshalJSONTo(enc *jsontext.Encoder) error { return encodeDecimal(enc, &a.v) }

func (a *NonNegativeMm) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	return decodeDecimal(dec, "NonNegativeMm", a.SetDecimal)
}

// SquareMeters is a non-negative area in m².
type SquareMeters struct{ v Decimal }

func NewSquareMeters(d Decimal) (SquareMeters, error) {
	if !(d.Sign() >= 0) {
		return SquareMeters{}, fmt.Errorf("Area must be non-negative, got %s m²", d)
	}
	return SquareMeters{d}, nil
}

func UncheckedSquareMeters(d Decimal) SquareMeters { return SquareMeters{d} }

func (a SquareMeters) Value() Decimal            { return a.v }
func (a SquareMeters) DecimalValue() Decimal     { return a.v }
func (a SquareMeters) Equal(b SquareMeters) bool { return a.v.Equal(b.v) }
func (a SquareMeters) Cmp(b SquareMeters) int    { return a.v.Cmp(b.v) }
func (a SquareMeters) String() string            { return a.v.String() }

func (a *SquareMeters) SetDecimal(d Decimal) error {
	v, err := NewSquareMeters(d)
	if err == nil {
		*a = v
	}
	return err
}

func (a SquareMeters) MarshalJSONTo(enc *jsontext.Encoder) error { return encodeDecimal(enc, &a.v) }

func (a *SquareMeters) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	return decodeDecimal(dec, "SquareMeters", a.SetDecimal)
}

// Grams is a non-negative weight in grams.
type Grams struct{ v Decimal }

func NewGrams(d Decimal) (Grams, error) {
	if !(d.Sign() >= 0) {
		return Grams{}, fmt.Errorf("Weight must be non-negative, got %s g", d)
	}
	return Grams{d}, nil
}

func UncheckedGrams(d Decimal) Grams { return Grams{d} }

func (a Grams) Value() Decimal        { return a.v }
func (a Grams) DecimalValue() Decimal { return a.v }
func (a Grams) Equal(b Grams) bool    { return a.v.Equal(b.v) }
func (a Grams) Cmp(b Grams) int       { return a.v.Cmp(b.v) }
func (a Grams) String() string        { return a.v.String() }

func (a *Grams) SetDecimal(d Decimal) error {
	v, err := NewGrams(d)
	if err == nil {
		*a = v
	}
	return err
}

func (a Grams) MarshalJSONTo(enc *jsontext.Encoder) error { return encodeDecimal(enc, &a.v) }

func (a *Grams) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	return decodeDecimal(dec, "Grams", a.SetDecimal)
}

// Percentage is a percentage in [0, 100].
type Percentage struct{ v Decimal }

func NewPercentage(d Decimal) (Percentage, error) {
	if !(d.Sign() >= 0 && d.LessOrEqual(Hundred)) {
		return Percentage{}, fmt.Errorf("Percentage must be between 0 and 100, got %s", d)
	}
	return Percentage{d}, nil
}

func UncheckedPercentage(d Decimal) Percentage { return Percentage{d} }

func (a Percentage) Value() Decimal          { return a.v }
func (a Percentage) DecimalValue() Decimal   { return a.v }
func (a Percentage) Equal(b Percentage) bool { return a.v.Equal(b.v) }
func (a Percentage) Cmp(b Percentage) int    { return a.v.Cmp(b.v) }
func (a Percentage) String() string          { return a.v.String() }

func (a *Percentage) SetDecimal(d Decimal) error {
	v, err := NewPercentage(d)
	if err == nil {
		*a = v
	}
	return err
}

func (a Percentage) MarshalJSONTo(enc *jsontext.Encoder) error { return encodeDecimal(enc, &a.v) }

func (a *Percentage) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	return decodeDecimal(dec, "Percentage", a.SetDecimal)
}

// TaxRate is a VAT / sales tax rate in [0, 100].
type TaxRate struct{ v Decimal }

func NewTaxRate(d Decimal) (TaxRate, error) {
	if !(d.Sign() >= 0 && d.LessOrEqual(Hundred)) {
		return TaxRate{}, fmt.Errorf("TaxRate must be between 0 and 100, got %s", d)
	}
	return TaxRate{d}, nil
}

func UncheckedTaxRate(d Decimal) TaxRate { return TaxRate{d} }

func (a TaxRate) Value() Decimal        { return a.v }
func (a TaxRate) DecimalValue() Decimal { return a.v }
func (a TaxRate) Equal(b TaxRate) bool  { return a.v.Equal(b.v) }
func (a TaxRate) Cmp(b TaxRate) int     { return a.v.Cmp(b.v) }
func (a TaxRate) String() string        { return a.v.String() }

func (a *TaxRate) SetDecimal(d Decimal) error {
	v, err := NewTaxRate(d)
	if err == nil {
		*a = v
	}
	return err
}

func (a TaxRate) MarshalJSONTo(enc *jsontext.Encoder) error { return encodeDecimal(enc, &a.v) }

func (a *TaxRate) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	return decodeDecimal(dec, "TaxRate", a.SetDecimal)
}

// Money is a monetary amount in the currency of its context (never a float).
type Money struct{ v Decimal }

func NewMoney(d Decimal) Money { return Money{d} }

func (a Money) Value() Decimal        { return a.v }
func (a Money) DecimalValue() Decimal { return a.v }
func (a Money) Equal(b Money) bool    { return a.v.Equal(b.v) }
func (a Money) Cmp(b Money) int       { return a.v.Cmp(b.v) }
func (a Money) String() string        { return a.v.String() }

func (a *Money) SetDecimal(d Decimal) error {
	a.v = d
	return nil
}

func (a Money) MarshalJSONTo(enc *jsontext.Encoder) error { return encodeDecimal(enc, &a.v) }

func (a *Money) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	return decodeDecimal(dec, "Money", a.SetDecimal)
}
