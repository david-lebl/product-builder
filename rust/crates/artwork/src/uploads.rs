//! The staged-upload protocol's public types (Scala `ArtworkApi.scala`, "Staged uploads" section).

use std::fmt;
use std::sync::LazyLock;

use regex::Regex;
use serde::{Deserialize, Deserializer, Serialize, Serializer};

use mp_shared::time::Instant;
use mp_shared::{BlobKey, ByteSize, EmployeeId, NonEmptyString, PresignedRequest, VerifiedContent};

use crate::model::shopper_string;

static UPLOAD_ID_PATTERN: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"^upl_[0-9a-f]{32}$").expect("valid regex"));

mp_shared::string_id! {
    /// Opaque handle of one staged upload: `upl_` + 32 lowercase hex digits, so it cannot be guessed from another
    /// one. (Unguessability is defence in depth only: every use is also checked against the [`UploadOwner`].)
    /// `new` fails with `"Invalid upload id: '<raw>'"`.
    pub UploadId, validate = |raw: &str| {
        if UPLOAD_ID_PATTERN.is_match(raw) {
            Ok(raw.to_string())
        } else {
            Err(format!("Invalid upload id: '{raw}'"))
        }
    }
}

impl UploadId {
    /// A fresh unguessable id: 122 random bits of a v4 UUID (OS randomness).
    pub fn random() -> UploadId {
        UploadId::unchecked(format!("upl_{}", uuid::Uuid::new_v4().simple()))
    }
}

/// Who may send the bytes of a staged upload and later claim it for an artwork.
/// JSON: `{"Shopper": {"shopper": …}}` / `{"Staff": {"employee": "emp-1"}}`.
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum UploadOwner {
    Shopper { shopper: mp_shared::Shopper },
    Staff { employee: EmployeeId },
}

impl UploadOwner {
    pub fn shopper(shopper: mp_shared::Shopper) -> UploadOwner {
        UploadOwner::Shopper { shopper }
    }

    pub fn staff(employee: EmployeeId) -> UploadOwner {
        UploadOwner::Staff { employee }
    }
}

/// Scala `toString`: `Shopper(Guest(guest-1))`, `Staff(emp-1)`.
impl fmt::Display for UploadOwner {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            UploadOwner::Shopper { shopper } => write!(f, "Shopper({})", shopper_string(shopper)),
            UploadOwner::Staff { employee } => write!(f, "Staff({employee})"),
        }
    }
}

mp_shared::named_enum! {
    /// What a staged upload will become; picks the allowed formats and size limit from the
    /// [`ArtworkStoragePolicy`](crate::ArtworkStoragePolicy): `Original` = the print file itself, `Preview` = a
    /// lightweight image shown instead of the original in lists and thumbnails, `DesignAsset` = a high-resolution
    /// customer photo uploaded from Design Studio (claimed into `designs/assets/<sha256>`).
    pub enum UploadPurpose { Original, Preview, DesignAsset }
}

/// Announces an upload: what it is, who sends it and exactly how many bytes will follow.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct BeginUploadCmd {
    pub owner: UploadOwner,
    pub purpose: UploadPurpose,
    pub file_name: NonEmptyString,
    pub size: ByteSize,
    pub uploader: crate::Uploader,
}

/// Zero-based number of one part of a staged upload sent through the API ([`UploadTarget::ThroughApi`]).
/// JSON: a number, validated (`>= 0`) on decode.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct PartNumber(i32);

impl PartNumber {
    pub const FIRST: PartNumber = PartNumber(0);

    /// Fails with `"Invalid part number: <raw>"` when negative.
    pub fn new(raw: i32) -> Result<PartNumber, String> {
        if raw >= 0 {
            Ok(PartNumber(raw))
        } else {
            Err(format!("Invalid part number: {raw}"))
        }
    }

    /// Tests and fixtures only.
    pub fn unchecked(raw: i32) -> PartNumber {
        PartNumber(raw)
    }

    /// A part number in its decimal form (e.g. a URL path segment): digits only.
    pub fn parse(raw: &str) -> Result<PartNumber, String> {
        let invalid = || format!("Invalid part number: '{raw}'");
        if raw.is_empty() || !raw.bytes().all(|b| b.is_ascii_digit()) {
            return Err(invalid());
        }
        raw.parse::<i32>()
            .map_err(|_| invalid())
            .and_then(PartNumber::new)
    }

    /// Parts `0 until count`.
    pub fn below(count: i32) -> Vec<PartNumber> {
        (0..count.max(0)).map(PartNumber).collect()
    }

    pub fn value(self) -> i32 {
        self.0
    }

    pub fn next(self) -> PartNumber {
        PartNumber(self.0 + 1)
    }
}

