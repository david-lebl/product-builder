//! `java.math.BigDecimal` semantics on top of [`rust_decimal::Decimal`].
//!
//! - Equality / ordering / hashing of `Decimal` ignore the scale (`1.0 == 1.00`), exactly like Scala's
//!   `BigDecimal` `==`. The scale is still kept and shows up on the wire (`"1.00"`).
//! - `+`, `-`, `*` keep the Java scale rules (sum: max scale, product: sum of scales) up to 28 digits.
//! - Division: use [`div`], which mirrors Scala's `BigDecimal./` (`MathContext.DECIMAL128` with Java's *preferred
//!   scale*): an exact quotient keeps the smallest scale ≥ `a.scale - b.scale`, an inexact one is rounded to
//!   `Decimal`'s 28 significant digits (Java: 34 — results are rounded before they matter).
//! - Rounding: [`round_half_up`] = `setScale(n, HALF_UP)` (pads with zeros too: `10` → `10.00`).

use rust_decimal::{Decimal, RoundingStrategy};

/// Scala `a / b` (`BigDecimal.divide(b, MathContext.DECIMAL128)`). Panics on division by zero (Java throws).
pub fn div(a: Decimal, b: Decimal) -> Decimal {
    let preferred = (a.scale() as i64 - b.scale() as i64).max(0) as u32;
    let mut q = a / b;
    q = q.normalize();
    if q.scale() < preferred {
        q.rescale(preferred);
    }
    q
}

/// Java `setScale(scale, RoundingMode.HALF_UP)`: rounds half away from zero and pads to exactly `scale` digits.
pub fn round_half_up(d: Decimal, scale: u32) -> Decimal {
    let mut r = d.round_dp_with_strategy(scale, RoundingStrategy::MidpointAwayFromZero);
    if r.scale() < scale {
        r.rescale(scale);
    }
    r
}

/// Parses a decimal like Java's `new BigDecimal(String)` (plain or scientific notation).
pub fn parse(raw: &str) -> Result<Decimal, String> {
    use std::str::FromStr;
    Decimal::from_str(raw)
        .or_else(|_| Decimal::from_scientific(raw))
        .map_err(|_| format!("'{raw}' is not a decimal"))
}

/// Java `BigDecimal.toPlainString` (what goes on the wire): scale preserved, no exponent.
pub fn plain(d: &Decimal) -> String {
    d.to_string()
}

/// Declares serde for a validated `Decimal` newtype: a JSON string (`"12.50"`), decoded through `$new`
/// (`fn(Decimal) -> Result<Self, String>`) with the Scala error text `"Invalid <Type>: <reason>"`.
#[doc(hidden)]
#[macro_export]
macro_rules! __decimal_newtype_serde {
    ($name:ident, $new:expr) => {
        impl ::std::fmt::Display for $name {
            fn fmt(&self, f: &mut ::std::fmt::Formatter<'_>) -> ::std::fmt::Result {
                ::std::fmt::Display::fmt(&self.0, f)
            }
        }
        impl $crate::__private::serde::Serialize for $name {
            fn serialize<S: $crate::__private::serde::Serializer>(
                &self,
                s: S,
            ) -> ::std::result::Result<S::Ok, S::Error> {
                s.serialize_str(&$crate::decimal::plain(&self.0))
            }
        }
        impl<'de> $crate::__private::serde::Deserialize<'de> for $name {
            fn deserialize<D: $crate::__private::serde::Deserializer<'de>>(
                d: D,
            ) -> ::std::result::Result<Self, D::Error> {
                let raw =
                    <::std::string::String as $crate::__private::serde::Deserialize>::deserialize(
                        d,
                    )?;
                let new: fn(
                    $crate::__private::Decimal,
                ) -> ::std::result::Result<$name, ::std::string::String> = $new;
                $crate::decimal::parse(&raw).and_then(new).map_err(|e| {
                    <D::Error as $crate::__private::serde::de::Error>::custom(format!(
                        "Invalid {}: {}",
                        stringify!($name),
                        e
                    ))
                })
            }
        }
    };
}

/// Declares serde for a validated integer newtype: a JSON number, decoded through `$new`
/// (`fn($int) -> Result<Self, String>`) with the Scala error text `"Invalid <Type>: <reason>"`.
#[doc(hidden)]
#[macro_export]
macro_rules! __int_newtype_serde {
    ($name:ident, $int:ty, $get:expr, $new:expr) => {
        impl $crate::__private::serde::Serialize for $name {
            fn serialize<S: $crate::__private::serde::Serializer>(
                &self,
                s: S,
            ) -> ::std::result::Result<S::Ok, S::Error> {
                let get: fn(&$name) -> $int = $get;
                $crate::__private::serde::Serialize::serialize(&get(self), s)
            }
        }
        impl<'de> $crate::__private::serde::Deserialize<'de> for $name {
            fn deserialize<D: $crate::__private::serde::Deserializer<'de>>(
                d: D,
            ) -> ::std::result::Result<Self, D::Error> {
                let raw = <$int as $crate::__private::serde::Deserialize>::deserialize(d)?;
                let new: fn($int) -> ::std::result::Result<$name, ::std::string::String> = $new;
                new(raw).map_err(|e| {
                    <D::Error as $crate::__private::serde::de::Error>::custom(format!(
                        "Invalid {}: {}",
                        stringify!($name),
                        e
                    ))
                })
            }
        }
    };
}
