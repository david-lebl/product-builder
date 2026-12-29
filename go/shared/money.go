package shared

import (
	"fmt"

	"mpbuilder/wire"
)

type Currency string

const (
	CZK Currency = "CZK"
	EUR Currency = "EUR"
	USD Currency = "USD"
	GBP Currency = "GBP"
)

var Currencies = []Currency{CZK, EUR, USD, GBP}

func (x *Currency) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "Currency", b, Currencies)
}

// MoneyOf parses a literal.
func MoneyOf(raw string) Money { return Money{MustDec(raw)} }

func MoneyInt(n int64) Money { return Money{Dec(n)} }

func NewNonNegativeMoney(d Decimal) (Money, error) {
	if d.Sign() < 0 {
		return Money{}, fmt.Errorf("Money must be non-negative, got %s", d)
	}
	return Money{d}, nil
}

// RoundMoney rounds HALF_UP to exactly two places.
func RoundMoney(d Decimal) Money { return Money{d.Round(2)} }

func SumMoney(items ...Money) Money {
	var total Money
	for _, m := range items {
		total = total.Add(m)
	}
	return total
}

func (a Money) Add(b Money) Money     { return Money{a.v.Add(b.v)} }
func (a Money) Sub(b Money) Money     { return Money{a.v.Sub(b.v)} }
func (a Money) Neg() Money            { return Money{a.v.Neg()} }
func (a Money) Times(f Decimal) Money { return Money{a.v.Mul(f)} }
func (a Money) TimesInt(n int) Money  { return Money{a.v.MulInt(n)} }
func (a Money) Div(d Decimal) Money   { return Money{a.v.Div(d)} }
func (a Money) DivInt(n int) Money    { return Money{a.v.Div(Dec(int64(n)))} }
func (a Money) Rounded() Money        { return RoundMoney(a.v) }
func (a Money) AtLeast(b Money) Money { return Money{a.v.Max(b.v)} }
func (a Money) AtMost(b Money) Money  { return Money{a.v.Min(b.v)} }
func (a Money) IsZero() bool          { return a.v.IsZero() }
func (a Money) IsPositive() bool      { return a.v.Sign() > 0 }
func (a Money) IsNegative() bool      { return a.v.Sign() < 0 }
func (a Money) Less(b Money) bool     { return a.Cmp(b) < 0 }
func (a Money) Greater(b Money) bool  { return a.Cmp(b) > 0 }

// Price is an amount tagged with its currency.
type Price struct {
	Amount   Money    `json:"amount"`
	Currency Currency `json:"currency"`
}

func NewPrice(amount Money, currency Currency) Price { return Price{amount, currency} }

func ZeroPrice(currency Currency) Price { return Price{Currency: currency} }

func (a Price) Equal(b Price) bool { return a.Currency == b.Currency && a.Amount.Equal(b.Amount) }

func (a Price) Add(b Price) (Price, error) {
	if a.Currency != b.Currency {
		return Price{}, fmt.Errorf("Cannot add prices in different currencies: %s vs %s", a.Currency, b.Currency)
	}
	return Price{a.Amount.Add(b.Amount), a.Currency}, nil
}

// Times multiplies and rounds to two places.
func (a Price) Times(f Decimal) Price { return Price{RoundMoney(a.Amount.v.Mul(f)), a.Currency} }

func (a Price) Rounded() Price { return Price{a.Amount.Rounded(), a.Currency} }

// DiscountMultiplier is the factor left after a discount (15 % → 0.85).
func (p Percentage) DiscountMultiplier() Decimal { return One.Sub(p.v.Div(Hundred)) }

func (p Percentage) ApplyDiscount(m Money) Money { return RoundMoney(m.v.Mul(p.DiscountMultiplier())) }

// Of is p % of m, rounded.
func (p Percentage) Of(m Money) Money { return RoundMoney(m.v.Mul(p.v.Div(Hundred))) }

var (
	TaxCzStandard = TaxRate{Dec(21)}
	TaxCzReduced  = TaxRate{Dec(12)}
)

func (r TaxRate) TaxOnNet(net Money) Money { return RoundMoney(net.v.Mul(r.v.Div(Hundred))) }

func (r TaxRate) NetToGross(net Money) Money { return RoundMoney(net.v.Add(r.TaxOnNet(net).v)) }
