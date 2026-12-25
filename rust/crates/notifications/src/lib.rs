//! mp-notifications — Rust port of the `notifications` bounded context (Scala `modules/notifications`):
//! the channel-agnostic model & ports (`01-c-core`), the outbox service with retries and the background
//! [`NotificationDispatcher`], the in-memory ([`memory`]) and PostgreSQL ([`db`]) outboxes, the EN/CS e-mail
//! templates ([`templates`]) and the e-mail delivery adapter ([`email`]). See `README.md`.

pub mod core;
pub mod db;
pub mod email;
pub mod memory;
mod model;
mod ports;
pub mod templates;

pub use crate::core::{DEFAULT_BATCH_SIZE, NotificationDispatcher, RetryPolicy};
pub use model::*;
pub use ports::*;

#[cfg(test)]
mod contract_tests;
