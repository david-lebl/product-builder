//! Port of Scala `PostgresRuntimeSpec` ("Phase 3 — facades on PostgreSQL": seeded, exercised, and rebuilt from
//! scratch against the same database) and the facade checks of `ProdRuntimeSpec`.

mod common;

use std::sync::Arc;

use common::*;
use mp_artwork::{FileUpload, UploadPurpose};
use mp_demo_data::{sample_company_registry, sample_delivery_catalog, sample_identity};
use mp_identity::SessionSubject;
use mp_notifications::{DeliveryStatus, NotificationChannel, NotificationKind};
use mp_ordering::{
    DeliveryOptionChoice, OrderCustomerSnapshot, OrderFilter, OrderStatus, PaymentMethod,
};
use mp_platform_blob::LocalFileBlobStorage;
use mp_shared::{
    BlobStorage, Currency, CustomerSegment, Dimension2D, Language, ManufacturingSpeed,
};
use mp_storefront::{ArtworkUploadPayload, CheckoutSource, QuickOrderItem, SubmitCheckoutCmd};
use mp_wiring::{DemoSeeder, PostgresParams, PostgresRuntime, PostgresServices};
use pretty_assertions::assert_eq;
use rust_decimal::Decimal;

const PDF: &[u8] = b"%PDF-1.7\n%%EOF";

async fn runtime(cfg: &mp_platform_db::DbConfig, blob_dir: &std::path::Path) -> PostgresServices {
    let blobs: Arc<dyn BlobStorage> = Arc::new(LocalFileBlobStorage::new(blob_dir));
    PostgresRuntime::init(
        cfg,
        PostgresParams::new(blobs, sample_company_registry::registry()),
    )
    .await
    .expect("init")
}

