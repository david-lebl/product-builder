//! Replays the recorded Scala exchanges the server itself answers: every `rust/fixtures/http/system/*` transcript
//! (`/healthz`, `/readyz`, `/openapi.json`, `/docs`, public blob downloads and their refusals), the CORS preflights
//! (`storefront/178`, `storefront/179`, `backoffice/162`) and the CORS headers of a plain cross-origin request
//! (`storefront/180`). Status, the recorded response headers and the body must match.

mod common;

use std::path::PathBuf;

use base64::Engine;
use common::*;
use mp_artwork::ArtworkStoragePolicy;
use mp_server::http::Throttles;
use mp_shared::blob::stream_of;
use mp_shared::{BlobKey, MediaType, Sha256};
use pretty_assertions::assert_eq;
use serde_json::Value;

fn fixtures() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../fixtures/http")
}

fn load(rel: &str) -> Value {
    let path = fixtures().join(rel);
    serde_json::from_str(&std::fs::read_to_string(&path).unwrap())
        .unwrap_or_else(|e| panic!("{}: {e}", path.display()))
}

/// The scenario's 9015-byte PDF (`ScenarioFiles`).
fn scenario_pdf() -> Vec<u8> {
    format!("%PDF-1.7\n{}\n%%EOF", "x".repeat(9000)).into_bytes()
}

/// A served showcase runtime whose blob store holds the objects the transcripts download (and the private ones
/// they must not).
async fn server() -> String {
    let (base, rt) = serve(Throttles::off(), ArtworkStoragePolicy::default()).await;
    let svg =
        load("system/006-GET-api_v1_blobs_artwork_art-34_r1-upl_62218652a6a04391af411cc1a.json");
    let svg = base64::engine::general_purpose::STANDARD
        .decode(svg["responseBodyBytes"]["base64"].as_str().unwrap())
        .unwrap();
    let objects: [(&str, &str, Vec<u8>); 4] = [
        (
            "artwork/art-34/r1-upl_54ff453046c94626b12c77d89f3ce174",
            "application/pdf",
            scenario_pdf(),
        ),
        (
            "artwork/art-34/r1-upl_62218652a6a04391af411cc1a81c8eee",
            "image/svg+xml",
            svg,
        ),
        (
            "designs/assets/3220fc7838ccdab0a3a21b5d8498275c7abe6930abbb059e9fdb4939bba8c2fd",
            "image/png",
            b"png".to_vec(),
        ),
        (
            "production/ord-57/pout-61/print.pdf",
            "application/pdf",
            scenario_pdf(),
        ),
    ];
    for (key, content_type, bytes) in objects {
        rt.blobs
            .put(
                &BlobKey::unchecked(key),
                &MediaType::unchecked(content_type),
                stream_of(bytes),
            )
            .await
            .unwrap();
    }
    drop(rt); // the router holds its own references to the services
    base
}

async fn replay(base: &str, exchange: &Value) -> Reply {
    let method =
        reqwest::Method::from_bytes(exchange["method"].as_str().unwrap().as_bytes()).unwrap();
    let mut req = client().request(
        method,
        format!("{base}{}", exchange["path"].as_str().unwrap()),
    );
    for (k, v) in exchange["requestHeaders"].as_object().unwrap() {
        req = req.header(k, v.as_str().unwrap());
    }
    send(req).await
}

fn check(name: &str, exchange: &Value, actual: &Reply) {
    assert_eq!(
        actual.status,
        exchange["status"].as_u64().unwrap() as u16,
        "{name}: status"
    );
    let expected_headers = exchange["responseHeaders"].as_object().unwrap();
    for (k, v) in expected_headers {
        assert_eq!(actual.header(k), v.as_str(), "{name}: header {k}");
    }
    for k in actual.headers.keys() {
        let ignorable = ["date", "content-length", "allow"].contains(&k.as_str());
        assert!(
            ignorable || expected_headers.contains_key(k),
            "{name}: unexpected header {k}: {:?}",
            actual.header(k)
        );
    }
    assert!(
        actual.header("allow").is_none(),
        "{name}: axum's allow header"
    );
    if let Some(bytes) = exchange.get("responseBodyBytes") {
        assert_eq!(
            actual.body.len() as u64,
            bytes["length"].as_u64().unwrap(),
            "{name}: length"
        );
        assert_eq!(
            Sha256::digest(&actual.body).value(),
            bytes["sha256"].as_str().unwrap(),
            "{name}: sha256"
        );
        return;
    }
    match &exchange["responseBody"] {
        Value::Null => assert!(actual.body.is_empty(), "{name}: body {}", actual.text()),
        Value::String(text) if text.starts_with("<the generated OpenAPI document") => {
            let snapshot: Value = serde_json::from_str(
                &std::fs::read_to_string(fixtures().join("openapi.json")).unwrap(),
            )
            .unwrap();
            assert_eq!(actual.json(), snapshot, "{name}: OpenAPI document");
        }
        Value::String(text) => assert_eq!(&actual.text(), text, "{name}: text body"),
        json => assert_eq!(&actual.json(), json, "{name}: JSON body"),
    }
}

