//! Scala `Money.scala`: `Money`, `Currency`, `Price`, `Percentage`, `TaxRate`.

use std::iter::Sum;
use std::ops::{Add, AddAssign, Div, Mul, Neg, Sub, SubAssign};
use std::str::FromStr;

use rust_decimal::Decimal;
use serde::{Deserialize, Serialize};

use crate::{__decimal_newtype_serde, decimal, named_enum};

/// Monetary value over an arbitrary-precision `Decimal` (never `f64`). JSON: a string (`"12.50"`).
///
/// Arithmetic keeps the exact Scala `BigDecimal` results; rounding is explicit ([`Money::rounded`]: `HALF_UP` to
/// 2 places, padded: `10` → `10.00`). Equality ignores the scale (`10.0 == 10.00`), like Scala.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct Money(Decimal);

impl Money {
    pub const ZERO: Money = Money(Decimal::ZERO);

    pub const fn new(value: Decimal) -> Money {
        Money(value)
    }

    /// Scala `Money.nonNegative`.
    pub fn non_negative(value: Decimal) -> Result<Money, String> {
        if value >= Decimal::ZERO {
            Ok(Money(value))
        } else {
            Err(format!("Money must be non-negative, got {value}"))
        }
    }

    /// Scala `Money(String)` for literals in fixtures/tests; panics on malformed input.
    pub fn lit(value: &str) -> Money {
        Money(decimal::parse(value).unwrap_or_else(|e| panic!("Money::lit: {e}")))
    }

    pub const fn value(self) -> Decimal {
        self.0
    }

    /// Scala `Money.round2`: `HALF_UP` to exactly 2 decimal places.
    pub fn round2(value: Decimal) -> Money {
        Money(decimal::round_half_up(value, 2))
    }

    pub fn rounded(self) -> Money {
        Money::round2(self.0)
    }

    pub fn at_least(self, floor: Money) -> Money {
        if self >= floor { self } else { floor }
    }

    pub fn at_most(self, cap: Money) -> Money {
        if self <= cap { self } else { cap }
    }

    pub fn is_zero(self) -> bool {
        self.0.is_zero()
    }

    pub fn is_positive(self) -> bool {
        self.0 > Decimal::ZERO
    }

    pub fn is_negative(self) -> bool {
        self.0 < Decimal::ZERO
    }
}

impl FromStr for Money {
    type Err = String;
    fn from_str(s: &str) -> Result<Money, String> {
        decimal::parse(s).map(Money)
    }
}

impl From<Decimal> for Money {
    fn from(value: Decimal) -> Money {
        Money(value)
    }
}
impl From<i32> for Money {
    fn from(value: i32) -> Money {
        Money(Decimal::from(value))
    }
}
impl From<i64> for Money {
    fn from(value: i64) -> Money {
        Money(Decimal::from(value))
    }
}
impl From<Money> for Decimal {
    fn from(m: Money) -> Decimal {
        m.0
    }
}

impl Add for Money {
    type Output = Money;
    fn add(self, other: Money) -> Money {
        Money(self.0 + other.0)
    }
}
impl AddAssign for Money {
    fn add_assign(&mut self, other: Money) {
        self.0 += other.0;
    }
}
impl Sub for Money {
    type Output = Money;
    fn sub(self, other: Money) -> Money {
        Money(self.0 - other.0)
    }
}
impl SubAssign for Money {
    fn sub_assign(&mut self, other: Money) {
        self.0 -= other.0;
    }
}
impl Neg for Money {
    type Output = Money;
    fn neg(self) -> Money {
        Money(-self.0)
    }
}
impl Mul<Decimal> for Money {
    type Output = Money;
    fn mul(self, factor: Decimal) -> Money {
        Money(self.0 * factor)
    }
}
impl Mul<i32> for Money {
    type Output = Money;
    fn mul(self, qty: i32) -> Money {
        Money(self.0 * Decimal::from(qty))
    }
}
/// Scala `m / divisor` (`MathContext.DECIMAL128`, see [`decimal::div`]).
impl Div<i32> for Money {
    type Output = Money;
    fn div(self, divisor: i32) -> Money {
        Money(decimal::div(self.0, Decimal::from(divisor)))
    }
}
impl Div<Decimal> for Money {
    type Output = Money;
    fn div(self, divisor: Decimal) -> Money {
        Money(decimal::div(self.0, divisor))
    }
}
impl Sum for Money {
    fn sum<I: Iterator<Item = Money>>(iter: I) -> Money {
        iter.fold(Money::ZERO, |a, b| a + b)
    }
}
impl<'a> Sum<&'a Money> for Money {
    fn sum<I: Iterator<Item = &'a Money>>(iter: I) -> Money {
        iter.fold(Money::ZERO, |a, b| a + *b)
    }
}
// Scala decodes any decimal into Money (no validation).
__decimal_newtype_serde!(Money, |d| Ok(Money(d)));

