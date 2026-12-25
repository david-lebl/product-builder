//! Scala `ContentIngest.scala`: adapter-independent upload verification around any byte stream.

use std::collections::BTreeSet;
use std::future::Future;
use std::sync::{Arc, Mutex};

use futures::StreamExt;
use serde::{Deserialize, Serialize};

use crate::{
    BlobError, ByteSize, ByteStream, ContentRejection, FileFormat, Sha256Digest, Sha256State,
};

/// What an uploaded byte stream must satisfy to be accepted.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ContentRules {
    pub allowed_formats: BTreeSet<FileFormat>,
    pub max_size: ByteSize,
    /// Exact size the client announced before sending; the stream must match it byte for byte.
    pub declared_size: Option<ByteSize>,
    /// SVG is checked for script as a whole document, so SVG uploads are buffered — up to this size.
    pub max_svg_size: ByteSize,
}

impl ContentRules {
    pub const DEFAULT_MAX_SVG_SIZE: ByteSize = ByteSize::mib(5);

    /// No declared size, default SVG limit.
    pub fn new(
        allowed_formats: impl IntoIterator<Item = FileFormat>,
        max_size: ByteSize,
    ) -> ContentRules {
        ContentRules {
            allowed_formats: allowed_formats.into_iter().collect(),
            max_size,
            declared_size: None,
            max_svg_size: ContentRules::DEFAULT_MAX_SVG_SIZE,
        }
    }

    pub fn with_declared_size(mut self, declared: ByteSize) -> ContentRules {
        self.declared_size = Some(declared);
        self
    }

    pub fn with_max_size(mut self, max: ByteSize) -> ContentRules {
        self.max_size = max;
        self
    }

    pub fn with_max_svg_size(mut self, max: ByteSize) -> ContentRules {
        self.max_svg_size = max;
        self
    }

    /// Bytes after which the stream is cut off.
    pub fn limit(&self) -> ByteSize {
        self.declared_size
            .map_or(self.max_size, |d| d.min(self.max_size))
    }
}

/// What [`ContentIngest`] established about accepted bytes: the format detected from the content (never the
/// client's claim), the exact size and the SHA-256 of everything that passed through.
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub struct VerifiedContent {
    pub format: FileFormat,
    pub size: ByteSize,
    pub sha256: Sha256Digest,
}

/// Upload verification, applied once around any byte stream on its way into any sink ([`BlobStorage::put`]
/// (crate::BlobStorage::put), or a draining sink when re-checking an object uploaded directly to the store).
///
/// While the bytes flow it counts them (cut off at [`ContentRules::limit`]), folds them into an incremental
/// SHA-256, sniffs the format from the first [`FileFormat::SNIFF_BYTES`] against the allowlist, and buffers SVG
/// documents for the script check. Every rejection is an `Err(BlobError::Rejected(..))` item *inside* the stream —
/// mid-transfer for size and format, before the end of the stream for size mismatch and unsafe SVG — so an atomic
/// sink never commits refused bytes. Constant memory except for SVG (bounded by `max_svg_size`).
pub struct ContentIngest;

impl ContentIngest {
    /// Runs `sink` over the verified view of `body`; `sink` must drain the stream it is given exactly once.
    pub async fn verify<A, F, Fut>(
        body: ByteStream,
        rules: &ContentRules,
        sink: F,
    ) -> Result<(A, VerifiedContent), BlobError>
    where
        F: FnOnce(ByteStream) -> Fut,
        Fut: Future<Output = Result<A, BlobError>>,
    {
        if rules
            .declared_size
            .is_some_and(|d| d.to_bytes() > rules.max_size.to_bytes())
        {
            return Err(BlobError::Rejected(ContentRejection::TooLarge {
                max: rules.max_size,
            }));
        }
        let verdict: Arc<Mutex<Option<VerifiedContent>>> = Arc::new(Mutex::new(None));
        let state = VerifyState {
            body,
            scan: Scan::default(),
            rules: rules.clone(),
            verdict: verdict.clone(),
            done: false,
        };
        let checked = futures::stream::unfold(state, |mut st| async move {
            if st.done {
                return None;
            }
            match st.body.next().await {
                Some(Ok(chunk)) => match st.scan.feed(&chunk, &st.rules) {
                    Ok(()) => Some((Ok(chunk), st)),
                    Err(reason) => {
                        st.done = true;
                        Some((Err(BlobError::Rejected(reason)), st))
                    }
                },
                Some(Err(e)) => {
                    st.done = true;
                    Some((Err(e), st))
                }
                // Runs after the last byte but still inside the stream, i.e. before the sink can commit.
                None => {
                    st.done = true;
                    match st.scan.finish(&st.rules) {
                        Ok(content) => {
                            *st.verdict.lock().expect("verdict lock") = Some(content);
                            None
                        }
                        Err(reason) => Some((Err(BlobError::Rejected(reason)), st)),
                    }
                }
            }
        });
        let result = sink(Box::pin(checked)).await?;
        let content = verdict
            .lock()
            .expect("verdict lock")
            .take()
            .ok_or_else(|| {
                BlobError::StorageFailure(
                    "the storage sink did not consume the whole upload".to_string(),
                )
            })?;
        Ok((result, content))
    }

