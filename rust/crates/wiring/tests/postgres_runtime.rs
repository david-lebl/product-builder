//! `PostgresAdapters` / `PostgresRuntime` / `DemoSeeder` on a real PostgreSQL (Testcontainers or
//! `TEST_DATABASE_URL`). Port of the service-level parts of Scala `PostgresRuntimeSpec` and `ProdRuntimeSpec`;
//! the facade-level scenario lives in `postgres_facades.rs`.

use std::sync::Arc;

use mp_demo_data::{sample_artworks, sample_company_registry, sample_identity};
use mp_platform_db::Database;
use mp_shared::{BlobStorage, InMemoryBlobStorage};
use mp_wiring::*;
use pretty_assertions::assert_eq;

async fn fresh() -> Database {
    mp_platform_db::testing::fresh_database(PostgresRuntime::migration_sets()).await
}

fn params(blobs: Arc<dyn BlobStorage>) -> PostgresParams {
    PostgresParams::new(blobs, sample_company_registry::registry())
}

#[tokio::test]
async fn demo_seeding_fills_an_empty_database_once_and_everything_survives_a_rebuild() {
    let db = fresh().await;
    let blobs: Arc<dyn BlobStorage> = Arc::new(InMemoryBlobStorage::new());

    let first = PostgresRuntime::services(db.clone(), params(blobs.clone())).await;
    DemoSeeder::seed_if_empty(&first.db, &*first.identity, &*first.blobs)
        .await
        .unwrap();
    assert_eq!(
        first
            .orders
            .list_orders(&mp_ordering::OrderFilter::default())
            .await
            .len(),
        4
    );
    assert_eq!(first.catalog.get_catalog().await.categories.len(), 15);
    for (key, _, _) in sample_artworks::files() {
        assert!(blobs.stat(&key).await.unwrap().is_some());
    }
    // restart-safe ids come from platform.id_sequence (starts at 10000)
    assert!(first.id_sequence.next().await >= 10000);

    // A rebuilt runtime over the same database: seeding is a no-op, the data is there.
    let wiped: Arc<dyn BlobStorage> = Arc::new(InMemoryBlobStorage::new());
    let second = PostgresRuntime::services(db.clone(), params(wiped.clone())).await;
    assert_eq!(
        PostgresRuntime::seed_catalog_and_pricing_if_empty(&second.db).await,
        (false, false)
    );
    assert!(!CustomerDevSeeder::seed_if_empty(&second.db).await);
    assert!(!OrderingDevSeeder::seed_if_empty(&second.db).await);
    // artwork rows are not re-seeded, but a wiped blob store heals
    assert!(
        !ArtworkDevSeeder::seed_if_empty(&second.db, &*wiped)
            .await
            .unwrap()
    );
    for (key, _, _) in sample_artworks::files() {
        assert!(wiped.stat(&key).await.unwrap().is_some());
    }
    assert_eq!(
        sample_identity::register_demo_credentials(&*second.identity).await,
        0
    );
    assert_eq!(
        second
            .customers
            .list_customers(&mp_customers::CustomerFilter::default())
            .await
            .len(),
        mp_demo_data::sample_customers::all().len()
    );
    let admin = sample_identity::admin_employee_principal();
    second
        .identity
        .login_with_password(&admin.email, &sample_identity::demo_employee_password())
        .await
        .expect("seeded staff login survives the rebuild");
    for s in sample_artworks::submissions() {
        second
            .artwork
            .get_by_id(&s.id)
            .await
            .expect("seeded artwork");
    }

    // Notifications are only enqueued (Background dispatch) and survive the rebuild.
    let order = mp_shared::OrderId::unchecked("ord-seed-0901");
    second
        .orders
        .accept_order(
            &order,
            &mp_shared::EmployeeId::unchecked("emp-1"),
            None,
            None,
        )
        .await
        .unwrap();
    let pending = second.notifications.list_for_order(&order).await;
    assert_eq!(pending.len(), 1);
    assert_eq!(pending[0].status, mp_notifications::DeliveryStatus::Pending);
    let third = PostgresRuntime::services(db.clone(), params(wiped)).await;
    let report = third.notifications.dispatch_due().await;
    assert_eq!((report.sent, report.failed), (1, 0));

    assert!((third.readiness())().await.is_ok());
}

#[tokio::test]
async fn production_bootstrap_seeds_only_catalog_and_pricing() {
    let db = fresh().await;
    let svc =
        PostgresRuntime::services(db.clone(), params(Arc::new(InMemoryBlobStorage::new()))).await;
    assert_eq!(
        PostgresRuntime::seed_catalog_and_pricing_if_empty(&svc.db).await,
        (true, true)
    );
    assert_eq!(
        PostgresRuntime::seed_catalog_and_pricing_if_empty(&svc.db).await,
        (false, false)
    );
    assert_eq!(svc.catalog.get_catalog().await.categories.len(), 15);
    assert!(
        svc.orders
            .list_orders(&mp_ordering::OrderFilter::default())
            .await
            .is_empty()
    );
    assert!(
        svc.customers
            .list_customers(&mp_customers::CustomerFilter::default())
            .await
            .is_empty()
    );
    // No demo staff / customer logins in a production database.
    let admin = sample_identity::admin_employee_principal();
    assert!(
        svc.identity
            .login_with_password(&admin.email, &sample_identity::demo_employee_password())
            .await
            .is_err()
    );
    assert!(
        svc.identity
            .login_with_password(
                &mp_shared::EmailAddress::unchecked("jan@printshoppro.cz"),
                &sample_identity::demo_customer_password()
            )
            .await
            .is_err()
    );
}

#[tokio::test]
async fn init_connects_and_migrates() {
    let cfg = mp_platform_db::testing::fresh_database_config().await;
    let svc = PostgresRuntime::init(&cfg, params(Arc::new(InMemoryBlobStorage::new())))
        .await
        .expect("init");
    assert!((svc.readiness())().await.is_ok());
    PostgresRuntime::seed_catalog_and_pricing_if_empty(&svc.db).await;
    assert_eq!(svc.catalog.get_catalog().await.categories.len(), 15);
}
