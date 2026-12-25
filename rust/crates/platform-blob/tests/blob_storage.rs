//! Port of `BlobStorageSpec.scala` + `BlobStorageContract.scala`: the `BlobStorage` port semantics every adapter
//! must satisfy, run against the in-memory reference, `LocalFileBlobStorage`, and — only when `GCS_TEST_ENDPOINT`
//! points at an emulator such as `fake-gcs-server` — `GcsBlobStorage` (Scala has no GCS tests at all).

use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::sync::atomic::{AtomicUsize, Ordering};

use bytes::Bytes;
use futures::StreamExt;
use mp_platform_blob::{GcsBlobConfig, GcsBlobStorage, LocalFileBlobStorage};
use mp_shared::blob::collect;
use mp_shared::*;
use pretty_assertions::assert_eq;

type Files = Arc<dyn Fn() -> futures::future::BoxFuture<'static, Vec<String>> + Send + Sync>;

/// A store under test plus, for adapters with a physical footprint, every file it currently holds (relative
/// paths), so the contract can prove failed writes leave neither objects nor temp files behind.
struct BlobFixture {
    store: Arc<dyn BlobStorage>,
    files: Files,
}

impl BlobFixture {
    async fn files(&self) -> Vec<String> {
        (self.files)().await
    }
}

fn no_files() -> Files {
    Arc::new(|| Box::pin(async { Vec::new() }))
}

fn key(raw: &str) -> BlobKey {
    BlobKey::unchecked(raw)
}

fn pdf() -> MediaType {
    MediaType::pdf()
}

/// Deterministic bytes starting with a PDF header (so `ContentIngest` detects them as PDF).
fn pdf_bytes(size: usize) -> Vec<u8> {
    let mut v = b"%PDF-1.7\n".to_vec();
    let rest = size - v.len();
    v.extend((0..rest).map(|i| (i as i64 * 31 + 7) as u8));
    v
}

fn spans(bytes: &[u8], size: usize) -> Vec<Result<Bytes, BlobError>> {
    bytes
        .chunks(size)
        .map(|c| Ok(Bytes::copy_from_slice(c)))
        .collect()
}

/// `bytes` as a stream of `size`-byte spans.
fn chunked(bytes: &[u8], size: usize) -> ByteStream {
    Box::pin(futures::stream::iter(spans(bytes, size)))
}

// ── Fixtures ─────────────────────────────────────────────────────────────────

fn in_memory() -> Option<BlobFixture> {
    Some(BlobFixture {
        store: Arc::new(InMemoryBlobStorage::new()),
        files: no_files(),
    })
}

/// Every regular file under `root` (objects, sidecars and temp files alike), sorted.
fn files_under(root: &Path) -> Vec<String> {
    fn walk(dir: &Path, root: &Path, out: &mut Vec<String>) {
        let Ok(entries) = std::fs::read_dir(dir) else {
            return;
        };
        for entry in entries.flatten() {
            let path = entry.path();
            if path.is_dir() {
                walk(&path, root, out);
            } else if path.is_file() {
                out.push(
                    path.strip_prefix(root)
                        .unwrap()
                        .to_string_lossy()
                        .into_owned(),
                );
            }
        }
    }
    let mut out = Vec::new();
    walk(root, root, &mut out);
    out.sort();
    out
}

fn temp_root() -> PathBuf {
    tempfile::Builder::new()
        .prefix("blobs-")
        .tempdir()
        .unwrap()
        .keep()
}

fn local() -> Option<BlobFixture> {
    let root = temp_root();
    let walk_root = root.clone();
    Some(BlobFixture {
        store: Arc::new(LocalFileBlobStorage::new(&root)),
        files: Arc::new(move || {
            let root = walk_root.clone();
            Box::pin(async move { files_under(&root) })
        }),
    })
}

static GCS_FIXTURES: AtomicUsize = AtomicUsize::new(0);

