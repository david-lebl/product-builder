//! mp-identity — Rust port of the Scala `identity` bounded context: `modules/identity/01-c-core` (model, errors,
//! events, `IdentityService`, core implementation), `02-o-memory` ([`memory`]), `02-o-db` ([`db`]), the prod
//! `SecureTokenGenerator` ([`secure_random`]) and the wire encodings of `modules/json/IdentityCodecs.scala`.
//! See `README.md`.

pub mod core;
pub mod db;
pub mod memory;
pub mod model;
pub mod secure_random;

#[cfg(test)]
mod contract_tests;

pub use crate::core::{
    CustomerAccountLookupPort, IdentityConfig, OtpDeliveryPort, ResolvedAccount, TokenGenerator,
};
pub use indexmap::IndexSet;
pub use memory::{InMemoryOtpInbox, SequentialTokenGenerator};
pub use model::*;
pub use secure_random::SecureTokenGenerator;
