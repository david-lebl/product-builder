//! Replays the HTTP transcripts recorded against the Scala zio-http server (`rust/fixtures/http/**`) that exercise
//! the kernel's building blocks — malformed bodies / paths, routing misses, the size limit, rate limiting — through
//! a router assembled from `mp_api_kernel::server`, and compares status, headers and body.

use std::sync::Arc;

use axum::Router;
use axum::body::Body;
use axum::response::Response;
use axum::routing::{get, post, put};
use http::{Request, StatusCode};
use http_body_util::BodyExt;
use mp_api_kernel::server::*;
use mp_artwork::{PartNumber, UploadId};
use mp_shared::testing::read_fixture;
use mp_shared::{Currency, CustomerTier, EmailAddress, OrderId};
use pretty_assertions::assert_eq;
use serde::Deserialize;
use serde_json::{Value, json};
use tower::ServiceExt;

mp_shared::string_id! { pub AssetId }
mp_shared::string_id! { pub ProductionOutputId }
mp_shared::named_enum! { pub enum ProductionFileRole { Combined, Print, Cut } }

struct PartNo;
impl SegmentCodec for PartNo {
    type Output = PartNumber;
    fn decode(raw: &str) -> Result<PartNumber, String> {
        PartNumber::parse(raw)
    }
}

#[allow(dead_code)]
#[derive(Deserialize)]
struct QuoteRequest {
    cmd: Value,
}

#[allow(dead_code)]
#[derive(Deserialize)]
struct LoginRequest {
    email: EmailAddress,
    password: String,
}

#[allow(dead_code)]
#[derive(Deserialize)]
enum AdvanceTarget {
    InProduction {},
    ReadyForDispatch {},
    Dispatched {},
    Completed {},
}

#[allow(dead_code)]
#[derive(Deserialize)]
struct AdvanceRequest {
    target: AdvanceTarget,
}

#[allow(dead_code)]
#[derive(Deserialize)]
struct TierRequest {
    tier: CustomerTier,
}

#[allow(dead_code)]
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct BankAccount {
    iban: String,
    account_holder: String,
}

async fn ok() -> Response {
    json_response(StatusCode::OK, &json!({"ok": true}))
}

fn router() -> Router {
    let sessions = Arc::new(RateLimiter::new(RateLimit {
        per_client_max_requests: 1,
        trust_proxy_headers: true,
        ..RateLimit::GUEST_SESSIONS
    }));
    let storefront = Router::new()
        .route("/catalog", get(ok))
        .route(
            "/builder/quote",
            post(|JsonBody(_): JsonBody<QuoteRequest>| ok()),
        )
        .route(
            "/me/orders/{orderId}",
            get(|Seg(_): Seg<Parsed<OrderId>>, Bearer(_): Bearer| ok()),
        )
        .route(
            "/currency/rate/{from}/{to}",
            get(|Segs((_, _)): Segs<(Parsed<Currency>, Parsed<Currency>)>| ok()),
        )
        .route(
            "/uploads/{uploadId}/parts/{part}",
            put(
                |Segs((_, _)): Segs<(Parsed<UploadId>, PartNo)>, body: Body| async move {
                    let _ = read_body(body).await;
                    ok().await
                },
            ),
        )
        .route(
            "/designs/assets/{assetId}",
            get(|PlainSeg(_): PlainSeg<Parsed<AssetId>>| ok()),
        )
        .route("/session", post(ok).layer(sessions.layer()));
    let admin = Router::new()
        .route(
            "/auth/login",
            post(|JsonBody(_): JsonBody<LoginRequest>| ok()),
        )
        .route(
            "/orders/{orderId}/advance",
            post(|Seg(_): Seg<Parsed<OrderId>>, JsonBody(_): JsonBody<AdvanceRequest>| ok()),
        )
        .route(
            "/customers/{customerId}/tier",
            post(|JsonBody(_): JsonBody<TierRequest>| ok()),
        )
        .route(
            "/settings/bank-accounts/{currency}",
            put(|Seg(_): Seg<Parsed<Currency>>, JsonBody(_): JsonBody<BankAccount>| ok()),
        )
        .route(
            "/production-outputs/{outputId}/files/{role}",
            get(
                |PlainSegs((_, _)): PlainSegs<(
                    Parsed<ProductionOutputId>,
                    Parsed<ProductionFileRole>,
                )>| ok(),
            ),
        );
    let app = Router::new()
        .nest("/api/v1/storefront", storefront)
        .nest("/api/v1/admin", admin);
    api_fallbacks(app).layer(request_body_limit(4096 + 1024 * 1024))
}

