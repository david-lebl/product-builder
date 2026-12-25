//! Scala `GcsBlobStorage` + `GcsBlobConfig`: the Google Cloud Storage [`BlobStorage`] adapter, over the GCS JSON API
//! (`reqwest`) with the authentication options of the Java client.

mod auth;

use std::fmt;
use std::path::PathBuf;
use std::sync::Arc;
use std::time::Duration;

use async_trait::async_trait;
use bytes::{Bytes, BytesMut};
use futures::{StreamExt, TryStreamExt};
use mp_shared::{
    BlobContent, BlobError, BlobInfo, BlobKey, BlobStorage, ByteSize, ByteStream, MediaType,
};
use percent_encoding::{AsciiSet, NON_ALPHANUMERIC, utf8_percent_encode};
use reqwest::{Method, RequestBuilder, Response, StatusCode};
use serde::Deserialize;
use serde_json::json;

use auth::{Authenticator, TokenSource};

/// Public GCS endpoint (used when [`GcsBlobConfig::endpoint`] is `None`).
pub const DEFAULT_ENDPOINT: &str = "https://storage.googleapis.com";

/// Configuration for [`GcsBlobStorage`] (Scala `GcsBlobConfig`; the server reads it from `GCS_BUCKET`,
/// `GCS_PROJECT_ID`, `GCS_KEY_PREFIX`, `GCS_CREDENTIALS_FILE`, `GCS_CREDENTIALS_JSON`, `GCS_ENDPOINT`).
///
/// Authentication precedence:
///   1. `credentials_file` — path to a Google Cloud service-account JSON key file (or `gcloud` user credentials)
///   2. `credentials_json` — inline service-account JSON key content (redacted in `Debug` / `Display`)
///   3. When `endpoint` is set and neither credential option is provided, no credentials are sent (for local
///      emulators such as `fake-gcs-server`).
///   4. Otherwise Application Default Credentials (`GOOGLE_APPLICATION_CREDENTIALS`, the
///      `gcloud auth application-default login` file, then the GCE / Cloud Run / GKE Workload Identity metadata
///      server).
#[derive(Clone, PartialEq, Eq, Default)]
pub struct GcsBlobConfig {
    pub bucket: String,
    /// Not needed by object operations; kept for parity (Scala sets it on the client, `local-emulator` with an
    /// endpoint).
    pub project_id: Option<String>,
    /// Objects live under `<prefix>/` (surrounding `/` and blanks ignored).
    pub key_prefix: Option<String>,
    pub credentials_file: Option<PathBuf>,
    pub credentials_json: Option<String>,
    /// API host, e.g. `http://localhost:4443` for `fake-gcs-server` (default [`DEFAULT_ENDPOINT`]).
    pub endpoint: Option<String>,
}

impl GcsBlobConfig {
    pub fn new(bucket: impl Into<String>) -> GcsBlobConfig {
        GcsBlobConfig {
            bucket: bucket.into(),
            ..GcsBlobConfig::default()
        }
    }
}

/// Scala `toString`, with the inline credentials redacted.
impl fmt::Display for GcsBlobConfig {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(
            f,
            "GcsBlobConfig(bucket={}, projectId={}, prefix={}, credentialsFile={}, credentialsJson={}, endpoint={})",
            self.bucket,
            self.project_id.as_deref().unwrap_or("-"),
            self.key_prefix.as_deref().unwrap_or("-"),
            self.credentials_file
                .as_ref()
                .map_or("-".to_string(), |p| p.display().to_string()),
            self.credentials_json.as_ref().map_or("-", |_| "***"),
            self.endpoint.as_deref().unwrap_or("-"),
        )
    }
}

impl fmt::Debug for GcsBlobConfig {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        fmt::Display::fmt(self, f)
    }
}

/// Resumable upload chunk: bytes buffered in memory before each upload request (8 MiB, a multiple of 256 KiB).
pub const UPLOAD_CHUNK_SIZE: usize = 8 * 1024 * 1024;

/// Path-segment / query encoding of object names: everything but RFC 3986 unreserved characters (`/` → `%2F`).
const OBJECT_NAME: &AsciiSet = &NON_ALPHANUMERIC
    .remove(b'-')
    .remove(b'.')
    .remove(b'_')
    .remove(b'~');

