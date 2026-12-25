//! mp-platform-pdf — the configuration and error model of `platform/pdf` (`PdfPlatformModels.scala`).
//!
//! The manufacturing PDF pipeline itself (Chromium HTML→PDF, Ghostscript CMYK/ICC, PDFBox primitives, the process
//! runner) is **not ported**: the Rust backend renders production PDFs with the design context's stub renderer
//! (Scala `StubPdfRenderer`). Only the types the server configuration (`ConfigReaders.pdf`, `PDF_*` variables) and
//! the design context refer to live here. See `README.md`.

use std::path::PathBuf;

/// Which stage of the 3-stage pipeline failed.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum PdfStage {
    HtmlRender,
    ColorConversion,
    PostProcess,
}

/// A failure of the PDF pipeline; `permanent` failures are not retried.
#[derive(Debug, Clone, PartialEq, Eq, thiserror::Error)]
#[error("{message}")]
pub struct PdfError {
    pub message: String,
    pub stage: PdfStage,
    pub permanent: bool,
}

impl PdfError {
    /// Scala `PdfError(message, stage)` (`permanent = false`).
    pub fn new(message: impl Into<String>, stage: PdfStage) -> Self {
        Self {
            message: message.into(),
            stage,
            permanent: false,
        }
    }
}

/// Which PDF rendering engine backend to use for generating manufacturing PDFs.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Default)]
pub enum PdfEngineMode {
    /// Auto-detect Chrome/Chromium (falling back to the pure-JVM renderer) and Ghostscript CMYK if installed.
    #[default]
    Auto,
    /// Require headless Chrome/Chromium for Stage 1 artwork rendering (production press parity).
    Chromium,
    /// Pure-JVM Apache PDFBox vector/image rendering without launching Chrome.
    JvmOnly,
    /// Lightweight stub PDF renderer (fast in-memory dev/smoke mode). The only engine of the Rust backend.
    Stub,
}

/// Domain-agnostic configuration of the manufacturing PDF pipeline. Environment variable mapping lives in the
/// server's config readers (`PDF_RENDERER`, `CHROME_BIN`, `GS_BIN`, `PDF_ICC_DIR`, `PDF_FONTS_DIR`,
/// `PDF_REQUIRE_GHOSTSCRIPT`, `PDF_ALLOW_REMOTE_FONTS`, `PDF_TIMEOUT_SECONDS`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PdfRendererConfig {
    pub mode: PdfEngineMode,
    pub chrome_bin: Option<PathBuf>,
    pub gs_bin: Option<PathBuf>,
    pub icc_dir: Option<PathBuf>,
    pub fonts_dir: Option<PathBuf>,
    pub require_ghostscript: bool,
    pub allow_remote_fonts: bool,
    pub timeout_seconds: i32,
}

impl Default for PdfRendererConfig {
    fn default() -> Self {
        Self {
            mode: PdfEngineMode::Auto,
            chrome_bin: None,
            gs_bin: None,
            icc_dir: None,
            fonts_dir: None,
            require_ghostscript: false,
            allow_remote_fonts: false,
            timeout_seconds: 60,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use pretty_assertions::assert_eq;

    #[test]
    fn defaults_match_scala() {
        let cfg = PdfRendererConfig::default();
        assert_eq!(cfg.mode, PdfEngineMode::Auto);
        assert_eq!(cfg.timeout_seconds, 60);
        assert!(!cfg.require_ghostscript && !cfg.allow_remote_fonts);
        assert_eq!(
            PdfError::new("boom", PdfStage::HtmlRender).to_string(),
            "boom"
        );
    }
}
