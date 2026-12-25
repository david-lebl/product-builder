//! Scala `Measurement.scala`: physical measurements over `Decimal` and positive counts.

use std::ops::{Add, Mul};

use rust_decimal::Decimal;
use serde::{Deserialize, Serialize};

use crate::{__decimal_newtype_serde, __int_newtype_serde, decimal};

/// A strictly positive length in millimetres.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct PositiveMm(Decimal);

impl PositiveMm {
    pub fn new(mm: Decimal) -> Result<Self, String> {
        if mm > Decimal::ZERO {
            Ok(PositiveMm(mm))
        } else {
            Err(format!("Measurement must be positive (> 0 mm), got {mm}"))
        }
    }
    pub fn unchecked(mm: Decimal) -> Self {
        PositiveMm(mm)
    }
    /// Scala `PositiveMm.unsafe(Int)`.
    pub fn unchecked_int(mm: i32) -> Self {
        PositiveMm(Decimal::from(mm))
    }
    pub fn value(self) -> Decimal {
        self.0
    }
}

impl Mul<Decimal> for PositiveMm {
    type Output = PositiveMm;
    fn mul(self, factor: Decimal) -> PositiveMm {
        PositiveMm(self.0 * factor)
    }
}
impl Mul<i32> for PositiveMm {
    type Output = PositiveMm;
    fn mul(self, factor: i32) -> PositiveMm {
        PositiveMm(self.0 * Decimal::from(factor))
    }
}
impl Add<NonNegativeMm> for PositiveMm {
    type Output = PositiveMm;
    fn add(self, extra: NonNegativeMm) -> PositiveMm {
        PositiveMm(self.0 + extra.0)
    }
}
__decimal_newtype_serde!(PositiveMm, PositiveMm::new);

/// A non-negative length in millimetres.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct NonNegativeMm(Decimal);

impl NonNegativeMm {
    pub const ZERO: NonNegativeMm = NonNegativeMm(Decimal::ZERO);

    pub fn new(mm: Decimal) -> Result<Self, String> {
        if mm >= Decimal::ZERO {
            Ok(NonNegativeMm(mm))
        } else {
            Err(format!(
                "Measurement must be non-negative (>= 0 mm), got {mm}"
            ))
        }
    }
    pub fn unchecked(mm: Decimal) -> Self {
        NonNegativeMm(mm)
    }
    pub fn unchecked_int(mm: i32) -> Self {
        NonNegativeMm(Decimal::from(mm))
    }
    pub fn value(self) -> Decimal {
        self.0
    }
}
impl Mul<i32> for NonNegativeMm {
    type Output = NonNegativeMm;
    fn mul(self, factor: i32) -> NonNegativeMm {
        NonNegativeMm(self.0 * Decimal::from(factor))
    }
}
__decimal_newtype_serde!(NonNegativeMm, NonNegativeMm::new);

/// A non-negative area in m².
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct SquareMeters(Decimal);

impl SquareMeters {
    pub const ZERO: SquareMeters = SquareMeters(Decimal::ZERO);

    pub fn new(sqm: Decimal) -> Result<Self, String> {
        if sqm >= Decimal::ZERO {
            Ok(SquareMeters(sqm))
        } else {
            Err(format!("Area must be non-negative, got {sqm} m²"))
        }
    }
    pub fn unchecked(sqm: Decimal) -> Self {
        SquareMeters(sqm)
    }
    pub fn value(self) -> Decimal {
        self.0
    }
}
impl Add for SquareMeters {
    type Output = SquareMeters;
    fn add(self, other: SquareMeters) -> SquareMeters {
        SquareMeters(self.0 + other.0)
    }
}
impl Mul<i32> for SquareMeters {
    type Output = SquareMeters;
    fn mul(self, count: i32) -> SquareMeters {
        SquareMeters(self.0 * Decimal::from(count))
    }
}
__decimal_newtype_serde!(SquareMeters, SquareMeters::new);

/// A non-negative weight in grams.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct Grams(Decimal);

impl Grams {
    pub const ZERO: Grams = Grams(Decimal::ZERO);

    pub fn new(g: Decimal) -> Result<Self, String> {
        if g >= Decimal::ZERO {
            Ok(Grams(g))
        } else {
            Err(format!("Weight must be non-negative, got {g} g"))
        }
    }
    pub fn unchecked(g: Decimal) -> Self {
        Grams(g)
    }
    pub fn value(self) -> Decimal {
        self.0
    }
    pub fn to_kilograms(self) -> Decimal {
        decimal::div(self.0, Decimal::from(1000))
    }
}
impl Add for Grams {
    type Output = Grams;
    fn add(self, other: Grams) -> Grams {
        Grams(self.0 + other.0)
    }
}
impl Mul<i32> for Grams {
    type Output = Grams;
    fn mul(self, count: i32) -> Grams {
        Grams(self.0 * Decimal::from(count))
    }
}
__decimal_newtype_serde!(Grams, Grams::new);

/// Paper grammage in g/m², `1..=2000`. JSON: a number.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct PaperWeight(i32);

