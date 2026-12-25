//! Port of `modules/design/01-c-core/src/test/.../DesignCoreSpec.scala` (the parts covering ported code: preflight,
//! validation, cut geometry, `DesignService`, `DesignProductionService`) and of `modules/json/.../DesignCodecsSpec`.
//! Template documents (`DesignTemplates`, UI-only, not ported) come from the golden fixtures, which hold
//! `DesignTemplates.all` in catalog order at `DesignDocument.json[3..=15]`.

use std::sync::{Arc, Mutex};

use async_trait::async_trait;
use chrono::{DateTime, Utc};
use mp_design::geometry;
use mp_design::*;
use mp_shared::*;
use pretty_assertions::assert_eq;

fn fixture_doc(index: usize) -> DesignDocument {
    let all = mp_shared::testing::read_fixture("design/DesignDocument.json");
    serde_json::from_value(all[index].clone()).unwrap()
}

fn bc_classic() -> DesignDocument {
    fixture_doc(3)
}
fn bc_bold() -> DesignDocument {
    fixture_doc(4)
}
fn poster_photo() -> DesignDocument {
    fixture_doc(8)
}
fn templates() -> Vec<DesignDocument> {
    (3..=15).map(fixture_doc).collect()
}
fn blank_sticker() -> DesignDocument {
    presets::blank(DesignProductKind::Sticker, None)
}

fn with_cut_shape(doc: &DesignDocument, shape: CutShape) -> DesignDocument {
    let mut d = doc.clone();
    d.format.cut.as_mut().unwrap().shape = shape;
    d
}

fn first_empty_slot(page: &DesignPage) -> ElementId {
    page.elements
        .iter()
        .find(|e| !e.locked && matches!(e.content, ElementContent::Image { asset: None, .. }))
        .map(|e| e.id.clone())
        .unwrap()
}

/// Scala `DesignOps.placeImage(DesignOps.addAsset(doc, asset), page, slot, asset.id)`.
fn place_image(doc: &DesignDocument, asset: ImageAsset) -> DesignDocument {
    let mut d = doc.clone();
    let slot = first_empty_slot(&d.pages[0]);
    let id = asset.id.clone();
    d.assets.retain(|a| a.id != asset.id);
    d.assets.push(asset);
    for el in &mut d.pages[0].elements {
        if el.id == slot
            && let ElementContent::Image { asset, crop, .. } = &mut el.content
        {
            *asset = Some(id.clone());
            crop.zoom = 1.0;
            crop.focus_x = 0.5;
            crop.focus_y = 0.5;
        }
    }
    d
}

fn guest() -> Shopper {
    Shopper::guest(GuestId::unchecked("guest-1"))
}
fn customer() -> Shopper {
    Shopper::customer(CustomerId::unchecked("cust-1"))
}

struct Env {
    design: Arc<dyn DesignService>,
    production: Arc<dyn DesignProductionService>,
    blobs: Arc<InMemoryBlobStorage>,
}

fn env_with(renderer: Arc<dyn PdfRenderer>) -> Env {
    let blobs = Arc::new(InMemoryBlobStorage::new());
    let services = mp_design::memory::services(blobs.clone(), None, renderer);
    Env {
        design: services.designs,
        production: services.production,
        blobs,
    }
}

fn env() -> Env {
    env_with(StubPdfRenderer::shared())
}

fn snapshot_cmd(snap: &str, design: &str, order: &str, art: &str) -> CreateSnapshotCmd {
    CreateSnapshotCmd {
        snapshot_id: DesignSnapshotId::unchecked(snap),
        design_id: DesignId::unchecked(design),
        requester: customer(),
        order_id: OrderId::unchecked(order),
        line_index: 0,
        component_key: ComponentKey::main(),
        artwork_id: ArtworkId::unchecked(art),
    }
}

fn create(id: &str, owner: Shopper, name: &str, document: DesignDocument) -> CreateDesignCmd {
    CreateDesignCmd {
        id: DesignId::unchecked(id),
        owner,
        name: name.into(),
        document,
    }
}

fn save(
    id: &str,
    requester: Shopper,
    rev: i64,
    name: &str,
    document: DesignDocument,
) -> SaveDesignCmd {
    SaveDesignCmd {
        id: DesignId::unchecked(id),
        requester,
        expected_revision: rev,
        name: name.into(),
        document,
    }
}

// ── Design model & geometry ─────────────────────────────────────────────────

#[test]
fn colours_parse_normalise_and_reject_garbage() {
    assert_eq!(DesignColor::new("#ABC").unwrap().hex(), "#aabbcc");
    assert_eq!(DesignColor::new(" #1A2b3C ").unwrap().hex(), "#1a2b3c");
    assert!(DesignColor::new("red").is_err());
    assert!(DesignColor::new("#12345").is_err());
    assert_eq!(DesignColor::from_rgb(255, 0, 300).hex(), "#ff00ff");
    assert!(DesignColor::white().luminance() > 0.99);
}

#[test]
fn format_boxes_include_bleed_safe_margin_and_the_binding_strip() {
    let f = presets::format(DesignProductKind::WallCalendar);
    assert_eq!(f.bleed_box().x, -3.0);
    assert_eq!(f.bleed_box().width, 216.0);
    assert_eq!(f.safe_box().y, 10.0);
    assert_eq!(f.binding_zone().unwrap().height, 13.0);
}

