//! Scala `ProductionModel.scala`: private blob namespaces, multi-RIP manufacturing profiles, production outputs, the
//! outbound [`PdfRenderer`] port and the [`StubPdfRenderer`].

use std::collections::BTreeMap;
use std::sync::{Arc, LazyLock};

use async_trait::async_trait;
use bytes::Bytes;
use mp_shared::{
    ArtworkId, BlobError, BlobKey, ByteSize, ComponentKey, DesignSnapshotId, EmployeeId,
    FileFormat, Instant, NonEmptyString, OrderId, Sha256Digest, named_enum, string_id,
};
use rust_decimal::{Decimal, RoundingStrategy};
use serde::{Deserialize, Serialize};

use crate::api::{DesignAssetRecord, DesignSnapshot};
use crate::model::{AssetId, CutKind, DesignDocument, Units, token};

// ── Private blob storage namespaces ─────────────────────────────────────────

/// Private storage namespace for customer Design Studio photo originals (`designs/assets/<sha256>`). Never served
/// through the unauthenticated `/api/v1/blobs/` endpoint.
pub struct DesignAssetArea;

impl DesignAssetArea {
    pub const FOLDER: &'static str = "designs";

    pub fn contains(key: &BlobKey) -> bool {
        first_segment(key).eq_ignore_ascii_case(Self::FOLDER)
    }

    pub fn asset_key(sha256: &Sha256Digest) -> Result<BlobKey, BlobError> {
        BlobKey::new(format!("{}/assets/{}", Self::FOLDER, sha256.value()))
    }
}

/// Private storage namespace for backoffice-only manufacturing PDFs (`production/<orderId>/<outputId>/<role>.pdf`).
pub struct ProductionArea;

impl ProductionArea {
    pub const FOLDER: &'static str = "production";

    pub fn contains(key: &BlobKey) -> bool {
        first_segment(key).eq_ignore_ascii_case(Self::FOLDER)
    }

    pub fn file_key(
        order_id: &OrderId,
        output_id: &ProductionOutputId,
        role: ProductionFileRole,
    ) -> Result<BlobKey, BlobError> {
        BlobKey::new(format!(
            "{}/{}/{}/{}.pdf",
            Self::FOLDER,
            order_id.value(),
            output_id.value(),
            role.file_slug()
        ))
    }
}

fn first_segment(key: &BlobKey) -> &str {
    key.value().split('/').next().unwrap_or("")
}

// ── Identifiers ─────────────────────────────────────────────────────────────

string_id! {
    pub ProductionProfileId, validate = |raw: &str| token("ProductionProfileId", raw)
}

string_id! {
    pub ProductionOutputId, validate = |raw: &str| token("ProductionOutputId", raw)
}

// ── Multi-RIP manufacturing profile model ───────────────────────────────────

named_enum! {
    /// Target RIP / press ecosystem that consumes the generated manufacturing PDF(s).
    pub enum RipProvider { GenericPress, RasterLink, GoSign, VersaWorks, OnyxCaldera, Custom }
}

named_enum! {
    pub enum PdfStandard { PdfX4, PdfX1a, Pdf17 }
}

named_enum! {
    pub enum ColorProfile { Fogra51, Fogra39, SwopV2, PreserveRgb }
}

named_enum! {
    /// How print artwork and vector cut contours are packaged into output file(s).
    pub enum OutputPackaging {
        /// Single PDF containing artwork + named `/Separation` spot color / OCG cut layers.
        CombinedPdf,
        /// Two matching-box PDFs: a clean print PDF + a vector cut PDF.
        SeparatePrintAndCut,
        /// Print-only PDF without contour cut strokes.
        PrintOnly,
        /// Vector cut-only PDF (standalone cutters).
        CutOnly
    }
}

named_enum! {
    /// Semantic cutting action inside a design, mapped by each profile to RIP-specific spot & layer names.
    pub enum CutRole { ThruCut, KissCut, BackingCut, PerfCut, Crease }
}

