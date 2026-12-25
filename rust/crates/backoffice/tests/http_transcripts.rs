//! Replays every recorded backoffice exchange of `rust/fixtures/http/backoffice/` (the Scala zio-http server, in
//! the fixed scenario of `ExportRustFixtures`, clock pinned at 2025-06-15T12:00:00Z + 1 s per exchange) against
//! `mp_backoffice::routes` over in-memory context services seeded like the Scala showcase runtime, and compares
//! status, headers and bodies.
//!
//! - The storefront exchanges of the same scenario are interleaved with the backoffice ones; their
//!   backoffice-visible effects are re-created on the context services (`support::storefront`) at their recorded
//!   time, and `processQueued` runs where the scenario ran it (between exchanges 6 and 7).
//! - **Normalized** (random in both runs): upload ids `upl_<32 hex>`, session tokens `sess-token-<n>` (the identity
//!   counter also counts the storefront's guest sessions / OTP challenges, which are not replayed), the random
//!   4-digit suffix of `art-staff-<epochMillis>-<rnd>` ids and guest order access keys. They are learnt pairwise
//!   from the same JSON positions (`support::Aliases`), translated recorded → actual in requests and actual →
//!   recorded in responses. Everything else (timestamps, ids, decimals, ordering) must match exactly.
//! - Exchange 162 (a CORS preflight `OPTIONS`) is answered by the server's CORS layer, not by these routes.

mod support;

use std::collections::HashMap;

use axum::body::Body;
use base64::Engine;
use http::Request;
use http_body_util::BodyExt;
use mp_shared::testing::json_diff;
use mp_shared::time::ManualClock;
use serde_json::Value;
use support::storefront::{self, EFFECTS, State, bo_global, sf_global};
use support::{Runtime, Transcript, files, runtime, sha256_hex, start};
use tower::ServiceExt;

/// Not answered by `mp_backoffice::routes` (server-level concern).
const NOT_APPLICABLE: &[usize] = &[162];

/// The exact request bodies of the raw checks (Scala `RawChecks`; the transcripts re-print JSON bodies).
fn raw_body(n: usize) -> Option<&'static str> {
    Some(match n {
        165 => r#"{"email": 42, "password": "x"}"#,
        166 => r#"{"email": "not-an-email", "password": "staff1234"}"#,
        167 => r#"{"tier": "Diamond"}"#,
        168 => r#"{"target": {"Shipped": {}}}"#,
        169 => r#"{"target": "InProduction"}"#,
        170 => r#"{"statuses": ["Completed"], "unexpected": {"nested": [1, 2]}}"#,
        171 => r#"{"iban": "DE89370400440532013000", "accountHolder": 7}"#,
        172 => r#"{"email": "admin@printshop.cz", "password": "staff1234"}"#,
        173 => "",
        _ => return None,
    })
}

