//! Port of `apps/server/core` `UploadRoutesSpec` + `UploadLimitsSpec`: the staged-upload routes and blob downloads
//! over the real server router, driven by a plain HTTP client.

mod common;

use common::*;
use mp_api_kernel::UploadReceipt;
use mp_api_kernel::server::{RateLimit, RateLimiter};
use mp_artwork::ArtworkStoragePolicy;
use mp_server::http::{self, REQUEST_HEADROOM, Throttles};
use mp_shared::{ByteSize, FileFormat, Sha256};
use pretty_assertions::assert_eq;
use serde_json::json;

/// Small parts, so that the server's body limit (one part + 1 MiB) is far below the files sent.
fn policy() -> ArtworkStoragePolicy {
    ArtworkStoragePolicy {
        upload_part_size: ByteSize::kib(256),
        ..ArtworkStoragePolicy::default()
    }
}

fn part_size() -> usize {
    policy().upload_part_size.to_bytes() as usize
}

fn body_limit() -> usize {
    http::max_request_bytes(&policy())
}

/// A PDF of 12 parts, more than twice the body limit.
fn big_pdf() -> Vec<u8> {
    format!("%PDF-1.7\n{}\n%%EOF", "x".repeat(11 * part_size() + 1000)).into_bytes()
}

fn small_pdf() -> Vec<u8> {
    format!("%PDF-1.7\n{}\n%%EOF", "x".repeat(2000)).into_bytes()
}

struct Parts {
    upload_id: String,
    url: String,
    part_size: usize,
}

fn parts_of(reply: &Reply) -> Parts {
    let v = reply.json();
    assert_eq!(v["kind"], "parts", "{}", reply.text());
    Parts {
        upload_id: v["uploadId"].as_str().unwrap().to_string(),
        url: v["url"].as_str().unwrap().to_string(),
        part_size: v["partSize"].as_u64().unwrap() as usize,
    }
}

/// `PUT`s part `n` of `bytes` as a `Content-Length` body (what browsers send).
async fn put_part(base: &str, token: &str, parts: &Parts, bytes: &[u8], n: usize) -> Reply {
    let start = n * parts.part_size;
    let end = (start + parts.part_size).min(bytes.len());
    put_bytes(
        base,
        &format!("{}{n}", parts.url),
        bytes[start..end].to_vec(),
        Some(token),
    )
    .await
}

fn download_path(key: &str) -> String {
    mp_api_kernel::BlobPaths::download(&mp_shared::BlobKey::unchecked(key))
}

