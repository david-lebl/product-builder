//! mp-customers — Rust port of the `customers` bounded context: `modules/customers/01-c-core` (accounts,
//! organizations, B2B approvals, tiers, credit terms, internal notes, the `CompanyRegistry` port), `02-o-memory`
//! ([`memory`]), `02-o-db` ([`db`]), `02-o-ares` ([`ares`]) and the serde encodings of
//! `modules/json/CustomerCodecs.scala`. See `README.md`.

pub mod ares;
pub mod company_registry;
pub mod core;
pub mod db;
pub mod memory;
mod model;

pub use company_registry::{
    CompanyLookupError, CompanyRegistry, CzechBusinessIds, Ico, RegisteredCompany,
};
pub use core::Customer;
pub use model::*;

#[cfg(test)]
mod contract_tests;