impl PaperWeight {
    pub fn new(gsm: i32) -> Result<Self, String> {
        if gsm > 0 && gsm <= 2000 {
            Ok(PaperWeight(gsm))
        } else {
            Err(format!(
                "PaperWeight must be between 1 and 2000 gsm, got {gsm}"
            ))
        }
    }
    pub fn unchecked(gsm: i32) -> Self {
        PaperWeight(gsm)
    }
    pub fn gsm(self) -> i32 {
        self.0
    }
}
__int_newtype_serde!(PaperWeight, i32, |w| w.0, PaperWeight::new);

/// Positive order quantity (number of finished items). JSON: a number.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct Quantity(i32);

impl Quantity {
    pub const ONE: Quantity = Quantity(1);

    pub fn new(value: i32) -> Result<Self, String> {
        if value > 0 {
            Ok(Quantity(value))
        } else {
            Err(format!("Quantity must be positive, got {value}"))
        }
    }
    pub fn unchecked(value: i32) -> Self {
        Quantity(value)
    }
    pub fn value(self) -> i32 {
        self.0
    }
}
__int_newtype_serde!(Quantity, i32, |q| q.0, Quantity::new);

/// Number of distinct artwork versions sharing a print run (e.g. 5 employees × 100 cards = 500 pcs, 5 versions).
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct VersionCount(i32);

impl VersionCount {
    pub const SINGLE: VersionCount = VersionCount(1);

    pub fn new(value: i32) -> Result<Self, String> {
        if value > 0 {
            Ok(VersionCount(value))
        } else {
            Err(format!("VersionCount must be positive, got {value}"))
        }
    }
    pub fn unchecked(value: i32) -> Self {
        VersionCount(value)
    }
    pub fn value(self) -> i32 {
        self.0
    }
    pub fn extra_versions(self) -> i32 {
        (self.0 - 1).max(0)
    }
}
__int_newtype_serde!(VersionCount, i32, |v| v.0, VersionCount::new);

/// Width × height. JSON: `{"width": "210", "height": "297"}`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub struct Dimension2D {
    pub width: PositiveMm,
    pub height: PositiveMm,
}

impl Dimension2D {
    pub const fn new(width: PositiveMm, height: PositiveMm) -> Self {
        Dimension2D { width, height }
    }

    /// Validating constructor from whole millimetres (accumulates both errors).
    pub fn mm(width: i32, height: i32) -> Result<Dimension2D, Vec<String>> {
        crate::validate_all!(
            w = PositiveMm::new(Decimal::from(width)),
            h = PositiveMm::new(Decimal::from(height))
            => Dimension2D::new(w, h)
        )
    }

    pub fn unchecked_mm(width: i32, height: i32) -> Dimension2D {
        Dimension2D::new(
            PositiveMm::unchecked_int(width),
            PositiveMm::unchecked_int(height),
        )
    }

    pub fn area_sq_m(&self) -> SquareMeters {
        SquareMeters::unchecked(decimal::div(
            self.width.0 * self.height.0,
            Decimal::from(1_000_000),
        ))
    }

    pub fn perimeter_meters(&self) -> Decimal {
        decimal::div(
            Decimal::TWO * (self.width.0 + self.height.0),
            Decimal::from(1000),
        )
    }

    pub fn is_square(&self) -> bool {
        self.width.0 == self.height.0
    }

    pub fn fits_inside(&self, container: &Dimension2D) -> bool {
        (self.width <= container.width && self.height <= container.height)
            || (self.height <= container.width && self.width <= container.height)
    }

    pub fn rotated(&self) -> Dimension2D {
        Dimension2D::new(self.height, self.width)
    }

    pub fn a6() -> Self {
        Self::unchecked_mm(105, 148)
    }
    pub fn a5() -> Self {
        Self::unchecked_mm(148, 210)
    }
    pub fn a4() -> Self {
        Self::unchecked_mm(210, 297)
    }
    pub fn a3() -> Self {
        Self::unchecked_mm(297, 420)
    }
    pub fn dl() -> Self {
        Self::unchecked_mm(99, 210)
    }
    pub fn sra3() -> Self {
        Self::unchecked_mm(320, 450)
    }
    pub fn b2() -> Self {
        Self::unchecked_mm(500, 707)
    }
}

/// Three-dimensional box / packaging specification (e.g. FEFCO folding carton).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub struct Dimension3D {
    pub length: PositiveMm,
    pub width: PositiveMm,
    pub height: PositiveMm,
}

impl Dimension3D {
    /// Approximate flat die-cut blank footprint if no custom dieline is provided.
    pub fn approximate_blank_2d(&self) -> Dimension2D {
        let thirty = Decimal::from(30);
        let flat_w = PositiveMm::unchecked(Decimal::TWO * (self.length.0 + self.width.0) + thirty);
        let flat_h = PositiveMm::unchecked(self.height.0 + Decimal::TWO * self.width.0 + thirty);
        Dimension2D::new(flat_w, flat_h)
    }
}

macro_rules! int_display {
    ($($name:ident),+) => {
        $(impl std::fmt::Display for $name {
            fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                std::fmt::Display::fmt(&self.0, f)
            }
        })+
    };
}
int_display!(PaperWeight, Quantity, VersionCount);