fn encode(raw: &str) -> String {
    utf8_percent_encode(raw, OBJECT_NAME).to_string()
}

/// Scala `toBlobError` for a `StorageException`: `GCS (<code>): <message>` (code 0 = no HTTP response).
fn gcs_failure(code: u16, detail: impl fmt::Display) -> BlobError {
    let detail = detail.to_string();
    let detail = detail.trim();
    BlobError::StorageFailure(format!(
        "GCS ({code}): {}",
        if detail.is_empty() {
            "StorageException"
        } else {
            detail
        }
    ))
}

fn transport_failure(e: reqwest::Error) -> BlobError {
    gcs_failure(e.status().map_or(0, |s| s.as_u16()), e)
}

/// The error of a non-success response: the JSON API's `error.message`, else the body text, else the reason.
async fn response_failure(response: Response) -> BlobError {
    let status = response.status();
    let body = response.text().await.unwrap_or_default();
    let message = serde_json::from_str::<serde_json::Value>(&body)
        .ok()
        .and_then(|v| v["error"]["message"].as_str().map(str::to_string))
        .unwrap_or_else(|| {
            if body.trim().is_empty() {
                status.canonical_reason().unwrap_or("").to_string()
            } else {
                body
            }
        });
    gcs_failure(status.as_u16(), message)
}

/// The JSON API object resource (the fields the adapter reads).
#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct GcsObject {
    #[serde(default)]
    content_type: Option<String>,
    /// uint64 as a decimal string.
    #[serde(default)]
    size: Option<String>,
    #[serde(default)]
    generation: Option<String>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct RewriteResponse {
    done: bool,
    #[serde(default)]
    rewrite_token: Option<String>,
    #[serde(default)]
    resource: Option<GcsObject>,
}

struct Inner {
    http: reqwest::Client,
    auth: Authenticator,
    base: String,
    bucket: String,
}

impl Inner {
    async fn request(&self, method: Method, url: &str) -> Result<RequestBuilder, BlobError> {
        let builder = self.http.request(method, url);
        Ok(
            match self
                .auth
                .token(&self.http)
                .await
                .map_err(|e| gcs_failure(401, e))?
            {
                Some(token) => builder.bearer_auth(token),
                None => builder,
            },
        )
    }

    fn object_url(&self, name: &str) -> String {
        format!(
            "{}/storage/v1/b/{}/o/{}",
            self.base,
            encode(&self.bucket),
            encode(name)
        )
    }

    async fn send(&self, builder: RequestBuilder) -> Result<Response, BlobError> {
        builder.send().await.map_err(transport_failure)
    }
}

/// Google Cloud Storage [`BlobStorage`] adapter. Objects live under `key_prefix` (if any) inside `bucket`; the
/// content type is the object's `Content-Type`.
///
///   - `put` streams into a resumable upload session in [`UPLOAD_CHUNK_SIZE`] requests and finalises it only once
///     the body completed. When the body fails the session is cancelled; when the future is dropped it is
///     abandoned unfinalised — either way the object never appears (GCS expires incomplete sessions).
///   - `open` pins the generation it stat-ed and streams it (`alt=media`), requesting it on the first poll.
///   - `copy` / `move_to` are server-side rewrites (`move_to` = rewrite with the new `Content-Type`, then delete the
///     source).
#[derive(Clone)]
pub struct GcsBlobStorage {
    inner: Arc<Inner>,
    prefix: Option<String>,
}

impl fmt::Debug for GcsBlobStorage {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("GcsBlobStorage")
            .field("endpoint", &self.inner.base)
            .field("bucket", &self.inner.bucket)
            .field("prefix", &self.prefix)
            .field("auth", &self.inner.auth)
            .finish()
    }
}