#[tokio::test]
async fn staged_upload_routes_parts_beyond_the_body_limit_claim_and_streamed_download() {
    let (base, _rt) = serve(Throttles::off(), policy()).await;
    let token = guest_session(&base).await;
    let pdf = big_pdf();
    let begun = begin(&base, &token, pdf.len(), "big flyer.pdf", "Original").await;
    assert!(
        begun.status == 201 && begun.text().contains("\"kind\":\"parts\""),
        "{}",
        begun.text()
    );
    let parts = parts_of(&begun);
    let id = parts.upload_id.clone();
    let count = pdf.len().div_ceil(parts.part_size);
    let mut replies = Vec::new();
    for n in 0..count {
        replies.push(put_part(&base, &token, &parts, &pdf, n).await);
    }
    let resent = put_part(&base, &token, &parts, &pdf, 11).await;
    let draft = json!({
        "componentKey": "main",
        "expectedTrimSize": {"width": "148", "height": "210"},
        "expectedPageCount": 2,
        "payload": {"file": {"original": id}},
    });
    let claimed = post_json(
        &base,
        "/api/v1/storefront/artwork/drafts",
        &draft,
        Some(&token),
    )
    .await;
    let art = claimed.json();
    let original = &art["latestRevision"]["file"]["original"];
    let download = get(
        &base,
        &download_path(original["key"].as_str().unwrap()),
        None,
    )
    .await;
    let demo_svg = get(
        &base,
        &download_path("artwork/art-seed-0901/r1-preview.svg"),
        None,
    )
    .await;
    let missing = get(&base, &download_path("artwork/nope/r1-x"), None).await;

    assert!(pdf.len() > 2 * body_limit());
    assert_eq!(parts.url, format!("/api/v1/storefront/uploads/{id}/parts/"));
    assert_eq!(parts.part_size, part_size());
    assert_eq!(
        begun.json()["headers"],
        json!({"Content-Type": "application/octet-stream"})
    );
    assert!(
        replies.iter().all(|r| r.status == 200),
        "{:?}",
        replies.iter().map(Reply::text).collect::<Vec<_>>()
    );
    let receipts: Vec<UploadReceipt> = replies
        .iter()
        .map(|r| serde_json::from_slice(&r.body).unwrap())
        .collect();
    assert_eq!(receipts.len(), 12);
    for (i, r) in receipts[..11].iter().enumerate() {
        assert_eq!(
            serde_json::to_value(r).unwrap(),
            json!({"kind": "partStored", "uploadId": id, "nextPart": i + 1})
        );
    }
    let complete = serde_json::to_value(receipts.last().unwrap()).unwrap();
    assert_eq!(
        complete,
        json!({
            "kind": "complete",
            "uploadId": id,
            "fileName": "big flyer.pdf",
            "sizeBytes": pdf.len(),
            "sha256": Sha256::digest(&pdf).value(),
            "format": "pdf",
        })
    );
    assert!(
        replies
            .last()
            .unwrap()
            .text()
            .contains("\"kind\":\"complete\"")
    );
    // The last part sent again (its answer lost): the same complete receipt.
    assert_eq!(resent.status, 200, "{}", resent.text());
    assert_eq!(resent.json(), complete);
    assert_eq!(claimed.status, 200, "{}", claimed.text());
    assert_eq!(art["latestRevision"]["file"]["fileName"], "big flyer.pdf");
    assert_eq!(
        original["sha256"].as_str(),
        Some(Sha256::digest(&pdf).value())
    );
    assert_eq!(download.status, 200);
    assert!(download.body == pdf);
    assert_eq!(download.header("content-type"), Some("application/pdf"));
    assert!(
        download
            .header("content-disposition")
            .unwrap()
            .starts_with("inline;")
    );
    assert_eq!(download.header("x-content-type-options"), Some("nosniff"));
    assert_eq!(demo_svg.status, 200);
    assert_eq!(FileFormat::sniff(&demo_svg.body), Some(FileFormat::Svg));
    assert_eq!(demo_svg.header("content-type"), Some("image/svg+xml"));
    assert!(
        demo_svg
            .header("content-disposition")
            .unwrap()
            .starts_with("attachment;")
    );
    assert!(
        demo_svg
            .header("content-security-policy")
            .unwrap()
            .contains("sandbox")
    );
    assert_eq!(missing.status, 404);
}

#[tokio::test]
async fn staged_bytes_are_never_downloadable_neither_parts_nor_an_unclaimed_whole_file() {
    let (base, _rt) = serve(Throttles::off(), policy()).await;
    let token = guest_session(&base).await;
    let (pdf, small) = (big_pdf(), small_pdf());
    let partial = parts_of(&begin(&base, &token, pdf.len(), "a.pdf", "Original").await);
    put_part(&base, &token, &partial, &pdf, 0).await;
    let whole = parts_of(&begin(&base, &token, small.len(), "a.pdf", "Original").await);
    let done = put_part(&base, &token, &whole, &small, 0).await;
    let part_get = get(
        &base,
        &download_path(&format!("staging/{}.part0", partial.upload_id)),
        None,
    )
    .await;
    let whole_get = get(
        &base,
        &download_path(&format!("staging/{}", whole.upload_id)),
        None,
    )
    .await;
    // Not even spelled differently (a case-insensitive filesystem would resolve it to the same file):
    let upper = get(
        &base,
        &download_path(&format!("STAGING/{}", whole.upload_id)),
        None,
    )
    .await;
    let mixed = get(
        &base,
        &download_path(&format!("Staging/{}", whole.upload_id)),
        None,
    )
    .await;
    assert!(
        done.status == 200 && done.text().contains("\"kind\":\"complete\""),
        "{}",
        done.text()
    );
    assert_eq!(
        [
            part_get.status,
            whole_get.status,
            upper.status,
            mixed.status
        ],
        [404, 404, 404, 404]
    );
}