/// Which session a (redacted) `Authorization: Bearer <token>` of exchange `n` carried (Scala `Scenario`).
enum TokenRef {
    Login(usize),
    Customer,
    Literal(&'static str),
}

fn token_ref(n: usize) -> TokenRef {
    match n {
        12 | 164 | 175 => TokenRef::Customer,
        15 => TokenRef::Literal("non-existent-token"),
        17..=23 => TokenRef::Login(16),
        70..=73 => TokenRef::Login(69),
        83..=99 => TokenRef::Login(82),
        101..=117 => TokenRef::Login(100),
        119..=138 => TokenRef::Login(118),
        141 | 142 => TokenRef::Login(140),
        143..=161 => TokenRef::Login(139),
        _ => TokenRef::Login(1),
    }
}

fn request_bytes(n: usize, t: &Value, st: &State) -> Vec<u8> {
    if let Some(raw) = raw_body(n) {
        return raw.as_bytes().to_vec();
    }
    if let Some(info) = t.get("requestBodyBytes") {
        if let Some(b64) = info.get("base64").and_then(Value::as_str) {
            return base64::engine::general_purpose::STANDARD
                .decode(b64)
                .unwrap();
        }
        let len = info["length"].as_u64().unwrap() as usize;
        let sha = info["sha256"].as_str().unwrap();
        for file in files::all() {
            let mut offset = 0;
            while offset < file.len() {
                let end = (offset + len).min(file.len());
                if end - offset == len && sha256_hex(&file[offset..end]) == sha {
                    return file[offset..end].to_vec();
                }
                offset += 4096;
            }
        }
        panic!("backoffice {n}: unknown request bytes {sha}");
    }
    match &t["requestBody"] {
        Value::Null => Vec::new(),
        Value::String(s) => s.as_bytes().to_vec(),
        json => st
            .aliases
            .to_actual(&serde_json::to_string(json).unwrap())
            .into_bytes(),
    }
}

struct Outcome {
    n: usize,
    file: String,
    problems: Vec<String>,
}

async fn replay(
    rt: &Runtime,
    st: &mut State,
    logins: &mut HashMap<usize, String>,
    tr: &Transcript,
) -> Outcome {
    let n = tr.n;
    let t = &tr.v;
    let mut problems = Vec::new();
    let method = t["method"].as_str().unwrap();
    let path = st.aliases.to_actual(t["path"].as_str().unwrap());
    let mut req = Request::builder().method(method).uri(path);
    let mut body = request_bytes(n, t, st);
    for (k, v) in t["requestHeaders"].as_object().unwrap() {
        let v = v.as_str().unwrap();
        if k.eq_ignore_ascii_case("authorization") && v == "Bearer <token>" {
            let token = match token_ref(n) {
                TokenRef::Customer => st.customer_token.as_ref().unwrap().value().to_string(),
                TokenRef::Literal(s) => s.to_string(),
                TokenRef::Login(k) => {
                    let recorded = logins
                        .get(&k)
                        .unwrap_or_else(|| panic!("no login {k} before {n}"));
                    st.aliases.actual_of(recorded)
                }
            };
            req = req.header(k.as_str(), format!("Bearer {token}"));
        } else {
            req = req.header(k.as_str(), v);
        }
    }
    if !body.is_empty() || matches!(method, "POST" | "PUT") {
        req = req.header("content-length", body.len().to_string());
    } else {
        body.clear();
    }
    let response = rt
        .router
        .clone()
        .oneshot(req.body(Body::from(body)).unwrap())
        .await
        .unwrap();
    let status = response.status().as_u16();
    let headers = response.headers().clone();
    let bytes = response.into_body().collect().await.unwrap().to_bytes();

    // ── status & headers
    let expected_status = t["status"].as_u64().unwrap() as u16;
    if status != expected_status {
        problems.push(format!("status {status}, expected {expected_status}"));
    }
    let expected_headers = t["responseHeaders"].as_object().unwrap();
    for name in [
        "content-type",
        "content-disposition",
        "cache-control",
        "x-content-type-options",
        "retry-after",
    ] {
        let actual = headers.get(name).map(|v| v.to_str().unwrap().to_string());
        let expected = expected_headers
            .get(name)
            .map(|v| v.as_str().unwrap().to_string());
        if actual != expected {
            problems.push(format!("header {name}: {actual:?}, expected {expected:?}"));
        }
    }
    if let Some(len) = expected_headers.get("content-length") {
        let expected: usize = len.as_str().unwrap().parse().unwrap();
        if bytes.len() != expected {
            problems.push(format!("body length {}, expected {expected}", bytes.len()));
        }
    }

    // ── body
    let expected_body = &t["responseBody"];
    match expected_body {
        Value::Object(_) | Value::Array(_) => match serde_json::from_slice::<Value>(&bytes) {
            Ok(actual_raw) => {
                if status == 200
                    && method == "POST"
                    && t["path"].as_str().unwrap().ends_with("/auth/login")
                    && let Some(tok) = expected_body["session"]["token"].as_str()
                {
                    logins.insert(n, tok.to_string());
                }
                st.aliases.learn_from(expected_body, &actual_raw);
                let actual: Value = serde_json::from_str(
                    &st.aliases.to_recorded(std::str::from_utf8(&bytes).unwrap()),
                )
                .unwrap();
                let diffs = json_diff(expected_body, &actual, false);
                if !diffs.is_empty() {
                    let shown: Vec<String> = diffs.into_iter().take(12).collect();
                    problems.push(format!("body differs:\n      {}", shown.join("\n      ")));
                }
            }
            Err(e) => problems.push(format!(
                "body is not JSON ({e}): {}",
                String::from_utf8_lossy(&bytes[..bytes.len().min(300)])
            )),
        },
        Value::Null => match t.get("responseBodyBytes") {
            Some(info) => {
                if bytes.len() as u64 != info["length"].as_u64().unwrap()
                    || sha256_hex(&bytes) != info["sha256"].as_str().unwrap()
                {
                    problems.push(format!(
                        "bytes: {} / {}, expected {} / {}",
                        bytes.len(),
                        sha256_hex(&bytes),
                        info["length"],
                        info["sha256"]
                    ));
                }
            }
            None => {
                if !bytes.is_empty() {
                    problems.push(format!(
                        "expected no body, got {}",
                        String::from_utf8_lossy(&bytes)
                    ));
                }
            }
        },
        Value::String(text) => {
            if String::from_utf8_lossy(&bytes) != *text {
                problems.push(format!("text body: {}", String::from_utf8_lossy(&bytes)));
            }
        }
        other => problems.push(format!("unexpected recorded body {other}")),
    }
    Outcome {
        n,
        file: tr.file.clone(),
        problems,
    }
}

enum Ev {
    Storefront(usize),
    ProcessQueued,
    Backoffice(usize),
}

#[tokio::test]
async fn backoffice_http_transcripts_replay() {
    let outcomes = ManualClock::run(start(), |clock| async move {
        let rt = runtime().await;
        let mut st = State::default();
        let mut logins: HashMap<usize, String> = HashMap::new();
        let mut events: Vec<(i64, u8, Ev)> = Vec::new();
        for &k in EFFECTS {
            events.push((sf_global(k), 0, Ev::Storefront(k)));
        }
        events.push((bo_global(7), 0, Ev::ProcessQueued));
        for tr in support::backoffice() {
            events.push((bo_global(tr.n), 1, Ev::Backoffice(tr.n)));
        }
        events.sort_by_key(|(g, o, _)| (*g, *o));
        let mut outcomes = Vec::new();
        for (g, _, ev) in events {
            clock.set(start() + chrono::Duration::seconds(g));
            match ev {
                Ev::Storefront(k) => storefront::apply(&rt, &mut st, k).await,
                Ev::ProcessQueued => {
                    rt.design.production.process_queued(8).await;
                }
                Ev::Backoffice(n) => {
                    if NOT_APPLICABLE.contains(&n) {
                        continue;
                    }
                    let tr = &support::backoffice()[n - 1];
                    outcomes.push(replay(&rt, &mut st, &mut logins, tr).await);
                }
            }
        }
        outcomes
    })
    .await;

    let failed: Vec<&Outcome> = outcomes.iter().filter(|o| !o.problems.is_empty()).collect();
    for o in &failed {
        eprintln!("✗ {} ({})\n    {}", o.file, o.n, o.problems.join("\n    "));
    }
    eprintln!(
        "backoffice transcripts: {} / {} pass ({} not applicable: {:?})",
        outcomes.len() - failed.len(),
        outcomes.len(),
        NOT_APPLICABLE.len(),
        NOT_APPLICABLE
    );
    assert!(
        failed.is_empty(),
        "{} backoffice transcripts differ",
        failed.len()
    );
}
