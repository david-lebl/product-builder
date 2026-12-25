//! Scala `PreflightEvaluator`: pure automated prepress preflight.

use mp_shared::decimal::plain;
use mp_shared::time::Instant;

use crate::model::{
    CheckOutcome, ColorSpace, ExtractedFileSpecs, PreflightCheckKind, PreflightCheckResult,
    PreflightReport, PreflightRequirement,
};

fn result(kind: PreflightCheckKind, outcome: CheckOutcome) -> PreflightCheckResult {
    PreflightCheckResult { kind, outcome }
}

fn passed(kind: PreflightCheckKind) -> PreflightCheckResult {
    result(kind, CheckOutcome::Passed {})
}

fn warning(kind: PreflightCheckKind, detail: String) -> PreflightCheckResult {
    result(kind, CheckOutcome::Warning { detail })
}

fn failed(kind: PreflightCheckKind, detail: String) -> PreflightCheckResult {
    result(kind, CheckOutcome::Failed { detail })
}

pub(crate) fn evaluate(
    specs: &ExtractedFileSpecs,
    req: &PreflightRequirement,
    now: Instant,
) -> PreflightReport {
    let resolution = if specs.resolution_dpi >= req.min_resolution_dpi {
        passed(PreflightCheckKind::Resolution)
    } else if specs.resolution_dpi >= (req.min_resolution_dpi * 2) / 3 {
        warning(
            PreflightCheckKind::Resolution,
            format!(
                "Resolution {} DPI is below recommended {} DPI",
                specs.resolution_dpi, req.min_resolution_dpi
            ),
        )
    } else {
        failed(
            PreflightCheckKind::Resolution,
            format!(
                "Resolution {} DPI is below minimum {} DPI",
                specs.resolution_dpi, req.min_resolution_dpi
            ),
        )
    };

    let bleed = if specs.bleed.value() >= req.required_bleed.value() {
        passed(PreflightCheckKind::Bleed)
    } else {
        failed(
            PreflightCheckKind::Bleed,
            format!(
                "Bleed {}mm is less than required {}mm",
                plain(&specs.bleed.value()),
                plain(&req.required_bleed.value())
            ),
        )
    };

    let tol = req.dimension_tolerance_mm.value();
    let (w, h) = (
        specs.trim_size.width.value(),
        specs.trim_size.height.value(),
    );
    let (ew, eh) = (
        req.expected_trim_size.width.value(),
        req.expected_trim_size.height.value(),
    );
    let matches_normal = (w - ew).abs() <= tol && (h - eh).abs() <= tol;
    let matches_rotated = (w - eh).abs() <= tol && (h - ew).abs() <= tol;
    let dimensions = if matches_normal || matches_rotated {
        passed(PreflightCheckKind::TrimDimensions)
    } else {
        failed(
            PreflightCheckKind::TrimDimensions,
            format!(
                "Trim size {}×{}mm does not match expected {}×{}mm (±{}mm)",
                plain(&w),
                plain(&h),
                plain(&ew),
                plain(&eh),
                plain(&tol)
            ),
        )
    };

    let color = if req.allowed_color_spaces.contains(&specs.color_space) {
        passed(PreflightCheckKind::ColorSpace)
    } else if specs.color_space == ColorSpace::RGB {
        warning(
            PreflightCheckKind::ColorSpace,
            "RGB artwork will be auto-converted to CMYK; minor color shift possible".to_string(),
        )
    } else {
        let allowed: Vec<&str> = req.allowed_color_spaces.iter().map(|c| c.name()).collect();
        failed(
            PreflightCheckKind::ColorSpace,
            format!(
                "Color space {} not allowed (expected one of {})",
                specs.color_space,
                allowed.join(", ")
            ),
        )
    };

    let page = req.expected_page_count.map(|expected| {
        if specs.page_count == expected {
            passed(PreflightCheckKind::PageCount)
        } else {
            failed(
                PreflightCheckKind::PageCount,
                format!("Expected {expected} page(s), found {}", specs.page_count),
            )
        }
    });

    let fonts = if !req.require_embedded_fonts || specs.fonts_embedded {
        passed(PreflightCheckKind::FontEmbedding)
    } else {
        failed(
            PreflightCheckKind::FontEmbedding,
            "Fonts are not embedded or converted to outlines".to_string(),
        )
    };

    let transparency = if !specs.has_unflattened_transparency {
        passed(PreflightCheckKind::Transparency)
    } else {
        warning(
            PreflightCheckKind::Transparency,
            "Unflattened transparency detected — verify overprint preview".to_string(),
        )
    };

    let mut checks = vec![resolution, bleed, dimensions, color, fonts, transparency];
    checks.extend(page);
    PreflightReport {
        checks,
        evaluated_at: now,
    }
}
