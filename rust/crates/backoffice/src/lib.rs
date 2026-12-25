//! `mp-backoffice` — Rust port of the Staff Backoffice BFF (Scala `modules/backoffice`): the contract
//! (`01-c-api`: [`BackofficeFacade`], [`models`]), the implementation (`01-c-core`: [`BackofficeFacadeLive`]),
//! the HTTP API layout (`01-i-http-api`: [`api`]) and the axum routes (`02-i-http`: [`routes()`]).
//! See `README.md`.

// The error envelope carries the typed context errors (Scala parity), so `Result<_, BackofficeError>` is large.
#![allow(clippy::result_large_err)]

pub mod api;
pub mod facade;
pub mod live;
pub mod models;
pub mod routes;

pub use api::BackofficeApi;
pub use facade::BackofficeFacade;
pub use live::{BackofficeFacadeLive, to_pricing_subject};
pub use models::*;
pub use routes::routes;