/// `GcsBlobStorage` against an emulator (`GCS_TEST_ENDPOINT`, e.g. `http://localhost:4443` for
/// `fsouza/fake-gcs-server -scheme http`; bucket `GCS_TEST_BUCKET`, default `blob-contract`), each fixture under its
/// own key prefix. `None` (scenario skipped) when the variable is unset.
async fn gcs() -> Option<BlobFixture> {
    let endpoint = std::env::var("GCS_TEST_ENDPOINT")
        .ok()
        .filter(|e| !e.is_empty())?;
    let bucket = std::env::var("GCS_TEST_BUCKET").unwrap_or_else(|_| "blob-contract".to_string());
    let http = reqwest::Client::new();
    let _ = http
        .post(format!("{endpoint}/storage/v1/b?project=test"))
        .json(&serde_json::json!({ "name": bucket }))
        .send()
        .await
        .expect("GCS emulator reachable");
    let prefix = format!(
        "contract-{}-{}-{}",
        std::process::id(),
        time::system_now().timestamp_micros(),
        GCS_FIXTURES.fetch_add(1, Ordering::SeqCst)
    );
    let store = GcsBlobStorage::make(&GcsBlobConfig {
        key_prefix: Some(prefix.clone()),
        endpoint: Some(endpoint.clone()),
        ..GcsBlobConfig::new(bucket.clone())
    })
    .unwrap();
    let files: Files = Arc::new(move || {
        let (http, endpoint, bucket, prefix) = (
            http.clone(),
            endpoint.clone(),
            bucket.clone(),
            prefix.clone(),
        );
        Box::pin(async move {
            let listing: serde_json::Value = http
                .get(format!("{endpoint}/storage/v1/b/{bucket}/o"))
                .query(&[("prefix", format!("{prefix}/"))])
                .send()
                .await
                .unwrap()
                .json()
                .await
                .unwrap();
            let mut names: Vec<String> = listing["items"]
                .as_array()
                .map(|items| {
                    items
                        .iter()
                        .filter_map(|o| o["name"].as_str())
                        .map(|n| n[prefix.len() + 1..].to_string())
                        .collect()
                })
                .unwrap_or_default();
            names.sort();
            names
        })
    });
    Some(BlobFixture {
        store: Arc::new(store),
        files,
    })
}

// ── The contract ─────────────────────────────────────────────────────────────

async fn put_stat_open_round_trip_a_multi_span_body(fx: BlobFixture) {
    let data = pdf_bytes(200_000);
    let k = key("orders/ord-1/art.pdf");
    let info = fx
        .store
        .put(&k, &pdf(), chunked(&data, 10_000))
        .await
        .unwrap();
    let stat = fx.store.stat(&k).await.unwrap();
    let opened = fx.store.open(&k).await.unwrap().expect("missing");
    let opened_info = opened.info.clone();
    let back = collect(opened.body).await.unwrap();
    // Rust streams run once: "the body can be run again" becomes "the object can be opened again".
    let again = collect(fx.store.open(&k).await.unwrap().unwrap().body)
        .await
        .unwrap();
    assert_eq!(
        info,
        BlobInfo {
            key: k.clone(),
            content_type: pdf(),
            size: ByteSize::from_bytes(data.len() as i64)
        }
    );
    assert_eq!(stat, Some(info.clone()));
    assert_eq!(opened_info, info);
    assert!(back == data);
    assert!(again == data, "the object can be read again");
}

async fn put_replaces_and_missing_objects_are_none(fx: BlobFixture) {
    fx.store
        .put(&key("a/b"), &pdf(), chunked(&pdf_bytes(5_000), 1_000))
        .await
        .unwrap();
    let info = fx
        .store
        .put(
            &key("a/b"),
            &MediaType::octet_stream(),
            blob::stream_of(vec![1u8, 2, 3]),
        )
        .await
        .unwrap();
    let back = collect(fx.store.open(&key("a/b")).await.unwrap().unwrap().body)
        .await
        .unwrap();
    assert_eq!(
        info,
        BlobInfo {
            key: key("a/b"),
            content_type: MediaType::octet_stream(),
            size: ByteSize::from_bytes(3)
        }
    );
    assert_eq!(back, vec![1u8, 2, 3]);
    assert_eq!(fx.store.stat(&key("a/missing")).await.unwrap(), None);
    assert!(fx.store.open(&key("a/missing")).await.unwrap().is_none());
}

