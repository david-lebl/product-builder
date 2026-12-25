//! Scala `FileFormat.scala`: uploaded file formats, detected from content (never from the client's MIME claim).

use std::fmt;
use std::sync::LazyLock;

use regex::Regex;
use serde::{Deserialize, Deserializer, Serialize, Serializer};

use crate::MediaType;

/// File formats the platform can recognise from their leading bytes. JSON: its [`id`](FileFormat::id) (`"pdf"`).
///
/// `inline_safe` = may be displayed inline by the browser when served with this exact type. Which formats are
/// *accepted* is configuration (`ArtworkStoragePolicy`). Ordering = declaration order (used by `BTreeSet`s).
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub enum FileFormat {
    Pdf,
    Tiff,
    Png,
    Jpeg,
    Webp,
    /// Vector proofs (Design Studio). Scriptable, so it is content-checked on ingest and never served inline.
    Svg,
    Eps,
    Psd,
}

impl FileFormat {
    pub const ALL: [FileFormat; 8] = [
        FileFormat::Pdf,
        FileFormat::Tiff,
        FileFormat::Png,
        FileFormat::Jpeg,
        FileFormat::Webp,
        FileFormat::Svg,
        FileFormat::Eps,
        FileFormat::Psd,
    ];

    /// Bytes [`FileFormat::sniff`] needs to recognise every format.
    pub const SNIFF_BYTES: usize = 4096;

    /// Stable id (`pdf`, `tiff`, `png`, `jpeg`, `webp`, `svg`, `eps`, `psd`).
    pub fn id(self) -> &'static str {
        match self {
            FileFormat::Pdf => "pdf",
            FileFormat::Tiff => "tiff",
            FileFormat::Png => "png",
            FileFormat::Jpeg => "jpeg",
            FileFormat::Webp => "webp",
            FileFormat::Svg => "svg",
            FileFormat::Eps => "eps",
            FileFormat::Psd => "psd",
        }
    }

    /// The canonical media type as a string (e.g. a `Content-Type` header value).
    pub fn mime_type(self) -> &'static str {
        match self {
            FileFormat::Pdf => MediaType::PDF,
            FileFormat::Tiff => MediaType::TIFF,
            FileFormat::Png => MediaType::PNG,
            FileFormat::Jpeg => MediaType::JPEG,
            FileFormat::Webp => MediaType::WEBP,
            FileFormat::Svg => MediaType::SVG,
            FileFormat::Eps => MediaType::POST_SCRIPT,
            FileFormat::Psd => MediaType::PHOTOSHOP,
        }
    }

    pub fn media_type(self) -> MediaType {
        MediaType::unchecked(self.mime_type())
    }

    /// Preferred file extension (without dot).
    pub fn extension(self) -> &'static str {
        match self {
            FileFormat::Pdf => "pdf",
            FileFormat::Tiff => "tif",
            FileFormat::Png => "png",
            FileFormat::Jpeg => "jpg",
            FileFormat::Webp => "webp",
            FileFormat::Svg => "svg",
            FileFormat::Eps => "eps",
            FileFormat::Psd => "psd",
        }
    }

    pub fn inline_safe(self) -> bool {
        matches!(
            self,
            FileFormat::Pdf | FileFormat::Png | FileFormat::Jpeg | FileFormat::Webp
        )
    }

    /// By id, trimmed and case-insensitive, with the aliases `jpg`, `tif`, `ps`.
    pub fn from_id(raw: &str) -> Option<FileFormat> {
        let id = raw.trim().to_lowercase();
        match id.as_str() {
            "jpg" => Some(FileFormat::Jpeg),
            "tif" => Some(FileFormat::Tiff),
            "ps" => Some(FileFormat::Eps),
            other => FileFormat::ALL.into_iter().find(|f| f.id() == other),
        }
    }

    pub fn from_media_type(media_type: &MediaType) -> Option<FileFormat> {
        FileFormat::ALL
            .into_iter()
            .find(|f| f.mime_type() == media_type.value())
    }

    /// Detects the format from magic bytes. `None` = unknown / not a supported format.
    pub fn sniff(bytes: &[u8]) -> Option<FileFormat> {
        let at = |offset: usize, sig: &[u8]| {
            bytes.len() >= offset + sig.len() && &bytes[offset..offset + sig.len()] == sig
        };
        if at(0, &[0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]) {
            Some(FileFormat::Png)
        } else if at(0, &[0xff, 0xd8, 0xff]) {
            Some(FileFormat::Jpeg)
        } else if at(0, b"II*\0") || at(0, b"MM\0*") {
            Some(FileFormat::Tiff)
        } else if at(0, b"RIFF") && at(8, b"WEBP") {
            Some(FileFormat::Webp)
        } else if at(0, b"8BPS") {
            Some(FileFormat::Psd)
        } else if at(0, b"%!PS-Adobe") || at(0, &[0xc5, 0xd0, 0xd3, 0xc6]) {
            Some(FileFormat::Eps)
        } else if bytes[..bytes.len().min(1024)]
            .windows(5)
            .any(|w| w == b"%PDF-")
        {
            // PDF readers accept the header anywhere in the first 1 KiB.
            Some(FileFormat::Pdf)
        } else if looks_like_svg(bytes) {
            Some(FileFormat::Svg)
        } else {
            None
        }
    }

    /// Rejects SVG documents that could execute script when opened directly (the reason as `Err`). Defence in
    /// depth: blobs are also served as attachments with a sandboxing CSP.
    pub fn check_svg_safety(bytes: &[u8]) -> Result<(), String> {
        let text = String::from_utf8_lossy(bytes).to_lowercase();
        match SCRIPT_PATTERNS.iter().find(|(re, _)| re.is_match(&text)) {
            Some((_, why)) => Err(why.to_string()),
            None => Ok(()),
        }
    }
}