#[test]
fn rotated_frames_report_correct_bounds_and_hit_testing() {
    let p = Placement::new(0.0, 0.0, 20.0, 10.0).rotated(90.0);
    let b = p.bounds();
    assert!((b.width - 10.0).abs() < 1e-9 && (b.height - 20.0).abs() < 1e-9);
    assert!(p.contains(Point::new(10.0, -4.0)));
    assert!(!p.contains(Point::new(1.0, 1.0)));
}

#[test]
fn image_placement_covers_the_frame_and_reports_effective_dpi() {
    let frame = Placement::new(0.0, 0.0, 100.0, 50.0);
    let pl = geometry::image_placement(&frame, &ImageCrop::default(), 2000, 2000);
    assert!((pl.width - 100.0).abs() < 1e-9 && (pl.height - 100.0).abs() < 1e-9);
    assert_eq!(
        geometry::effective_dpi(&frame, &ImageCrop::default(), 2000, 2000),
        508
    );
}

// ── Die-cut geometry, preflight & validation ────────────────────────────────

#[test]
fn parametric_cut_shapes_produce_closed_contours_fitting_the_trim_box() {
    let bx = DesignFormat::new(80.0, 60.0).trim_box();
    let shapes = vec![
        CutShape::Rectangle {
            corner_radius_mm: 5.0,
        },
        CutShape::Ellipse {},
        CutShape::Pill {},
        CutShape::Polygon {
            sides: 6,
            corner_radius_mm: 2.0,
        },
        CutShape::Star {
            points: 5,
            inner_ratio: 0.5,
        },
        CutShape::Heart {},
        CutShape::Arch {},
        CutShape::ScallopedBadge { scallops: 12 },
    ];
    for shape in shapes {
        let path = geometry::shape_path(&shape, bx);
        assert!(path.non_empty(), "{shape:?}");
        let b = geometry::bounds(&path).unwrap();
        assert!(b.x >= -0.6 && b.y >= -0.6, "{shape:?}: {b:?}");
        assert!(b.right() <= 80.6 && b.bottom() <= 60.6, "{shape:?}: {b:?}");
        assert!(b.width > 70.0 && b.height > 50.0, "{shape:?}: {b:?}");
        assert!(
            geometry::contains_point(&path, Point::new(40.0, 30.0)),
            "{shape:?}"
        );
    }
}

#[test]
fn preflight_checks_empty_cut_paths_disconnected_islands_sharp_corners_and_shaped_safe_area() {
    let base = blank_sticker();

    let empty_cut = with_cut_shape(&base, CutShape::auto_contour(VectorPath::default()));
    let issues = preflight::check(&empty_cut, false);
    assert!(
        issues
            .iter()
            .any(|i| i.severity == IssueSeverity::Error && i.kind == IssueKind::EmptyCutPath {})
    );

    let two_loops = VectorPath::new(vec![
        geometry::rounded_rect(Rect::new(5.0, 25.0, 25.0, 25.0), 2.0),
        geometry::rounded_rect(Rect::new(50.0, 25.0, 25.0, 25.0), 2.0),
    ]);
    let thru = with_cut_shape(&base, CutShape::auto_contour(two_loops));
    assert!(
        preflight::check(&thru, false)
            .iter()
            .any(|i| i.kind == IssueKind::DisconnectedCutIslands { count: 2 })
    );
    let mut kiss = thru.clone();
    kiss.format.cut.as_mut().unwrap().kind = CutKind::KissCut;
    assert!(
        !preflight::check(&kiss, false)
            .iter()
            .any(|i| matches!(i.kind, IssueKind::DisconnectedCutIslands { .. }))
    );

    let spiky = with_cut_shape(
        &base,
        CutShape::Star {
            points: 8,
            inner_ratio: 0.2,
        },
    );
    assert!(
        preflight::check(&spiky, false)
            .iter()
            .any(|i| matches!(i.kind, IssueKind::SharpCutCorners { .. }))
    );

    let text = |id: &str, p: Placement| {
        DesignElement::new(
            ElementId::unchecked(id),
            p,
            ElementContent::Text {
                text: "Hi".into(),
                style: TextStyle {
                    size_pt: 10.0,
                    ..TextStyle::default()
                },
            },
        )
    };
    let mut with_texts = base.clone();
    with_texts.pages[0]
        .elements
        .push(text("corner-txt", Placement::new(5.0, 5.0, 12.0, 8.0)));
    with_texts.pages[0]
        .elements
        .push(text("center-txt", Placement::new(25.0, 35.0, 30.0, 10.0)));
    let unsafe_ids: Vec<Option<String>> = preflight::check(&with_texts, false)
        .into_iter()
        .filter(|i| i.kind == IssueKind::OutsideSafeArea {})
        .map(|i| i.element_id.map(|e| e.into_inner()))
        .collect();
    assert!(unsafe_ids.contains(&Some("corner-txt".into())));
    assert!(!unsafe_ids.contains(&Some("center-txt".into())));
}

