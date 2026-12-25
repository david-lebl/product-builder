//! Response helpers matching the Scala server's answers.

use axum::Router;
use axum::body::Body;
use axum::response::{IntoResponse, Response};
use futures::StreamExt;
use http::{HeaderName, HeaderValue, StatusCode, header};
use mp_shared::BlobContent;
use serde::Serialize;

/// `status` + the JSON of `value` (`content-type: application/json`, no charset) — what zio-http answers for an
/// endpoint's output. (`axum::Json` produces the same bytes and header with status 200.)
pub fn json_response<T: Serialize + ?Sized>(status: StatusCode, value: &T) -> Response {
    let body = serde_json::to_vec(value).expect("response bodies serialize to JSON");
    (
        status,
        [(
            header::CONTENT_TYPE,
            HeaderValue::from_static("application/json"),
        )],
        body,
    )
        .into_response()
}

/// `201 Created` with a JSON body (e.g. `POST …/uploads`).
pub fn created<T: Serialize + ?Sized>(value: &T) -> Response {
    json_response(StatusCode::CREATED, value)
}

/// `204 No Content` with `content-type: application/json` and no body — the Scala `Unit` routes
/// (`.out[Unit](Status.NoContent)`).
pub fn no_content() -> Response {
    (
        StatusCode::NO_CONTENT,
        [(
            header::CONTENT_TYPE,
            HeaderValue::from_static("application/json"),
        )],
    )
        .into_response()
}

/// `404 Not Found` with an empty body (`content-length: 0`): unknown routes, unsupported methods on known paths,
/// refused public blob downloads.
pub fn not_found() -> Response {
    StatusCode::NOT_FOUND.into_response()
}

async fn not_found_handler() -> Response {
    not_found()
}

/// Installs zio-http's routing misses on a router: an unknown path **and** a known path with an unsupported method
/// both answer 404 with an empty body (axum would answer 405 + `allow` for the latter). Call it on the final
/// (merged) router.
pub fn api_fallbacks<S: Clone + Send + Sync + 'static>(router: Router<S>) -> Router<S> {
    router
        .fallback(not_found_handler)
        .method_not_allowed_fallback(not_found_handler)
}

/// A stored object streamed as a `200` response body with the content type it was stored with, its
/// `Content-Length` and `headers` (Scala `ApiServer.download`). A store failure after the response started aborts
/// the transfer (the client sees a truncated body). Header values that are not valid HTTP header bytes are skipped.
pub fn download(content: BlobContent, headers: &[(&str, &str)]) -> Response {
    let BlobContent { info, body } = content;
    let key = info.key.value().to_string();
    let stream = body.map(move |chunk| {
        chunk.map_err(|e| std::io::Error::other(format!("Reading '{key}' failed: {}", e.message())))
    });
    let mut response = Response::new(Body::from_stream(stream));
    let h = response.headers_mut();
    if let Ok(v) = HeaderValue::from_str(info.content_type.value()) {
        h.insert(header::CONTENT_TYPE, v);
    }
    h.insert(
        header::CONTENT_LENGTH,
        HeaderValue::from(info.size.to_bytes().max(0) as u64),
    );
    for (name, value) in headers {
        match (
            HeaderName::try_from(*name),
            HeaderValue::from_bytes(value.as_bytes()),
        ) {
            (Ok(n), Ok(v)) => {
                h.append(n, v);
            }
            _ => tracing::warn!(header = name, "skipping an invalid download header"),
        }
    }
    response
}