impl GcsBlobStorage {
    /// Scala `GcsBlobStorage.make(config)`: resolves the credentials and builds the client. Fails with a
    /// `StorageFailure` when both credential options are set or the credentials cannot be read.
    pub fn make(config: &GcsBlobConfig) -> Result<GcsBlobStorage, BlobError> {
        let source = match (&config.credentials_file, &config.credentials_json) {
            (Some(_), Some(_)) => {
                return Err(BlobError::StorageFailure(
                    "Specify at most one of credentialsFile or credentialsJson".to_string(),
                ));
            }
            (Some(file), None) => TokenSource::from_file(file),
            (None, Some(json)) => TokenSource::from_json(json),
            (None, None) if config.endpoint.is_some() => Ok(TokenSource::Anonymous),
            (None, None) => TokenSource::application_default(),
        }
        .map_err(BlobError::StorageFailure)?;
        let http = reqwest::Client::builder()
            .connect_timeout(Duration::from_secs(20))
            .build()
            .map_err(|e| BlobError::StorageFailure(e.to_string()))?;
        let base = config
            .endpoint
            .as_deref()
            .unwrap_or(DEFAULT_ENDPOINT)
            .trim_end_matches('/')
            .to_string();
        Ok(GcsBlobStorage {
            inner: Arc::new(Inner {
                http,
                auth: Authenticator::new(source),
                base,
                bucket: config.bucket.clone(),
            }),
            prefix: config
                .key_prefix
                .as_deref()
                .map(|p| {
                    p.trim()
                        .trim_start_matches('/')
                        .trim_end_matches('/')
                        .to_string()
                })
                .filter(|p| !p.is_empty()),
        })
    }

    /// The object name a key is stored under (`<prefix>/<key>`).
    pub fn object_name(&self, key: &BlobKey) -> String {
        match &self.prefix {
            Some(p) => format!("{p}/{}", key.value()),
            None => key.value().to_string(),
        }
    }

    fn to_info(key: &BlobKey, object: &GcsObject) -> BlobInfo {
        BlobInfo {
            key: key.clone(),
            content_type: object
                .content_type
                .as_deref()
                .and_then(|ct| MediaType::new(ct).ok())
                .unwrap_or_else(MediaType::octet_stream),
            size: ByteSize::from_bytes(
                object
                    .size
                    .as_deref()
                    .and_then(|s| s.parse::<i64>().ok())
                    .unwrap_or(0),
            ),
        }
    }

    /// The live object, `None` when missing.
    async fn lookup(&self, key: &BlobKey) -> Result<Option<GcsObject>, BlobError> {
        let inner = &self.inner;
        let url = inner.object_url(&self.object_name(key));
        let response = inner.send(inner.request(Method::GET, &url).await?).await?;
        match response.status() {
            StatusCode::NOT_FOUND => Ok(None),
            s if s.is_success() => response
                .json::<GcsObject>()
                .await
                .map(Some)
                .map_err(transport_failure),
            _ => Err(response_failure(response).await),
        }
    }

    /// Server-side rewrite (run to completion); `NotFound(from)` when the source is missing.
    async fn rewrite(
        &self,
        from: &BlobKey,
        to: &BlobKey,
        content_type: Option<&MediaType>,
    ) -> Result<GcsObject, BlobError> {
        let inner = &self.inner;
        let url = format!(
            "{}/rewriteTo/b/{}/o/{}",
            inner.object_url(&self.object_name(from)),
            encode(&inner.bucket),
            encode(&self.object_name(to))
        );
        let metadata = match content_type {
            Some(ct) => json!({ "contentType": ct.value() }),
            None => json!({}),
        };
        let mut token: Option<String> = None;
        loop {
            let mut request = inner.request(Method::POST, &url).await?.json(&metadata);
            if let Some(t) = &token {
                request = request.query(&[("rewriteToken", t)]);
            }
            let response = inner.send(request).await?;
            match response.status() {
                StatusCode::NOT_FOUND => return Err(BlobError::NotFound(from.clone())),
                s if s.is_success() => {}
                _ => return Err(response_failure(response).await),
            }
            let rewrite: RewriteResponse = response.json().await.map_err(transport_failure)?;
            if rewrite.done {
                return rewrite
                    .resource
                    .ok_or_else(|| gcs_failure(200, "rewrite finished without a resource"));
            }
            token = rewrite.rewrite_token;
        }
    }