named_enum! {
    /// Semantic special-ink separation mapped by each profile to RIP-specific spot & layer names.
    pub enum SpecialInkRole { White, Varnish, Primer, Metallic }
}

/// Alternate CMYK preview colour (each channel 0.0..1.0).
#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
pub struct CmykPreview {
    pub c: f64,
    pub m: f64,
    pub y: f64,
    pub k: f64,
}

fn stroke_default() -> f64 {
    0.25
}
fn default_true() -> bool {
    true
}

/// How a semantic cut or special-ink role is emitted in PDF (`/Separation` spot colour + OCG layer).
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SpotLayerSpec {
    pub spot_color_name: String,
    pub layer_name: String,
    pub preview_cmyk: CmykPreview,
    #[serde(default = "stroke_default")]
    pub stroke_width_pt: f64,
    #[serde(default = "default_true")]
    pub overprint: bool,
    /// Inward choke in mm (e.g. 0.15 mm for white underprint).
    #[serde(default)]
    pub choke_mm: f64,
}

impl SpotLayerSpec {
    /// Scala `SpotLayerSpec(spot, layer, preview)` (stroke 0.25 pt, overprint, no choke).
    pub fn new(spot: &str, layer: &str, preview: CmykPreview) -> SpotLayerSpec {
        SpotLayerSpec {
            spot_color_name: spot.to_string(),
            layer_name: layer.to_string(),
            preview_cmyk: preview,
            stroke_width_pt: 0.25,
            overprint: true,
            choke_mm: 0.0,
        }
    }

    fn ink(spot: &str, layer: &str, preview: CmykPreview, choke_mm: f64) -> SpotLayerSpec {
        SpotLayerSpec {
            stroke_width_pt: 0.0,
            choke_mm,
            ..SpotLayerSpec::new(spot, layer, preview)
        }
    }
}

/// Press marks baked into the PDF.
#[derive(Debug, Clone, PartialEq, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct ProductionMarks {
    pub crop_marks: bool,
    pub bleed_marks: bool,
    pub registration_marks: bool,
    pub page_info_slug: bool,
}

/// Code-defined manufacturing output profile targeting a specific press or print/cut RIP.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ProductionProfile {
    pub id: ProductionProfileId,
    pub name: String,
    pub description: String,
    pub rip_provider: RipProvider,
    pub packaging: OutputPackaging,
    pub pdf_standard: PdfStandard,
    pub color_profile: ColorProfile,
    #[serde(default)]
    pub cut_mappings: BTreeMap<CutRole, SpotLayerSpec>,
    #[serde(default)]
    pub special_ink_mappings: BTreeMap<SpecialInkRole, SpotLayerSpec>,
    #[serde(default)]
    pub marks: ProductionMarks,
    #[serde(default)]
    pub supports_cut_paths: bool,
}

/// Built-in manufacturing profiles (Scala `ProductionProfiles`).
pub struct ProductionProfiles;

const MAGENTA: CmykPreview = CmykPreview {
    c: 0.0,
    m: 1.0,
    y: 0.0,
    k: 0.0,
};
const CYAN: CmykPreview = CmykPreview {
    c: 1.0,
    m: 0.0,
    y: 0.0,
    k: 0.0,
};
const GREEN: CmykPreview = CmykPreview {
    c: 1.0,
    m: 0.0,
    y: 1.0,
    k: 0.0,
};
const ORANGE: CmykPreview = CmykPreview {
    c: 0.0,
    m: 0.65,
    y: 1.0,
    k: 0.0,
};
const VIOLET: CmykPreview = CmykPreview {
    c: 0.5,
    m: 1.0,
    y: 0.0,
    k: 0.0,
};
const SPOT_W: CmykPreview = CmykPreview {
    c: 0.15,
    m: 0.0,
    y: 0.0,
    k: 0.0,
};
const SPOT_V: CmykPreview = CmykPreview {
    c: 0.0,
    m: 0.15,
    y: 0.35,
    k: 0.0,
};