#[test]
fn validation_rejects_invalid_cut_specifications() {
    let base = blank_sticker();
    assert!(mp_design::validation::validate(base.clone()).is_ok());
    let bad = [
        CutShape::Polygon {
            sides: 2,
            corner_radius_mm: 0.0,
        },
        CutShape::Star {
            points: 5,
            inner_ratio: 1.5,
        },
        CutShape::Rectangle {
            corner_radius_mm: -2.0,
        },
        CutShape::auto_contour(VectorPath::new(vec![VectorContour {
            start: Point::new(f64::NAN, 0.0),
            segments: vec![PathSegment::LineTo {
                to: Point::new(10.0, 10.0),
            }],
        }])),
    ];
    for shape in bad {
        assert!(
            mp_design::validation::validate(with_cut_shape(&base, shape.clone())).is_err(),
            "{shape:?}"
        );
    }
}

#[test]
fn preflight_flags_empty_slots_low_resolution_unsafe_text_and_missing_bleed() {
    let f = presets::format(DesignProductKind::Flyer);
    let low = ImageAsset {
        id: AssetId::unchecked("low"),
        file_name: "low.jpg".into(),
        mime_type: "image/jpeg".into(),
        pixel_width: 400,
        pixel_height: 300,
        size_bytes: 1000,
        sha256: None,
        storage: AssetStorage::DeviceOnly {},
    };
    let el = |id: &str, p: Placement, c: ElementContent| {
        DesignElement::new(ElementId::unchecked(id), p, c)
    };
    let page = DesignPage {
        elements: vec![
            el(
                "e1",
                Placement::new(10.0, 10.0, 50.0, 40.0),
                ElementContent::image(None),
            ),
            el(
                "e2",
                Placement::new(10.0, 60.0, 120.0, 90.0),
                ElementContent::image(Some(low.id.clone())),
            ),
            el(
                "e3",
                Placement::new(1.0, 160.0, 100.0, 20.0),
                ElementContent::Text {
                    text: "Hello".into(),
                    style: TextStyle {
                        size_pt: 5.0,
                        ..TextStyle::default()
                    },
                },
            ),
            el(
                "e4",
                Placement::new(0.0, 190.0, 148.0, 20.0),
                ElementContent::Shape {
                    kind: ShapeKind::Rectangle,
                    fill: Fill::Solid {
                        color: DesignColor::black(),
                    },
                    stroke: None,
                    corner_radius_mm: 0.0,
                },
            ),
        ],
        ..DesignPage::new(PageId::unchecked("p"), PageRole::Single {})
    };
    let doc = DesignDocument {
        format_version: 1,
        product: ProductBinding::new(DesignProductKind::Flyer),
        format: f,
        page_policy: PagePolicy::new(1, 1),
        pages: vec![page],
        assets: vec![low],
    };
    let kinds: Vec<(Option<String>, IssueKind)> = preflight::check(&doc, false)
        .into_iter()
        .map(|i| (i.element_id.map(|e| e.into_inner()), i.kind))
        .collect();
    let has = |id: &str, k: IssueKind| kinds.contains(&(Some(id.to_string()), k));
    assert!(has("e1", IssueKind::EmptyPhotoSlot {}));
    assert!(
        kinds.iter().any(|(id, k)| id.as_deref() == Some("e2")
            && matches!(k, IssueKind::VeryLowResolution { .. }))
    );
    assert!(has("e3", IssueKind::OutsideSafeArea {}));
    assert!(has("e3", IssueKind::TextTooSmall { size_pt: 5.0 }));
    assert!(has("e4", IssueKind::ExtendToBleed {}));
    assert!(preflight::minimum_dpi(&doc).is_some_and(|d| d < 150));
}

#[test]
fn inset_path_shrinks_contours_inward_and_drops_collapsed_shapes() {
    let rect = geometry::shape_path(
        &CutShape::Rectangle {
            corner_radius_mm: 0.0,
        },
        Rect::new(0.0, 0.0, 80.0, 60.0),
    );
    let choked = geometry::inset_path(&rect, 0.25);
    let pts = geometry::sample_contour(&choked.contours[0], 4);
    let min_x = pts.iter().map(|p| p.x).fold(f64::INFINITY, f64::min);
    let max_x = pts.iter().map(|p| p.x).fold(f64::NEG_INFINITY, f64::max);
    let min_y = pts.iter().map(|p| p.y).fold(f64::INFINITY, f64::min);
    let max_y = pts.iter().map(|p| p.y).fold(f64::NEG_INFINITY, f64::max);
    let tiny = geometry::shape_path(
        &CutShape::Rectangle {
            corner_radius_mm: 0.0,
        },
        Rect::new(0.0, 0.0, 0.4, 0.4),
    );
    assert!((min_x - 0.25).abs() < 0.02 && (max_x - 79.75).abs() < 0.02);
    assert!((min_y - 0.25).abs() < 0.02 && (max_y - 59.75).abs() < 0.02);
    assert!(geometry::inset_path(&tiny, 0.5).is_empty());
}

#[test]
fn every_template_document_is_valid() {
    for (i, doc) in templates().into_iter().enumerate() {
        assert!(mp_design::validation::validate(doc).is_ok(), "template {i}");
    }
}

// ── DesignService ───────────────────────────────────────────────────────────

