//! The runtimes the binary builds from configuration, and the server lifecycle (`AppServer.start` / graceful stop):
//! the production runtime bootstraps catalog & pricing only (Scala `ProdRuntimeSpec`), the dev Postgres runtime seeds
//! the demo data once, the memory runtime serves the demo logins.

mod common;

use common::*;
use mp_artwork::ArtworkStoragePolicy;
use mp_server::app::{self, AppServer};
use mp_server::{
    BlobConfig, CompanyRegistryMode, DevPostgresConfig, HttpConfig, MemoryConfig, ProdConfig,
    Throttles,
};
use pretty_assertions::assert_eq;
use serde_json::json;

fn local() -> HttpConfig {
    HttpConfig {
        host: "127.0.0.1".to_string(),
        port: 0,
        ..HttpConfig::default()
    }
}

async fn staff_login(base: &str) -> u16 {
    post_json(
        base,
        "/api/v1/admin/auth/login",
        &json!({"email": "admin@printshop.cz", "password": "staff1234"}),
        None,
    )
    .await
    .status
}

#[tokio::test]
async fn memory_runtime_serves_demo_logins_and_stops_gracefully() {
    let cfg = MemoryConfig {
        company_registry: CompanyRegistryMode::Sample,
        ..MemoryConfig::default()
    };
    let rt = app::memory_runtime(&cfg).await.unwrap();
    let server = AppServer::start(
        rt,
        &local(),
        ArtworkStoragePolicy::default(),
        Throttles::standard(),
    )
    .await
    .unwrap();
    let base = server.base_url();
    assert_eq!(
        get(&base, "/readyz", None).await.json()["storage"],
        "memory"
    );
    assert_eq!(staff_login(&base).await, 200);
    server.stop().await.unwrap();
    assert!(
        reqwest::get(format!("{base}/healthz")).await.is_err(),
        "still listening"
    );
}

#[tokio::test]
async fn prod_runtime_bootstraps_catalog_and_pricing_only() {
    let blobs = tempfile::tempdir().unwrap();
    let cfg = ProdConfig {
        db: mp_platform_db::testing::fresh_database_config().await,
        ..ProdConfig::from_env(&mp_platform_config::env_of([
            ("DATABASE_URL", "postgresql://unused:5432/x"),
            ("BLOB_DIR", blobs.path().to_str().unwrap()),
        ]))
        .unwrap()
    };
    assert_eq!(cfg.blobs, BlobConfig::file(blobs.path()));
    let rt = app::prod_runtime(&cfg).await.unwrap();
    let server = AppServer::start(
        rt,
        &local(),
        ArtworkStoragePolicy::default(),
        Throttles::standard(),
    )
    .await
    .unwrap();
    let base = server.base_url();
    let ready = get(&base, "/readyz", None).await;
    let catalog = get(&base, "/api/v1/storefront/catalog", None).await;
    assert_eq!(ready.status, 200);
    assert_eq!(ready.json()["storage"], "postgres");
    assert!(
        catalog.json()["categories"]
            .as_object()
            .unwrap()
            .contains_key("cat-business-cards")
    );
    // no demo staff, customers or orders
    assert_eq!(staff_login(&base).await, 401);
    server.stop().await.unwrap();
}

#[tokio::test]
async fn dev_postgres_runtime_seeds_demo_data_once_and_survives_a_restart() {
    let blobs = tempfile::tempdir().unwrap();
    let cfg = DevPostgresConfig {
        db: mp_platform_db::testing::fresh_database_config().await,
        blobs: BlobConfig::file(blobs.path()),
        company_registry: CompanyRegistryMode::Sample,
        ..DevPostgresConfig::default()
    };
    for _boot in 0..2 {
        let rt = app::dev_postgres_runtime(&cfg).await.unwrap();
        let server = AppServer::start(
            rt,
            &local(),
            ArtworkStoragePolicy::default(),
            Throttles::off(),
        )
        .await
        .unwrap();
        let base = server.base_url();
        let login = post_json(
            &base,
            "/api/v1/admin/auth/login",
            &json!({"email": "admin@printshop.cz", "password": "staff1234"}),
            None,
        )
        .await;
        assert_eq!(login.status, 200, "{}", login.text());
        let token = login.json()["session"]["token"]
            .as_str()
            .unwrap()
            .to_string();
        let orders = post_json(
            &base,
            "/api/v1/admin/orders/search",
            &json!({}),
            Some(&token),
        )
        .await;
        assert_eq!(
            orders.json().as_array().unwrap().len(),
            4,
            "the 4 demo orders, seeded once"
        );
        server.stop().await.unwrap();
    }
}
