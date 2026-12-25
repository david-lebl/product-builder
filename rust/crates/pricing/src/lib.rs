//! mp-pricing — Rust port of `modules/pricing` (`01-c-core`, `02-o-memory`, `02-o-db`) and the pricing codecs of
//! `modules/json/PricingCodecs.scala`. See `README.md` for the public API and `rust/CONVENTIONS.md` for the rules.

pub mod error;
pub mod models;
pub mod service;

pub(crate) mod core;
pub mod db;
pub mod memory;

#[cfg(test)]
mod tests;

pub use error::PricingError;
pub use models::*;
pub use service::{
    CapacitySupplier, DEFAULT_LOW_MARGIN_THRESHOLD, EvaluatePromoCmd, PriceQuoteCmd,
    PricingService, QuoteIssued, capacity_from, constant_capacity,
};