named_enum! {
    /// Currencies. JSON: `"CZK"`, `"EUR"`, … (also as map keys).
    #[allow(clippy::upper_case_acronyms)]
    pub enum Currency { CZK, EUR, USD, GBP }
}

/// Currency-tagged monetary amount. JSON: `{"amount": "12.50", "currency": "CZK"}`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub struct Price {
    pub amount: Money,
    pub currency: Currency,
}

impl Price {
    pub const fn new(amount: Money, currency: Currency) -> Price {
        Price { amount, currency }
    }

    pub const fn zero(currency: Currency) -> Price {
        Price {
            amount: Money::ZERO,
            currency,
        }
    }

    /// Scala `Price + Price`: fails on mixed currencies.
    pub fn add(&self, other: &Price) -> Result<Price, String> {
        if self.currency == other.currency {
            Ok(Price::new(self.amount + other.amount, self.currency))
        } else {
            Err(format!(
                "Cannot add prices in different currencies: {} vs {}",
                self.currency, other.currency
            ))
        }
    }

    /// Scala `Price * factor` (rounded `HALF_UP` to 2 places).
    pub fn times(&self, factor: Decimal) -> Price {
        Price::new(Money::round2(self.amount.value() * factor), self.currency)
    }

    pub fn rounded(&self) -> Price {
        Price::new(self.amount.rounded(), self.currency)
    }
}

impl Mul<Decimal> for Price {
    type Output = Price;
    fn mul(self, factor: Decimal) -> Price {
        self.times(factor)
    }
}

/// Percentage in `[0, 100]`. JSON: a string (`"15"`).
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct Percentage(Decimal);

impl Percentage {
    pub const ZERO: Percentage = Percentage(Decimal::ZERO);
    pub const HUNDRED: Percentage = Percentage(Decimal::ONE_HUNDRED);

    pub fn new(value: Decimal) -> Result<Percentage, String> {
        if value >= Decimal::ZERO && value <= Decimal::ONE_HUNDRED {
            Ok(Percentage(value))
        } else {
            Err(format!("Percentage must be between 0 and 100, got {value}"))
        }
    }

    pub const fn unchecked(value: Decimal) -> Percentage {
        Percentage(value)
    }

    pub const fn value(self) -> Decimal {
        self.0
    }

    /// Multiplier representing a discount of `p`% (e.g. 15% → 0.85).
    pub fn discount_multiplier(self) -> Decimal {
        Decimal::ONE - decimal::div(self.0, Decimal::ONE_HUNDRED)
    }

    /// Applies as a discount to `money`, rounded to currency precision.
    pub fn apply_discount(self, money: Money) -> Money {
        Money::round2(money.value() * self.discount_multiplier())
    }

    /// Fraction of `money` corresponding to `p`% (e.g. 20% of 100 → 20.00).
    pub fn of(self, money: Money) -> Money {
        Money::round2(money.value() * decimal::div(self.0, Decimal::ONE_HUNDRED))
    }
}
__decimal_newtype_serde!(Percentage, Percentage::new);

/// VAT / sales tax rate in `[0, 100]`. JSON: a string (`"21"`).
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct TaxRate(Decimal);

impl TaxRate {
    pub const ZERO: TaxRate = TaxRate(Decimal::ZERO);
    pub const CZ_STANDARD: TaxRate = TaxRate(Decimal::from_parts(21, 0, 0, false, 0));
    pub const CZ_REDUCED: TaxRate = TaxRate(Decimal::from_parts(12, 0, 0, false, 0));

    pub fn new(value: Decimal) -> Result<TaxRate, String> {
        if value >= Decimal::ZERO && value <= Decimal::ONE_HUNDRED {
            Ok(TaxRate(value))
        } else {
            Err(format!("TaxRate must be between 0 and 100, got {value}"))
        }
    }

    pub const fn unchecked(value: Decimal) -> TaxRate {
        TaxRate(value)
    }

    pub const fn value(self) -> Decimal {
        self.0
    }

    pub fn tax_on_net(self, net: Money) -> Money {
        Money::round2(net.value() * decimal::div(self.0, Decimal::ONE_HUNDRED))
    }

    pub fn net_to_gross(self, net: Money) -> Money {
        Money::round2(net.value() + self.tax_on_net(net).value())
    }
}
__decimal_newtype_serde!(TaxRate, TaxRate::new);
