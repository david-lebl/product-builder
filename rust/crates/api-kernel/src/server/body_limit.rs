//! The server-wide request size limit (zio-http `maxRequestSize`): 413 with an empty body.

use std::task::{Context, Poll};

use axum::body::Body;
use axum::response::{IntoResponse, Response};
use futures::future::BoxFuture;
use http::{Request, StatusCode, header};
use http_body_util::{LengthLimitError, Limited};
use tower::{Layer, Service};

/// 413 Payload Too Large with an empty body (`content-length: 0`).
pub fn payload_too_large() -> Response {
    StatusCode::PAYLOAD_TOO_LARGE.into_response()
}

/// Whether a body read failed because the [`request_body_limit`] was hit.
pub fn is_length_limit_error(error: &axum::Error) -> bool {
    let mut source: Option<&(dyn std::error::Error + 'static)> = Some(error);
    while let Some(e) = source {
        if e.is::<LengthLimitError>() {
            return true;
        }
        source = e.source();
    }
    false
}

/// Layer refusing request bodies over `max_bytes`: a `Content-Length` above the limit is answered 413 (empty body)
/// before routing; a streamed body is cut off at the limit (the [`JsonBody`](super::JsonBody) extractor then
/// answers 413 too, a streamed octet body ends with an error). Apply it to the whole router
/// (`router.layer(request_body_limit(n))`); the Scala server uses `uploadPartSize + 1 MiB`.
pub fn request_body_limit(max_bytes: usize) -> RequestBodyLimitLayer {
    RequestBodyLimitLayer { max_bytes }
}

#[derive(Debug, Clone, Copy)]
pub struct RequestBodyLimitLayer {
    max_bytes: usize,
}

impl<S> Layer<S> for RequestBodyLimitLayer {
    type Service = RequestBodyLimit<S>;
    fn layer(&self, inner: S) -> Self::Service {
        RequestBodyLimit {
            inner,
            max_bytes: self.max_bytes,
        }
    }
}

#[derive(Debug, Clone)]
pub struct RequestBodyLimit<S> {
    inner: S,
    max_bytes: usize,
}

impl<S> Service<Request<Body>> for RequestBodyLimit<S>
where
    S: Service<Request<Body>, Response = Response> + Clone + Send + 'static,
    S::Future: Send + 'static,
{
    type Response = Response;
    type Error = S::Error;
    type Future = BoxFuture<'static, Result<Response, S::Error>>;

    fn poll_ready(&mut self, cx: &mut Context<'_>) -> Poll<Result<(), Self::Error>> {
        self.inner.poll_ready(cx)
    }

    fn call(&mut self, req: Request<Body>) -> Self::Future {
        let declared = req
            .headers()
            .get(header::CONTENT_LENGTH)
            .and_then(|v| v.to_str().ok())
            .and_then(|v| v.trim().parse::<u64>().ok());
        if declared.is_some_and(|n| n > self.max_bytes as u64) {
            return Box::pin(async { Ok(payload_too_large()) });
        }
        let max = self.max_bytes;
        let req = req.map(|body| Body::new(Limited::new(body, max)));
        let fut = self.inner.call(req);
        Box::pin(fut)
    }
}
