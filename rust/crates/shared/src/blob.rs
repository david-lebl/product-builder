//! Scala `BlobStorage.scala`: blob keys, media types, the streaming [`BlobStorage`] port and its in-memory adapter.

use std::collections::{BTreeMap, BTreeSet, HashMap};
use std::fmt;
use std::pin::Pin;
use std::sync::{LazyLock, Mutex};

use async_trait::async_trait;
use bytes::Bytes;
use futures::{Stream, TryStreamExt};
use regex::Regex;
use serde::{Deserialize, Serialize};

use crate::time::Instant;
use crate::{ByteSize, FileFormat, named_enum, string_id};

// ── Blob value types ─────────────────────────────────────────────────────────

static BLOB_KEY_PATTERN: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"^[A-Za-z0-9][A-Za-z0-9._/-]{0,511}$").expect("valid regex"));

fn validate_blob_key(raw: &str) -> Result<String, BlobError> {
    let segments_ok = raw.split('/').all(|s| !s.is_empty() && !s.starts_with('.'));
    if BLOB_KEY_PATTERN.is_match(raw) && segments_ok {
        Ok(raw.to_string())
    } else {
        Err(BlobError::InvalidKey(raw.to_string()))
    }
}

string_id! {
    /// Location of an object inside a [`BlobStorage`]: a relative, slash-separated path none of whose segments is
    /// empty or starts with `.` (no traversal, no hidden names — adapters keep their temporary objects under
    /// dot-names), safe as a filesystem path and as an object-store name alike. `new` fails with
    /// [`BlobError::InvalidKey`].
    pub BlobKey,
    validate = validate_blob_key,
    unchecked = |raw: String| raw,
    error = BlobError
}

impl BlobKey {
    /// Appends one or more path segments, validated as a whole (Scala `key / segment`).
    pub fn join(&self, segment: &str) -> Result<BlobKey, BlobError> {
        BlobKey::new(format!("{}/{}", self.value(), segment))
    }

    /// Last path segment (e.g. for `Content-Disposition`).
    pub fn file_name(&self) -> &str {
        let v = self.value();
        &v[v.rfind('/').map_or(0, |i| i + 1)..]
    }
}

static MEDIA_TYPE_PATTERN: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(r"^[a-z0-9][a-z0-9!#$&^_.+-]*/[a-z0-9][a-z0-9!#$&^_.+-]*$").expect("valid regex")
});

string_id! {
    /// A `type/subtype` media type (RFC 6838), lowercase, without parameters. `new` lowercases and drops parameters
    /// (`"Application/PDF; charset=x"` → `application/pdf`).
    pub MediaType, validate = |raw: &str| {
        let lower = raw.trim().to_lowercase();
        let normalized = lower.split(';').next().unwrap_or("").trim();
        if MEDIA_TYPE_PATTERN.is_match(normalized) {
            Ok(normalized.to_string())
        } else {
            Err(format!("Invalid media type: '{raw}'"))
        }
    }
}

impl MediaType {
    pub const OCTET_STREAM: &'static str = "application/octet-stream";
    pub const PDF: &'static str = "application/pdf";
    pub const TIFF: &'static str = "image/tiff";
    pub const PNG: &'static str = "image/png";
    pub const JPEG: &'static str = "image/jpeg";
    pub const WEBP: &'static str = "image/webp";
    pub const SVG: &'static str = "image/svg+xml";
    pub const POST_SCRIPT: &'static str = "application/postscript";
    pub const PHOTOSHOP: &'static str = "image/vnd.adobe.photoshop";

    pub fn octet_stream() -> MediaType {
        MediaType::unchecked(Self::OCTET_STREAM)
    }
    pub fn pdf() -> MediaType {
        MediaType::unchecked(Self::PDF)
    }
    pub fn tiff() -> MediaType {
        MediaType::unchecked(Self::TIFF)
    }
    pub fn png() -> MediaType {
        MediaType::unchecked(Self::PNG)
    }
    pub fn jpeg() -> MediaType {
        MediaType::unchecked(Self::JPEG)
    }
    pub fn webp() -> MediaType {
        MediaType::unchecked(Self::WEBP)
    }
    pub fn svg() -> MediaType {
        MediaType::unchecked(Self::SVG)
    }
    pub fn post_script() -> MediaType {
        MediaType::unchecked(Self::POST_SCRIPT)
    }
    pub fn photoshop() -> MediaType {
        MediaType::unchecked(Self::PHOTOSHOP)
    }
}

/// What a store knows about one object. Checksums are not a storage concern: they are computed while ingesting
/// ([`ContentIngest`](crate::ContentIngest)) and kept by the owning context.
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BlobInfo {
    pub key: BlobKey,
    pub content_type: MediaType,
    pub size: ByteSize,
}

