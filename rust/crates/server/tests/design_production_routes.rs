//! Port of `apps/server/core` `DesignProductionRoutesSpec`: Design Studio session sync, private photo asset uploads,
//! checkout snapshot freezing, auto-generated default manufacturing PDFs, multi-RIP backoffice generation
//! (RasterLink & Summa GoSign Split) and strict customer vs backoffice download isolation — over HTTP.

mod common;

use common::*;
use mp_artwork::ArtworkStoragePolicy;
use mp_design::{
    AssetStorage, DesignAssetRecord, DesignElement, DesignProductKind, ElementContent, ElementId,
    ImageAsset, Placement, ProductionDispatchReport,
};
use mp_server::http::Throttles;
use mp_shared::Sha256;
use pretty_assertions::assert_eq;
use serde_json::{Value, json};

/// Minimal valid 1x1 PNG (sniffed as PNG).
const SAMPLE_PNG: [u8; 69] = [
    0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x00, 0x00, 0x00, 0x0d, 0x49, 0x48, 0x44, 0x52,
    0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01, 0x08, 0x02, 0x00, 0x00, 0x00, 0x90, 0x77, 0x53,
    0xde, 0x00, 0x00, 0x00, 0x0c, 0x49, 0x44, 0x41, 0x54, 0x08, 0xd7, 0x63, 0xf8, 0xcf, 0xc0, 0x00,
    0x00, 0x03, 0x01, 0x01, 0x00, 0x18, 0xdd, 0x8d, 0xb0, 0x00, 0x00, 0x00, 0x00, 0x49, 0x45, 0x4e,
    0x44, 0xae, 0x42, 0x60, 0x82,
];

async fn upload_one_part(
    base: &str,
    token: &str,
    purpose: &str,
    file_name: &str,
    bytes: &[u8],
) -> String {
    let begun = begin(base, token, bytes.len(), file_name, purpose).await;
    assert_eq!(begun.status, 201, "{}", begun.text());
    let id = begun.json()["uploadId"].as_str().unwrap().to_string();
    let put = put_bytes(
        base,
        &format!("/api/v1/storefront/uploads/{id}/parts/0"),
        bytes.to_vec(),
        Some(token),
    )
    .await;
    assert_eq!(put.status, 200, "{}", put.text());
    id
}

