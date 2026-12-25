//! Shared helpers of the HTTP specs: a fresh in-memory showcase runtime behind the full server router on a free
//! port (Scala `ApiHttpServer.start(ApiHttpServer.routes(…))`, no background loops), and a small client.

#![allow(dead_code)]

use std::collections::BTreeMap;

use mp_artwork::ArtworkStoragePolicy;
use mp_server::http::{self, HttpConfig, Throttles};
use mp_wiring::{SampleShowcaseRuntime, ShowcaseOptions, ShowcaseRuntime};
use serde_json::Value;

/// Serves `rt` (storage label `memory`, always ready) on `127.0.0.1:0`; returns the base URL. The server lives until
/// the test's runtime shuts down.
pub async fn serve_runtime(
    rt: &ShowcaseRuntime,
    throttles: Throttles,
    policy: &ArtworkStoragePolicy,
) -> String {
    let cfg = HttpConfig {
        host: "127.0.0.1".to_string(),
        port: 0,
        ..HttpConfig::default()
    };
    let routes = http::routes(
        rt.storefront.clone(),
        rt.backoffice.clone(),
        rt.blobs.clone(),
        "memory",
        mp_wiring::always_ready(),
        &throttles,
        policy,
    );
    let app = http::app(routes, &cfg, policy);
    let (listener, addr) = http::bind(&cfg).await.expect("bind");
    tokio::spawn(async move { axum::serve(listener, app).await });
    format!("http://{addr}")
}

/// A fresh showcase runtime (demo data seeded) with `policy`, served.
pub async fn serve(
    throttles: Throttles,
    policy: ArtworkStoragePolicy,
) -> (String, ShowcaseRuntime) {
    let rt = SampleShowcaseRuntime::make(ShowcaseOptions {
        storage_policy: policy.clone(),
        ..ShowcaseOptions::default()
    })
    .await;
    let base = serve_runtime(&rt, throttles, &policy).await;
    (base, rt)
}

#[derive(Debug)]
pub struct Reply {
    pub status: u16,
    pub body: Vec<u8>,
    pub headers: BTreeMap<String, String>,
}

impl Reply {
    pub fn text(&self) -> String {
        String::from_utf8_lossy(&self.body).into_owned()
    }

    pub fn json(&self) -> Value {
        serde_json::from_slice(&self.body)
            .unwrap_or_else(|e| panic!("not JSON ({e}): {}", self.text()))
    }

    pub fn header(&self, name: &str) -> Option<&str> {
        self.headers.get(name).map(String::as_str)
    }
}

pub fn client() -> reqwest::Client {
    reqwest::Client::builder()
        .http1_only()
        .build()
        .expect("client")
}

pub async fn send(request: reqwest::RequestBuilder) -> Reply {
    let res = request.send().await.expect("request");
    let status = res.status().as_u16();
    let headers = res
        .headers()
        .iter()
        .map(|(k, v)| {
            (
                k.as_str().to_lowercase(),
                v.to_str().unwrap_or("").to_string(),
            )
        })
        .collect();
    let body = res.bytes().await.expect("body").to_vec();
    Reply {
        status,
        body,
        headers,
    }
}

pub fn with_token(
    request: reqwest::RequestBuilder,
    token: Option<&str>,
) -> reqwest::RequestBuilder {
    match token {
        Some(t) => request.header("Authorization", format!("Bearer {t}")),
        None => request,
    }
}

pub async fn get(base: &str, path: &str, token: Option<&str>) -> Reply {
    send(with_token(client().get(format!("{base}{path}")), token)).await
}

pub async fn post_json(base: &str, path: &str, json: &Value, token: Option<&str>) -> Reply {
    send(with_token(
        client()
            .post(format!("{base}{path}"))
            .header("Content-Type", "application/json")
            .body(serde_json::to_vec(json).unwrap()),
        token,
    ))
    .await
}

pub async fn put_json(base: &str, path: &str, json: &Value, token: Option<&str>) -> Reply {
    send(with_token(
        client()
            .put(format!("{base}{path}"))
            .header("Content-Type", "application/json")
            .body(serde_json::to_vec(json).unwrap()),
        token,
    ))
    .await
}

pub async fn put_bytes(base: &str, path: &str, bytes: Vec<u8>, token: Option<&str>) -> Reply {
    send(with_token(
        client()
            .put(format!("{base}{path}"))
            .header("Content-Type", "application/octet-stream")
            .body(bytes),
        token,
    ))
    .await
}

/// `POST /api/v1/storefront/session` → the guest token.
pub async fn guest_session(base: &str) -> String {
    let r = send(client().post(format!("{base}/api/v1/storefront/session"))).await;
    assert_eq!(r.status, 200, "{}", r.text());
    r.json()["session"]["token"]
        .as_str()
        .expect("token")
        .to_string()
}

/// `POST /api/v1/storefront/uploads` for `bytes`.
pub async fn begin(base: &str, token: &str, len: usize, name: &str, purpose: &str) -> Reply {
    post_json(
        base,
        "/api/v1/storefront/uploads",
        &serde_json::json!({"purpose": purpose, "fileName": name, "sizeBytes": len}),
        Some(token),
    )
    .await
}

/// A raw HTTP/1.1 request with `Expect: 100-continue`: returns the status line the server answers before the body
/// is sent (or after, when it asks for it with `100 Continue`).
pub async fn expect_continue(
    base: &str,
    method: &str,
    path: &str,
    headers: &[(&str, &str)],
    body: &[u8],
) -> u16 {
    use tokio::io::{AsyncReadExt, AsyncWriteExt};
    let addr = base.strip_prefix("http://").unwrap();
    let mut stream = tokio::net::TcpStream::connect(addr).await.unwrap();
    let mut head = format!(
        "{method} {path} HTTP/1.1\r\nHost: {addr}\r\nContent-Length: {}\r\nExpect: 100-continue\r\n",
        body.len()
    );
    for (k, v) in headers {
        head.push_str(&format!("{k}: {v}\r\n"));
    }
    head.push_str("\r\n");
    stream.write_all(head.as_bytes()).await.unwrap();
    let mut buf = vec![0u8; 4096];
    let n = stream.read(&mut buf).await.unwrap();
    let text = String::from_utf8_lossy(&buf[..n]).to_string();
    let status: u16 = text.split_whitespace().nth(1).unwrap().parse().unwrap();
    if status != 100 {
        return status;
    }
    stream.write_all(body).await.unwrap();
    let n = stream.read(&mut buf).await.unwrap();
    String::from_utf8_lossy(&buf[..n])
        .split_whitespace()
        .nth(1)
        .unwrap()
        .parse()
        .unwrap()
}
