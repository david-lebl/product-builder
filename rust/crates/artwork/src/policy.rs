//! Scala `ArtworkStoragePolicy` / `ArtworkTierLimits` (configuration, plain code).

use mp_shared::{ByteSize, ContentRules, FileFormat};

use crate::model::Uploader;
use crate::uploads::UploadPurpose;

/// Per-customer-class limits.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ArtworkTierLimits {
    /// Max size of one original print file.
    pub max_file_bytes: ByteSize,
    /// Max revisions one artwork submission may accumulate (customer uploads only; staff are not capped).
    pub max_revisions_per_artwork: i32,
}

/// Artwork storage rules. The values in use are [`ArtworkStoragePolicy::default`]: plain Rust, so changing a limit
/// means editing it there and redeploying (one source for the API server and the static demo).
///
/// Formats are content-sniffed ([`FileFormat::sniff`]), so a format listed here is accepted only when the bytes
/// really are that format. Archives are not a [`FileFormat`] at all and therefore can never be enabled.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ArtworkStoragePolicy {
    pub allowed_formats: Vec<FileFormat>,
    pub preview_formats: Vec<FileFormat>,
    pub max_preview_bytes: ByteSize,
    /// SVG is checked as a whole document, so it is buffered while verified — up to this size.
    pub max_svg_bytes: ByteSize,
    /// How long a staged upload may wait for its bytes and its claim before it is purged.
    pub upload_ttl: chrono::Duration,
    /// How many open (unexpired) staged uploads one owner may have at a time.
    pub max_open_uploads: i32,
    /// Size of the parts uploads are sent through the API in ([`UploadParts`](crate::UploadParts)); bounds every
    /// HTTP request body. At least [`FileFormat::SNIFF_BYTES`], so that the first part alone reveals the format.
    pub upload_part_size: ByteSize,
    /// Individuals and anonymous visitors.
    pub standard: ArtworkTierLimits,
    /// Active Business / Agency customers.
    pub b2b: ArtworkTierLimits,
}

/// Scala `ArtworkStoragePolicy.default`.
impl Default for ArtworkStoragePolicy {
    fn default() -> Self {
        ArtworkStoragePolicy {
            allowed_formats: vec![
                FileFormat::Pdf,
                FileFormat::Tiff,
                FileFormat::Png,
                FileFormat::Jpeg,
                FileFormat::Svg,
            ],
            preview_formats: vec![
                FileFormat::Png,
                FileFormat::Jpeg,
                FileFormat::Webp,
                FileFormat::Svg,
            ],
            max_preview_bytes: ByteSize::mib(2),
            max_svg_bytes: ByteSize::mib(5),
            upload_ttl: chrono::Duration::hours(24),
            max_open_uploads: 20,
            upload_part_size: ByteSize::mib(8),
            standard: ArtworkTierLimits {
                max_file_bytes: ByteSize::mib(50),
                max_revisions_per_artwork: 10,
            },
            b2b: ArtworkTierLimits {
                max_file_bytes: ByteSize::mib(100),
                max_revisions_per_artwork: 25,
            },
        }
    }
}

impl ArtworkStoragePolicy {
    /// Largest file `uploader` may upload for `purpose` (staff get the largest original limit).
    pub fn max_file_bytes(&self, purpose: UploadPurpose, uploader: Uploader) -> ByteSize {
        match purpose {
            UploadPurpose::Preview => self.max_preview_bytes,
            UploadPurpose::Original | UploadPurpose::DesignAsset => match uploader {
                Uploader::Standard => self.standard.max_file_bytes,
                Uploader::B2b => self.b2b.max_file_bytes,
                Uploader::Staff => self.standard.max_file_bytes.max(self.b2b.max_file_bytes),
            },
        }
    }

    /// Max revisions an artwork may hold after an upload by `uploader`; `None` = not capped.
    pub fn revision_cap(&self, uploader: Uploader) -> Option<i32> {
        match uploader {
            Uploader::Standard => Some(self.standard.max_revisions_per_artwork),
            Uploader::B2b => Some(self.b2b.max_revisions_per_artwork),
            Uploader::Staff => None,
        }
    }

    /// What the bytes of an upload announced as `declared` bytes for `purpose` must satisfy (the size limit itself
    /// was enforced when the upload began).
    pub fn content_rules(&self, purpose: UploadPurpose, declared: ByteSize) -> ContentRules {
        let formats = match purpose {
            UploadPurpose::Original => &self.allowed_formats,
            UploadPurpose::Preview | UploadPurpose::DesignAsset => &self.preview_formats,
        };
        ContentRules::new(formats.iter().copied(), declared)
            .with_declared_size(declared)
            .with_max_svg_size(self.max_svg_bytes)
    }
}
