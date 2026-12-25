//! `mp-api-kernel` — Rust port of `modules/api-kernel`: the transport kernel shared by both BFF APIs.
//!
//! - [`models`]: [`ApiError`] (the error envelope), [`HealthStatus`], [`conventions`] (`API_VERSION`, `segment`),
//!   [`BlobPaths`].
//! - [`status`]: `ApiConventions.statusOf` — the HTTP status of a (possibly wrapped) facade error.
//! - [`upload_wire`]: the `kind`-tagged staged-upload wire types ([`BeginUploadRequest`], [`UploadInstruction`],
//!   [`UploadReceipt`]).
//! - [`server`]: axum 0.8 building blocks reproducing the zio-http behaviour of the Scala server (`ApiServer`,
//!   `RateLimiter`): error envelope responses, extractors (bearer token, typed path segments, JSON bodies, streamed
//!   octet bodies), downloads, 404 fallbacks, the request size limit and the fixed-window rate limiter.
//!
//! See `README.md` for the full API with examples.

pub mod models;
pub mod server;
pub mod status;
pub mod upload_wire;

pub use models::{ApiError, BlobPaths, HealthStatus, conventions};
pub use status::{status_for_case_name, status_of, status_of_json};
pub use upload_wire::{BeginUploadRequest, UploadInstruction, UploadReceipt};
