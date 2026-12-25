//! Scala `DesignPreflight.scala`: print-readiness checks the editor shows live and the order flow can evaluate
//! before a design is submitted.

use mp_shared::named_enum;
use serde::{Deserialize, Serialize};

use crate::geometry;
use crate::model::{AssetStorage, CutKind, DesignDocument, ElementContent, ElementId, PageId};

named_enum! {
    pub enum IssueSeverity { Error, Warning, Info }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum IssueKind {
    /// Photo would print below the minimum acceptable resolution.
    VeryLowResolution {
        dpi: i32,
    },
    /// Photo prints below the recommended resolution (visible softness).
    LowResolution {
        dpi: i32,
    },
    /// A photo slot was left empty (prints as blank paper).
    EmptyPhotoSlot {},
    /// Text or another important element crosses the safe margin and may be trimmed off.
    OutsideSafeArea {},
    /// Content touches the trim edge without extending into the bleed.
    ExtendToBleed {},
    /// Content overlaps the binding holes strip (wire-o / spiral).
    InBindingZone {},
    TextTooSmall {
        size_pt: f64,
    },
    EmptyText {},
    /// The element references an image that is missing from the document.
    MissingImage {},
    /// The image is only stored on this device; it must be uploaded before ordering or syncing.
    NotUploaded {},
    /// An auto-contour die-cut has no traced vector path yet.
    EmptyCutPath {},
    /// A through-cut die-cut contains multiple disconnected outer shapes.
    DisconnectedCutIslands {
        count: i32,
    },
    /// The die-cut contour has an acute corner that may tear vinyl during cutting or weeding.
    SharpCutCorners {
        min_angle_deg: i32,
    },
}

/// One preflight finding (not a wire type in Scala: no codec).
#[derive(Debug, Clone, PartialEq)]
pub struct DesignIssue {
    pub severity: IssueSeverity,
    pub kind: IssueKind,
    pub page_id: PageId,
    pub element_id: Option<ElementId>,
}

pub const MIN_DPI: i32 = 150;
pub const RECOMMENDED_DPI: i32 = 250;
pub const MIN_TEXT_PT: f64 = 6.0;
pub const MIN_CUT_ANGLE_DEG: f64 = 30.0;
const EPSILON: f64 = 0.05;

/// Scala `DesignPreflight.check(doc, includeUploadState)`.
pub fn check(doc: &DesignDocument, include_upload_state: bool) -> Vec<DesignIssue> {
    let f = &doc.format;
    let trim = f.trim_box();
    let safe = f.safe_box();
    let bleed = f.bleed_box();
    let cut_path = geometry::resolve_path(f);
    let mut out = Vec::new();

    for page in &doc.pages {
        let page_issue = |severity, kind| DesignIssue {
            severity,
            kind,
            page_id: page.id.clone(),
            element_id: None,
        };
        if let (Some(spec), Some(path)) = (&f.cut, &cut_path) {
            if path.is_empty() {
                out.push(page_issue(IssueSeverity::Error, IssueKind::EmptyCutPath {}));
            }
            if path.non_empty() && spec.kind == CutKind::ThruCut {
                let count = geometry::outer_loop_count(path);
                if count > 1 {
                    out.push(page_issue(
                        IssueSeverity::Warning,
                        IssueKind::DisconnectedCutIslands {
                            count: count as i32,
                        },
                    ));
                }
            }
            if path.non_empty() {
                let min_angle = path
                    .contours
                    .iter()
                    .filter(|c| c.non_empty())
                    .map(geometry::min_corner_angle_deg)
                    .reduce(f64::min)
                    .unwrap_or(180.0);
                if min_angle < MIN_CUT_ANGLE_DEG {
                    out.push(page_issue(
                        IssueSeverity::Warning,
                        IssueKind::SharpCutCorners {
                            min_angle_deg: geometry::java_round(min_angle) as i32,
                        },
                    ));
                }
            }
        }

        for el in &page.elements {
            let b = el.frame.bounds();
            let issue = |severity, kind| DesignIssue {
                severity,
                kind,
                page_id: page.id.clone(),
                element_id: Some(el.id.clone()),
            };
            let on_page = b.intersects(&trim);

            match &el.content {
                ElementContent::Image { asset: None, .. } => {
                    out.push(issue(IssueSeverity::Warning, IssueKind::EmptyPhotoSlot {}))
                }
                ElementContent::Image {
                    asset: Some(asset_id),
                    crop,
                    ..
                } => match doc.asset(asset_id) {
                    None => out.push(issue(IssueSeverity::Error, IssueKind::MissingImage {})),
                    Some(asset) => {
                        let dpi = geometry::effective_dpi(
                            &el.frame,
                            crop,
                            asset.pixel_width,
                            asset.pixel_height,
                        );
                        if dpi < MIN_DPI {
                            out.push(issue(
                                IssueSeverity::Error,
                                IssueKind::VeryLowResolution { dpi },
                            ));
                        } else if dpi < RECOMMENDED_DPI {
                            out.push(issue(
                                IssueSeverity::Warning,
                                IssueKind::LowResolution { dpi },
                            ));
                        }
                        if include_upload_state && asset.storage == (AssetStorage::DeviceOnly {}) {
                            out.push(issue(IssueSeverity::Info, IssueKind::NotUploaded {}));
                        }
                    }
                },
                ElementContent::Text { text, style } => {
                    if crate::model::java_trim(text).is_empty() {
                        out.push(issue(IssueSeverity::Info, IssueKind::EmptyText {}));
                    }
                    if style.size_pt < MIN_TEXT_PT {
                        out.push(issue(
                            IssueSeverity::Warning,
                            IssueKind::TextTooSmall {
                                size_pt: style.size_pt,
                            },
                        ));
                    }
                }
                _ => {}
            }

            // Text & calendars must stay inside the safe area (rectangular or shaped cut contour).
            let needs_safety = matches!(
                el.content,
                ElementContent::Text { .. } | ElementContent::Calendar { .. }
            );
            let inside_safe = match cut_path.as_ref().filter(|p| p.non_empty()) {
                Some(path) => {
                    geometry::is_frame_inside_safe(path, &el.frame, f.safe_margin_mm, EPSILON)
                }
                None => {
                    b.x >= safe.x - EPSILON
                        && b.y >= safe.y - EPSILON
                        && b.right() <= safe.right() + EPSILON
                        && b.bottom() <= safe.bottom() + EPSILON
                }
            };
            if needs_safety && on_page && !inside_safe {
                out.push(issue(IssueSeverity::Warning, IssueKind::OutsideSafeArea {}));
            }

            // Images & shapes touching a trim edge should run into the bleed (rectangular products only).
            let bleed_candidate = matches!(
                el.content,
                ElementContent::Image { .. } | ElementContent::Shape { .. }
            );
            if bleed_candidate
                && f.cut.is_none()
                && on_page
                && f.bleed_mm > 0.0
                && el.frame.rotation == 0.0
            {
                let near = 1.5;
                let touches = [
                    (b.x - trim.x).abs() <= near && b.x > bleed.x + EPSILON,
                    (b.y - trim.y).abs() <= near && b.y > bleed.y + EPSILON,
                    (b.right() - trim.right()).abs() <= near && b.right() < bleed.right() - EPSILON,
                    (b.bottom() - trim.bottom()).abs() <= near
                        && b.bottom() < bleed.bottom() - EPSILON,
                ];
                if touches.iter().any(|t| *t) {
                    out.push(issue(IssueSeverity::Warning, IssueKind::ExtendToBleed {}));
                }
            }

            if let Some(zone) = f.binding_zone()
                && needs_safety
                && b.intersects(&zone)
            {
                out.push(issue(IssueSeverity::Warning, IssueKind::InBindingZone {}));
            }
        }
    }
    out
}

pub fn errors(issues: &[DesignIssue]) -> Vec<DesignIssue> {
    issues
        .iter()
        .filter(|i| i.severity == IssueSeverity::Error)
        .cloned()
        .collect()
}

pub fn warnings(issues: &[DesignIssue]) -> Vec<DesignIssue> {
    issues
        .iter()
        .filter(|i| i.severity == IssueSeverity::Warning)
        .cloned()
        .collect()
}

/// Lowest effective resolution of any placed photo (`None` for purely vector designs).
pub fn minimum_dpi(doc: &DesignDocument) -> Option<i32> {
    doc.all_elements()
        .filter_map(|el| match &el.content {
            ElementContent::Image {
                asset: Some(a),
                crop,
                ..
            } => doc.asset(a).map(|asset| {
                geometry::effective_dpi(&el.frame, crop, asset.pixel_width, asset.pixel_height)
            }),
            _ => None,
        })
        .min()
}
