//! [`Numeric`]: a PostgreSQL `NUMERIC` column codec for `rust_decimal::Decimal` that keeps the **scale of zero**.
//!
//! sqlx 0.8's own `Decimal` codec (`sqlx-postgres/src/types/rust_decimal.rs`) drops the scale of a zero value in
//! both directions: `From<&Decimal> for PgNumeric` returns `PgNumeric::ZERO` (`dscale` 0) for any zero, and the
//! decoder returns `Decimal::ZERO` as soon as the value has no digits, ignoring the `dscale` PostgreSQL sent. So a
//! `0.00` written and read back is `0`, and the wire JSON (`"0.00"`, scale preserved like Scala's `BigDecimal`)
//! changes after a database round trip. Non-zero values are not affected (their scale travels in `dscale`).
//!
//! `Numeric` writes and reads the binary header of a zero itself (`ndigits = 0`, `weight = 0`, positive sign,
//! `dscale` = the scale) and delegates every other value to sqlx. Use it for every `NUMERIC` column:
//! `Numeric` / `Option<Numeric>` fields in `FromRow` structs and `.bind(Numeric(d))` / `.bind(Numeric::opt(d))`.

use rust_decimal::Decimal;
use sqlx::encode::IsNull;
use sqlx::error::BoxDynError;
use sqlx::postgres::{PgArgumentBuffer, PgHasArrayType, PgTypeInfo, PgValueFormat, PgValueRef};
use sqlx::{Decode, Encode, Postgres, Type};

/// `NUMERIC` sign words of the binary format (`src/backend/utils/adt/numeric.c`).
const SIGN_POSITIVE: u16 = 0x0000;
const SIGN_NEGATIVE: u16 = 0x4000;

/// A `Decimal` bound to / read from a PostgreSQL `NUMERIC` with its scale preserved, zero included
/// (`0.00` stays `0.00`). See the module docs for why sqlx's own `Decimal` codec is not enough.
///
/// PostgreSQL has no negative zero: `-0.00` is stored (and read back) as `0.00`, like Java's `BigDecimal`. A typed
/// `NUMERIC(p, s)` column rounds every value to scale `s` on write (PostgreSQL semantics, both codecs alike).
/// A zero read with a scale above 28 (`rust_decimal`'s maximum) is clamped to scale 28.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Default)]
#[repr(transparent)]
pub struct Numeric(pub Decimal);

impl Numeric {
    /// The wrapped value.
    pub fn value(self) -> Decimal {
        self.0
    }

    /// Wraps an optional value for `.bind(...)` of a nullable column.
    pub fn opt(value: Option<Decimal>) -> Option<Numeric> {
        value.map(Numeric)
    }

    /// Unwraps an optional column read into a `FromRow` struct.
    pub fn unwrap_opt(value: Option<Numeric>) -> Option<Decimal> {
        value.map(|n| n.0)
    }
}

impl From<Decimal> for Numeric {
    fn from(value: Decimal) -> Self {
        Numeric(value)
    }
}

impl From<Numeric> for Decimal {
    fn from(value: Numeric) -> Self {
        value.0
    }
}

impl Type<Postgres> for Numeric {
    fn type_info() -> PgTypeInfo {
        <Decimal as Type<Postgres>>::type_info()
    }

    fn compatible(ty: &PgTypeInfo) -> bool {
        <Decimal as Type<Postgres>>::compatible(ty)
    }
}

impl PgHasArrayType for Numeric {
    fn array_type_info() -> PgTypeInfo {
        <Decimal as PgHasArrayType>::array_type_info()
    }
}

impl Encode<'_, Postgres> for Numeric {
    fn encode_by_ref(&self, buf: &mut PgArgumentBuffer) -> Result<IsNull, BoxDynError> {
        if self.0.is_zero() {
            // ndigits = 0, weight = 0, sign = positive (PostgreSQL has no negative zero), dscale = the scale.
            buf.extend_from_slice(&0i16.to_be_bytes());
            buf.extend_from_slice(&0i16.to_be_bytes());
            buf.extend_from_slice(&SIGN_POSITIVE.to_be_bytes());
            buf.extend_from_slice(&(self.0.scale() as u16).to_be_bytes());
            Ok(IsNull::No)
        } else {
            <Decimal as Encode<'_, Postgres>>::encode_by_ref(&self.0, buf)
        }
    }
}

impl<'r> Decode<'r, Postgres> for Numeric {
    fn decode(value: PgValueRef<'r>) -> Result<Self, BoxDynError> {
        if value.format() == PgValueFormat::Binary {
            let bytes = value.as_bytes()?;
            if bytes.len() >= 8 {
                let ndigits = u16::from_be_bytes([bytes[0], bytes[1]]);
                let sign = u16::from_be_bytes([bytes[4], bytes[5]]);
                if ndigits == 0 && (sign == SIGN_POSITIVE || sign == SIGN_NEGATIVE) {
                    let dscale = u16::from_be_bytes([bytes[6], bytes[7]]) as u32;
                    let mut zero = Decimal::ZERO;
                    zero.rescale(dscale.min(Decimal::MAX_SCALE));
                    return Ok(Numeric(zero));
                }
            }
        }
        // Non-zero values, NaN / infinities (rejected by sqlx) and the text format (`"0.00".parse()` keeps the scale).
        <Decimal as Decode<'r, Postgres>>::decode(value).map(Numeric)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::str::FromStr;

    fn encoded(d: &str) -> Vec<u8> {
        let mut buf = PgArgumentBuffer::default();
        let _ = Numeric(Decimal::from_str(d).unwrap())
            .encode_by_ref(&mut buf)
            .unwrap();
        buf.to_vec()
    }

    #[test]
    fn a_zero_is_encoded_with_its_scale_and_a_positive_sign() {
        assert_eq!(encoded("0.00"), vec![0, 0, 0, 0, 0, 0, 0, 2]);
        assert_eq!(encoded("-0.000"), vec![0, 0, 0, 0, 0, 0, 0, 3]);
        assert_eq!(encoded("0"), vec![0, 0, 0, 0, 0, 0, 0, 0]);
    }

    #[test]
    fn non_zero_values_are_encoded_by_sqlx() {
        let mut buf = PgArgumentBuffer::default();
        let d = Decimal::from_str("12.50").unwrap();
        let _ = d.encode_by_ref(&mut buf).unwrap();
        assert_eq!(encoded("12.50"), buf.to_vec());
    }
}