async fn a_body_failing_mid_stream_propagates_its_error_and_leaves_nothing(fx: BlobFixture) {
    let rejection = BlobError::Rejected(ContentRejection::TooLarge {
        max: ByteSize::kib(1),
    });
    let failing = || -> ByteStream {
        let mut items = spans(&pdf_bytes(150_000), 10_000);
        items.push(Err(rejection.clone()));
        Box::pin(futures::stream::iter(items))
    };
    fx.store
        .put(&key("keep/x"), &pdf(), chunked(&pdf_bytes(2_000), 500))
        .await
        .unwrap();
    let before = fx.files().await;
    let fresh = fx.store.put(&key("new/y"), &pdf(), failing()).await;
    let replace = fx
        .store
        .put(&key("keep/x"), &MediaType::octet_stream(), failing())
        .await;
    let new_stat = fx.store.stat(&key("new/y")).await.unwrap();
    let keep_stat = fx.store.stat(&key("keep/x")).await.unwrap();
    let after = fx.files().await;
    assert_eq!(fresh, Err(rejection.clone()));
    assert_eq!(replace, Err(rejection));
    assert_eq!(new_stat, None);
    assert_eq!(
        keep_stat.map(|i| i.content_type),
        Some(pdf()),
        "a failed replace keeps the previous object"
    );
    assert_eq!(after, before);
}

async fn a_body_that_panics_leaves_nothing_behind(fx: BlobFixture) {
    let items = spans(&pdf_bytes(100_000), 10_000);
    let panicking: ByteStream =
        Box::pin(futures::stream::iter(items).chain(futures::stream::poll_fn(
            |_| -> std::task::Poll<Option<Result<Bytes, BlobError>>> { panic!("boom") },
        )));
    let store = fx.store.clone();
    let res = tokio::spawn(async move { store.put(&key("p/z"), &pdf(), panicking).await }).await;
    let err = res.expect_err("the put panics");
    assert!(err.is_panic());
    assert_eq!(err.into_panic().downcast_ref::<&str>(), Some(&"boom"));
    assert_eq!(fx.store.stat(&key("p/z")).await.unwrap(), None);
    assert!(fx.files().await.is_empty());
}

async fn an_interrupted_upload_leaves_nothing_behind(fx: BlobFixture) {
    let (started_tx, started_rx) = tokio::sync::oneshot::channel::<()>();
    let mut started_tx = Some(started_tx);
    let items = spans(&pdf_bytes(100_000), 10_000);
    let body: ByteStream = Box::pin(futures::stream::iter(items).chain(futures::stream::poll_fn(
        move |_| -> std::task::Poll<Option<Result<Bytes, BlobError>>> {
            if let Some(tx) = started_tx.take() {
                let _ = tx.send(());
            }
            std::task::Poll::Pending
        },
    )));
    let store = fx.store.clone();
    let fiber = tokio::spawn(async move { store.put(&key("i/u"), &pdf(), body).await });
    started_rx.await.unwrap();
    fiber.abort();
    assert!(fiber.await.unwrap_err().is_cancelled());
    assert_eq!(fx.store.stat(&key("i/u")).await.unwrap(), None);
    assert!(fx.files().await.is_empty());
}

async fn copy_keeps_the_type_move_retypes_and_removes_the_source(fx: BlobFixture) {
    let data = pdf_bytes(70_000);
    let staged = fx
        .store
        .put(
            &key("staging/u1"),
            &MediaType::octet_stream(),
            chunked(&data, 7_000),
        )
        .await
        .unwrap();
    let copied = fx
        .store
        .copy(&key("staging/u1"), &key("copies/u1"))
        .await
        .unwrap();
    let moved = fx
        .store
        .move_to(&key("staging/u1"), &key("final/u1.pdf"), &pdf())
        .await
        .unwrap();
    let gone = fx.store.stat(&key("staging/u1")).await.unwrap();
    let copy_stat = fx.store.stat(&key("copies/u1")).await.unwrap();
    let final_stat = fx.store.stat(&key("final/u1.pdf")).await.unwrap();
    let back = collect(
        fx.store
            .open(&key("final/u1.pdf"))
            .await
            .unwrap()
            .unwrap()
            .body,
    )
    .await
    .unwrap();
    assert_eq!(
        copied,
        BlobInfo {
            key: key("copies/u1"),
            ..staged.clone()
        }
    );
    assert_eq!(copy_stat, Some(copied));
    assert_eq!(
        moved,
        BlobInfo {
            key: key("final/u1.pdf"),
            content_type: pdf(),
            size: staged.size
        }
    );
    assert_eq!(final_stat, Some(moved));
    assert_eq!(gone, None);
    assert!(back == data);
}

