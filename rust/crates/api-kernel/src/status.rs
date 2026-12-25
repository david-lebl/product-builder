//! Port of `ApiConventions.statusOf`: maps a facade error to its HTTP status by inspecting the (possibly wrapped)
//! error case name.
//!
//! Scala works on the runtime value: a case with exactly one field whose value is itself an error type (class name
//! containing `Error` / `Rejection`) is unwrapped first (`ArtworkFailure(FileRejected(TooLarge(…)))` →
//! `TooLarge`), then the innermost case name decides. Rust works on the serde wire JSON of the error
//! (`{"Case": {…fields…}}`): a case whose only field is named **`error`** or **`reason`** and holds a wrapped case
//! (`{"Inner": {…}}`) is unwrapped. Every nested error in the code base follows this naming (BFF wrappers
//! `XxxFailure(error: XxxError)`, `ArtworkError.FileRejected(reason: ContentRejection)`), while non-error
//! single-field cases holding a wrapped sum (`CustomerError.NotFoundByIdentifier(identifier: CustomerIdentifier)`,
//! `IdentityError.AccountNotFound(identifier)`) or a string reason (`Unauthenticated(reason: String)`) are not
//! unwrapped — exactly the Scala outcome. Proved against every `rust/fixtures/**/*.messages.json` and the recorded
//! envelopes in `rust/fixtures/{storefront,backoffice}/` and `rust/fixtures/http/` (see `tests/status_of.rs`).

use http::StatusCode;
use serde::Serialize;
use serde_json::Value;

/// The HTTP status of `error` (any serde-serializable facade error in the wire format).
///
/// Panics if `error` cannot be serialized to JSON (a bug in its `Serialize` impl).
pub fn status_of<E: Serialize + ?Sized>(error: &E) -> StatusCode {
    let json = serde_json::to_value(error).expect("API errors serialize to JSON");
    status_of_json(&json)
}

/// The HTTP status of an error given as its wire JSON (`{"Case": {…}}`, or a bare string for an enum of
/// singleton cases).
pub fn status_of_json(error: &Value) -> StatusCode {
    match case_of(error) {
        Some((name, fields)) => match fields.and_then(single_wrapped_error) {
            Some(inner) => status_of_json(inner),
            None => status_for_case_name(name),
        },
        None => StatusCode::BAD_REQUEST,
    }
}

/// The name-based part of `statusOf` (the innermost case name → status).
pub fn status_for_case_name(name: &str) -> StatusCode {
    let contains_any = |parts: &[&str]| parts.iter().any(|p| name.contains(p));
    let code = if contains_any(&[
        "Unauthenticated",
        "InvalidCredentials",
        "SessionExpired",
        "SessionNotFound",
        "SessionRevoked",
    ]) {
        401
    } else if contains_any(&[
        "Forbidden",
        "AccessDenied",
        "NotOwned",
        "NotACustomerSession",
        "NotAShopperSession",
        "NotAnEmployeeSession",
        "AccountNotActive",
    ]) {
        403
    } else if name == "UploadExpired" {
        410
    } else if name == "TooManyOpenUploads" {
        429
    } else if name.contains("NotFound") {
        404
    } else if name.contains("TooLarge") {
        413
    } else if name == "UnsupportedFormat" {
        415
    } else if name == "UnsafeContent" {
        422
    } else if contains_any(&[
        "Already",
        "InUse",
        "Conflict",
        "Exists",
        "Locked",
        "NotEditable",
        "PendingAssetUploads",
        "UploadNotReceived",
        "PurposeMismatch",
        "UnexpectedPart",
        "TransferMismatch",
    ]) {
        409
    } else if name == "StorageUnavailable" || name == "RegistryUnavailable" {
        503
    } else {
        400
    };
    StatusCode::from_u16(code).expect("valid status")
}

/// `{"Case": {…}}` → `("Case", Some(fields))`; `"Case"` → `("Case", None)`.
fn case_of(value: &Value) -> Option<(&str, Option<&serde_json::Map<String, Value>>)> {
    match value {
        Value::String(name) => Some((name.as_str(), None)),
        Value::Object(map) if map.len() == 1 => {
            let (name, fields) = map.iter().next()?;
            Some((name.as_str(), fields.as_object()))
        }
        _ => None,
    }
}

/// The nested error of a single-field wrapper case (`{"error": {"Inner": {…}}}` / `{"reason": {"Inner": {…}}}`).
fn single_wrapped_error(fields: &serde_json::Map<String, Value>) -> Option<&Value> {
    if fields.len() != 1 {
        return None;
    }
    let (field, value) = fields.iter().next()?;
    if field != "error" && field != "reason" {
        return None;
    }
    match value {
        Value::Object(inner) if inner.len() == 1 && inner.values().all(Value::is_object) => {
            Some(value)
        }
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn unwraps_error_and_reason_wrappers_only() {
        let nested = json!({"ArtworkFailure": {"error": {"FileRejected": {"reason": {"TooLarge": {"size": 1, "limit": 0}}}}}});
        assert_eq!(status_of_json(&nested), StatusCode::PAYLOAD_TOO_LARGE);
        let identifier =
            json!({"NotFoundByIdentifier": {"identifier": {"Email": {"value": "a@b.cz"}}}});
        assert_eq!(status_of_json(&identifier), StatusCode::NOT_FOUND);
        let reason = json!({"Unauthenticated": {"reason": "Authentication required"}});
        assert_eq!(status_of_json(&reason), StatusCode::UNAUTHORIZED);
        assert_eq!(
            status_of_json(&json!("SessionExpired")),
            StatusCode::UNAUTHORIZED
        );
        assert_eq!(status_of_json(&json!(42)), StatusCode::BAD_REQUEST);
    }
}