/// Bytes as they travel between HTTP, the ingest pipeline and the stores (Scala `ZStream[Any, BlobError, Byte]`).
/// A stream ends at its first `Err`: consumers stop there and sinks must not commit.
pub type ByteStream = Pin<Box<dyn Stream<Item = Result<Bytes, BlobError>> + Send + 'static>>;

/// A stored object opened for reading. `body` reads the object lazily and releases it when dropped.
pub struct BlobContent {
    pub info: BlobInfo,
    pub body: ByteStream,
}

impl fmt::Debug for BlobContent {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("BlobContent")
            .field("info", &self.info)
            .finish_non_exhaustive()
    }
}

/// A one-chunk stream over `bytes` (seeders, tests). Scala `BlobStorage.streamOf`.
pub fn stream_of(bytes: impl Into<Bytes>) -> ByteStream {
    let bytes: Bytes = bytes.into();
    Box::pin(futures::stream::once(async move { Ok(bytes) }))
}

/// A stream over the given chunks (tests).
pub fn stream_of_chunks(chunks: Vec<Bytes>) -> ByteStream {
    Box::pin(futures::stream::iter(chunks.into_iter().map(Ok)))
}

/// Drains `body` into one buffer — only for small objects (tests, demo adapters). Scala `BlobStorage.collect`.
pub async fn collect(body: ByteStream) -> Result<Vec<u8>, BlobError> {
    body.try_fold(Vec::new(), |mut acc, chunk| async move {
        acc.extend_from_slice(&chunk);
        Ok(acc)
    })
    .await
}

// ── Errors ───────────────────────────────────────────────────────────────────

/// Why ingested bytes were refused. Raised mid-stream (as [`BlobError::Rejected`]) as soon as a rule is broken.
/// JSON: `{"Empty": {}}`, `{"TooLarge": {"max": 1024}}`, `{"UnsupportedFormat": {"allowed": ["pdf"]}}`, …
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum ContentRejection {
    Empty {},
    TooLarge {
        max: ByteSize,
    },
    /// The stream ended with a different number of bytes than the client declared up front.
    SizeMismatch {
        declared: ByteSize,
        received: ByteSize,
    },
    UnsupportedFormat {
        detected: Option<FileFormat>,
        #[serde(default)]
        allowed: BTreeSet<FileFormat>,
    },
    UnsafeContent {
        reason: String,
    },
}

impl ContentRejection {
    pub fn message(&self) -> String {
        match self {
            ContentRejection::Empty {} => "The file is empty".to_string(),
            ContentRejection::TooLarge { max } => {
                format!("The file exceeds the maximum of {}", max.show())
            }
            ContentRejection::SizeMismatch { declared, received } => {
                format!(
                    "Expected {} bytes but received {}",
                    declared.to_bytes(),
                    received.to_bytes()
                )
            }
            ContentRejection::UnsupportedFormat { detected, allowed } => {
                let mut ids: Vec<&str> = allowed.iter().map(|f| f.id()).collect();
                ids.sort_unstable();
                format!(
                    "File type {} is not accepted (allowed: {})",
                    detected.map_or("unknown", |f| f.id()),
                    ids.join(", ")
                )
            }
            ContentRejection::UnsafeContent { reason } => format!("File rejected: {reason}"),
        }
    }
}

impl fmt::Display for ContentRejection {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&self.message())
    }
}

/// Blob storage failures (not serialized). `Display` = Scala `message`.
#[derive(Debug, Clone, PartialEq, Eq, thiserror::Error)]
pub enum BlobError {
    #[error("Invalid blob storage key: '{0}'")]
    InvalidKey(String),
    #[error("Blob '{0}' not found")]
    NotFound(BlobKey),
    #[error("{0}")]
    Rejected(ContentRejection),
    #[error("Blob storage failure: {0}")]
    StorageFailure(String),
}

impl BlobError {
    pub fn message(&self) -> String {
        self.to_string()
    }
}

// ── Ports ────────────────────────────────────────────────────────────────────

/// Outbound port for binary object storage. Vendor neutral: every operation streams, so no adapter ever holds a
/// whole object in memory.
///
/// Adapters: [`InMemoryBlobStorage`] (demo & tests), `mp-platform-blob` local filesystem and GCS.
#[async_trait]
pub trait BlobStorage: Send + Sync {
    /// Stores `body` under `key`, replacing any previous object. Atomic: the object becomes visible only once
    /// `body` completed; when it fails (e.g. [`ContentIngest`](crate::ContentIngest) rejects it mid-stream) or the
    /// future is dropped, nothing is left behind and the stream's error is returned unchanged.
    async fn put(
        &self,
        key: &BlobKey,
        content_type: &MediaType,
        body: ByteStream,
    ) -> Result<BlobInfo, BlobError>;

    async fn stat(&self, key: &BlobKey) -> Result<Option<BlobInfo>, BlobError>;

    async fn open(&self, key: &BlobKey) -> Result<Option<BlobContent>, BlobError>;