async fn missing_sources_are_not_found_and_delete_is_idempotent(fx: BlobFixture) {
    let copy = fx.store.copy(&key("nope"), &key("x")).await;
    let mv = fx.store.move_to(&key("nope"), &key("x"), &pdf()).await;
    fx.store
        .put(&key("d/1"), &pdf(), chunked(&pdf_bytes(1_000), 100))
        .await
        .unwrap();
    fx.store.delete(&key("d/1")).await.unwrap();
    fx.store.delete(&key("d/1")).await.unwrap();
    fx.store.delete(&key("never/existed")).await.unwrap();
    assert_eq!(copy, Err(BlobError::NotFound(key("nope"))));
    assert_eq!(mv, Err(BlobError::NotFound(key("nope"))));
    assert_eq!(fx.store.stat(&key("d/1")).await.unwrap(), None);
    assert!(fx.files().await.is_empty());
}

async fn content_ingest_piped_into_put_commits_only_verified_bytes(fx: BlobFixture) {
    let rules = ContentRules::new([FileFormat::Pdf], ByteSize::kib(64));
    let ok = pdf_bytes(40_000);
    let store = &fx.store;
    let (info, verified) = ContentIngest::verify(chunked(&ok, 4_096), &rules, |body| async move {
        store.put(&key("in/ok"), &pdf(), body).await
    })
    .await
    .unwrap();
    let rejected = ContentIngest::verify(
        chunked(&pdf_bytes(200_000), 4_096),
        &rules,
        |body| async move { store.put(&key("in/big"), &pdf(), body).await },
    )
    .await;
    let stat = fx.store.stat(&key("in/big")).await.unwrap();
    let files = fx.files().await;
    assert_eq!(
        verified,
        VerifiedContent {
            format: FileFormat::Pdf,
            size: ByteSize::from_bytes(ok.len() as i64),
            sha256: Sha256::digest(&ok)
        }
    );
    assert_eq!(info.size, verified.size);
    assert_eq!(
        rejected.map(|_| ()),
        Err(BlobError::Rejected(ContentRejection::TooLarge {
            max: ByteSize::kib(64)
        }))
    );
    assert_eq!(stat, None);
    assert!(!files.iter().any(|f| f.starts_with("in/big")));
    assert!(!files.iter().any(|f| f.contains(".upload-")));
}

/// One `#[tokio::test]` per contract scenario for an adapter (`$fresh` → `Option<BlobFixture>`; `None` skips).
macro_rules! blob_storage_contract {
    ($module:ident, $fresh:expr) => {
        mod $module {
            use super::*;
            macro_rules! scenario {
                ($name:ident) => {
                    #[tokio::test(flavor = "multi_thread")]
                    async fn $name() {
                        #[allow(clippy::redundant_closure_call)]
                        match ($fresh)().await {
                            Some(fx) => super::$name(fx).await,
                            None => eprintln!("skipped: adapter not configured"),
                        }
                    }
                };
            }
            scenario!(put_stat_open_round_trip_a_multi_span_body);
            scenario!(put_replaces_and_missing_objects_are_none);
            scenario!(a_body_failing_mid_stream_propagates_its_error_and_leaves_nothing);
            scenario!(a_body_that_panics_leaves_nothing_behind);
            scenario!(an_interrupted_upload_leaves_nothing_behind);
            scenario!(copy_keeps_the_type_move_retypes_and_removes_the_source);
            scenario!(missing_sources_are_not_found_and_delete_is_idempotent);
            scenario!(content_ingest_piped_into_put_commits_only_verified_bytes);
        }
    };
}

blob_storage_contract!(in_memory_reference, || async { in_memory() });
blob_storage_contract!(local_file, || async { local() });
blob_storage_contract!(gcs_emulator, gcs);

// ── LocalFileBlobStorage specifics ───────────────────────────────────────────