fn cuts(entries: [(CutRole, &str, &str, CmykPreview); 5]) -> BTreeMap<CutRole, SpotLayerSpec> {
    entries
        .into_iter()
        .map(|(role, spot, layer, preview)| (role, SpotLayerSpec::new(spot, layer, preview)))
        .collect()
}

fn inks(entries: &[(SpecialInkRole, SpotLayerSpec)]) -> BTreeMap<SpecialInkRole, SpotLayerSpec> {
    entries.iter().cloned().collect()
}

fn white(spot: &str) -> (SpecialInkRole, SpotLayerSpec) {
    (
        SpecialInkRole::White,
        SpotLayerSpec::ink(spot, "White", SPOT_W, 0.15),
    )
}

fn varnish(spot: &str, layer: &str) -> (SpecialInkRole, SpotLayerSpec) {
    (
        SpecialInkRole::Varnish,
        SpotLayerSpec::ink(spot, layer, SPOT_V, 0.0),
    )
}

fn primer(spot: &str) -> (SpecialInkRole, SpotLayerSpec) {
    (
        SpecialInkRole::Primer,
        SpotLayerSpec::ink(spot, spot, VIOLET, 0.0),
    )
}

#[allow(clippy::too_many_arguments)]
fn profile(
    id: &str,
    name: &str,
    description: &str,
    rip_provider: RipProvider,
    packaging: OutputPackaging,
    cut_mappings: BTreeMap<CutRole, SpotLayerSpec>,
    special_ink_mappings: BTreeMap<SpecialInkRole, SpotLayerSpec>,
    marks: ProductionMarks,
    supports_cut_paths: bool,
) -> ProductionProfile {
    ProductionProfile {
        id: ProductionProfileId::unchecked(id),
        name: name.to_string(),
        description: description.to_string(),
        rip_provider,
        packaging,
        pdf_standard: PdfStandard::PdfX4,
        color_profile: ColorProfile::Fogra51,
        cut_mappings,
        special_ink_mappings,
        marks,
        supports_cut_paths,
    }
}

static GENERIC_PRESS_PDF_X4: LazyLock<ProductionProfile> = LazyLock::new(|| {
    profile(
        "press-pdfx4",
        "Press PDF/X-4 (CMYK FOGRA51)",
        "Print-only CMYK PDF/X-4 with TrimBox, BleedBox, and crop marks for digital & offset presses.",
        RipProvider::GenericPress,
        OutputPackaging::PrintOnly,
        BTreeMap::new(),
        inks(&[white("White"), varnish("Varnish", "Varnish")]),
        ProductionMarks {
            crop_marks: true,
            ..ProductionMarks::default()
        },
        false,
    )
});

static MIMAKI_RASTER_LINK: LazyLock<ProductionProfile> = LazyLock::new(|| {
    profile(
        "rip-rasterlink",
        "Mimaki RasterLink (Print + Cut)",
        "Combined PDF/X-4 with overprinted CutContour / CutContourPerf spots and White/Clear plates; optical marks added by RasterLink.",
        RipProvider::RasterLink,
        OutputPackaging::CombinedPdf,
        cuts([
            (CutRole::KissCut, "CutContour", "CutContour", MAGENTA),
            (CutRole::ThruCut, "CutContourThru", "CutContourThru", CYAN),
            (
                CutRole::BackingCut,
                "CutContourThru",
                "CutContourThru",
                CYAN,
            ),
            (CutRole::PerfCut, "CutContourPerf", "CutContourPerf", ORANGE),
            (
                CutRole::Crease,
                "CutContourCrease",
                "CutContourCrease",
                GREEN,
            ),
        ]),
        inks(&[white("White"), varnish("Clear", "Clear"), primer("Primer")]),
        ProductionMarks::default(),
        true,
    )
});