#[tokio::test]
async fn system_transcripts_replay_exactly() {
    let base = server().await;
    let mut files: Vec<_> = std::fs::read_dir(fixtures().join("system"))
        .unwrap()
        .map(|e| e.unwrap().file_name().into_string().unwrap())
        .collect();
    files.sort();
    assert_eq!(files.len(), 11);
    for name in files {
        let exchange = load(&format!("system/{name}"));
        let actual = replay(&base, &exchange).await;
        check(&name, &exchange, &actual);
    }
}

#[tokio::test]
async fn cors_preflights_and_cross_origin_headers_replay_exactly() {
    let base = server().await;
    for rel in [
        "storefront/178-OPTIONS-builder_quote.json",
        "storefront/179-OPTIONS-order-link.json",
        "backoffice/162-OPTIONS-orders_search.json",
    ] {
        let exchange = load(rel);
        let actual = replay(&base, &exchange).await;
        check(rel, &exchange, &actual);
    }
    // A plain cross-origin GET: the CORS headers (+ expose-headers) on the route's answer.
    let exchange = load("storefront/180-GET-catalog.json");
    let actual = replay(&base, &exchange).await;
    assert_eq!(actual.status, 200);
    for (k, v) in exchange["responseHeaders"].as_object().unwrap() {
        if k != "content-length" {
            assert_eq!(actual.header(k), v.as_str(), "180: header {k}");
        }
    }
}

#[tokio::test]
async fn cors_refuses_what_zio_http_refuses() {
    let base = server().await;
    let options = |headers: &[(&str, &str)]| {
        let mut req = client().request(
            reqwest::Method::OPTIONS,
            format!("{base}/api/v1/storefront/catalog"),
        );
        for (k, v) in headers {
            req = req.header(*k, *v);
        }
        send(req)
    };
    // No Origin / no Access-Control-Request-Method: not a preflight → 404.
    assert_eq!(options(&[]).await.status, 404);
    assert_eq!(
        options(&[("Origin", "http://localhost:3000")]).await.status,
        404
    );
    // Requested headers outside the allowed list (or in another spelling) are left out.
    let r = options(&[
        ("Origin", "http://localhost:3000"),
        ("Access-Control-Request-Method", "GET"),
        (
            "Access-Control-Request-Headers",
            "authorization, X-Custom, AUTHORIZATION, x-order-key",
        ),
    ])
    .await;
    assert_eq!(r.status, 204);
    assert_eq!(
        r.header("access-control-allow-headers"),
        Some("authorization, x-order-key")
    );
    // A known path with an unsupported method: a routing miss (empty 404, no `allow`, no CORS headers).
    let miss = send(
        client()
            .delete(format!("{base}/api/v1/storefront/catalog"))
            .header("Origin", "http://localhost:3000"),
    )
    .await;
    assert_eq!(miss.status, 404);
    assert!(miss.body.is_empty());
    assert_eq!(miss.header("allow"), None);
    assert_eq!(miss.header("access-control-allow-origin"), None);
    // No Origin on a plain request: no CORS headers.
    let plain = get(&base, "/healthz", None).await;
    assert_eq!(plain.header("access-control-allow-origin"), None);
}