#[tokio::test]
async fn local_reads_back_in_64_kib_spans_and_keeps_the_content_type_in_a_sidecar() {
    let root = temp_root();
    let store = LocalFileBlobStorage::new(&root);
    store
        .put(&key("a/b.pdf"), &pdf(), chunked(&pdf_bytes(150_000), 1_000))
        .await
        .unwrap();
    let opened = store.open(&key("a/b.pdf")).await.unwrap().unwrap();
    let sizes: Vec<usize> = opened
        .body
        .map(|c| c.unwrap().len())
        .collect::<Vec<_>>()
        .await;
    assert_eq!(sizes, vec![65_536, 65_536, 150_000 - 2 * 65_536]);
    assert_eq!(files_under(&root), vec!["a/b.pdf", "a/b.pdf.meta"]);
    assert_eq!(
        std::fs::read_to_string(root.join("a/b.pdf.meta")).unwrap(),
        "application/pdf"
    );
}

#[tokio::test]
async fn local_rejects_keys_escaping_the_root() {
    let root = temp_root();
    let store = LocalFileBlobStorage::new(root.join("store"));
    let put = store
        .put(
            &key("../escape"),
            &MediaType::octet_stream(),
            blob::stream_of(vec![1u8]),
        )
        .await;
    let stat = store.stat(&key("a/../../b")).await;
    let copy = store.copy(&key("../x"), &key("y")).await;
    assert_eq!(put, Err(BlobError::InvalidKey("../escape".into())));
    assert_eq!(stat, Err(BlobError::InvalidKey("a/../../b".into())));
    assert_eq!(copy, Err(BlobError::InvalidKey("../x".into())));
    assert!(files_under(&root).is_empty());
}

#[tokio::test]
async fn local_missing_sidecar_is_octet_stream_and_a_corrupt_one_is_a_storage_failure() {
    let root = temp_root();
    let store = LocalFileBlobStorage::new(&root);
    std::fs::create_dir_all(root.join("x")).unwrap();
    std::fs::write(root.join("x/raw"), b"abc").unwrap();
    assert_eq!(
        store.stat(&key("x/raw")).await.unwrap(),
        Some(BlobInfo {
            key: key("x/raw"),
            content_type: MediaType::octet_stream(),
            size: ByteSize::from_bytes(3)
        })
    );
    std::fs::write(root.join("x/raw.meta"), b"nonsense").unwrap();
    assert_eq!(
        store.stat(&key("x/raw")).await,
        Err(BlobError::StorageFailure(
            "Corrupt metadata for 'x/raw': Invalid media type: 'nonsense'".into()
        ))
    );
    // Moving onto itself only retypes.
    std::fs::remove_file(root.join("x/raw.meta")).unwrap();
    let moved = store
        .move_to(&key("x/raw"), &key("x/raw"), &pdf())
        .await
        .unwrap();
    assert_eq!(moved.content_type, pdf());
    assert_eq!(files_under(&root), vec!["x/raw", "x/raw.meta"]);
}

// ── GcsBlobStorage specifics (emulator only) ────────────────────────────────

#[tokio::test(flavor = "multi_thread")]
async fn gcs_uploads_bodies_larger_than_one_resumable_chunk_and_empty_bodies() {
    let Some(fx) = gcs().await else {
        eprintln!("skipped: GCS_TEST_ENDPOINT not set");
        return;
    };
    // 2 full 8 MiB spans + a tail, sent in odd-sized chunks.
    let data = pdf_bytes(2 * mp_platform_blob::gcs::UPLOAD_CHUNK_SIZE + 12_345);
    let info = fx
        .store
        .put(&key("big/x.pdf"), &pdf(), chunked(&data, 777_777))
        .await
        .unwrap();
    assert_eq!(info.size, ByteSize::from_bytes(data.len() as i64));
    assert_eq!(fx.store.stat(&key("big/x.pdf")).await.unwrap(), Some(info));
    let back = collect(
        fx.store
            .open(&key("big/x.pdf"))
            .await
            .unwrap()
            .unwrap()
            .body,
    )
    .await
    .unwrap();
    assert!(back == data);
    let empty = fx
        .store
        .put(
            &key("big/empty"),
            &MediaType::octet_stream(),
            chunked(&[], 1),
        )
        .await
        .unwrap();
    assert_eq!(empty.size, ByteSize::ZERO);
    assert_eq!(
        fx.store
            .stat(&key("big/empty"))
            .await
            .unwrap()
            .map(|i| i.size),
        Some(ByteSize::ZERO)
    );
    assert_eq!(fx.files().await, vec!["big/empty", "big/x.pdf"]);
}