fn gosign_cuts() -> BTreeMap<CutRole, SpotLayerSpec> {
    cuts([
        (CutRole::KissCut, "Kiss-cut", "Kiss-cut", MAGENTA),
        (CutRole::ThruCut, "Thru-cut", "Thru-cut", CYAN),
        (CutRole::BackingCut, "Thru-cut", "Thru-cut", CYAN),
        (CutRole::PerfCut, "FlexCut", "FlexCut", ORANGE),
        (CutRole::Crease, "Crease", "Crease", GREEN),
    ])
}

fn spot_inks() -> BTreeMap<SpecialInkRole, SpotLayerSpec> {
    inks(&[white("Spot1"), varnish("Spot2", "Varnish")])
}

static SUMMA_GO_SIGN_COMBINED: LazyLock<ProductionProfile> = LazyLock::new(|| {
    profile(
        "rip-gosign-combined",
        "Summa GoSign (Combined Layers)",
        "Combined PDF/X-4 with GoSign-named OCG layers & spot colors (Kiss-cut, Thru-cut, Crease) for RIPs that pass cut layers through.",
        RipProvider::GoSign,
        OutputPackaging::CombinedPdf,
        gosign_cuts(),
        spot_inks(),
        ProductionMarks::default(),
        true,
    )
});

static SUMMA_GO_SIGN_SPLIT: LazyLock<ProductionProfile> = LazyLock::new(|| {
    profile(
        "rip-gosign-split",
        "Summa GoSign (Split Print + Cut)",
        "Produces two box-matched PDFs: a clean CMYK Print PDF for the printer RIP and a vector Cut PDF with GoSign OCG layers (Kiss-cut, Thru-cut).",
        RipProvider::GoSign,
        OutputPackaging::SeparatePrintAndCut,
        gosign_cuts(),
        spot_inks(),
        ProductionMarks::default(),
        true,
    )
});

static ROLAND_VERSA_WORKS: LazyLock<ProductionProfile> = LazyLock::new(|| {
    profile(
        "rip-versaworks",
        "Roland VersaWorks (Print + Cut)",
        "Combined PDF/X-4 using Roland VersaWorks spot names (CutContour, PerfCutContour, RDG_WHITE, RDG_GLOSS).",
        RipProvider::VersaWorks,
        OutputPackaging::CombinedPdf,
        cuts([
            (CutRole::KissCut, "CutContour", "CutContour", MAGENTA),
            (CutRole::ThruCut, "PerfCutContour", "PerfCutContour", CYAN),
            (
                CutRole::BackingCut,
                "PerfCutContour",
                "PerfCutContour",
                CYAN,
            ),
            (CutRole::PerfCut, "PerfCutContour", "PerfCutContour", ORANGE),
            (CutRole::Crease, "Crease", "Crease", GREEN),
        ]),
        inks(&[
            (
                SpecialInkRole::White,
                SpotLayerSpec::ink("RDG_WHITE", "RDG_WHITE", SPOT_W, 0.15),
            ),
            varnish("RDG_GLOSS", "RDG_GLOSS"),
            primer("RDG_PRIMER"),
        ]),
        ProductionMarks::default(),
        true,
    )
});

static ONYX_CALDERA: LazyLock<ProductionProfile> = LazyLock::new(|| {
    profile(
        "rip-onyx-caldera",
        "Onyx / Caldera (Print + Cut)",
        "Combined PDF/X-4 with CutContour / Thru-cut / Kiss-cut spot colors and OCG layers for large-format RIP workflows.",
        RipProvider::OnyxCaldera,
        OutputPackaging::CombinedPdf,
        cuts([
            (CutRole::KissCut, "CutContour", "Kiss-cut", MAGENTA),
            (CutRole::ThruCut, "Thru-cut", "Thru-cut", CYAN),
            (CutRole::BackingCut, "Thru-cut", "Thru-cut", CYAN),
            (CutRole::PerfCut, "PerfCut", "PerfCut", ORANGE),
            (CutRole::Crease, "Crease", "Crease", GREEN),
        ]),
        spot_inks(),
        ProductionMarks::default(),
        true,
    )
});