#[tokio::test]
async fn typed_refusals_413_404_415_409_and_400() {
    let (base, _rt) = serve(Throttles::off(), policy()).await;
    let token = guest_session(&base).await;
    let (pdf, small) = (big_pdf(), small_pdf());
    let too_big = begin(
        &base,
        &token,
        (policy().standard.max_file_bytes.to_bytes() + 1) as usize,
        "a.pdf",
        "Original",
    )
    .await;
    let unknown_id = format!("upl_{}", "0".repeat(32));
    let unknown = put_bytes(
        &base,
        &format!("/api/v1/storefront/uploads/{unknown_id}/parts/0"),
        small.clone(),
        Some(&token),
    )
    .await;
    let bad_part = put_bytes(
        &base,
        &format!("/api/v1/storefront/uploads/{unknown_id}/parts/-1"),
        small.clone(),
        Some(&token),
    )
    .await;
    let mut html = b"<html><script>alert(1)</script></html>".to_vec();
    html.extend(std::iter::repeat_n(b' ', 3 * part_size()));
    let html_up = parts_of(&begin(&base, &token, html.len(), "a.pdf", "Original").await);
    let no_auth = put_bytes(
        &base,
        &format!("{}0", html_up.url),
        html[..part_size()].to_vec(),
        None,
    )
    .await;
    let wrong = put_part(&base, &token, &html_up, &html, 0).await;
    // refused after its first KiB while the client is still streaming (chunked): the rest of the part is read and
    // dropped, so the client gets to read the answer
    let chunks: Vec<Result<Vec<u8>, std::io::Error>> = html[..part_size()]
        .chunks(16 * 1024)
        .map(|c| Ok(c.to_vec()))
        .collect();
    let wrong_chunked = send(with_token(
        client()
            .put(format!("{base}{}0", html_up.url))
            .body(reqwest::Body::wrap_stream(futures::stream::iter(chunks))),
        Some(&token),
    ))
    .await;
    let pdf_up = parts_of(&begin(&base, &token, pdf.len(), "a.pdf", "Original").await);
    let skipped = put_part(&base, &token, &pdf_up, &pdf, 1).await;
    let short = put_bytes(
        &base,
        &format!("{}0", pdf_up.url),
        pdf[..part_size() - 1].to_vec(),
        Some(&token),
    )
    .await;

    assert_eq!(too_big.status, 413, "{}", too_big.text());
    assert_eq!(unknown.status, 404, "{}", unknown.text());
    assert_eq!(bad_part.status, 400, "{}", bad_part.text());
    assert_eq!(no_auth.status, 401, "{}", no_auth.text());
    assert_eq!(wrong.status, 415, "{}", wrong.text());
    assert_eq!(wrong_chunked.status, 415, "{}", wrong_chunked.text());
    assert!(
        skipped.status == 409 && skipped.text().contains("UnexpectedPart"),
        "{}",
        skipped.text()
    );
    assert!(
        short.status == 400 && short.text().contains("SizeMismatch"),
        "{}",
        short.text()
    );
}

#[tokio::test]
async fn too_many_open_uploads_per_owner_429_with_a_typed_error() {
    let (base, _rt) = serve(
        Throttles::off(),
        ArtworkStoragePolicy {
            max_open_uploads: 2,
            ..policy()
        },
    )
    .await;
    let token = guest_session(&base).await;
    let n = small_pdf().len();
    let first = begin(&base, &token, n, "a.pdf", "Original").await;
    let second = begin(&base, &token, n, "a.pdf", "Original").await;
    let third = begin(&base, &token, n, "a.pdf", "Original").await;
    let other_token = guest_session(&base).await;
    let other = begin(&base, &other_token, n, "a.pdf", "Original").await;
    assert!(
        first.status == 201 && second.status == 201,
        "{}",
        second.text()
    );
    assert!(
        third.status == 429 && third.text().contains("TooManyOpenUploads"),
        "{}",
        third.text()
    );
    assert_eq!(other.status, 201, "{}", other.text());
}

