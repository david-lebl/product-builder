//! Scala `DesignValidation.scala`: structural invariants of a [`DesignDocument`], enforced when a design is
//! persisted (locally or on the server) and after decoding a stored document.

use std::collections::BTreeSet;

use crate::model::{CutShape, DesignDocument, ElementContent, FontCatalog, PathSegment, Point};

pub const MAX_PAGES: usize = 200;
pub const MAX_ELEMENTS_PER_PAGE: usize = 300;
pub const MAX_TEXT_LENGTH: usize = 5000;
pub const MAX_ASSETS: usize = 1000;
pub const MAX_TRIM_MM: f64 = 3000.0;
pub const MAX_CUT_CONTOURS: usize = 200;
pub const MAX_CUT_SEGMENTS: usize = 5000;

fn finite(v: f64) -> bool {
    v.is_finite()
}

fn finite_point(p: &Point) -> bool {
    finite(p.x) && finite(p.y)
}

fn all_distinct<T: Ord>(items: impl Iterator<Item = T>) -> bool {
    let mut seen = BTreeSet::new();
    items.into_iter().all(|i| seen.insert(i))
}

/// Accumulates every violated invariant (in Scala's order); `Ok` returns the document unchanged.
pub fn validate(doc: DesignDocument) -> Result<DesignDocument, Vec<String>> {
    let mut errors: Vec<String> = Vec::new();
    let mut check = |cond: bool, msg: &dyn Fn() -> String| {
        if !cond {
            errors.push(msg());
        }
    };

    check(
        doc.format_version >= 1 && doc.format_version <= DesignDocument::CURRENT_FORMAT_VERSION,
        &|| format!("Unsupported format version {}", doc.format_version),
    );

    let f = &doc.format;
    check(
        finite(f.trim_width_mm) && f.trim_width_mm > 0.0 && f.trim_width_mm <= MAX_TRIM_MM,
        &|| "Trim width out of range".into(),
    );
    check(
        finite(f.trim_height_mm) && f.trim_height_mm > 0.0 && f.trim_height_mm <= MAX_TRIM_MM,
        &|| "Trim height out of range".into(),
    );
    check(f.bleed_mm >= 0.0 && f.bleed_mm <= 25.0, &|| {
        "Bleed out of range".into()
    });
    check(f.safe_margin_mm >= 0.0 && f.safe_margin_mm <= 50.0, &|| {
        "Safe margin out of range".into()
    });
    if let Some(spec) = &f.cut {
        check(
            finite(spec.backing_padding_mm)
                && spec.backing_padding_mm >= 0.0
                && spec.backing_padding_mm <= 50.0,
            &|| "Cut backing padding out of range".into(),
        );
        match &spec.shape {
            CutShape::Rectangle {
                corner_radius_mm: r,
            } => {
                check(finite(*r) && *r >= 0.0, &|| {
                    "Cut corner radius must be non-negative".into()
                });
            }
            CutShape::Polygon {
                sides,
                corner_radius_mm: r,
            } => {
                check(*sides >= 3 && *sides <= 32, &|| {
                    "Cut polygon sides out of range".into()
                });
                check(finite(*r) && *r >= 0.0, &|| {
                    "Cut polygon corner radius must be non-negative".into()
                });
            }
            CutShape::Star {
                points,
                inner_ratio,
            } => {
                check(*points >= 3 && *points <= 32, &|| {
                    "Cut star points out of range".into()
                });
                check(
                    finite(*inner_ratio) && *inner_ratio > 0.1 && *inner_ratio < 1.0,
                    &|| "Cut star inner ratio out of range".into(),
                );
            }
            CutShape::ScallopedBadge { scallops } => {
                check(*scallops >= 4 && *scallops <= 64, &|| {
                    "Cut badge scallops out of range".into()
                });
            }
            CutShape::AutoContour {
                offset_mm,
                smoothing_mm,
                bridge_gaps_mm,
                cached_path,
                ..
            } => {
                check(
                    finite(*offset_mm) && *offset_mm >= 0.0 && *offset_mm <= 30.0,
                    &|| "Auto-contour offset out of range".into(),
                );
                check(
                    finite(*smoothing_mm) && *smoothing_mm >= 0.02 && *smoothing_mm <= 10.0,
                    &|| "Auto-contour smoothing out of range".into(),
                );
                check(
                    finite(*bridge_gaps_mm) && *bridge_gaps_mm >= 0.0 && *bridge_gaps_mm <= 30.0,
                    &|| "Auto-contour gap bridge out of range".into(),
                );
                check(cached_path.contours.len() <= MAX_CUT_CONTOURS, &|| {
                    format!("At most {MAX_CUT_CONTOURS} cut contours")
                });
                check(cached_path.segment_count() <= MAX_CUT_SEGMENTS, &|| {
                    format!("At most {MAX_CUT_SEGMENTS} cut segments")
                });
                let all_finite = cached_path.contours.iter().all(|c| {
                    finite_point(&c.start)
                        && c.segments.iter().all(|s| match s {
                            PathSegment::LineTo { to } => finite_point(to),
                            PathSegment::CubicTo { c1, c2, to } => {
                                finite_point(c1) && finite_point(c2) && finite_point(to)
                            }
                        })
                });
                check(all_finite, &|| {
                    "Auto-contour contains non-finite coordinates".into()
                });
            }
            CutShape::Ellipse {} | CutShape::Pill {} | CutShape::Heart {} | CutShape::Arch {} => {}
        }
    }

    let policy = &doc.page_policy;
    check(
        policy.min_pages >= 1
            && policy.max_pages >= policy.min_pages
            && policy.max_pages as i64 <= MAX_PAGES as i64
            && policy.step >= 1,
        &|| "Invalid page policy".into(),
    );
    check(!doc.pages.is_empty(), &|| {
        "A design needs at least one page".into()
    });
    check(doc.pages.len() <= MAX_PAGES, &|| {
        format!("At most {MAX_PAGES} pages")
    });
    check(all_distinct(doc.pages.iter().map(|p| &p.id)), &|| {
        "Duplicate page ids".into()
    });
    check(doc.assets.len() <= MAX_ASSETS, &|| {
        format!("At most {MAX_ASSETS} images")
    });
    check(all_distinct(doc.assets.iter().map(|a| &a.id)), &|| {
        "Duplicate asset ids".into()
    });
    check(all_distinct(doc.all_elements().map(|e| &e.id)), &|| {
        "Duplicate element ids".into()
    });
    let asset_ids: BTreeSet<_> = doc.assets.iter().map(|a| &a.id).collect();

    for page in &doc.pages {
        check(page.elements.len() <= MAX_ELEMENTS_PER_PAGE, &|| {
            format!(
                "Page {} has more than {MAX_ELEMENTS_PER_PAGE} elements",
                page.id
            )
        });
        for el in &page.elements {
            let fr = &el.frame;
            let ok = [fr.x, fr.y, fr.width, fr.height, fr.rotation]
                .iter()
                .all(|v| finite(*v));
            check(ok && fr.width > 0.0 && fr.height > 0.0, &|| {
                format!("Element {} has an invalid frame", el.id)
            });
            check(el.opacity >= 0.0 && el.opacity <= 1.0, &|| {
                format!("Element {} opacity out of range", el.id)
            });
            match &el.content {
                ElementContent::Text { text, style } => {
                    check(text.encode_utf16().count() <= MAX_TEXT_LENGTH, &|| {
                        format!("Element {} text too long", el.id)
                    });
                    check(style.size_pt > 0.0 && style.size_pt <= 1000.0, &|| {
                        format!("Element {} font size out of range", el.id)
                    });
                    check(FontCatalog::contains(&style.font_key), &|| {
                        format!("Element {} uses unknown font '{}'", el.id, style.font_key)
                    });
                }
                ElementContent::Image { asset, crop, .. } => {
                    if let Some(a) = asset {
                        check(asset_ids.contains(a), &|| {
                            format!("Element {} references missing image {}", el.id, a)
                        });
                    }
                    check(crop.zoom >= 0.1 && crop.zoom <= 10.0, &|| {
                        format!("Element {} zoom out of range", el.id)
                    });
                }
                ElementContent::Calendar { spec } => {
                    check(
                        spec.month >= 1
                            && spec.month <= 12
                            && spec.year >= 1900
                            && spec.year <= 2200,
                        &|| format!("Element {} has an invalid calendar month", el.id),
                    );
                    check(FontCatalog::contains(&spec.font_key), &|| {
                        format!("Element {} uses unknown font '{}'", el.id, spec.font_key)
                    });
                }
                _ => {}
            }
        }
    }

    if errors.is_empty() {
        Ok(doc)
    } else {
        Err(errors)
    }
}
