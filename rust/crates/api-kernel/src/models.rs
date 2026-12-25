//! Port of `ApiKernelModels.scala`: the error envelope, the health payload, the shared URL conventions and the blob
//! download URL layout.

use mp_shared::BlobKey;
use serde::{Deserialize, Serialize};

/// Error envelope on the wire: a human-readable `message` plus the typed, round-trippable `error`.
/// JSON: `{"message": …, "error": <typed error>}` (always in that key order).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ApiError<E> {
    pub message: String,
    pub error: E,
}

impl<E> ApiError<E> {
    pub fn new(message: impl Into<String>, error: E) -> ApiError<E> {
        ApiError {
            message: message.into(),
            error,
        }
    }
}

/// `/healthz` & `/readyz` payload.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct HealthStatus {
    pub status: String,
    pub storage: String,
    pub version: String,
}

/// Transport-neutral HTTP conventions shared by the server routes and the HTTP clients (Scala `ApiConventions`;
/// `statusOf` lives in [`crate::status`]).
pub mod conventions {
    /// `"v1"`.
    pub const API_VERSION: &str = "v1";

    /// Percent-encodes one path segment exactly like Java's `URLEncoder.encode(raw, UTF_8).replace("+", "%20")`:
    /// `A-Z a-z 0-9 . - * _` stay, a space becomes `%20`, every other UTF-8 byte `%XX` (upper-case hex).
    pub fn segment(raw: &str) -> String {
        let mut out = String::with_capacity(raw.len());
        for &b in raw.as_bytes() {
            match b {
                b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'.' | b'-' | b'*' | b'_' => {
                    out.push(b as char)
                }
                b' ' => out.push_str("%20"),
                _ => {
                    const HEX: &[u8; 16] = b"0123456789ABCDEF";
                    out.push('%');
                    out.push(HEX[(b >> 4) as usize] as char);
                    out.push(HEX[(b & 0x0f) as usize] as char);
                }
            }
        }
        out
    }
}

/// URL layout of stored file downloads (`GET /api/v1/blobs/<key>`), shared by the server route and the clients.
/// Download links are always derived from a [`BlobKey`] here, never persisted.
pub struct BlobPaths;

impl BlobPaths {
    /// `/api/v1/blobs`.
    pub const BASE: &'static str = "/api/v1/blobs";

    /// Root-relative download URL of the object stored under `key` (each `/`-separated segment percent-encoded with
    /// [`conventions::segment`]; like Java's `split('/')`, trailing empty segments are dropped).
    pub fn download(key: &BlobKey) -> String {
        let mut parts: Vec<&str> = key.value().split('/').collect();
        while parts.last().is_some_and(|p| p.is_empty()) && parts.len() > 1 {
            parts.pop();
        }
        let encoded: Vec<String> = parts.into_iter().map(conventions::segment).collect();
        format!("{}/{}", Self::BASE, encoded.join("/"))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use pretty_assertions::assert_eq;

    #[test]
    fn segment_matches_java_url_encoder() {
        assert_eq!(conventions::segment("ord-1"), "ord-1");
        assert_eq!(conventions::segment("a b+c/d"), "a%20b%2Bc%2Fd");
        assert_eq!(conventions::segment("Příliš"), "P%C5%99%C3%ADli%C5%A1");
        assert_eq!(conventions::segment("x.y*z_~!"), "x.y*z_%7E%21");
        assert_eq!(conventions::segment(""), "");
    }

    #[test]
    fn blob_download_paths() {
        let key = BlobKey::unchecked("artwork/art-34/r1 original.pdf");
        assert_eq!(
            BlobPaths::download(&key),
            "/api/v1/blobs/artwork/art-34/r1%20original.pdf"
        );
        assert_eq!(
            BlobPaths::BASE,
            format!("/api/{}/blobs", conventions::API_VERSION)
        );
    }
}