#[tokio::test]
async fn full_lifecycle_guest_design_dedup_transfer_checkout_pdf_multi_rip_and_isolation() {
    let (base, rt) = serve(Throttles::off(), ArtworkStoragePolicy::default()).await;
    let sha = Sha256::digest(&SAMPLE_PNG);
    let asset_id = DesignAssetRecord::id_for_sha256(&sha);
    let sticker = mp_design::presets::blank(DesignProductKind::Sticker, None);
    let img_local = ImageAsset {
        id: asset_id.clone(),
        file_name: "logo.png".to_string(),
        mime_type: "image/png".to_string(),
        pixel_width: 1000,
        pixel_height: 1000,
        size_bytes: SAMPLE_PNG.len() as i64,
        sha256: Some(sha.value().to_string()),
        storage: AssetStorage::DeviceOnly {},
    };
    let mut doc_local = sticker.clone();
    doc_local.assets.push(img_local.clone());
    doc_local.pages[0].elements.push(DesignElement::new(
        ElementId::unchecked("el-1"),
        Placement::new(10.0, 10.0, 60.0, 60.0),
        ElementContent::image(Some(asset_id.clone())),
    ));
    let design_id = "design-e2e-sticker";

    // 1. Guest session, design, photo uploaded as a DesignAsset staged upload, dedup check.
    let guest = guest_session(&base).await;
    let create = post_json(
        &base,
        "/api/v1/storefront/designs",
        &json!({"id": design_id, "name": "Die-Cut Logo Sticker", "document": doc_local}),
        Some(&guest),
    )
    .await;
    let created = create.json();
    let asset_upload = upload_one_part(&base, &guest, "DesignAsset", "logo.png", &SAMPLE_PNG).await;
    let reg = post_json(
        &base,
        "/api/v1/storefront/designs/assets",
        &json!({"uploadId": asset_upload, "pixelWidth": 1000, "pixelHeight": 1000}),
        Some(&guest),
    )
    .await;
    let asset_rec = reg.json();
    let dedup = post_json(
        &base,
        "/api/v1/storefront/designs/assets/check",
        &json!({"sha256s": [sha.value()]}),
        Some(&guest),
    )
    .await;
    let storage_key = asset_rec["storageKey"].as_str().unwrap().to_string();
    // The public blob endpoint refuses private designs/assets/* keys.
    let public_asset = get(
        &base,
        &mp_api_kernel::BlobPaths::download(&mp_shared::BlobKey::unchecked(&storage_key)),
        None,
    )
    .await;

    // 2. The guest signs in: design and photo move to the customer.
    let login = post_json(
        &base,
        "/api/v1/storefront/auth/login",
        &json!({"email": "jan@printshoppro.cz", "password": "demo1234"}),
        Some(&guest),
    )
    .await;
    let cust = login.json()["session"]["session"]["token"]
        .as_str()
        .unwrap()
        .to_string();
    let list = get(&base, "/api/v1/storefront/designs", Some(&cust)).await;
    let asset_path = format!(
        "/api/v1/storefront/designs/assets/{}",
        asset_rec["id"].as_str().unwrap()
    );
    let authed_asset = get(&base, &asset_path, Some(&cust)).await;
    let unauthed_asset = get(&base, &asset_path, None).await;

    // 3. The Design Studio preview as draft artwork (the saved design still has a DeviceOnly photo).
    let proof_upload =
        upload_one_part(&base, &cust, "Original", "sticker-preview.png", &SAMPLE_PNG).await;
    let draft_res = post_json(
        &base,
        "/api/v1/storefront/artwork/drafts",
        &json!({
            "componentKey": "main",
            "expectedTrimSize": {"width": "80", "height": "80"},
            "payload": {
                "file": {"original": proof_upload},
                "resolutionDpi": 300,
                "bleedMm": 2,
                "colorSpace": "RGB",
                "pageCount": 1,
                "designId": design_id,
            },
        }),
        Some(&cust),
    )
    .await;
    let draft_art = draft_res.json();
    let catalog = get(&base, "/api/v1/storefront/catalog", None).await.json();
    let sticker_cat = &catalog["categories"]["cat-stickers"];
    let preset = &sticker_cat["presets"][0];
    let quick_item = json!({
        "cmd": {
            "configurationId": "cfg-e2e-stk",
            "categoryId": "cat-stickers",
            "components": preset["components"],
            "specs": preset["defaultSpecs"],
        },
        "currency": "CZK",
        "speed": "Standard",
        "copies": 1,
        "artworkIds": {"main": draft_art["id"]},
    });
    let source = json!({"QuickSingleLine": {"item": quick_item}});
    let opts = post_json(
        &base,
        "/api/v1/storefront/checkout/options",
        &json!({"source": source, "currency": "CZK"}),
        Some(&cust),
    )
    .await
    .json();
    let pickup_id = opts["deliveryOptions"]
        .as_array()
        .unwrap()
        .iter()
        .find(|o| o["isPickup"] == true)
        .unwrap()["id"]
        .clone();
    let checkout_cmd = json!({
        "source": source,
        "customer": {
            "segment": "Business",
            "fullName": "Jan Novak",
            "email": "jan@printshoppro.cz",
        },
        "billingAddress": {"street": "Main 1", "city": "Prague", "postalCode": "11000", "countryCode": "CZ"},
        "deliveryChoice": {"ShopPickup": {"locationId": pickup_id}},
        "paymentMethod": "BankTransferQR",
    });
    // Checkout must fail with 409 PendingAssetUploads while the saved design still has a DeviceOnly photo.
    let blocked = post_json(
        &base,
        "/api/v1/storefront/checkout",
        &checkout_cmd,
        Some(&cust),
    )
    .await;

    // Saved with the uploaded photo: checkout succeeds and queues the default RasterLink PDF.
    let mut doc_uploaded = doc_local.clone();
    doc_uploaded.assets = vec![ImageAsset {
        storage: AssetStorage::Uploaded {
            storage_key: storage_key.clone(),
        },
        ..img_local.clone()
    }];
    let save = put_json(
        &base,
        &format!("/api/v1/storefront/designs/{design_id}"),
        &json!({
            "expectedRevision": created["revision"].as_i64().unwrap() + 1,
            "name": "Die-Cut Logo Sticker",
            "document": doc_uploaded,
        }),
        Some(&cust),
    )
    .await;
    assert_eq!(save.status, 200, "{}", save.text());
    let ok_checkout = post_json(
        &base,
        "/api/v1/storefront/checkout",
        &checkout_cmd,
        Some(&cust),
    )
    .await;
    assert_eq!(ok_checkout.status, 200, "{}", ok_checkout.text());
    let order_id = ok_checkout.json()["order"]["id"]
        .as_str()
        .unwrap()
        .to_string();

    // 4. Staff: snapshot and the queued RasterLink output.
    let staff_login = post_json(
        &base,
        "/api/v1/admin/auth/login",
        &json!({"email": "admin@printshop.cz", "password": "staff1234"}),
        None,
    )
    .await;
    let staff = staff_login.json()["session"]["token"]
        .as_str()
        .unwrap()
        .to_string();
    let profiles = get(&base, "/api/v1/admin/production-profiles", Some(&staff))
        .await
        .json();
    let snaps = get(
        &base,
        &format!("/api/v1/admin/orders/{order_id}/design-snapshots"),
        Some(&staff),
    )
    .await
    .json();
    let outputs_path = format!("/api/v1/admin/orders/{order_id}/production-outputs");
    let initial_outs = get(&base, &outputs_path, Some(&staff)).await.json();
    // The background PDF worker's job, run here explicitly (no background loops in this server).
    let report = rt
        .production
        .process_queued(mp_design::DEFAULT_PROCESS_LIMIT)
        .await;
    let ready_outs = get(&base, &outputs_path, Some(&staff)).await.json();
    let auto_out = &ready_outs[0];

    // 5. Customers and public blob URLs cannot download manufacturing PDFs.
    let public_pdf = get(
        &base,
        &mp_api_kernel::BlobPaths::download(&mp_shared::BlobKey::unchecked(
            auto_out["files"][0]["blobKey"].as_str().unwrap(),
        )),
        None,
    )
    .await;
    let combined = format!(
        "/api/v1/admin/production-outputs/{}/files/Combined",
        auto_out["id"].as_str().unwrap()
    );
    let cust_admin = get(&base, &combined, Some(&cust)).await;
    let anon_admin = get(&base, &combined, None).await;

    // 6. Staff regenerates for Summa GoSign (split print + cut) and downloads both PDFs.
    let gs_gen = post_json(
        &base,
        &outputs_path,
        &json!({"snapshotId": snaps[0]["id"], "profileId": "rip-gosign-split"}),
        Some(&staff),
    )
    .await;
    let gs_out = gs_gen.json();
    let file = |role: &str| {
        format!(
            "/api/v1/admin/production-outputs/{}/files/{role}",
            gs_out["id"].as_str().unwrap()
        )
    };
    let gs_print = get(&base, &file("Print"), Some(&staff)).await;
    let gs_cut = get(&base, &file("Cut"), Some(&staff)).await;

    assert!(create.status == 200 && reg.status == 200 && dedup.status == 200);
    let dedup_ids: Vec<Value> = dedup.json()["assets"]
        .as_array()
        .unwrap()
        .iter()
        .map(|a| a["id"].clone())
        .collect();
    assert_eq!(dedup_ids, vec![asset_rec["id"].clone()]);
    assert_eq!(public_asset.status, 404);
    assert!(login.status == 200 && list.status == 200 && list.text().contains(design_id));
    assert!(authed_asset.status == 200 && authed_asset.body == SAMPLE_PNG);
    assert_eq!(unauthed_asset.status, 401);
    assert_eq!(draft_res.status, 200, "{}", draft_res.text());
    assert_eq!(
        draft_art["source"],
        json!({"DesignStudio": {"designId": design_id}})
    );
    assert!(
        blocked.status == 409 && blocked.text().contains("PendingAssetUploads"),
        "{}",
        blocked.text()
    );
    let providers: Vec<&str> = profiles
        .as_array()
        .unwrap()
        .iter()
        .map(|p| p["ripProvider"].as_str().unwrap())
        .collect();
    assert!(
        providers.contains(&"RasterLink") && providers.contains(&"GoSign"),
        "{providers:?}"
    );
    assert_eq!(snaps.as_array().unwrap().len(), 1);
    assert_eq!(snaps[0]["designId"], design_id);
    assert_eq!(initial_outs.as_array().unwrap().len(), 1);
    assert_eq!(initial_outs[0]["ripProvider"], "RasterLink");
    assert_eq!(initial_outs[0]["status"], json!({"Queued": {}}));
    assert_eq!(initial_outs[0]["files"], json!([]));
    assert_eq!(
        report,
        ProductionDispatchReport {
            processed: 1,
            ready: 1,
            failed: 0
        }
    );
    assert_eq!(ready_outs.as_array().unwrap().len(), 1);
    assert_eq!(auto_out["ripProvider"], "RasterLink");
    assert_eq!(auto_out["status"], json!({"Ready": {}}));
    assert!(!auto_out["files"].as_array().unwrap().is_empty());
    // Strict customer isolation
    assert_eq!(public_pdf.status, 404);
    assert_eq!(cust_admin.status, 403);
    assert_eq!(anon_admin.status, 401);
    // Backoffice GoSign split download
    assert_eq!(gs_gen.status, 200, "{}", gs_gen.text());
    let roles: Vec<&Value> = gs_out["files"]
        .as_array()
        .unwrap()
        .iter()
        .map(|f| &f["role"])
        .collect();
    assert_eq!(roles, vec![&json!("Print"), &json!("Cut")]);
    assert!(gs_print.status == 200 && gs_print.body.starts_with(b"%PDF-1.4"));
    assert!(gs_cut.status == 200 && gs_cut.body.starts_with(b"%PDF-1.4"));
    assert_eq!(gs_print.header("content-type"), Some("application/pdf"));
    assert!(
        gs_cut
            .header("content-disposition")
            .unwrap()
            .contains("attachment")
    );
}
