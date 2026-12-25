//! Port of `UploadWire.scala` (+ their `ApiKernelCodecs`): the staged-upload wire types.
//!
//! `UploadInstruction` / `UploadReceipt` are **flat objects tagged by a leading `"kind"` field** (jsoniter
//! `withDiscriminatorFieldName(Some("kind"))`, case names from `@named`), e.g.
//! `{"kind":"parts","uploadId":…,"url":…,"partSize":4096,"headers":{…},"expiresAt":…}`.

use std::collections::BTreeMap;

use mp_artwork::{
    PartNumber, ReceivedUpload, UploadId, UploadProgress, UploadTarget, UploadTicket,
};
use mp_shared::time::Instant;
use mp_shared::{
    ByteSize, FileFormat, MediaType, NonEmptyString, Sha256Digest, TransferMethod, VerifiedContent,
};
use serde::{Deserialize, Serialize};

/// `POST <bff>/uploads`: announces a file before any byte is sent (`sizeBytes` is exact and checked against the
/// caller's limit up front). JSON: `{"purpose":"Original","fileName":"a.pdf","sizeBytes":42}`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BeginUploadRequest {
    pub purpose: mp_artwork::UploadPurpose,
    pub file_name: NonEmptyString,
    pub size_bytes: ByteSize,
}

/// `POST <bff>/uploads` answer: where and how the client sends the file's bytes (`kind`: `"parts"` / `"single"`).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all_fields = "camelCase")]
pub enum UploadInstruction {
    /// Through the API, in consecutive parts: `PUT {url}{n}` for `n = 0 until ceil(size / partSize)` with
    /// `headers`, each body exactly `partSize` bytes of the file starting at `n * partSize` (the last one: the
    /// non-empty rest). Each answer is an [`UploadReceipt`]; a failed part may be sent again.
    #[serde(rename = "parts")]
    Parts {
        upload_id: UploadId,
        url: String,
        part_size: ByteSize,
        #[serde(default)]
        headers: BTreeMap<String, String>,
        expires_at: Instant,
    },
    /// One request with the whole file as its body: `method url` with `headers` (e.g. a presigned store URL).
    #[serde(rename = "single")]
    Single {
        upload_id: UploadId,
        method: TransferMethod,
        url: String,
        #[serde(default)]
        headers: BTreeMap<String, String>,
        expires_at: Instant,
    },
}

impl UploadInstruction {
    /// `{"Content-Type": "application/octet-stream"}`: parts sent through the API are raw, untyped octets (the
    /// format is detected from the content).
    pub fn part_headers() -> BTreeMap<String, String> {
        BTreeMap::from([(
            "Content-Type".to_string(),
            MediaType::OCTET_STREAM.to_string(),
        )])
    }

    /// The instruction for `ticket`; `parts_url` is the BFF's part URL prefix for an upload id (part number
    /// appended), e.g. `|id| format!("/api/v1/storefront/uploads/{}/parts/", segment(id.value()))`.
    pub fn of(ticket: &UploadTicket, parts_url: impl Fn(&UploadId) -> String) -> UploadInstruction {
        match &ticket.target {
            UploadTarget::ThroughApi { part_size } => UploadInstruction::Parts {
                upload_id: ticket.id.clone(),
                url: parts_url(&ticket.id),
                part_size: *part_size,
                headers: Self::part_headers(),
                expires_at: ticket.expires_at,
            },
            UploadTarget::Direct { request } => UploadInstruction::Single {
                upload_id: ticket.id.clone(),
                method: request.method,
                url: request.url.clone(),
                headers: request.headers.clone(),
                expires_at: request.expires_at,
            },
        }
    }

    pub fn upload_id(&self) -> &UploadId {
        match self {
            UploadInstruction::Parts { upload_id, .. }
            | UploadInstruction::Single { upload_id, .. } => upload_id,
        }
    }

    pub fn expires_at(&self) -> Instant {
        match self {
            UploadInstruction::Parts { expires_at, .. }
            | UploadInstruction::Single { expires_at, .. } => *expires_at,
        }
    }
}

/// `PUT <bff>/uploads/{uploadId}/parts/{part}` answer (`kind`: `"partStored"` / `"complete"`).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all_fields = "camelCase")]
pub enum UploadReceipt {
    /// The part was stored; send `nextPart` next.
    #[serde(rename = "partStored")]
    PartStored {
        upload_id: UploadId,
        next_part: PartNumber,
    },
    /// That was the last part: the announced file name and what the server verified about the whole file.
    #[serde(rename = "complete")]
    Complete {
        upload_id: UploadId,
        file_name: NonEmptyString,
        size_bytes: ByteSize,
        sha256: Sha256Digest,
        format: FileFormat,
    },
}

impl UploadReceipt {
    /// The receipt reporting `progress`.
    pub fn of(progress: &UploadProgress) -> UploadReceipt {
        match progress {
            UploadProgress::PartStored { id, next } => UploadReceipt::PartStored {
                upload_id: id.clone(),
                next_part: *next,
            },
            UploadProgress::Complete { upload } => UploadReceipt::Complete {
                upload_id: upload.id.clone(),
                file_name: upload.file_name.clone(),
                size_bytes: upload.content.size,
                sha256: upload.content.sha256.clone(),
                format: upload.content.format,
            },
        }
    }

    /// The facade-level progress this receipt reports (what an HTTP client hands back to its callers).
    pub fn progress(&self) -> UploadProgress {
        match self {
            UploadReceipt::PartStored {
                upload_id,
                next_part,
            } => UploadProgress::PartStored {
                id: upload_id.clone(),
                next: *next_part,
            },
            UploadReceipt::Complete {
                upload_id,
                file_name,
                size_bytes,
                sha256,
                format,
            } => UploadProgress::Complete {
                upload: ReceivedUpload {
                    id: upload_id.clone(),
                    file_name: file_name.clone(),
                    content: VerifiedContent {
                        format: *format,
                        size: *size_bytes,
                        sha256: sha256.clone(),
                    },
                },
            },
        }
    }
}