#[tokio::test]
async fn seeded_database_serves_the_facades_and_all_state_survives_a_full_runtime_rebuild() {
    let cfg = mp_platform_db::testing::fresh_database_config().await;
    let blob_dir = tempfile::tempdir().unwrap();
    let admin_email = sample_identity::admin_employee_principal().email;
    let staff_pass = sample_identity::demo_employee_password();

    // First run
    let (order_id, history, artwork_key, seeded_orders, guest_session) = {
        let rt = runtime(&cfg, blob_dir.path()).await;
        let sf = &*rt.storefront;
        let bo = &rt.backoffice;
        DemoSeeder::seed_if_empty(&rt.db, &*rt.identity, &*rt.blobs)
            .await
            .unwrap();
        let admin = bo.login_staff(&admin_email, &staff_pass).await.unwrap();
        let tok = admin.session.token.clone();
        let seeded = bo.list_orders(&tok, &OrderFilter::default()).await.unwrap();
        let cat = sf.get_catalog().await;
        let cmd = preset_cmd(&cat, &mp_seed::ids::business_cards(), None, "cfg-pg");
        sf.configure_and_quote(
            &cmd,
            Currency::CZK,
            ManufacturingSpeed::Standard,
            None,
            None,
            Language::En,
        )
        .await
        .unwrap();
        let guest = sf.start_session().await;
        let upload = stage(sf, guest.token(), PDF, UploadPurpose::Original, "front.pdf")
            .await
            .unwrap();
        let draft = sf
            .upload_draft_artwork(
                guest.token(),
                &cmd.components.first().key,
                Dimension2D::unchecked_mm(90, 50),
                Some(2),
                ArtworkUploadPayload::new(FileUpload::new(upload)),
            )
            .await
            .unwrap();
        let confirm = sf
            .submit_checkout(
                guest.token(),
                SubmitCheckoutCmd {
                    source: CheckoutSource::QuickSingleLine {
                        item: QuickOrderItem::new(cmd, Currency::CZK),
                    },
                    customer: OrderCustomerSnapshot::new(
                        None,
                        CustomerSegment::Individual,
                        nes("Tereza Persistent"),
                        email("tereza@example.cz"),
                    ),
                    billing_address: addr("Spálená 12", "Praha", "11000", "CZ"),
                    delivery_choice: DeliveryOptionChoice::ShopPickup {
                        location_id: sample_delivery_catalog::shop_prague_id(),
                    },
                    payment_method: PaymentMethod::BankTransferQR,
                    promo_code: None,
                    customer_note: None,
                },
            )
            .await
            .unwrap();
        let order_id = confirm.order.id.clone();
        bo.accept_order(&tok, &order_id, None).await.unwrap();
        bo.advance_order_stage(&tok, &order_id, OrderStatus::InProduction {}, None)
            .await
            .unwrap();
        let noted = bo
            .add_order_internal_note(&tok, &order_id, nes("persist me"))
            .await
            .unwrap();
        (
            order_id,
            noted.status_history,
            draft.latest_revision.file.original.key.clone(),
            seeded.len(),
            guest.token().clone(),
        )
    };

    // Second run over the same database & blob directory (simulated restart)
    let rt = runtime(&cfg, blob_dir.path()).await;
    DemoSeeder::seed_if_empty(&rt.db, &*rt.identity, &*rt.blobs)
        .await
        .unwrap(); // must be a no-op now
    let admin = rt
        .backoffice
        .login_staff(&admin_email, &staff_pass)
        .await
        .unwrap();
    let tok = admin.session.token.clone();
    let order = rt.backoffice.get_order(&tok, &order_id).await.unwrap();
    let total = rt
        .backoffice
        .list_orders(&tok, &OrderFilter::default())
        .await
        .unwrap()
        .len();
    let guest = rt.storefront.current_session(&guest_session).await.unwrap();
    let due = rt.notifications.dispatch_due().await;
    let mails = rt.notifications.list_for_order(&order_id).await;
    let stored = std::fs::read(blob_dir.path().join(artwork_key.value())).unwrap();

    assert_eq!(seeded_orders, 4);
    assert_eq!(order.status, OrderStatus::InProduction {});
    assert_eq!(order.status_history, history);
    assert!(
        order
            .internal_notes
            .iter()
            .any(|n| n.text.value() == "persist me")
    );
    assert_eq!(total, 5);
    // guest sessions survive restarts
    assert!(matches!(
        guest.session.subject,
        SessionSubject::Guest { .. }
    ));
    assert_eq!(stored, PDF);
    // restart-safe ids come from platform.id_sequence (starts at 10000)
    assert!(
        order_id
            .value()
            .strip_prefix("ord-")
            .and_then(|n| n.parse::<i64>().ok())
            .is_some_and(|n| n >= 10000),
        "{order_id}"
    );
    // Customer notifications queued before the restart survive in PostgreSQL and dispatch after the rebuild
    assert_eq!((due.sent, due.failed), (2, 0));
    let kinds: std::collections::BTreeSet<_> = mails.iter().map(|n| n.kind).collect();
    assert_eq!(
        kinds,
        [
            NotificationKind::OrderReceived,
            NotificationKind::OrderAccepted
        ]
        .into_iter()
        .collect()
    );
    assert!(
        mails
            .iter()
            .all(|n| n.channel == NotificationChannel::Email && n.status == DeliveryStatus::Sent)
    );
}

#[tokio::test]
async fn production_bootstrap_serves_quotes_without_demo_users_or_staff_credentials() {
    let cfg = mp_platform_db::testing::fresh_database_config().await;
    let blob_dir = tempfile::tempdir().unwrap();
    let rt = runtime(&cfg, blob_dir.path()).await;
    PostgresRuntime::seed_catalog_and_pricing_if_empty(&rt.db).await;
    let app = rt.to_app_runtime();
    let cat = app.storefront.get_catalog().await;
    let cmd = preset_cmd(&cat, &mp_seed::ids::business_cards(), None, "cfg-prod");
    let quote = app
        .storefront
        .configure_and_quote(
            &cmd,
            Currency::CZK,
            ManufacturingSpeed::Standard,
            None,
            None,
            Language::En,
        )
        .await
        .unwrap();
    let demo_staff = app
        .backoffice
        .login_staff(&email("admin@printshop.cz"), &nes("staff1234"))
        .await;
    let guest = app.storefront.start_session().await;
    let demo_cust = app
        .storefront
        .login_with_password(
            guest.token(),
            &email("jan@printshoppro.cz"),
            &nes("demo1234"),
        )
        .await;

    assert!(!cat.categories.is_empty());
    assert!(quote.pricing.effective_quote.net_total.value() > Decimal::ZERO);
    assert!(demo_staff.is_err());
    assert!(demo_cust.is_err());
    assert_eq!(app.storage_label, "postgres");
    assert!((app.readiness)().await.is_ok());
}