/// Java `String.trim`: strips chars `<= ' '`.
fn java_trim(s: &str) -> &str {
    s.trim_matches(|c: char| c <= ' ')
}

fn looks_like_svg(bytes: &[u8]) -> bool {
    let decoded = String::from_utf8_lossy(&bytes[..bytes.len().min(4096)]);
    let head = java_trim(decoded.strip_prefix('\u{FEFF}').unwrap_or(&decoded)).to_lowercase();
    (head.starts_with("<svg")
        || head.starts_with("<?xml")
        || head.starts_with("<!--")
        || head.starts_with("<!doctype svg"))
        && head.contains("<svg")
}

// Attribute checks only look inside tags (`<…>`): escaped user text (`&lt;`) never matches them.
static SCRIPT_PATTERNS: LazyLock<Vec<(Regex, &'static str)>> = LazyLock::new(|| {
    [
        (r"<script", "contains a <script> element"),
        (r"<!entity", "declares XML entities"),
        (r"<(iframe|embed|object)[\s>/]", "embeds external documents"),
        (r"<[a-z][^>]*javascript:", "contains a javascript: URL"),
        (
            r#"<[a-z][^>]*[\s/"']on[a-z]+\s*="#,
            "contains an inline event handler",
        ),
        (
            r#"<[a-z][^>]*=\s*["']?\s*data:text/"#,
            "references a text/html data URL",
        ),
    ]
    .into_iter()
    .map(|(re, why)| (Regex::new(re).expect("valid regex"), why))
    .collect()
});

impl fmt::Display for FileFormat {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(self.id())
    }
}

impl Serialize for FileFormat {
    fn serialize<S: Serializer>(&self, s: S) -> Result<S::Ok, S::Error> {
        s.serialize_str(self.id())
    }
}

impl<'de> Deserialize<'de> for FileFormat {
    fn deserialize<D: Deserializer<'de>>(d: D) -> Result<Self, D::Error> {
        let raw = String::deserialize(d)?;
        FileFormat::from_id(&raw).ok_or_else(|| {
            serde::de::Error::custom(format!("Invalid FileFormat: Unknown file format '{raw}'"))
        })
    }
}