    /// Opens a resumable upload session; returns its session URI.
    async fn start_upload(
        &self,
        name: &str,
        content_type: &MediaType,
    ) -> Result<String, BlobError> {
        let inner = &self.inner;
        let url = format!(
            "{}/upload/storage/v1/b/{}/o",
            inner.base,
            encode(&inner.bucket)
        );
        let request = inner
            .request(Method::POST, &url)
            .await?
            .query(&[("uploadType", "resumable"), ("name", name)])
            .header("X-Upload-Content-Type", content_type.value())
            .json(&json!({ "name": name, "contentType": content_type.value() }));
        let response = inner.send(request).await?;
        if !response.status().is_success() {
            return Err(response_failure(response).await);
        }
        response
            .headers()
            .get(reqwest::header::LOCATION)
            .and_then(|v| v.to_str().ok())
            .map(str::to_string)
            .ok_or_else(|| gcs_failure(response.status().as_u16(), "no resumable session URI"))
    }

    /// Sends one span of a resumable upload. `total` = `Some(size)` finalises the object.
    async fn upload_span(
        &self,
        session: &str,
        offset: u64,
        span: Bytes,
        total: Option<u64>,
    ) -> Result<(), BlobError> {
        let inner = &self.inner;
        let len = span.len() as u64;
        let range = match (len, total) {
            (0, Some(total)) => format!("bytes */{total}"),
            (_, Some(total)) => format!("bytes {offset}-{}/{total}", offset + len - 1),
            (_, None) => format!("bytes {offset}-{}/*", offset + len - 1),
        };
        let request = inner
            .request(Method::PUT, session)
            .await?
            .header(reqwest::header::CONTENT_RANGE, range)
            .body(span);
        let response = inner.send(request).await?;
        let status = response.status();
        match total {
            Some(_) if status.is_success() => Ok(()),
            None if status.as_u16() == 308 => {
                // GCS reports what it persisted; with 256 KiB-aligned spans that is always everything sent.
                let persisted = response
                    .headers()
                    .get(reqwest::header::RANGE)
                    .and_then(|v| v.to_str().ok())
                    .and_then(|r| r.rsplit('-').next())
                    .and_then(|end| end.parse::<u64>().ok())
                    .map(|end| end + 1);
                if persisted.is_some_and(|p| p != offset + len) {
                    return Err(gcs_failure(
                        308,
                        format!(
                            "resumable upload persisted {} of {} bytes",
                            persisted.unwrap_or(0),
                            offset + len
                        ),
                    ));
                }
                Ok(())
            }
            _ => Err(response_failure(response).await),
        }
    }

    /// Cancels an abandoned session (best effort).
    async fn cancel_upload(&self, session: &str) {
        if let Ok(request) = self.inner.request(Method::DELETE, session).await {
            let _ = request.send().await;
        }
    }

    async fn stream_upload(&self, session: &str, mut body: ByteStream) -> Result<u64, BlobError> {
        let mut buffer = BytesMut::new();
        let mut offset: u64 = 0;
        while let Some(chunk) = body.next().await {
            buffer.extend_from_slice(&chunk?);
            while buffer.len() >= UPLOAD_CHUNK_SIZE {
                let span = buffer.split_to(UPLOAD_CHUNK_SIZE).freeze();
                self.upload_span(session, offset, span, None).await?;
                offset += UPLOAD_CHUNK_SIZE as u64;
            }
        }
        let total = offset + buffer.len() as u64;
        self.upload_span(session, offset, buffer.freeze(), Some(total))
            .await?;
        Ok(total)
    }
}

#[async_trait]
impl BlobStorage for GcsBlobStorage {
    async fn put(
        &self,
        key: &BlobKey,
        content_type: &MediaType,
        body: ByteStream,
    ) -> Result<BlobInfo, BlobError> {
        let session = self
            .start_upload(&self.object_name(key), content_type)
            .await?;
        match self.stream_upload(&session, body).await {
            Ok(size) => Ok(BlobInfo {
                key: key.clone(),
                content_type: content_type.clone(),
                size: ByteSize::from_bytes(size as i64),
            }),
            Err(e) => {
                self.cancel_upload(&session).await;
                Err(e)
            }
        }
    }

    async fn stat(&self, key: &BlobKey) -> Result<Option<BlobInfo>, BlobError> {
        Ok(self
            .lookup(key)
            .await?
            .map(|o| GcsBlobStorage::to_info(key, &o)))
    }

