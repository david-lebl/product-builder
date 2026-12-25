//! axum 0.8 building blocks shared by the BFF route crates and the server (Scala `ApiServer`, `RateLimiter`).
//!
//! Facade errors travel as the [`ApiError`](crate::ApiError) envelope with the status
//! [`status_of`](crate::status_of) assigns ([`ApiFailure`]); zio-http's own decoding failures keep zio-http's
//! bodies ([`malformed`]); routing misses are empty 404s ([`api_fallbacks`]).

mod body_limit;
mod extract;
mod failure;
pub mod malformed;
mod rate_limit;
mod responses;

pub use body_limit::{
    RequestBodyLimit, RequestBodyLimitLayer, is_length_limit_error, payload_too_large,
    request_body_limit,
};
pub use extract::{
    Bearer, EndpointRoute, JsonBody, Parsed, PlainRoute, PlainSeg, PlainSegs, RouteKind, Seg,
    SegmentCodec, SegmentCodecs, Segs, bearer_token, body_stream, consuming_body, decode_path,
    header_string, percent_decode, read_body,
};
pub use failure::{ApiErrorMessage, ApiFailure, error_response};
pub use rate_limit::{FixedWindowCounter, RateLimit, RateLimitLayer, RateLimited, RateLimiter};
pub use responses::{api_fallbacks, created, download, json_response, no_content, not_found};

/// `/api/v1` — base path of every versioned API.
pub const API_BASE: &str = "/api/v1";