#[tokio::test]
async fn announcing_a_file_counts_against_the_uploads_throttle() {
    let one_upload = RateLimit {
        per_client_max_requests: 10,
        global_max_requests: 1,
        window_seconds: 600,
        trust_proxy_headers: false,
    };
    let (base, _rt) = serve(
        Throttles::new(one_upload, RateLimit::GUEST_SESSIONS),
        policy(),
    )
    .await;
    let token = guest_session(&base).await;
    let n = small_pdf().len();
    let first = begin(&base, &token, n, "a.pdf", "Original").await;
    let second = begin(&base, &token, n, "a.pdf", "Original").await;
    assert_eq!(first.status, 201, "{}", first.text());
    assert_eq!(second.status, 429, "{}", second.text());
    assert_eq!(second.header("retry-after"), Some("600"));
}

#[tokio::test]
async fn content_length_bodies_over_the_body_limit_are_refused_before_routing() {
    // `Expect: 100-continue` lets the server refuse before the body is sent (413, without reading a byte of it).
    let (base, _rt) = serve(Throttles::off(), policy()).await;
    let pdf = big_pdf();
    let upload = expect_continue(
        &base,
        "PUT",
        &format!("/api/v1/storefront/uploads/upl_{}/parts/0", "0".repeat(32)),
        &[
            ("Authorization", "Bearer t"),
            ("Content-Type", "application/octet-stream"),
        ],
        &pdf,
    )
    .await;
    let json_body = format!("\"{}\"", "x".repeat(2 * body_limit())).into_bytes();
    let json = expect_continue(
        &base,
        "POST",
        "/api/v1/storefront/artwork/drafts",
        &[
            ("Authorization", "Bearer t"),
            ("Content-Type", "application/json"),
        ],
        &json_body,
    )
    .await;
    assert_eq!(upload, 413);
    assert_eq!(json, 413);
}

// ── UploadLimitsSpec ────────────────────────────────────────────────────────

#[test]
fn the_http_body_limit_is_one_upload_part_plus_headroom_far_below_the_largest_file() {
    let policy = ArtworkStoragePolicy::default();
    let limit = http::max_request_bytes(&policy) as i64;
    assert_eq!(
        limit,
        policy.upload_part_size.to_bytes() + REQUEST_HEADROOM.to_bytes()
    );
    assert!(limit < policy.b2b.max_file_bytes.to_bytes() / 5);
}

#[test]
fn per_client_and_global_budgets_reset_with_the_window_proxy_headers_ignored_unless_trusted() {
    let now = std::sync::Arc::new(std::sync::atomic::AtomicI64::new(0));
    let clock = now.clone();
    let limiter = RateLimiter::with_clock(
        RateLimit {
            per_client_max_requests: 1,
            global_max_requests: 3,
            window_seconds: 10,
            trust_proxy_headers: true,
        },
        move || clock.load(std::sync::atomic::Ordering::SeqCst),
    );
    let mut a = ::http::HeaderMap::new();
    a.insert("X-Forwarded-For", "1.1.1.1, 10.0.0.1".parse().unwrap());
    let mut b = ::http::HeaderMap::new();
    b.insert("X-Real-IP", "2.2.2.2".parse().unwrap());
    let first = limiter.allow(&a);
    let second = limiter.allow(&a);
    let other = limiter.allow(&b);
    now.store(10_000, std::sync::atomic::Ordering::SeqCst);
    let after_window = limiter.allow(&a);
    let untrusted = RateLimiter::new(RateLimit {
        trust_proxy_headers: false,
        ..RateLimit::UPLOADS
    });
    assert!(first && !second && other && after_window);
    assert_eq!(limiter.client_key(&a).as_deref(), Some("1.1.1.1"));
    assert_eq!(untrusted.client_key(&a), None);
}
