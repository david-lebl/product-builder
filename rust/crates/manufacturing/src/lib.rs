//! mp-manufacturing — Rust port of `modules/manufacturing/01-c-core` (shop-floor workflows, jobs, capacity & speed
//! availability), its in-memory adapter `02-o-memory`, and `modules/json/ManufacturingCodecs.scala`.
//! See `README.md`.

pub(crate) mod core;
pub mod memory;
pub mod model;

pub use model::*;