#[tokio::test]
async fn saves_with_optimistic_revisions_rejects_stale_writes_and_foreign_owners() {
    let e = env();
    let doc = bc_classic();
    let id = DesignId::unchecked("d-1");
    let created = e
        .design
        .create(create("d-1", guest(), "My card", doc.clone()))
        .await
        .unwrap();
    let saved = e
        .design
        .save(save("d-1", guest(), 1, "My card v2", doc.clone()))
        .await
        .unwrap();
    let stale = e
        .design
        .save(save("d-1", guest(), 1, "Stale", doc.clone()))
        .await;
    let foreign = e.design.get(&id, &customer()).await;
    let dup = e
        .design
        .create(create("d-1", guest(), "x", doc.clone()))
        .await;
    let bad_name = e.design.save(save("d-1", guest(), 2, "  ", doc)).await;

    assert!(created.revision == 1 && saved.revision == 2 && saved.name == "My card v2");
    assert_eq!(
        stale,
        Err(DesignError::RevisionConflict {
            id: id.clone(),
            expected: 1,
            actual: 2
        })
    );
    assert_eq!(foreign, Err(DesignError::AccessDenied { id: id.clone() }));
    assert_eq!(dup, Err(DesignError::AlreadyExists { id }));
    assert!(bad_name.is_err());
}

#[tokio::test]
async fn invalid_documents_are_rejected_with_all_errors() {
    let e = env();
    let mut broken = bc_classic();
    for p in &mut broken.pages {
        for el in &mut p.elements {
            el.opacity = 3.0;
        }
    }
    match e.design.create(create("d-x", guest(), "x", broken)).await {
        Err(DesignError::InvalidDocument { errors }) => assert!(errors.len() >= 2),
        other => panic!("{other:?}"),
    }
}

#[tokio::test]
async fn guest_designs_and_assets_transfer_submitted_designs_are_frozen_and_archived_on_delete() {
    let e = env();
    let doc = bc_classic();
    let id = DesignId::unchecked("d-2");
    let sha = Sha256::digest(b"sample-photo");
    let key = DesignAssetArea::asset_key(&sha).unwrap();
    e.blobs
        .put(
            &key,
            &MediaType::png(),
            mp_shared::blob::stream_of(&b"sample-photo"[..]),
        )
        .await
        .unwrap();
    let rec = e
        .design
        .register_asset(RegisterDesignAssetCmd {
            owner: guest(),
            file_name: NonEmptyString::unchecked("photo.png"),
            storage_key: key,
            format: FileFormat::Png,
            size: ByteSize::from_bytes(12),
            sha256: sha.clone(),
            pixel_width: 1200,
            pixel_height: 800,
        })
        .await
        .unwrap();
    e.design
        .create(create("d-2", guest(), "Calendar", doc.clone()))
        .await
        .unwrap();
    let other_check = e
        .design
        .check_assets(&customer(), std::slice::from_ref(&sha))
        .await;
    let moved = e.design.transfer_designs(&guest(), &customer()).await;
    let after_check = e
        .design
        .check_assets(&customer(), std::slice::from_ref(&sha))
        .await;
    let mine = e.design.list_by_owner(&customer()).await;
    let left = e.design.list_by_owner(&guest()).await;
    let submitted = e
        .design
        .mark_submitted(&id, &customer(), &ArtworkId::unchecked("art-9"))
        .await
        .unwrap();
    let locked = e
        .design
        .save(save("d-2", customer(), submitted.revision, "edit", doc))
        .await;
    e.design.delete(&id, &customer()).await.unwrap();
    let after_del = e.design.list_by_owner(&customer()).await;
    let prod = e.design.get_for_production(&id).await.unwrap();
    let (opened, content) = e.design.open_asset(&rec.id, &customer()).await.unwrap();

    assert!(other_check.is_empty());
    assert_eq!(moved, 1);
    assert_eq!(
        mine.iter().map(|s| s.id.clone()).collect::<Vec<_>>(),
        vec![id.clone()]
    );
    assert!(left.is_empty());
    assert_eq!(after_check.get(&sha), Some(&rec));
    assert_eq!(locked, Err(DesignError::NotEditable { id }));
    assert!(after_del.is_empty());
    assert_eq!(prod.status, DesignStatus::Archived {});
    assert_eq!(opened, rec);
    assert_eq!(
        mp_shared::blob::collect(content.body).await.unwrap(),
        b"sample-photo"
    );
    assert_eq!(
        e.design.open_asset(&rec.id, &guest()).await.err(),
        Some(DesignError::AssetNotFound {
            asset_id: rec.id.clone()
        })
    );
}

