//! Scala `DesignPresets` (default formats & page policies per product kind, category → kind mapping) and
//! `DesignTemplates.blank`. Not used by the services themselves; handy for tests and for callers that need a valid
//! empty document. The rest of `DesignTemplates` (the template catalog) is UI-only and not ported.

use crate::model::*;

pub fn format(kind: DesignProductKind) -> DesignFormat {
    let f = |w: f64, h: f64, bleed: f64, safe: f64| DesignFormat {
        bleed_mm: bleed,
        safe_margin_mm: safe,
        ..DesignFormat::new(w, h)
    };
    let binding = |depth_mm: f64| {
        Some(BindingGuide {
            edge: BindingEdge::Top,
            depth_mm,
        })
    };
    match kind {
        DesignProductKind::BusinessCard => f(85.0, 55.0, 3.0, 4.0),
        DesignProductKind::Flyer => f(148.0, 210.0, 3.0, 6.0),
        DesignProductKind::Poster => f(297.0, 420.0, 3.0, 10.0),
        DesignProductKind::Postcard => f(148.0, 105.0, 3.0, 5.0),
        DesignProductKind::WallCalendar => DesignFormat {
            binding: binding(10.0),
            ..f(210.0, 297.0, 3.0, 8.0)
        },
        DesignProductKind::DeskCalendar => DesignFormat {
            binding: binding(9.0),
            ..f(210.0, 148.0, 3.0, 6.0)
        },
        DesignProductKind::PhotoBook => f(210.0, 210.0, 3.0, 8.0),
        DesignProductKind::Sticker => DesignFormat {
            cut: Some(CutSpec {
                kind: CutKind::ThruCut,
                shape: CutShape::Ellipse {},
                ..CutSpec::default()
            }),
            ..f(80.0, 80.0, 2.0, 3.0)
        },
        DesignProductKind::Custom => f(210.0, 297.0, 3.0, 5.0),
    }
}

pub fn page_policy(kind: DesignProductKind) -> PagePolicy {
    match kind {
        DesignProductKind::BusinessCard | DesignProductKind::Flyer => PagePolicy::new(1, 2),
        DesignProductKind::Poster | DesignProductKind::Sticker => PagePolicy::new(1, 1),
        DesignProductKind::Postcard => PagePolicy::new(2, 2),
        DesignProductKind::WallCalendar | DesignProductKind::DeskCalendar => {
            PagePolicy::new(13, 13)
        }
        DesignProductKind::PhotoBook => PagePolicy {
            step: 2,
            ..PagePolicy::new(12, 60)
        },
        DesignProductKind::Custom => PagePolicy::new(1, 100),
    }
}

/// Maps a storefront category to the editor product kind (by category id keywords).
pub fn kind_for_category(category_id: &str, page_count: Option<i32>) -> DesignProductKind {
    let id = category_id.to_lowercase();
    let has = |s: &str| id.contains(s);
    if has("business-card") {
        DesignProductKind::BusinessCard
    } else if has("calendar") {
        DesignProductKind::WallCalendar
    } else if has("postcard") {
        DesignProductKind::Postcard
    } else if has("flyer") {
        DesignProductKind::Flyer
    } else if has("poster") || has("banner") || has("roll-up") {
        DesignProductKind::Poster
    } else if has("booklet") || has("photobook") || has("photo-book") {
        DesignProductKind::PhotoBook
    } else if has("sticker") || has("label") {
        DesignProductKind::Sticker
    } else if page_count.is_some_and(|c| c > 2) {
        DesignProductKind::PhotoBook
    } else {
        DesignProductKind::Custom
    }
}

/// Scala `DesignTemplates.blank(ctx, kind)` with the default format / product binding (`ctx.format` and
/// `ctx.product` unset): white pages `page-1…`, `page_count` clamped to the kind's policy (widened when needed).
pub fn blank(kind: DesignProductKind, page_count: Option<i32>) -> DesignDocument {
    let policy = page_policy(kind);
    let count = page_count
        .map(|c| c.min(policy.max_pages).max(policy.min_pages))
        .unwrap_or(policy.min_pages);
    let role = |i: i32| {
        if count == 1 {
            PageRole::Single {}
        } else if count == 2 {
            if i == 0 {
                PageRole::Front {}
            } else {
                PageRole::Back {}
            }
        } else if i == 0 {
            PageRole::Cover {}
        } else {
            PageRole::Inner {}
        }
    };
    let pages = (0..count)
        .map(|i| DesignPage::new(PageId::unchecked(format!("page-{}", i + 1)), role(i)))
        .collect();
    let page_policy = if policy.allows(count) {
        policy
    } else {
        PagePolicy::new(count, count)
    };
    DesignDocument {
        format_version: DesignDocument::CURRENT_FORMAT_VERSION,
        product: ProductBinding::new(kind),
        format: format(kind),
        page_policy,
        pages,
        assets: Vec::new(),
    }
}
