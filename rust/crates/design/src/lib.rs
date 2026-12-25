//! mp-design — Rust port of the server side of the `design` context (Scala `modules/design/01-c-core`,
//! `02-o-memory`, `02-o-db` and `modules/json/DesignCodecs.scala`). See `README.md` and `rust/CONVENTIONS.md`.

pub mod api;
pub mod codecs;
pub mod core;
pub mod db;
pub mod geometry;
pub mod memory;
pub mod model;
pub mod preflight;
pub mod presets;
pub mod production;
pub mod validation;

#[cfg(test)]
mod contract_spec;

pub use api::*;
pub use core::{DesignProductionServiceLive, DesignServiceLive, ProductionPdfDispatcher};
pub use model::*;
pub use preflight::{DesignIssue, IssueKind, IssueSeverity};
pub use production::*;