#[tokio::test]
async fn create_snapshot_rejects_pending_device_only_photos_and_freezes_uploaded_designs() {
    let e = env();
    let sha = Sha256::digest(b"hi-res-image");
    let asset_id = DesignAssetRecord::id_for_sha256(&sha);
    let local_img = ImageAsset {
        id: asset_id.clone(),
        file_name: "hero.jpg".into(),
        mime_type: "image/jpeg".into(),
        pixel_width: 3000,
        pixel_height: 2000,
        size_bytes: 1024,
        sha256: Some(sha.value().to_string()),
        storage: AssetStorage::DeviceOnly {},
    };
    let doc_local = place_image(&poster_photo(), local_img.clone());
    let key = DesignAssetArea::asset_key(&sha).unwrap();
    let uploaded = ImageAsset {
        storage: AssetStorage::Uploaded {
            storage_key: key.value().to_string(),
        },
        ..local_img
    };
    let doc_up = DesignDocument {
        assets: vec![uploaded],
        ..doc_local.clone()
    };
    let cmd = snapshot_cmd("snap-1", "d-snap", "ord-1", "art-1");

    e.design
        .create(create("d-snap", customer(), "Hero Poster", doc_local))
        .await
        .unwrap();
    let blocked = e.design.create_snapshot(cmd.clone()).await;
    e.design
        .save(save("d-snap", customer(), 1, "Hero Poster", doc_up.clone()))
        .await
        .unwrap();
    let snap = e.design.create_snapshot(cmd).await.unwrap();
    e.design
        .save(save(
            "d-snap",
            customer(),
            2,
            "Hero Poster v2",
            doc_up.clone(),
        ))
        .await
        .unwrap();
    let stored = e.design.get_snapshot(&snap.id).await.unwrap();

    assert_eq!(
        blocked,
        Err(DesignError::PendingAssetUploads {
            design_id: DesignId::unchecked("d-snap"),
            asset_ids: vec![asset_id]
        })
    );
    assert_eq!(snap.source_revision, 2);
    assert_eq!(stored.name, "Hero Poster");
    assert_eq!(stored.document, doc_up.prune_assets());
    assert_eq!(
        e.design
            .list_snapshots_by_order(&OrderId::unchecked("ord-1"))
            .await,
        vec![stored]
    );
}

#[tokio::test]
async fn events_are_published_for_submission_snapshots_and_generated_pdfs() {
    let bus = EventBus::new();
    let sub = bus.subscribe();
    let blobs = Arc::new(InMemoryBlobStorage::new());
    let s = mp_design::memory::services(blobs, Some(bus.clone()), StubPdfRenderer::shared());
    let id = DesignId::unchecked("d-ev");
    s.designs
        .create(create("d-ev", customer(), "Ev", blank_sticker()))
        .await
        .unwrap();
    s.designs
        .create_snapshot(snapshot_cmd("snap-ev", "d-ev", "ord-ev", "art-ev"))
        .await
        .unwrap();
    s.designs
        .mark_submitted(&id, &customer(), &ArtworkId::unchecked("art-ev"))
        .await
        .unwrap();
    s.production
        .generate(GenerateProductionPdfCmd::new(
            ProductionOutputId::unchecked("out-ev"),
            DesignSnapshotId::unchecked("snap-ev"),
            ProductionProfiles::mimaki_raster_link().id,
        ))
        .await
        .unwrap();
    let names: Vec<&'static str> = sub
        .drain()
        .iter()
        .map(|e| e.as_ref().event_name())
        .collect();
    assert_eq!(
        names,
        vec![
            "DesignSnapshotCreated",
            "DesignSubmitted",
            "ProductionPdfGenerated"
        ]
    );
}

// ── DesignProductionService & multi-RIP profiles ────────────────────────────

#[test]
fn recommends_press_pdf_x4_for_rectangular_prints_and_raster_link_for_die_cut_stickers() {
    assert_eq!(
        ProductionProfiles::recommend_for(&bc_classic()).id,
        ProductionProfiles::generic_press_pdf_x4().id
    );
    assert_eq!(
        ProductionProfiles::recommend_for(&blank_sticker()).id,
        ProductionProfiles::mimaki_raster_link().id
    );
}

#[tokio::test]
async fn generates_combined_and_split_print_cut_pdfs_stored_under_production() {
    let e = env();
    e.design
        .create(create(
            "d-sticker",
            customer(),
            "Logo Sticker",
            blank_sticker(),
        ))
        .await
        .unwrap();
    e.design
        .create_snapshot(snapshot_cmd(
            "snap-sticker",
            "d-sticker",
            "ord-42",
            "art-42",
        ))
        .await
        .unwrap();
    let cmd = |out: &str, profile: ProductionProfile| GenerateProductionPdfCmd {
        requested_by: Some(EmployeeId::unchecked("emp-1")),
        ..GenerateProductionPdfCmd::new(
            ProductionOutputId::unchecked(out),
            DesignSnapshotId::unchecked("snap-sticker"),
            profile.id,
        )
    };
    let rl = e
        .production
        .generate(cmd("out-rl", ProductionProfiles::mimaki_raster_link()))
        .await
        .unwrap();
    let gs = e
        .production
        .generate(cmd("out-gs", ProductionProfiles::summa_go_sign_split()))
        .await
        .unwrap();
    let (print_file, print_blob) = e
        .production
        .open_file(&gs.id, ProductionFileRole::Print)
        .await
        .unwrap();
    let (cut_file, cut_blob) = e
        .production
        .open_file(&gs.id, ProductionFileRole::Cut)
        .await
        .unwrap();
    let print_bytes = mp_shared::blob::collect(print_blob.body).await.unwrap();
    let cut_bytes = mp_shared::blob::collect(cut_blob.body).await.unwrap();
    let order_outputs = e
        .production
        .list_by_order(&OrderId::unchecked("ord-42"))
        .await;

    assert_eq!(rl.status, ProductionOutputStatus::Ready {});
    assert_eq!(
        rl.files.iter().map(|f| f.role).collect::<Vec<_>>(),
        vec![ProductionFileRole::Combined]
    );
    assert!(ProductionArea::contains(&rl.files[0].blob_key));
    assert_eq!(gs.status, ProductionOutputStatus::Ready {});
    assert_eq!(
        gs.files.iter().map(|f| f.role).collect::<Vec<_>>(),
        vec![ProductionFileRole::Print, ProductionFileRole::Cut]
    );
    assert!(print_bytes.starts_with(b"%PDF-1.4"));
    assert!(cut_bytes.starts_with(b"%PDF-1.4"));
    assert!(print_file.file_name.value().ends_with("-print.pdf"));
    assert!(cut_file.file_name.value().ends_with("-cut.pdf"));
    assert_eq!(order_outputs.len(), 2);
    assert_eq!(
        e.production
            .open_file(&rl.id, ProductionFileRole::Cut)
            .await
            .err(),
        Some(DesignError::OutputFileNotFound {
            output_id: rl.id.clone(),
            role: ProductionFileRole::Cut
        })
    );
}