impl ProductionProfiles {
    pub fn generic_press_pdf_x4() -> ProductionProfile {
        GENERIC_PRESS_PDF_X4.clone()
    }
    pub fn mimaki_raster_link() -> ProductionProfile {
        MIMAKI_RASTER_LINK.clone()
    }
    pub fn summa_go_sign_combined() -> ProductionProfile {
        SUMMA_GO_SIGN_COMBINED.clone()
    }
    pub fn summa_go_sign_split() -> ProductionProfile {
        SUMMA_GO_SIGN_SPLIT.clone()
    }
    pub fn roland_versa_works() -> ProductionProfile {
        ROLAND_VERSA_WORKS.clone()
    }
    pub fn onyx_caldera() -> ProductionProfile {
        ONYX_CALDERA.clone()
    }

    /// Every built-in profile, in Scala order.
    pub fn all() -> Vec<ProductionProfile> {
        vec![
            Self::generic_press_pdf_x4(),
            Self::mimaki_raster_link(),
            Self::summa_go_sign_combined(),
            Self::summa_go_sign_split(),
            Self::roland_versa_works(),
            Self::onyx_caldera(),
        ]
    }

    pub fn find(id: &ProductionProfileId) -> Option<ProductionProfile> {
        Self::all().into_iter().find(|p| &p.id == id)
    }

    /// Default profile for a document: cut-enabled products → Mimaki RasterLink; rectangular prints → Press PDF/X-4.
    pub fn recommend_for(doc: &DesignDocument) -> ProductionProfile {
        if doc.format.cut.is_some() {
            Self::mimaki_raster_link()
        } else {
            Self::generic_press_pdf_x4()
        }
    }
}

// ── Generated production outputs (backoffice-only) ──────────────────────────

named_enum! {
    /// Role of a generated PDF. Wire: case name (`"Combined"`), Scala `enumByName`.
    pub enum ProductionFileRole { Combined, Print, Cut }
}

