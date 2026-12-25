//! HTTP adapter of the storefront BFF: [`api`] (Scala `01-i-http-api`: URL layout + wire DTOs) and [`routes`]
//! (Scala `02-i-http`: the axum routes over a [`crate::StorefrontFacade`]).

pub mod api;
pub mod routes;

pub use routes::{PartNo, routes};