/// The JSON text the exporter's client sent: `{"k": v, "k2": [a, b]}` (Python-style separators).
fn spaced_json(v: &Value) -> String {
    match v {
        Value::Object(m) => format!(
            "{{{}}}",
            m.iter()
                .map(|(k, v)| format!("{}: {}", Value::String(k.clone()), spaced_json(v)))
                .collect::<Vec<_>>()
                .join(", ")
        ),
        Value::Array(a) => format!(
            "[{}]",
            a.iter().map(spaced_json).collect::<Vec<_>>().join(", ")
        ),
        other => other.to_string(),
    }
}

async fn replay(file: &str) {
    replay_on(router(), file).await;
}

async fn replay_on(app: Router, file: &str) {
    let t = read_fixture(file);
    let response = send(app, &t).await;
    check(file, &t, response).await;
}

async fn send(app: Router, t: &Value) -> Response {
    let mut builder = Request::builder()
        .method(t["method"].as_str().unwrap())
        .uri(t["path"].as_str().unwrap());
    for (k, v) in t["requestHeaders"].as_object().unwrap() {
        let value = if k == "Authorization" {
            "Bearer sess-token-1"
        } else {
            v.as_str().unwrap()
        };
        builder = builder.header(k.as_str(), value);
    }
    let body: Vec<u8> = if let Some(bytes) = t.get("requestBodyBytes") {
        vec![b'%'; bytes["length"].as_u64().unwrap() as usize]
    } else {
        match &t["requestBody"] {
            Value::Null => Vec::new(),
            Value::String(s) => s.as_bytes().to_vec(),
            other => spaced_json(other).into_bytes(),
        }
    };
    if !body.is_empty() || !t["requestBody"].is_null() {
        builder = builder.header("content-length", body.len());
    }
    app.oneshot(builder.body(Body::from(body)).unwrap())
        .await
        .unwrap()
}

async fn check(file: &str, t: &Value, response: Response) {
    let status = response.status().as_u16();
    let headers = response.headers().clone();
    let bytes = response.into_body().collect().await.unwrap().to_bytes();
    assert_eq!(
        status as u64,
        t["status"].as_u64().unwrap(),
        "{file}: status"
    );
    let expected_headers = t["responseHeaders"].as_object().unwrap();
    for name in ["content-type", "retry-after"] {
        assert_eq!(
            headers.get(name).map(|v| v.to_str().unwrap().to_string()),
            expected_headers
                .get(name)
                .map(|v| v.as_str().unwrap().to_string()),
            "{file}: header {name}"
        );
    }
    if let Some(len) = expected_headers.get("content-length") {
        assert_eq!(
            bytes.len().to_string(),
            len.as_str().unwrap(),
            "{file}: content-length"
        );
    }
    match &t["responseBody"] {
        Value::Null => assert!(bytes.is_empty(), "{file}: expected an empty body"),
        expected => {
            let actual: Value = serde_json::from_slice(&bytes).unwrap();
            assert_eq!(&actual, expected, "{file}: body");
        }
    }
}

#[tokio::test]
async fn malformed_json_bodies() {
    for file in [
        "http/storefront/185-POST-builder_quote.json",
        "http/storefront/186-POST-builder_quote.json",
        "http/backoffice/165-POST-auth_login.json",
        "http/backoffice/166-POST-auth_login.json",
        "http/backoffice/167-POST-customers_cust-print-shop-pro_tier.json",
        "http/backoffice/168-POST-orders_ord-seed-0901_advance.json",
        "http/backoffice/169-POST-orders_ord-seed-0901_advance.json",
        "http/backoffice/171-PUT-settings_bank-accounts_EUR.json",
        "http/backoffice/172-POST-auth_login.json",
        "http/backoffice/173-POST-auth_login.json",
    ] {
        replay(file).await;
    }
}