impl ProductionFileRole {
    pub fn file_slug(self) -> &'static str {
        match self {
            ProductionFileRole::Combined => "combined",
            ProductionFileRole::Print => "print",
            ProductionFileRole::Cut => "cut",
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ProductionFile {
    pub role: ProductionFileRole,
    pub file_name: NonEmptyString,
    pub blob_key: BlobKey,
    pub format: FileFormat,
    pub size: ByteSize,
    pub sha256: Sha256Digest,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum ProductionOutputStatus {
    Queued {},
    Generating {},
    Ready {},
    Failed { reason: String },
}

impl ProductionOutputStatus {
    /// The case name (`Queued`, `Generating`, `Ready`, `Failed`), as stored in the `status` column.
    pub fn name(&self) -> &'static str {
        match self {
            ProductionOutputStatus::Queued {} => "Queued",
            ProductionOutputStatus::Generating {} => "Generating",
            ProductionOutputStatus::Ready {} => "Ready",
            ProductionOutputStatus::Failed { .. } => "Failed",
        }
    }
}

/// One backoffice-only manufacturing export generated from a frozen [`DesignSnapshot`] for a [`ProductionProfile`].
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ProductionOutput {
    pub id: ProductionOutputId,
    pub snapshot_id: DesignSnapshotId,
    pub order_id: OrderId,
    pub line_index: i32,
    pub component_key: ComponentKey,
    pub artwork_id: ArtworkId,
    pub profile_id: ProductionProfileId,
    pub profile_name: String,
    pub rip_provider: RipProvider,
    pub packaging: OutputPackaging,
    pub status: ProductionOutputStatus,
    #[serde(default)]
    pub files: Vec<ProductionFile>,
    pub requested_by: Option<EmployeeId>,
    pub created_at: Instant,
    pub completed_at: Option<Instant>,
    #[serde(default)]
    pub include_white_underprint: bool,
}

/// Outcome summary of one background manufacturing-PDF queue drain cycle.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct ProductionDispatchReport {
    pub processed: i32,
    pub ready: i32,
    pub failed: i32,
}

// ── Outbound PDF renderer port ──────────────────────────────────────────────

#[derive(Debug, Clone, PartialEq)]
pub struct RenderProductionPdfRequest {
    pub snapshot: DesignSnapshot,
    pub profile: ProductionProfile,
    pub assets: BTreeMap<AssetId, DesignAssetRecord>,
    pub include_white_underprint: bool,
}

#[derive(Debug, Clone, PartialEq)]
pub struct RenderedPdfFile {
    pub role: ProductionFileRole,
    pub file_name: NonEmptyString,
    pub bytes: Bytes,
}

/// Outbound port generating manufacturing PDFs from a frozen [`DesignSnapshot`] and a [`ProductionProfile`]. A
/// failure is a plain message (Scala `IO[String, …]`); a panic is treated like a Scala defect (the output fails with
/// the panic message).
#[async_trait]
pub trait PdfRenderer: Send + Sync {
    async fn render(
        &self,
        req: &RenderProductionPdfRequest,
    ) -> Result<Vec<RenderedPdfFile>, String>;
}

/// Minimal PDF 1.4 stub renderer (Scala `StubPdfRenderer`): one small, valid PDF per packaging role carrying the
/// job metadata as text. Byte-identical to the Scala stub.
#[derive(Debug, Clone, Copy, Default)]
pub struct StubPdfRenderer;

impl StubPdfRenderer {
    pub fn shared() -> Arc<dyn PdfRenderer> {
        Arc::new(StubPdfRenderer)
    }
}

/// The renderer the server should use for a PDF configuration. The real pipeline (Chromium / Ghostscript / PDFBox)
/// is not ported, so this is always the [`StubPdfRenderer`] (a warning is logged when another engine was asked for).
pub fn renderer_for(config: &mp_platform_pdf::PdfRendererConfig) -> Arc<dyn PdfRenderer> {
    if config.mode != mp_platform_pdf::PdfEngineMode::Stub {
        tracing::warn!(
            "PDF engine mode {:?} requested, but the Rust server only ships the stub renderer",
            config.mode
        );
    }
    StubPdfRenderer::shared()
}

/// Java `String.format("%.Nf", v)` (HALF_UP on the exact binary value).
fn fmt_fixed(v: f64, decimals: u32) -> String {
    match Decimal::from_f64_retain(v) {
        Some(d) => d
            .round_dp_with_strategy(decimals, RoundingStrategy::MidpointAwayFromZero)
            .to_string()
            .pipe_pad(decimals),
        None => format!("{v:.prec$}", prec = decimals as usize),
    }
}

trait PadDecimals {
    fn pipe_pad(self, decimals: u32) -> String;
}

impl PadDecimals for String {
    /// Ensures exactly `decimals` fraction digits (`Decimal::to_string` drops trailing zeros of rounded values).
    fn pipe_pad(self, decimals: u32) -> String {
        let decimals = decimals as usize;
        let (int, frac) = match self.split_once('.') {
            Some((i, f)) => (i.to_string(), f.to_string()),
            None => (self.clone(), String::new()),
        };
        if decimals == 0 {
            return int;
        }
        let mut frac = frac;
        while frac.len() < decimals {
            frac.push('0');
        }
        format!("{int}.{}", &frac[..decimals])
    }
}

/// Scala `sanitizePdfText` (per UTF-16 unit: printable ASCII except `(`, `)`, `\` is kept, anything else → space).
fn sanitize_pdf_text(raw: &str) -> String {
    let mut out = String::with_capacity(raw.len());
    for c in raw.chars() {
        if (' '..='~').contains(&c) && c != '(' && c != ')' && c != '\\' {
            out.push(c);
        } else {
            for _ in 0..c.len_utf16() {
                out.push(' ');
            }
        }
    }
    out
}

/// Scala `sanitizeSlug`.
fn sanitize_slug(raw: &str) -> String {
    let lower = crate::model::java_trim(raw).to_lowercase();
    let mut s = String::new();
    let mut in_run = false;
    for c in lower.chars() {
        let ok = c.is_ascii_lowercase() || c.is_ascii_digit() || c == '.' || c == '_' || c == '-';
        if ok {
            s.push(c);
            in_run = false;
        } else if !in_run {
            s.push('-');
            in_run = true;
        }
    }
    let s = s.strip_prefix('-').unwrap_or(&s);
    let s = s.strip_suffix('-').unwrap_or(s);
    if s.is_empty() {
        "design".to_string()
    } else {
        s.chars().take(48).collect()
    }
}

fn minimal_pdf(
    title: &str,
    lines: &[String],
    trim_width_mm: f64,
    trim_height_mm: f64,
    bleed_mm: f64,
) -> Bytes {
    let w_pt = Units::mm_to_pt(trim_width_mm + 2.0 * bleed_mm).max(72.0);
    let h_pt = Units::mm_to_pt(trim_height_mm + 2.0 * bleed_mm).max(72.0);
    let stream = lines
        .iter()
        .enumerate()
        .map(|(idx, line)| {
            let y = (h_pt - 28.0 - idx as f64 * 14.0).max(18.0);
            format!(
                "BT /F1 9 Tf 18 {} Td ({}) Tj ET",
                fmt_fixed(y, 2),
                sanitize_pdf_text(line)
            )
        })
        .collect::<Vec<_>>()
        .join("\n");

    let mut buf = String::new();
    buf.push_str("%PDF-1.4\n");
    buf.push_str(&format!(
        "% PrintCraft Stub Manufacturing PDF ({})\n",
        sanitize_pdf_text(title)
    ));
    let mut offsets: Vec<usize> = Vec::new();
    let mut add_obj = |buf: &mut String, id: i32, content: &str| {
        offsets.push(buf.len());
        buf.push_str(&format!("{id} 0 obj\n{content}\nendobj\n"));
    };
    add_obj(&mut buf, 1, "<< /Type /Catalog /Pages 2 0 R >>");
    add_obj(&mut buf, 2, "<< /Type /Pages /Kids [3 0 R] /Count 1 >>");
    add_obj(
        &mut buf,
        3,
        &format!(
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 {} {}] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>",
            fmt_fixed(w_pt, 2),
            fmt_fixed(h_pt, 2)
        ),
    );
    add_obj(
        &mut buf,
        4,
        "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
    );
    add_obj(
        &mut buf,
        5,
        &format!(
            "<< /Length {} >>\nstream\n{}\nendstream",
            stream.len(),
            stream
        ),
    );
    let xref_start = buf.len();
    buf.push_str(&format!("xref\n0 {}\n", offsets.len() + 1));
    buf.push_str("0000000000 65535 f \n");
    for off in &offsets {
        buf.push_str(&format!("{off:010} 00000 n \n"));
    }
    buf.push_str(&format!(
        "trailer\n<< /Size {} /Root 1 0 R >>\nstartxref\n{xref_start}\n%%EOF\n",
        offsets.len() + 1
    ));
    Bytes::from(buf.into_bytes())
}