    /// Verifies `body` without storing it (e.g. an object a client uploaded straight to the store).
    pub async fn inspect(
        body: ByteStream,
        rules: &ContentRules,
    ) -> Result<VerifiedContent, BlobError> {
        ContentIngest::verify(body, rules, |s| async move { drain(s).await })
            .await
            .map(|(_, c)| c)
    }

    /// `body` held to exactly `size` bytes, without looking at its content (e.g. a middle part of a multi-part
    /// upload). Yields `SizeMismatch` as soon as the stream runs over, or after its last byte when it falls short —
    /// in both cases inside the stream, so an atomic sink never commits it.
    pub fn exactly(body: ByteStream, size: ByteSize) -> ByteStream {
        let mismatch = move |received: i64| {
            BlobError::Rejected(ContentRejection::SizeMismatch {
                declared: size,
                received: ByteSize::from_bytes(received),
            })
        };
        Box::pin(futures::stream::unfold(
            (body, 0i64, false),
            move |(mut body, received, done)| async move {
                if done {
                    return None;
                }
                match body.next().await {
                    Some(Ok(chunk)) => {
                        let n = received + chunk.len() as i64;
                        if n > size.to_bytes() {
                            Some((Err(mismatch(n)), (body, n, true)))
                        } else {
                            Some((Ok(chunk), (body, n, false)))
                        }
                    }
                    Some(Err(e)) => Some((Err(e), (body, received, true))),
                    None if received != size.to_bytes() => {
                        Some((Err(mismatch(received)), (body, received, true)))
                    }
                    None => None,
                }
            },
        ))
    }
}

/// Consumes `body` to its end (or first error).
pub async fn drain(mut body: ByteStream) -> Result<(), BlobError> {
    while let Some(chunk) = body.next().await {
        chunk?;
    }
    Ok(())
}

struct VerifyState {
    body: ByteStream,
    scan: Scan,
    rules: ContentRules,
    verdict: Arc<Mutex<Option<VerifiedContent>>>,
    done: bool,
}

/// Scan state; `buffer` holds the head until the format is known, then (SVG only) the whole document.
#[derive(Default)]
struct Scan {
    size: i64,
    sha: Sha256State,
    buffer: Vec<u8>,
    format: Option<FileFormat>,
}

impl Scan {
    fn feed(&mut self, bytes: &[u8], rules: &ContentRules) -> Result<(), ContentRejection> {
        if bytes.is_empty() {
            return Ok(());
        }
        let size = self.size + bytes.len() as i64;
        // The declared size first: a stream running past what the client announced is a mismatch, even when the
        // announced size is also the limit.
        if let Some(declared) = rules.declared_size.filter(|d| size > d.to_bytes()) {
            return Err(ContentRejection::SizeMismatch {
                declared,
                received: ByteSize::from_bytes(size),
            });
        }
        if size > rules.max_size.to_bytes() {
            return Err(ContentRejection::TooLarge {
                max: rules.max_size,
            });
        }
        self.size = size;
        self.sha.update_mut(bytes);
        match self.format {
            Some(FileFormat::Svg) => {
                self.buffer.extend_from_slice(bytes);
                svg_within_limit(&self.buffer, rules)
            }
            Some(_) => Ok(()),
            None => {
                self.buffer.extend_from_slice(bytes);
                if self.buffer.len() < FileFormat::SNIFF_BYTES {
                    Ok(())
                } else {
                    match detect(&self.buffer, rules)? {
                        FileFormat::Svg => {
                            svg_within_limit(&self.buffer, rules)?;
                            self.format = Some(FileFormat::Svg);
                            Ok(())
                        }
                        other => {
                            self.buffer = Vec::new();
                            self.format = Some(other);
                            Ok(())
                        }
                    }
                }
            }
        }
    }

    fn finish(&self, rules: &ContentRules) -> Result<VerifiedContent, ContentRejection> {
        let size = ByteSize::from_bytes(self.size);
        if self.size <= 0 {
            return Err(ContentRejection::Empty {});
        }
        let format = match self.format {
            Some(f) => f,
            None => detect(&self.buffer, rules)?,
        };
        if let Some(declared) = rules.declared_size.filter(|d| *d != size) {
            return Err(ContentRejection::SizeMismatch {
                declared,
                received: size,
            });
        }
        if format == FileFormat::Svg {
            svg_within_limit(&self.buffer, rules)?;
            FileFormat::check_svg_safety(&self.buffer)
                .map_err(|reason| ContentRejection::UnsafeContent { reason })?;
        }
        Ok(VerifiedContent {
            format,
            size,
            sha256: self.sha.digest(),
        })
    }
}

fn svg_within_limit(buffer: &[u8], rules: &ContentRules) -> Result<(), ContentRejection> {
    if buffer.len() as i64 <= rules.max_svg_size.to_bytes() {
        Ok(())
    } else {
        Err(ContentRejection::TooLarge {
            max: rules.max_svg_size,
        })
    }
}

fn detect(head: &[u8], rules: &ContentRules) -> Result<FileFormat, ContentRejection> {
    match FileFormat::sniff(head) {
        Some(f) if rules.allowed_formats.contains(&f) => Ok(f),
        other => Err(ContentRejection::UnsupportedFormat {
            detected: other,
            allowed: rules.allowed_formats.clone(),
        }),
    }
}