impl fmt::Display for PartNumber {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "{}", self.0)
    }
}

impl Serialize for PartNumber {
    fn serialize<S: Serializer>(&self, s: S) -> Result<S::Ok, S::Error> {
        s.serialize_i32(self.0)
    }
}

impl<'de> Deserialize<'de> for PartNumber {
    fn deserialize<D: Deserializer<'de>>(d: D) -> Result<Self, D::Error> {
        let raw = i32::deserialize(d)?;
        PartNumber::new(raw)
            .map_err(|e| serde::de::Error::custom(format!("Invalid PartNumber: {e}")))
    }
}

/// How the `total` bytes of an upload are split into consecutive parts `0 until count`: every part holds exactly
/// `part_size` bytes except the last, which holds the (non-empty) rest. Pure arithmetic shared by the server, which
/// checks every part against it, and the clients, which slice the file with it.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub struct UploadParts {
    pub total: ByteSize,
    pub part_size: ByteSize,
}

impl UploadParts {
    pub fn new(total: ByteSize, part_size: ByteSize) -> UploadParts {
        UploadParts { total, part_size }
    }

    fn step(&self) -> i64 {
        self.part_size.to_bytes().max(1)
    }

    /// `ceil(total / part_size)`.
    pub fn count(&self) -> i32 {
        ((self.total.to_bytes() + self.step() - 1) / self.step()) as i32
    }

    pub fn all(&self) -> Vec<PartNumber> {
        PartNumber::below(self.count())
    }

    pub fn is_last(&self, part: PartNumber) -> bool {
        part.value() == self.count() - 1
    }

    /// Byte offset of `part` in the whole file.
    pub fn offset_of(&self, part: PartNumber) -> i64 {
        part.value() as i64 * self.step()
    }

    /// Exact size of `part`; `None` when the upload has no such part.
    pub fn size_of(&self, part: PartNumber) -> Option<ByteSize> {
        (part.value() < self.count()).then(|| {
            ByteSize::from_bytes((self.total.to_bytes() - self.offset_of(part)).min(self.step()))
        })
    }
}

/// Where the client sends the bytes of a staged upload.
/// JSON: `{"ThroughApi": {"partSize": 8388608}}` / `{"Direct": {"request": {…}}}`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum UploadTarget {
    /// Through the API itself, as the consecutive [`UploadParts`] of `part_size` bytes (the BFF's part endpoint for
    /// the ticket's id — the domain knows no URLs). Parts bound every request body, whatever the file size.
    ThroughApi { part_size: ByteSize },
    /// Straight to the blob store with a pre-authorised request; verified when the upload is claimed.
    Direct { request: PresignedRequest },
}

/// Permission to send exactly `size` bytes for upload `id` until `expires_at`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct UploadTicket {
    pub id: UploadId,
    pub target: UploadTarget,
    pub size: ByteSize,
    pub expires_at: Instant,
}

/// Bytes that arrived through the API and passed verification.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ReceivedUpload {
    pub id: UploadId,
    pub file_name: NonEmptyString,
    pub content: VerifiedContent,
}

/// What receiving one part of a [`UploadTarget::ThroughApi`] upload achieved. (No Scala codec: the HTTP layer
/// answers with `UploadReceipt`.)
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum UploadProgress {
    /// The part was stored; `next` is the part to send next.
    PartStored { id: UploadId, next: PartNumber },
    /// That was the last part: the whole file was assembled and verified.
    Complete { upload: ReceivedUpload },
}

/// Blob-key layout of staged uploads. Everything under it is unverified client bytes, so it is never served.
pub struct StagingArea;

impl StagingArea {
    pub const FOLDER: &'static str = "staging";

    /// Whether `key` holds staged (unverified) bytes, i.e. its first segment is the staging folder — compared
    /// case-insensitively, since a case-insensitive filesystem store resolves `Staging/…` to the same folder.
    pub fn contains(key: &BlobKey) -> bool {
        let first = key.value().split('/').next().unwrap_or("");
        first.eq_ignore_ascii_case(Self::FOLDER)
    }
}

/// The staged uploads an artwork submission or revision claims. Names, formats and sizes come from the uploads and
/// their verified bytes, never from the client.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub struct FileUpload {
    pub original: UploadId,
    pub preview: Option<UploadId>,
}

impl FileUpload {
    pub fn new(original: UploadId) -> FileUpload {
        FileUpload {
            original,
            preview: None,
        }
    }

    pub fn with_preview(original: UploadId, preview: UploadId) -> FileUpload {
        FileUpload {
            original,
            preview: Some(preview),
        }
    }

    pub fn upload_ids(&self) -> Vec<&UploadId> {
        std::iter::once(&self.original)
            .chain(self.preview.as_ref())
            .collect()
    }
}