#[tokio::test]
async fn malformed_path_segments() {
    for file in [
        "http/storefront/187-GET-me_orders_~20.json",
        "http/storefront/188-GET-currency_rate_CZK_XYZ.json",
        "http/storefront/189-PUT-uploads_upl_0123456789abcdef0123456789abcdef_parts_first.json",
        "http/storefront/190-PUT-uploads_not-an-upload-id_parts_0.json",
        "http/storefront/191-GET-designs_assets_~20.json",
        "http/backoffice/174-GET-production-outputs_out-1_files_NoSuchRole.json",
    ] {
        replay(file).await;
    }
}

#[tokio::test]
async fn routing_misses_and_size_limit() {
    for file in [
        "http/storefront/192-GET-no-such-route.json",
        "http/storefront/193-DELETE-catalog.json",
        "http/storefront/194-PUT-uploads_upl_0123456789abcdef0123456789abcdef_parts_0.json",
    ] {
        replay(file).await;
    }
}

#[tokio::test]
async fn rate_limited_guest_sessions() {
    let app = router();
    // 200 succeeds (its body is a facade result, not checked here), 201 is the 429
    let first = send(
        app.clone(),
        &read_fixture("http/storefront/200-POST-session.json"),
    )
    .await;
    assert_eq!(first.status(), StatusCode::OK);
    replay_on(app.clone(), "http/storefront/201-POST-session.json").await;
    // another client still passes (per-client budget)
    let other = Request::post("/api/v1/storefront/session")
        .header("X-Real-IP", "10.0.0.2")
        .body(Body::empty())
        .unwrap();
    assert_eq!(app.oneshot(other).await.unwrap().status(), StatusCode::OK);
}

#[tokio::test]
async fn json_body_over_the_limit_without_content_length_is_413() {
    let app = Router::new()
        .route("/x", post(|JsonBody(_): JsonBody<Value>| ok()))
        .layer(request_body_limit(8));
    let stream = futures::stream::iter(vec![Ok::<_, std::io::Error>(bytes::Bytes::from_static(
        b"{\"a\": \"0123456789\"}",
    ))]);
    let req = Request::post("/x")
        .header("content-type", "application/json")
        .body(Body::from_stream(stream))
        .unwrap();
    let res = app.oneshot(req).await.unwrap();
    assert_eq!(res.status(), StatusCode::PAYLOAD_TOO_LARGE);
    assert!(
        res.into_body()
            .collect()
            .await
            .unwrap()
            .to_bytes()
            .is_empty()
    );
}

#[tokio::test]
async fn error_envelope_and_no_content_responses() {
    let t = read_fixture("http/storefront/195-GET-order-link.json");
    let error = t["responseBody"]["error"].clone();
    let failure = ApiFailure::of(error, "This order link is not valid");
    let app = Router::new()
        .route(
            "/api/v1/storefront/order-link",
            get(move || async move { failure.clone() }),
        )
        .route("/none", post(|| async { no_content() }));
    replay_on(app.clone(), "http/storefront/195-GET-order-link.json").await;

    let res = app
        .oneshot(Request::post("/none").body(Body::empty()).unwrap())
        .await
        .unwrap();
    assert_eq!(res.status(), StatusCode::NO_CONTENT);
    assert_eq!(res.headers()["content-type"], "application/json");
    // (axum adds `content-length: 0`; hyper never writes it on a 204, so the wire matches the transcripts)
    assert!(
        res.into_body()
            .collect()
            .await
            .unwrap()
            .to_bytes()
            .is_empty()
    );
}

#[test]
fn bearer_tokens() {
    assert_eq!(bearer_token(Some("Bearer abc")).unwrap().value(), "abc");
    assert_eq!(
        bearer_token(Some("  bearer   abc  ")).unwrap().value(),
        "abc"
    );
    assert_eq!(bearer_token(Some("BEARER abc")).unwrap().value(), "abc");
    assert!(bearer_token(Some("Bearer ")).is_none());
    assert!(bearer_token(Some("Bearer")).is_none());
    assert!(bearer_token(Some("Basic abc")).is_none());
    assert!(bearer_token(Some("Bearerabc")).is_none());
    assert!(bearer_token(None).is_none());
}