#[tokio::test]
async fn a_specific_cors_origin_is_echoed_and_others_are_refused() {
    use mp_server::http::{self, HttpConfig};
    let rt = mp_wiring::SampleShowcaseRuntime::make_default().await;
    let policy = ArtworkStoragePolicy::default();
    let cfg = HttpConfig {
        host: "127.0.0.1".to_string(),
        port: 0,
        cors_origin: "https://shop.example.com".to_string(),
    };
    let routes = http::routes(
        rt.storefront.clone(),
        rt.backoffice.clone(),
        rt.blobs.clone(),
        "memory",
        mp_wiring::always_ready(),
        &Throttles::off(),
        &policy,
    );
    let app = http::app(routes, &cfg, &policy);
    let (listener, addr) = http::bind(&cfg).await.unwrap();
    tokio::spawn(async move { axum::serve(listener, app).await });
    let base = format!("http://{addr}");
    let preflight = |origin: &'static str| {
        send(
            client()
                .request(
                    reqwest::Method::OPTIONS,
                    format!("{base}/api/v1/storefront/catalog"),
                )
                .header("Origin", origin)
                .header("Access-Control-Request-Method", "GET"),
        )
    };
    let ok = preflight("https://shop.example.com").await;
    let other = preflight("https://evil.example.com").await;
    assert_eq!(ok.status, 204);
    assert_eq!(
        ok.header("access-control-allow-origin"),
        Some("https://shop.example.com")
    );
    assert_eq!(other.status, 404);
    let plain = send(
        client()
            .get(format!("{base}/healthz"))
            .header("Origin", "https://evil.example.com"),
    )
    .await;
    assert_eq!(plain.status, 200);
    assert_eq!(plain.header("access-control-allow-origin"), None);
}

#[tokio::test]
async fn readyz_answers_503_when_the_runtime_is_not_ready() {
    use futures::FutureExt;
    use mp_server::http::{self, HttpConfig};
    let rt = mp_wiring::SampleShowcaseRuntime::make_default().await;
    let policy = ArtworkStoragePolicy::default();
    let cfg = HttpConfig {
        host: "127.0.0.1".to_string(),
        port: 0,
        ..HttpConfig::default()
    };
    let routes = http::routes(
        rt.storefront.clone(),
        rt.backoffice.clone(),
        rt.blobs.clone(),
        "postgres",
        std::sync::Arc::new(|| async { Err("database unavailable: down".to_string()) }.boxed()),
        &Throttles::off(),
        &policy,
    );
    let app = http::app(routes, &cfg, &policy);
    let (listener, addr) = http::bind(&cfg).await.unwrap();
    tokio::spawn(async move { axum::serve(listener, app).await });
    let r = get(&format!("http://{addr}"), "/readyz", None).await;
    assert_eq!(r.status, 503);
    assert_eq!(
        r.json(),
        serde_json::json!({"status": "unavailable", "storage": "postgres", "version": "1.0.0"})
    );
}

/// The binary: `dev-memory` on port 0 prints its address, serves, and exits cleanly on SIGTERM.
#[test]
fn the_binary_prints_its_address_serves_and_stops_on_sigterm() {
    use std::io::{BufRead, BufReader};
    use std::process::{Command, Stdio};
    let mut child = Command::new(env!("CARGO_BIN_EXE_mp-server"))
        .args([
            "dev-memory",
            "--host",
            "127.0.0.1",
            "--port",
            "0",
            "--no-throttle",
        ])
        .env("COMPANY_REGISTRY", "sample")
        .env_remove("PORT")
        .env_remove("HOST")
        .stdout(Stdio::piped())
        .stderr(Stdio::null())
        .spawn()
        .expect("spawn mp-server");
    let mut line = String::new();
    BufReader::new(child.stdout.take().unwrap())
        .read_line(&mut line)
        .unwrap();
    let url = line
        .trim()
        .strip_prefix("Listening on ")
        .unwrap_or_else(|| panic!("unexpected first line {line:?}"))
        .to_string();
    assert!(
        url.starts_with("http://127.0.0.1:") && !url.ends_with(":0"),
        "{url}"
    );
    let runtime = tokio::runtime::Runtime::new().unwrap();
    let health = runtime.block_on(get(&url, "/healthz", None));
    assert_eq!(health.status, 200);
    assert_eq!(
        health.json(),
        serde_json::json!({"status": "ok", "storage": "memory", "version": "1.0.0"})
    );
    let killed = Command::new("kill")
        .args(["-TERM", &child.id().to_string()])
        .status()
        .unwrap();
    assert!(killed.success());
    let status = child.wait().unwrap();
    assert!(status.success(), "exit status {status:?}");
}