    async fn open(&self, key: &BlobKey) -> Result<Option<BlobContent>, BlobError> {
        let Some(object) = self.lookup(key).await? else {
            return Ok(None);
        };
        let info = GcsBlobStorage::to_info(key, &object);
        let inner = self.inner.clone();
        let url = inner.object_url(&self.object_name(key));
        let generation = object.generation;
        let body = futures::stream::once(async move {
            let mut request = inner
                .request(Method::GET, &url)
                .await?
                .query(&[("alt", "media")]);
            if let Some(g) = &generation {
                request = request.query(&[("generation", g)]);
            }
            let response = inner.send(request).await?;
            if !response.status().is_success() {
                return Err(response_failure(response).await);
            }
            Ok(response.bytes_stream().map_err(transport_failure))
        })
        .try_flatten();
        Ok(Some(BlobContent {
            info,
            body: Box::pin(body),
        }))
    }

    async fn copy(&self, from: &BlobKey, to: &BlobKey) -> Result<BlobInfo, BlobError> {
        let object = self.rewrite(from, to, None).await?;
        Ok(GcsBlobStorage::to_info(to, &object))
    }

    async fn move_to(
        &self,
        from: &BlobKey,
        to: &BlobKey,
        content_type: &MediaType,
    ) -> Result<BlobInfo, BlobError> {
        let moved = self.rewrite(from, to, Some(content_type)).await?;
        if from != to {
            self.delete(from).await?;
        }
        Ok(GcsBlobStorage::to_info(to, &moved))
    }

    async fn delete(&self, key: &BlobKey) -> Result<(), BlobError> {
        let inner = &self.inner;
        let url = inner.object_url(&self.object_name(key));
        let response = inner
            .send(inner.request(Method::DELETE, &url).await?)
            .await?;
        match response.status() {
            StatusCode::NOT_FOUND => Ok(()),
            s if s.is_success() => Ok(()),
            _ => Err(response_failure(response).await),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use pretty_assertions::assert_eq;

    #[test]
    fn config_display_redacts_inline_credentials() {
        let cfg = GcsBlobConfig {
            bucket: "b".into(),
            credentials_json: Some("{secret}".into()),
            endpoint: Some("http://localhost:4443".into()),
            ..GcsBlobConfig::default()
        };
        assert_eq!(
            cfg.to_string(),
            "GcsBlobConfig(bucket=b, projectId=-, prefix=-, credentialsFile=-, credentialsJson=***, endpoint=http://localhost:4443)"
        );
        assert!(!format!("{cfg:?}").contains("secret"));
    }

    #[test]
    fn make_validates_credentials_and_normalises_the_prefix() {
        let both = GcsBlobConfig {
            credentials_file: Some("/x.json".into()),
            credentials_json: Some("{}".into()),
            ..GcsBlobConfig::new("b")
        };
        assert_eq!(
            GcsBlobStorage::make(&both).unwrap_err(),
            BlobError::StorageFailure(
                "Specify at most one of credentialsFile or credentialsJson".into()
            )
        );
        let emulator = GcsBlobConfig {
            key_prefix: Some(" /tenant-a/ ".into()),
            endpoint: Some("http://localhost:4443/".into()),
            ..GcsBlobConfig::new("b")
        };
        let store = GcsBlobStorage::make(&emulator).unwrap();
        let key = BlobKey::unchecked("orders/o 1/art.pdf");
        assert_eq!(store.object_name(&key), "tenant-a/orders/o 1/art.pdf");
        assert_eq!(
            store.inner.object_url(&store.object_name(&key)),
            "http://localhost:4443/storage/v1/b/b/o/tenant-a%2Forders%2Fo%201%2Fart.pdf"
        );
        let blank = GcsBlobConfig {
            key_prefix: Some(" / ".into()),
            endpoint: Some("http://e".into()),
            ..GcsBlobConfig::new("b")
        };
        assert_eq!(
            GcsBlobStorage::make(&blank).unwrap().object_name(&key),
            key.value()
        );
        let bad_json = GcsBlobConfig {
            credentials_json: Some("{\"type\":\"nope\"}".into()),
            ..GcsBlobConfig::new("b")
        };
        assert_eq!(
            GcsBlobStorage::make(&bad_json).unwrap_err(),
            BlobError::StorageFailure("Unsupported credentials type: nope".into())
        );
    }
}