struct FailingRenderer;

#[async_trait]
impl PdfRenderer for FailingRenderer {
    async fn render(&self, _: &RenderProductionPdfRequest) -> Result<Vec<RenderedPdfFile>, String> {
        Err("Ghostscript exited with code 1".into())
    }
}

struct PanickingRenderer;

#[async_trait]
impl PdfRenderer for PanickingRenderer {
    async fn render(&self, _: &RenderProductionPdfRequest) -> Result<Vec<RenderedPdfFile>, String> {
        panic!("renderer crashed")
    }
}

async fn generate_card_with(renderer: Arc<dyn PdfRenderer>) -> ProductionOutput {
    let e = env_with(renderer);
    e.design
        .create(create("d-fail", customer(), "Card", bc_classic()))
        .await
        .unwrap();
    e.design
        .create_snapshot(snapshot_cmd("snap-fail", "d-fail", "ord-fail", "art-f"))
        .await
        .unwrap();
    let out = e
        .production
        .generate(GenerateProductionPdfCmd::new(
            ProductionOutputId::unchecked("out-f"),
            DesignSnapshotId::unchecked("snap-fail"),
            ProductionProfiles::generic_press_pdf_x4().id,
        ))
        .await
        .unwrap();
    assert_eq!(e.production.get_output(&out.id).await.unwrap(), out);
    out
}

#[tokio::test]
async fn marks_output_failed_without_losing_the_record_when_the_renderer_aborts() {
    let out = generate_card_with(Arc::new(FailingRenderer)).await;
    assert_eq!(
        out.status,
        ProductionOutputStatus::Failed {
            reason: "Ghostscript exited with code 1".into()
        }
    );
    assert!(out.files.is_empty() && out.completed_at.is_some());
    let out = generate_card_with(Arc::new(PanickingRenderer)).await;
    assert_eq!(
        out.status,
        ProductionOutputStatus::Failed {
            reason: "renderer crashed".into()
        }
    );
}

struct CountingRenderer {
    calls: Mutex<Vec<bool>>,
}

#[async_trait]
impl PdfRenderer for CountingRenderer {
    async fn render(
        &self,
        req: &RenderProductionPdfRequest,
    ) -> Result<Vec<RenderedPdfFile>, String> {
        self.calls
            .lock()
            .unwrap()
            .push(req.include_white_underprint);
        StubPdfRenderer.render(req).await
    }
}

#[tokio::test]
async fn enqueue_persists_queued_without_rendering_and_process_queued_drains_jobs() {
    let renderer = Arc::new(CountingRenderer {
        calls: Mutex::new(Vec::new()),
    });
    let e = env_with(renderer.clone());
    e.design
        .create(create(
            "d-bg-q",
            customer(),
            "Queued Sticker",
            blank_sticker(),
        ))
        .await
        .unwrap();
    e.design
        .create_snapshot(snapshot_cmd("snap-bg-q", "d-bg-q", "ord-bg-q", "art-bg-q"))
        .await
        .unwrap();
    let out_id = ProductionOutputId::unchecked("out-bg-q");
    let queued = e
        .production
        .enqueue(GenerateProductionPdfCmd {
            include_white_underprint: true,
            ..GenerateProductionPdfCmd::new(
                out_id.clone(),
                DesignSnapshotId::unchecked("snap-bg-q"),
                ProductionProfiles::mimaki_raster_link().id,
            )
        })
        .await
        .unwrap();
    let calls_before = renderer.calls.lock().unwrap().len();
    let report1 = e.production.process_queued(DEFAULT_PROCESS_LIMIT).await;
    let calls_after = renderer.calls.lock().unwrap().clone();
    let report2 = e.production.process_queued(DEFAULT_PROCESS_LIMIT).await;
    let ready = e.production.get_output(&out_id).await.unwrap();

    assert!(queued.status == ProductionOutputStatus::Queued {} && queued.files.is_empty());
    assert!(queued.include_white_underprint);
    assert_eq!(calls_before, 0);
    assert_eq!(
        report1,
        ProductionDispatchReport {
            processed: 1,
            ready: 1,
            failed: 0
        }
    );
    assert_eq!(calls_after, vec![true]);
    assert_eq!(
        report2,
        ProductionDispatchReport {
            processed: 0,
            ready: 0,
            failed: 0
        }
    );
    assert!(ready.status == ProductionOutputStatus::Ready {} && ready.files.len() == 1);
    assert!(ready.completed_at.is_some());
}

