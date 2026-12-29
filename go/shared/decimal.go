package shared

import (
	"encoding/json/jsontext"
	"encoding/json/v2"
	"fmt"
	"math"

	"github.com/cockroachdb/apd/v3"
)

// Decimal is an immutable exact decimal with the semantics of Scala's BigDecimal: 34 significant digits, and a scale
// that is kept ("1.00" stays "1.00") but ignored by comparisons. The zero value is 0. JSON: a string.
//
// There is deliberately no IsZero method: encoding/json would call it for omitzero, also through a pointer, and drop
// optional amounts of "0". Use Sign.
//
// It cannot be compared with == (that would compare the scale); use Equal or Cmp.
type Decimal struct {
	_ [0]func()
	d apd.Decimal
}

var (
	exactCtx = func() apd.Context {
		c := apd.BaseContext
		c.Precision = 34
		c.Rounding = apd.RoundHalfEven
		return c
	}()
	halfUpCtx = func() apd.Context {
		c := apd.BaseContext
		c.Precision = 1000 // never rounds: inputs are bounded by maxDigits
		c.Rounding = apd.RoundHalfUp
		return c
	}()

	Zero    = Dec(0)
	One     = Dec(1)
	Hundred = Dec(100)
)

func Dec(n int64) Decimal {
	var r Decimal
	r.d.SetInt64(n)
	return r
}

// maxDigits bounds the digits and the exponent of parsed input, so that no request can make arithmetic overflow.
const maxDigits = 60

// ParseDecimal reads plain or scientific notation.
func ParseDecimal(raw string) (Decimal, error) {
	var r Decimal
	if _, _, err := r.d.SetString(raw); err != nil || r.d.Form != apd.Finite {
		return Decimal{}, fmt.Errorf("'%s' is not a decimal", raw)
	}
	if r.d.NumDigits() > maxDigits || r.d.Exponent > maxDigits || r.d.Exponent < -maxDigits {
		return Decimal{}, fmt.Errorf("'%s' is out of range", raw)
	}
	r.plain()
	return r.normal(), nil
}

// MustDec parses a literal.
func MustDec(raw string) Decimal {
	d, err := ParseDecimal(raw)
	if err != nil {
		panic(err)
	}
	return d
}

// plain removes a positive exponent (Java's negative scale), which has no plain notation of its own.
func (r *Decimal) plain() {
	if r.d.Exponent > 0 {
		must(halfUpCtx.Quantize(&r.d, &r.d, 0))
	}
}

// normal drops the sign of a zero, which BigDecimal does not have.
func (r Decimal) normal() Decimal {
	if r.d.Negative && r.d.Coeff.Sign() == 0 {
		r.d.Negative = false
	}
	return r
}

func must(_ apd.Condition, err error) {
	if err != nil {
		panic(fmt.Sprintf("decimal arithmetic: %v", err))
	}
}

func (a Decimal) Add(b Decimal) Decimal {
	var r Decimal
	must(exactCtx.Add(&r.d, &a.d, &b.d))
	return r.normal()
}

func (a Decimal) Sub(b Decimal) Decimal {
	var r Decimal
	must(exactCtx.Sub(&r.d, &a.d, &b.d))
	return r.normal()
}

func (a Decimal) Mul(b Decimal) Decimal {
	var r Decimal
	must(exactCtx.Mul(&r.d, &a.d, &b.d))
	return r.normal()
}

func (a Decimal) MulInt(n int) Decimal { return a.Mul(Dec(int64(n))) }

// Div is BigDecimal./ with DECIMAL128: an exact quotient keeps the smallest scale ≥ a.Scale()-b.Scale(). Panics on a
// zero divisor.
func (a Decimal) Div(b Decimal) Decimal {
	var r Decimal
	if k := b.powerOfTen(); k >= 0 {
		r.d.Set(&a.d)
		r.d.Exponent -= int32(k)
	} else {
		must(exactCtx.Quo(&r.d, &a.d, &b.d))
	}
	r.d.Reduce(&r.d)
	if preferred := max(a.Scale()-b.Scale(), 0); r.Scale() < preferred || r.d.Exponent > 0 {
		must(halfUpCtx.Quantize(&r.d, &r.d, -int32(preferred)))
	}
	return r.normal()
}