    /// Server-side copy, keeping the content type. `NotFound` when `from` is missing.
    async fn copy(&self, from: &BlobKey, to: &BlobKey) -> Result<BlobInfo, BlobError>;

    /// Moves `from` to `to`, (re)typing it as `content_type` (Scala `move`; `move` is a Rust keyword). How staged,
    /// untyped uploads are promoted once verified. `NotFound` when `from` is missing.
    async fn move_to(
        &self,
        from: &BlobKey,
        to: &BlobKey,
        content_type: &MediaType,
    ) -> Result<BlobInfo, BlobError>;

    /// Idempotent: deleting a missing object succeeds.
    async fn delete(&self, key: &BlobKey) -> Result<(), BlobError>;
}

named_enum! {
    /// How a client sends bytes straight to a store. JSON: its HTTP verb (`"PUT"`, `"POST"`).
    pub enum TransferMethod { Put = "PUT", Post = "POST" }
}

impl TransferMethod {
    pub fn verb(self) -> &'static str {
        self.name()
    }
}

/// A pre-authorised request a client may send an object's bytes with (e.g. a V4-signed GCS resumable URL).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PresignedRequest {
    pub method: TransferMethod,
    pub url: String,
    #[serde(default)]
    pub headers: BTreeMap<String, String>,
    pub expires_at: Instant,
}

/// Optional store capability: direct client uploads (no current adapter implements it; GCS is the intended first).
#[async_trait]
pub trait DirectUploads: Send + Sync {
    /// A **create-only** request uploading exactly `size` bytes to `key`, valid until `expires_at`.
    async fn presign_upload(
        &self,
        key: &BlobKey,
        size: ByteSize,
        expires_at: Instant,
    ) -> Result<PresignedRequest, BlobError>;
}

// ── In-memory adapter ────────────────────────────────────────────────────────

#[derive(Clone)]
struct Entry {
    info: BlobInfo,
    bytes: Bytes,
}

/// `Mutex`-backed store (Scala `BlobStorage.inMemory`): demo runtime & tests.
#[derive(Default)]
pub struct InMemoryBlobStorage {
    entries: Mutex<HashMap<BlobKey, Entry>>,
}

impl InMemoryBlobStorage {
    pub fn new() -> Self {
        Self::default()
    }

    fn transfer(
        &self,
        from: &BlobKey,
        to: &BlobKey,
        keep_source: bool,
        content_type: Option<&MediaType>,
    ) -> Result<BlobInfo, BlobError> {
        let mut entries = self.entries.lock().expect("blob store lock");
        let entry = entries
            .get(from)
            .cloned()
            .ok_or_else(|| BlobError::NotFound(from.clone()))?;
        let info = BlobInfo {
            key: to.clone(),
            content_type: content_type.cloned().unwrap_or(entry.info.content_type),
            size: entry.info.size,
        };
        if !keep_source {
            entries.remove(from);
        }
        entries.insert(
            to.clone(),
            Entry {
                info: info.clone(),
                bytes: entry.bytes,
            },
        );
        Ok(info)
    }
}

#[async_trait]
impl BlobStorage for InMemoryBlobStorage {
    async fn put(
        &self,
        key: &BlobKey,
        content_type: &MediaType,
        body: ByteStream,
    ) -> Result<BlobInfo, BlobError> {
        let bytes = collect(body).await?;
        let info = BlobInfo {
            key: key.clone(),
            content_type: content_type.clone(),
            size: ByteSize::from_bytes(bytes.len() as i64),
        };
        self.entries.lock().expect("blob store lock").insert(
            key.clone(),
            Entry {
                info: info.clone(),
                bytes: Bytes::from(bytes),
            },
        );
        Ok(info)
    }

    async fn stat(&self, key: &BlobKey) -> Result<Option<BlobInfo>, BlobError> {
        Ok(self
            .entries
            .lock()
            .expect("blob store lock")
            .get(key)
            .map(|e| e.info.clone()))
    }

    async fn open(&self, key: &BlobKey) -> Result<Option<BlobContent>, BlobError> {
        let entry = self
            .entries
            .lock()
            .expect("blob store lock")
            .get(key)
            .cloned();
        Ok(entry.map(|e| BlobContent {
            info: e.info,
            body: stream_of(e.bytes),
        }))
    }

    async fn copy(&self, from: &BlobKey, to: &BlobKey) -> Result<BlobInfo, BlobError> {
        self.transfer(from, to, true, None)
    }

    async fn move_to(
        &self,
        from: &BlobKey,
        to: &BlobKey,
        content_type: &MediaType,
    ) -> Result<BlobInfo, BlobError> {
        self.transfer(from, to, false, Some(content_type))
    }

    async fn delete(&self, key: &BlobKey) -> Result<(), BlobError> {
        self.entries.lock().expect("blob store lock").remove(key);
        Ok(())
    }
}