#[tokio::test]
async fn downloads_stream_with_length_and_headers() {
    use mp_shared::{BlobContent, BlobInfo, BlobKey, ByteSize, MediaType};
    let t =
        read_fixture("http/storefront/155-GET-designs_assets_img-3220fc7838ccdab0a3a21b5d.json");
    let content = BlobContent {
        info: BlobInfo {
            key: BlobKey::unchecked("designs/assets/x"),
            content_type: MediaType::png(),
            size: ByteSize::bytes(69),
        },
        body: mp_shared::blob::stream_of_chunks(vec![
            bytes::Bytes::from(vec![1u8; 60]),
            bytes::Bytes::from(vec![2u8; 9]),
        ]),
    };
    let res = download(
        content,
        &[
            ("Content-Disposition", "inline; filename=\"logo.png\""),
            ("X-Content-Type-Options", "nosniff"),
            (
                "Content-Security-Policy",
                "default-src 'none'; style-src 'unsafe-inline'; img-src data:; sandbox",
            ),
            ("Cache-Control", "private, max-age=3600"),
        ],
    );
    let expected = t["responseHeaders"].as_object().unwrap();
    assert_eq!(res.status(), StatusCode::OK);
    for (name, value) in expected {
        assert_eq!(
            res.headers().get(name.as_str()).unwrap().to_str().unwrap(),
            value.as_str().unwrap(),
            "{name}"
        );
    }
    assert_eq!(
        res.into_body().collect().await.unwrap().to_bytes().len(),
        69
    );
}

#[tokio::test]
async fn consuming_body_drains_after_a_failure() {
    let (tx, rx) = futures::channel::mpsc::unbounded::<Result<bytes::Bytes, std::io::Error>>();
    for _ in 0..4 {
        tx.unbounded_send(Ok(bytes::Bytes::from(vec![0u8; 10])))
            .unwrap();
    }
    drop(tx);
    let seen = Arc::new(std::sync::atomic::AtomicUsize::new(0));
    let counter = seen.clone();
    let body = Body::from_stream(futures::StreamExt::inspect(rx, move |_| {
        counter.fetch_add(1, std::sync::atomic::Ordering::SeqCst);
    }));
    let result: Result<(), &str> = consuming_body(
        body,
        mp_shared::ByteSize::bytes(15),
        |mut stream| async move {
            let first = futures::StreamExt::next(&mut stream)
                .await
                .unwrap()
                .unwrap();
            assert_eq!(first.len(), 10);
            Err("refused")
        },
    )
    .await;
    assert_eq!(result, Err("refused"));
    // 1 read by f, then up to 15 bytes drained: 2 more chunks; the 4th stays unread
    assert_eq!(seen.load(std::sync::atomic::Ordering::SeqCst), 3);
}

#[derive(Debug, Clone, serde::Serialize)]
#[serde(rename_all_fields = "camelCase")]
enum DemoError {
    OrderFailure { error: DemoOrderError },
}

#[derive(Debug, Clone, serde::Serialize)]
enum DemoOrderError {
    OrderLinkNotFound {},
}

impl ApiErrorMessage for DemoError {
    fn api_message(&self) -> String {
        "This order link is not valid".to_string()
    }
}

async fn facade_call() -> Result<Value, DemoError> {
    Err(DemoError::OrderFailure {
        error: DemoOrderError::OrderLinkNotFound {},
    })
}

/// A handler using `?` on a facade result, answering the transcript's envelope and status.
#[tokio::test]
async fn question_mark_on_facade_errors() {
    async fn handler(Bearer(_): Bearer) -> Result<axum::Json<Value>, ApiFailure<DemoError>> {
        let v = facade_call().await?;
        Ok(axum::Json(v))
    }
    let app = Router::new().route("/api/v1/storefront/order-link", get(handler));
    replay_on(app, "http/storefront/195-GET-order-link.json").await;
}