impl StubPdfRenderer {
    /// The synchronous rendering (the port method just wraps it).
    pub fn render_now(&self, req: &RenderProductionPdfRequest) -> Vec<RenderedPdfFile> {
        let snap = &req.snapshot;
        let doc = &snap.document;
        let fmt = &doc.format;
        let base = format!(
            "{}-{}-{}",
            snap.order_id.value(),
            sanitize_slug(&snap.name),
            req.profile.id.value()
        );
        let cut_info = match &fmt.cut {
            Some(c) => {
                let role = match c.kind {
                    CutKind::ThruCut => CutRole::ThruCut,
                    CutKind::KissCut => CutRole::KissCut,
                };
                let mapped = req
                    .profile
                    .cut_mappings
                    .get(&role)
                    .map(|s| format!("{}/{}", s.spot_color_name, s.layer_name))
                    .unwrap_or_else(|| "none".to_string());
                format!("Cut: {} -> {mapped}", c.kind.name())
            }
            None => "Cut: none".to_string(),
        };
        let common_lines = [
            format!(
                "Snapshot: {} (design {} r{})",
                snap.id.value(),
                snap.design_id.value(),
                snap.source_revision
            ),
            format!(
                "Order: {} line {} ({})",
                snap.order_id.value(),
                snap.line_index + 1,
                snap.component_key.value()
            ),
            format!(
                "Profile: {} [{}]",
                req.profile.name,
                req.profile.rip_provider.name()
            ),
            format!(
                "Trim: {}x{} mm, Bleed: {} mm, Pages: {}",
                fmt_fixed(fmt.trim_width_mm, 1),
                fmt_fixed(fmt.trim_height_mm, 1),
                fmt_fixed(fmt.bleed_mm, 1),
                doc.pages.len()
            ),
            format!(
                "Assets: {}, White underprint: {}",
                req.assets.len(),
                req.include_white_underprint
            ),
            cut_info,
        ];
        let roles: Vec<ProductionFileRole> = match req.profile.packaging {
            OutputPackaging::CombinedPdf => vec![ProductionFileRole::Combined],
            OutputPackaging::SeparatePrintAndCut => {
                vec![ProductionFileRole::Print, ProductionFileRole::Cut]
            }
            OutputPackaging::PrintOnly => vec![ProductionFileRole::Print],
            OutputPackaging::CutOnly => vec![ProductionFileRole::Cut],
        };
        roles
            .iter()
            .map(|&role| {
                let suffix = if roles.len() == 1 {
                    String::new()
                } else {
                    format!("-{}", role.file_slug())
                };
                let name = NonEmptyString::unchecked(format!("{base}{suffix}.pdf"));
                let mut lines = vec![format!("Role: {}", role.file_slug().to_uppercase())];
                lines.extend(common_lines.iter().cloned());
                let bytes = minimal_pdf(
                    &format!("{} ({})", req.profile.name, role.file_slug()),
                    &lines,
                    fmt.trim_width_mm,
                    fmt.trim_height_mm,
                    fmt.bleed_mm,
                );
                RenderedPdfFile {
                    role,
                    file_name: name,
                    bytes,
                }
            })
            .collect()
    }
}

#[async_trait]
impl PdfRenderer for StubPdfRenderer {
    async fn render(
        &self,
        req: &RenderProductionPdfRequest,
    ) -> Result<Vec<RenderedPdfFile>, String> {
        Ok(self.render_now(req))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn java_like_fixed_formatting() {
        assert_eq!(fmt_fixed(226.7716535433071, 2), "226.77");
        assert_eq!(fmt_fixed(72.0, 2), "72.00");
        assert_eq!(fmt_fixed(0.125, 2), "0.13");
        assert_eq!(fmt_fixed(85.0, 1), "85.0");
        assert_eq!(fmt_fixed(12.25, 1), "12.3");
        assert_eq!(fmt_fixed(0.25, 1), "0.3");
    }

    #[test]
    fn slugs_and_pdf_text_are_sanitized() {
        assert_eq!(
            sanitize_slug("  Die-Cut Logo Sticker "),
            "die-cut-logo-sticker"
        );
        assert_eq!(sanitize_slug("Příliš žluťoučký"), "p-li-lu-ou-k");
        assert_eq!(sanitize_slug("***"), "design");
        assert_eq!(sanitize_pdf_text("a(b)\\c\u{e9}"), "a b  c ");
    }
}
