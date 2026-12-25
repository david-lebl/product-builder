//! Scala `ByteSize.scala`: a non-negative number of bytes.

use std::fmt;
use std::ops::{Add, Sub};

use crate::__int_newtype_serde;

/// A non-negative number of bytes (upload limits, part sizes, stored object sizes). JSON: a number; a negative
/// value is a decode error (`"Negative byte size: -1"`).
///
/// Scala's `5.mib` / `64.kib` / `100.bytes` extensions are [`ByteSize::mib`] / [`ByteSize::kib`] /
/// [`ByteSize::bytes`]; units saturate at `i64::MAX`, negatives clamp to zero.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct ByteSize(i64);

const KIB: i64 = 1 << 10;
const MIB: i64 = 1 << 20;
const GIB: i64 = 1 << 30;
const TIB: i64 = 1 << 40;

impl ByteSize {
    pub const ZERO: ByteSize = ByteSize(0);

    /// Negative values are clamped to [`ByteSize::ZERO`].
    pub const fn from_bytes(value: i64) -> ByteSize {
        if value <= 0 {
            ByteSize(0)
        } else {
            ByteSize(value)
        }
    }

    const fn of_unit(value: i64, unit: i64) -> ByteSize {
        if value <= 0 {
            ByteSize(0)
        } else if value > i64::MAX / unit {
            ByteSize(i64::MAX)
        } else {
            ByteSize(value * unit)
        }
    }

    pub const fn bytes(value: i64) -> ByteSize {
        ByteSize::from_bytes(value)
    }
    pub const fn kib(value: i64) -> ByteSize {
        ByteSize::of_unit(value, KIB)
    }
    pub const fn mib(value: i64) -> ByteSize {
        ByteSize::of_unit(value, MIB)
    }
    pub const fn gib(value: i64) -> ByteSize {
        ByteSize::of_unit(value, GIB)
    }

    pub const fn to_bytes(self) -> i64 {
        self.0
    }

    /// The coarsest lossless binary unit: `"64.mib"`, `"1.gib"`, `"1000.bytes"`, `"ByteSize.Zero"`.
    pub fn show(self) -> String {
        if self.0 == 0 {
            return "ByteSize.Zero".to_string();
        }
        for (unit, name) in [(TIB, "tib"), (GIB, "gib"), (MIB, "mib"), (KIB, "kib")] {
            if self.0 % unit == 0 {
                return format!("{}.{}", self.0 / unit, name);
            }
        }
        format!("{}.bytes", self.0)
    }
}

/// Same as [`ByteSize::show`].
impl fmt::Display for ByteSize {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&self.show())
    }
}

/// Saturates at `i64::MAX`.
impl Add for ByteSize {
    type Output = ByteSize;
    fn add(self, that: ByteSize) -> ByteSize {
        ByteSize(self.0.saturating_add(that.0))
    }
}

/// Clamps at zero.
impl Sub for ByteSize {
    type Output = ByteSize;
    fn sub(self, that: ByteSize) -> ByteSize {
        ByteSize::from_bytes(self.0 - that.0)
    }
}

__int_newtype_serde!(ByteSize, i64, |b| b.0, |n| if n >= 0 {
    Ok(ByteSize::from_bytes(n))
} else {
    Err(format!("Negative byte size: {n}"))
});