// powerOfTen is k for the divisors 10^k that occur in practice (percentages, unit conversions), else -1. Dividing by
// them only moves the decimal point.
func (a Decimal) powerOfTen() int {
	if a.d.Negative || a.d.Exponent != 0 || !a.d.Coeff.IsInt64() {
		return -1
	}
	switch a.d.Coeff.Int64() {
	case 1:
		return 0
	case 100:
		return 2
	case 1000:
		return 3
	case 1_000_000:
		return 6
	}
	return -1
}

func (a Decimal) Neg() Decimal {
	var r Decimal
	r.d.Neg(&a.d)
	return r.normal()
}

func (a Decimal) Abs() Decimal {
	if a.Sign() < 0 {
		return a.Neg()
	}
	return a
}

// Round is setScale(scale, HALF_UP): half away from zero, padded to exactly scale digits.
func (a Decimal) Round(scale int) Decimal {
	var r Decimal
	must(halfUpCtx.Quantize(&r.d, &a.d, -int32(scale)))
	return r.normal()
}

// Ceil is the smallest integer ≥ a, with scale 0.
func (a Decimal) Ceil() Decimal {
	c := halfUpCtx
	c.Rounding = apd.RoundCeiling
	var r Decimal
	must(c.Quantize(&r.d, &a.d, 0))
	return r.normal()
}

// Floor is the largest integer ≤ a, with scale 0.
func (a Decimal) Floor() Decimal {
	c := halfUpCtx
	c.Rounding = apd.RoundFloor
	var r Decimal
	must(c.Quantize(&r.d, &a.d, 0))
	return r.normal()
}

func (a Decimal) Cmp(b Decimal) int             { return a.d.Cmp(&b.d) }
func (a Decimal) Equal(b Decimal) bool          { return a.d.Cmp(&b.d) == 0 }
func (a Decimal) Less(b Decimal) bool           { return a.d.Cmp(&b.d) < 0 }
func (a Decimal) LessOrEqual(b Decimal) bool    { return a.d.Cmp(&b.d) <= 0 }
func (a Decimal) Greater(b Decimal) bool        { return a.d.Cmp(&b.d) > 0 }
func (a Decimal) GreaterOrEqual(b Decimal) bool { return a.d.Cmp(&b.d) >= 0 }
func (a Decimal) Sign() int                     { return a.d.Sign() }

// Min and Max keep the receiver on a tie.
func (a Decimal) Min(b Decimal) Decimal {
	if b.Less(a) {
		return b
	}
	return a
}

func (a Decimal) Max(b Decimal) Decimal {
	if b.Greater(a) {
		return b
	}
	return a
}

// Scale is the number of digits after the decimal point.
func (a Decimal) Scale() int { return max(int(-a.d.Exponent), 0) }

// Int truncates towards zero and saturates.
func (a Decimal) Int() int64 {
	t := a.Floor()
	if a.Sign() < 0 {
		t = a.Ceil()
	}
	n, err := t.d.Int64()
	if err != nil {
		if a.Sign() < 0 {
			return math.MinInt64
		}
		return math.MaxInt64
	}
	return n
}

func (a Decimal) Float() float64 {
	f, err := a.d.Float64()
	if err != nil {
		panic(err)
	}
	return f
}

// String is toPlainString: no exponent, scale kept.
func (a Decimal) String() string { return a.d.Text('f') }

func (a Decimal) DecimalValue() Decimal { return a }

func (a *Decimal) SetDecimal(d Decimal) error {
	*a = d
	return nil
}

func (a Decimal) MarshalJSONTo(enc *jsontext.Encoder) error { return encodeDecimal(enc, &a) }

func (a *Decimal) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	return decodeDecimal(dec, "BigDecimal", a.SetDecimal)
}

func encodeDecimal(enc *jsontext.Encoder, d *Decimal) error {
	b := append(enc.AvailableBuffer(), '"')
	b = d.d.Append(b, 'f')
	return enc.WriteValue(append(b, '"'))
}

func decodeDecimal(dec *jsontext.Decoder, name string, set func(Decimal) error) error {
	var raw string
	if err := json.UnmarshalDecode(dec, &raw); err != nil {
		return err
	}
	d, err := ParseDecimal(raw)
	if err == nil {
		err = set(d)
	}
	if err != nil {
		return fmt.Errorf("Invalid %s: %w", name, err)
	}
	return nil
}