#[tokio::test]
async fn unknown_snapshots_and_profiles_are_typed_errors() {
    let e = env();
    let missing = e
        .production
        .enqueue(GenerateProductionPdfCmd::new(
            ProductionOutputId::unchecked("o"),
            DesignSnapshotId::unchecked("nope"),
            ProductionProfiles::mimaki_raster_link().id,
        ))
        .await;
    assert_eq!(
        missing.err().map(|e| e.message()),
        Some("Design snapshot 'nope' not found".to_string())
    );
    e.design
        .create(create("d", customer(), "D", blank_sticker()))
        .await
        .unwrap();
    e.design
        .create_snapshot(snapshot_cmd("s", "d", "o", "a"))
        .await
        .unwrap();
    let bad_profile = e
        .production
        .generate(GenerateProductionPdfCmd::new(
            ProductionOutputId::unchecked("o"),
            DesignSnapshotId::unchecked("s"),
            ProductionProfileId::unchecked("no-such-profile"),
        ))
        .await;
    assert_eq!(
        bad_profile.err().map(|e| e.message()),
        Some("Production profile 'no-such-profile' not found".to_string())
    );
    assert_eq!(
        e.production
            .recommend_profile(&DesignSnapshotId::unchecked("s"))
            .await
            .unwrap()
            .id,
        ProductionProfiles::mimaki_raster_link().id
    );
}

#[tokio::test]
async fn dispatcher_drains_the_queue_in_the_background() {
    let e = env();
    e.design
        .create(create("d", customer(), "D", blank_sticker()))
        .await
        .unwrap();
    e.design
        .create_snapshot(snapshot_cmd("s", "d", "o", "a"))
        .await
        .unwrap();
    let out_id = ProductionOutputId::unchecked("out-d");
    e.production
        .enqueue(GenerateProductionPdfCmd::new(
            out_id.clone(),
            DesignSnapshotId::unchecked("s"),
            ProductionProfiles::summa_go_sign_split().id,
        ))
        .await
        .unwrap();
    let handle = tokio::spawn(
        ProductionPdfDispatcher::new(e.production.clone())
            .with_interval(std::time::Duration::from_millis(10))
            .run(),
    );
    let mut ready = None;
    for _ in 0..200 {
        let o = e.production.get_output(&out_id).await.unwrap();
        if o.status == (ProductionOutputStatus::Ready {}) {
            ready = Some(o);
            break;
        }
        tokio::time::sleep(std::time::Duration::from_millis(10)).await;
    }
    handle.abort();
    assert_eq!(ready.expect("dispatcher rendered the job").files.len(), 2);
}

/// The stub renderer is byte-identical to the Scala `StubPdfRenderer`: the golden `ProductionFile`s produced by the
/// Scala scenario for snapshot `dsnap-59` (one uploaded photo) carry the exact size and SHA-256 of its PDFs.
#[tokio::test]
async fn stub_pdfs_are_byte_identical_to_the_scala_stub() {
    let snapshot: DesignSnapshot = serde_json::from_value(
        mp_shared::testing::read_fixture("design/DesignSnapshot.json")[0].clone(),
    )
    .unwrap();
    let asset: DesignAssetRecord = serde_json::from_value(
        mp_shared::testing::read_fixture("design/DesignAssetRecord.json")[0].clone(),
    )
    .unwrap();
    let files: Vec<ProductionFile> = serde_json::from_value(mp_shared::testing::read_fixture(
        "design/ProductionFile.json",
    ))
    .unwrap();
    for (profile, expected) in [
        (ProductionProfiles::mimaki_raster_link(), &files[0..1]),
        (ProductionProfiles::summa_go_sign_split(), &files[1..3]),
    ] {
        let req = RenderProductionPdfRequest {
            snapshot: snapshot.clone(),
            profile,
            assets: [(asset.id.clone(), asset.clone())].into_iter().collect(),
            include_white_underprint: false,
        };
        let rendered = StubPdfRenderer.render(&req).await.unwrap();
        assert_eq!(rendered.len(), expected.len());
        for (r, f) in rendered.iter().zip(expected) {
            assert_eq!(r.role, f.role);
            assert_eq!(r.file_name, f.file_name);
            assert_eq!(
                r.bytes.len() as i64,
                f.size.to_bytes(),
                "{}",
                String::from_utf8_lossy(&r.bytes)
            );
            assert_eq!(Sha256::digest(&r.bytes), f.sha256);
        }
    }
}

// ── DesignCodecs ────────────────────────────────────────────────────────────

#[test]
fn every_template_document_round_trips_losslessly() {
    for doc in templates() {
        let json = codecs::encode_document(&doc);
        assert_eq!(codecs::decode_document(&json), Ok(doc));
    }
}

