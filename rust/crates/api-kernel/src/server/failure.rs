//! The error envelope as an axum response (Scala `ApiServer.Failure` / `errorResponse`).

use axum::response::{IntoResponse, Response};
use http::{HeaderValue, StatusCode, header};
use serde::Serialize;

use crate::status::status_of;

/// The text a facade error is answered with (`ApiError.message`). Implement it for a BFF error type
/// (`impl ApiErrorMessage for StorefrontError { fn api_message(&self) -> String { self.message() } }`) to get
/// `From<StorefrontError> for ApiFailure<StorefrontError>`, so handlers can use `?` on facade results.
pub trait ApiErrorMessage {
    fn api_message(&self) -> String;
}

/// A facade error on its way out: the [`ApiError`](crate::ApiError) envelope `{"message": …, "error": …}` with the status
/// [`status_of`] assigns to the error (`content-type: application/json`). Return it from handlers
/// (`Result<Json<T>, ApiFailure<StorefrontError>>`).
#[derive(Debug, Clone, PartialEq)]
pub struct ApiFailure<E> {
    pub status: StatusCode,
    pub message: String,
    pub error: E,
}

impl<E: Serialize> ApiFailure<E> {
    /// The envelope for `error`, with the status `statusOf` assigns to its case (Scala `Failure.of(e, message)`).
    pub fn of(error: E, message: impl Into<String>) -> ApiFailure<E> {
        ApiFailure {
            status: status_of(&error),
            message: message.into(),
            error,
        }
    }
}

impl<E> ApiFailure<E> {
    /// The envelope with an explicit status.
    pub fn with_status(status: StatusCode, message: impl Into<String>, error: E) -> ApiFailure<E> {
        ApiFailure {
            status,
            message: message.into(),
            error,
        }
    }
}

impl<E: ApiErrorMessage + Serialize> From<E> for ApiFailure<E> {
    fn from(error: E) -> ApiFailure<E> {
        let message = error.api_message();
        ApiFailure::of(error, message)
    }
}

impl<E: Serialize> IntoResponse for ApiFailure<E> {
    fn into_response(self) -> Response {
        error_response(self.status, &self.message, &self.error)
    }
}

/// `status` + `{"message": message, "error": error}` (`content-type: application/json`).
pub fn error_response<E: Serialize + ?Sized>(
    status: StatusCode,
    message: &str,
    error: &E,
) -> Response {
    #[derive(Serialize)]
    struct Envelope<'a, E: ?Sized> {
        message: &'a str,
        error: &'a E,
    }
    let body =
        serde_json::to_vec(&Envelope { message, error }).expect("API errors serialize to JSON");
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