#[test]
fn projects_with_owners_statuses_and_assets_round_trip() {
    let asset = ImageAsset {
        id: AssetId::unchecked("sha-abc"),
        file_name: "photo.jpg".into(),
        mime_type: "image/jpeg".into(),
        pixel_width: 4000,
        pixel_height: 3000,
        size_bytes: 2_000_000,
        sha256: Some("abc".into()),
        storage: AssetStorage::Uploaded {
            storage_key: "designs/sha-abc".into(),
        },
    };
    let now: Instant = DateTime::parse_from_rfc3339("2026-11-24T10:00:00Z")
        .unwrap()
        .with_timezone(&Utc);
    let project = DesignProject {
        id: DesignId::unchecked("design-1"),
        name: "Poster".into(),
        owner: customer(),
        document: place_image(&poster_photo(), asset),
        revision: 7,
        status: DesignStatus::Submitted {
            artwork_id: ArtworkId::unchecked("art-1"),
            submitted_at: now,
        },
        created_at: now,
        updated_at: now,
    };
    assert_eq!(
        codecs::decode_project(&codecs::encode_project(&project)),
        Ok(project)
    );
}

#[test]
fn production_profiles_and_outputs_round_trip_losslessly() {
    for p in ProductionProfiles::all() {
        let json = serde_json::to_string(&p).unwrap();
        assert_eq!(serde_json::from_str::<ProductionProfile>(&json).unwrap(), p);
    }
}

#[test]
fn missing_defaulted_fields_decode() {
    let doc = bc_classic();
    let json = codecs::encode_document(&doc)
        .replace(",\"locked\":false", "")
        .replace(",\"opacity\":1.0", "");
    assert!(!json.contains("\"locked\""));
    assert_eq!(codecs::decode_document(&json), Ok(doc));
}

#[test]
fn invalid_colours_broken_documents_and_future_versions_are_rejected() {
    let json = codecs::encode_document(&bc_bold());
    assert!(json.contains("#4f46e5"));
    assert!(codecs::decode_document(&json.replace("#4f46e5", "purple")).is_err());
    assert!(codecs::decode_document(r#"{"formatVersion":1}"#).is_err());
    let v2 = json.replacen("\"formatVersion\":1", "\"formatVersion\":2", 1);
    assert_eq!(
        codecs::decode_document(&v2),
        Err("Unsupported format version 2".to_string())
    );
}

#[test]
fn die_cut_documents_with_cached_cubic_contours_round_trip_losslessly() {
    let base = blank_sticker();
    let path = geometry::shape_path(&CutShape::Heart {}, base.format.trim_box());
    let mut doc = base.clone();
    doc.format.cut = Some(CutSpec {
        kind: CutKind::KissCut,
        shape: CutShape::AutoContour {
            source: ContourSource::WholePage {},
            offset_mm: 3.0,
            smoothing_mm: 0.25,
            bridge_gaps_mm: 2.0,
            include_holes: false,
            cached_path: path,
        },
        border_fill: BorderFill::Solid {
            color: DesignColor::white(),
        },
        backing_padding_mm: 5.0,
    });
    assert_eq!(
        codecs::decode_document(&codecs::encode_document(&doc)),
        Ok(doc)
    );
}

struct StuckRenderer;

#[async_trait]
impl PdfRenderer for StuckRenderer {
    async fn render(&self, _: &RenderProductionPdfRequest) -> Result<Vec<RenderedPdfFile>, String> {
        futures::future::pending().await
    }
}

#[tokio::test]
async fn dispatcher_requeues_jobs_left_generating_by_a_crash() {
    let e = env_with(Arc::new(StuckRenderer));
    e.design
        .create(create("d", customer(), "D", blank_sticker()))
        .await
        .unwrap();
    e.design
        .create_snapshot(snapshot_cmd("s", "d", "o", "a"))
        .await
        .unwrap();
    let out_id = ProductionOutputId::unchecked("out-stuck");
    let production = e.production.clone();
    let cmd = GenerateProductionPdfCmd::new(
        out_id.clone(),
        DesignSnapshotId::unchecked("s"),
        ProductionProfiles::mimaki_raster_link().id,
    );
    // A generation that never finishes, then "crashes" (the task is dropped) while `Generating`.
    let stuck = tokio::spawn(async move { production.generate(cmd).await });
    for _ in 0..100 {
        if e.production.get_output(&out_id).await.is_ok() {
            break;
        }
        tokio::time::sleep(std::time::Duration::from_millis(5)).await;
    }
    stuck.abort();
    assert_eq!(
        e.production.get_output(&out_id).await.unwrap().status,
        ProductionOutputStatus::Generating {}
    );
    let dispatcher = ProductionPdfDispatcher::new(e.production.clone());
    assert_eq!(dispatcher.recover_once().await, 0); // not stale yet (10 minutes)
    tokio::time::sleep(std::time::Duration::from_millis(5)).await;
    let eager = dispatcher.with_stale_after(std::time::Duration::from_millis(1));
    assert_eq!(eager.recover_once().await, 1);
    assert_eq!(
        e.production.get_output(&out_id).await.unwrap().status,
        ProductionOutputStatus::Queued {}
    );
}
