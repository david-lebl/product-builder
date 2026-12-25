//! Port of `BlobStorageSpec.scala`.

use bytes::Bytes;
use mp_shared::blob::{collect, stream_of};
use mp_shared::*;
use pretty_assertions::assert_eq;

fn key(raw: &str) -> BlobKey {
    BlobKey::unchecked(raw)
}

/// `bytes` split into stream chunks of `size * per_chunk` bytes.
fn chunked(bytes: &[u8], size: usize, per_chunk: usize) -> ByteStream {
    let chunks: Vec<Bytes> = bytes
        .chunks(size * per_chunk)
        .map(Bytes::copy_from_slice)
        .collect();
    blob::stream_of_chunks(chunks)
}

fn pdf() -> Vec<u8> {
    let mut v = b"%PDF-1.7\n".to_vec();
    v.extend(std::iter::repeat_n(b'x', 10_000));
    v
}

fn pdf_only() -> ContentRules {
    ContentRules::new([FileFormat::Pdf, FileFormat::Svg], ByteSize::kib(64))
}

fn rejected(reason: ContentRejection) -> BlobError {
    BlobError::Rejected(reason)
}

#[test]
fn sha256_matches_fips_180_4_test_vectors() {
    assert_eq!(
        Sha256::hex(b""),
        "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
    );
    assert_eq!(
        Sha256::hex(b"abc"),
        "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    );
    assert_eq!(
        Sha256::hex(b"abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq"),
        "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1"
    );
}

#[test]
fn incremental_sha256_equals_the_one_shot_digest_for_every_split() {
    let data: Vec<u8> = (0..1000).map(|i: i32| (i * 31 + 7) as u8).collect();
    for at in [1, 3, 55, 56, 63, 64, 65, 127, 999] {
        let incremental = Sha256::empty()
            .update(&data[..at])
            .update(&data[at..])
            .digest();
        assert_eq!(incremental, Sha256::digest(&data), "split at {at}");
    }
    let by_byte = data.iter().fold(Sha256::empty(), |s, b| s.update(&[*b]));
    assert_eq!(by_byte.digest(), Sha256::digest(&data));
    assert_eq!(by_byte.length(), 1000);
    // digest leaves the state usable
    let s = Sha256::empty().update(b"ab");
    let _ = s.digest();
    assert_eq!(s.update(b"c").digest().value(), Sha256::hex(b"abc"));
    assert!(Sha256Digest::new("ABC").is_err());
    assert_eq!(
        Sha256Digest::new(Sha256::hex(b"").to_uppercase())
            .unwrap()
            .value(),
        Sha256::hex(b"")
    );
}

#[test]
fn keys_reject_traversal_absolute_paths_and_hidden_dot_segments() {
    assert!(BlobKey::new("uploads/ord-1/art-2-flyer.pdf").is_ok());
    assert!(BlobKey::new("../secret").is_err());
    assert!(BlobKey::new("/etc/passwd").is_err());
    assert!(BlobKey::new("a//b").is_err());
    assert!(BlobKey::new("a/./b").is_err());
    assert!(BlobKey::new("staging/.upload-123.tmp").is_err() && BlobKey::new(".hidden").is_err());
    assert!(BlobKey::new("a/..b").is_err());
    assert!(BlobKey::new("a/b.c.d").is_ok());
    assert!(key("staging").join(".upload-1.tmp").is_err());
    assert!(
        FileFormat::ALL
            .iter()
            .all(|f| MediaType::new(f.mime_type()) == Ok(f.media_type()))
    );
    assert_eq!(key("a/b").file_name(), "b");
    assert_eq!(key("ab").file_name(), "ab");
    assert_eq!(
        key("a").join("b.pdf").map(|k| k.value().to_string()),
        Ok("a/b.pdf".to_string())
    );
    assert_eq!(
        MediaType::new("Application/PDF; charset=x").map(|m| m.value().to_string()),
        Ok("application/pdf".to_string())
    );
    assert!(MediaType::new("nonsense").is_err());
    assert_eq!(
        BlobKey::new("../x"),
        Err(BlobError::InvalidKey("../x".to_string()))
    );
    assert_eq!(
        BlobError::InvalidKey("../x".to_string()).message(),
        "Invalid blob storage key: '../x'"
    );
    assert_eq!(
        BlobError::NotFound(key("a/b")).message(),
        "Blob 'a/b' not found"
    );
}

#[tokio::test]
async fn in_memory_adapter_put_stat_open_copy_move_and_idempotent_delete() {
    let store = InMemoryBlobStorage::new();
    let pdf = pdf();
    let info = store
        .put(
            &key("staging/u1"),
            &MediaType::octet_stream(),
            chunked(&pdf, 100, 1),
        )
        .await
        .unwrap();
    let stat = store.stat(&key("staging/u1")).await.unwrap();
    let back = collect(store.open(&key("staging/u1")).await.unwrap().unwrap().body)
        .await
        .unwrap();
    let copied = store
        .copy(&key("staging/u1"), &key("copy/u1"))
        .await
        .unwrap();
    let moved = store
        .move_to(
            &key("staging/u1"),
            &key("final/u1.pdf"),
            &FileFormat::Pdf.media_type(),
        )
        .await
        .unwrap();
    let gone = store.stat(&key("staging/u1")).await.unwrap();
    let miss = store
        .move_to(&key("staging/u1"), &key("x"), &MediaType::octet_stream())
        .await;
    store.delete(&key("final/u1.pdf")).await.unwrap();
    store.delete(&key("final/u1.pdf")).await.unwrap();
    let after = store.stat(&key("final/u1.pdf")).await.unwrap();

    let expected = BlobInfo {
        key: key("staging/u1"),
        content_type: MediaType::octet_stream(),
        size: ByteSize::from_bytes(pdf.len() as i64),
    };
    assert_eq!(info, expected);
    assert_eq!(stat, Some(info.clone()));
    assert_eq!(back, pdf);
    assert_eq!(copied.content_type, MediaType::octet_stream());
    assert_eq!(
        moved,
        BlobInfo {
            key: key("final/u1.pdf"),
            content_type: FileFormat::Pdf.media_type(),
            size: info.size
        }
    );
    assert_eq!(gone, None);
    assert_eq!(miss, Err(BlobError::NotFound(key("staging/u1"))));
    assert_eq!(after, None);
    assert!(store.open(&key("final/u1.pdf")).await.unwrap().is_none());
}

#[tokio::test]
async fn ingest_verifies_format_size_and_checksum_while_streaming_into_the_sink() {
    let store = InMemoryBlobStorage::new();
    let pdf = pdf();
    let rules = pdf_only().with_declared_size(ByteSize::from_bytes(pdf.len() as i64));
    let (info, content) = ContentIngest::verify(chunked(&pdf, 7, 3), &rules, |body| {
        let store = &store;
        async move {
            store
                .put(&key("u/a"), &MediaType::octet_stream(), body)
                .await
        }
    })
    .await
    .unwrap();
    assert_eq!(
        content,
        VerifiedContent {
            format: FileFormat::Pdf,
            size: ByteSize::from_bytes(pdf.len() as i64),
            sha256: Sha256::digest(&pdf)
        }
    );
    assert_eq!(info.size, content.size);
}

#[tokio::test]
async fn ingest_detects_small_files_at_the_end_of_the_stream_and_rejects_empty_ones() {
    let mut tiny_png = vec![0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a];
    tiny_png.extend([0u8; 8]);
    let rules = ContentRules::new([FileFormat::Png], ByteSize::kib(1));
    let png = ContentIngest::inspect(chunked(&tiny_png, 3, 1), &rules)
        .await
        .unwrap();
    let empty = ContentIngest::inspect(blob::stream_of_chunks(vec![]), &rules).await;
    assert_eq!(png.format, FileFormat::Png);
    assert_eq!(empty, Err(rejected(ContentRejection::Empty {})));
}

async fn attempt(
    bytes: &[u8],
    rules: &ContentRules,
    k: &str,
) -> (Result<VerifiedContent, BlobError>, Option<BlobInfo>) {
    let store = InMemoryBlobStorage::new();
    let res = ContentIngest::verify(chunked(bytes, 512, 1), rules, |body| {
        let store = &store;
        async move { store.put(&key(k), &MediaType::octet_stream(), body).await }
    })
    .await;
    let left = store.stat(&key(k)).await.unwrap();
    (res.map(|(_, c)| c), left)
}

#[tokio::test]
async fn rejections_abort_the_stream_mid_transfer_and_an_atomic_sink_stores_nothing() {
    let mut html = b"<html><script>x</script></html>".to_vec();
    html.extend(std::iter::repeat_n(b' ', 5000));
    let evil_svg = br#"<svg xmlns="http://www.w3.org/2000/svg" onload="alert(1)"/>"#;
    let safe_svg = br#"<svg xmlns="http://www.w3.org/2000/svg"><rect width="1" height="1"/></svg>"#;
    let pdf = pdf();
    let rules = pdf_only();

    let wrong = attempt(&html, &rules, "u/html").await;
    let too_big = attempt(
        &pdf,
        &rules.clone().with_max_size(ByteSize::kib(2)),
        "u/big",
    )
    .await;
    let mismatch = attempt(
        &pdf,
        &rules.clone().with_declared_size(ByteSize::bytes(100)),
        "u/lie",
    )
    .await;
    let at_limit = attempt(
        &pdf,
        &rules
            .clone()
            .with_max_size(ByteSize::bytes(1000))
            .with_declared_size(ByteSize::bytes(1000)),
        "u/limit",
    )
    .await;
    let short = attempt(
        &pdf,
        &rules
            .clone()
            .with_declared_size(ByteSize::from_bytes(pdf.len() as i64 + 1)),
        "u/short",
    )
    .await;
    let svg = attempt(evil_svg, &rules, "u/evil").await;
    let svg_big = attempt(
        safe_svg,
        &rules.clone().with_max_svg_size(ByteSize::bytes(10)),
        "u/svgbig",
    )
    .await;
    let ok_svg = attempt(safe_svg, &rules, "u/ok").await;
    let declared = ContentIngest::inspect(
        chunked(&pdf, 512, 1),
        &rules.clone().with_declared_size(ByteSize::mib(1)),
    )
    .await;

    assert_eq!(
        wrong,
        (
            Err(rejected(ContentRejection::UnsupportedFormat {
                detected: None,
                allowed: rules.allowed_formats.clone()
            })),
            None
        )
    );
    assert_eq!(
        too_big,
        (
            Err(rejected(ContentRejection::TooLarge {
                max: ByteSize::kib(2)
            })),
            None
        )
    );
    assert_eq!(
        mismatch,
        (
            Err(rejected(ContentRejection::SizeMismatch {
                declared: ByteSize::bytes(100),
                received: ByteSize::bytes(512)
            })),
            None
        )
    );
    // Over the declared size that is also the limit: a mismatch, not "too large".
    assert_eq!(
        at_limit,
        (
            Err(rejected(ContentRejection::SizeMismatch {
                declared: ByteSize::bytes(1000),
                received: ByteSize::bytes(1024)
            })),
            None
        )
    );
    assert_eq!(
        short.0,
        Err(rejected(ContentRejection::SizeMismatch {
            declared: ByteSize::from_bytes(pdf.len() as i64 + 1),
            received: ByteSize::from_bytes(pdf.len() as i64)
        }))
    );
    assert_eq!(short.1, None);
    assert!(matches!(
        svg.0,
        Err(BlobError::Rejected(ContentRejection::UnsafeContent { .. }))
    ));
    assert_eq!(svg.1, None);
    assert_eq!(
        svg_big,
        (
            Err(rejected(ContentRejection::TooLarge {
                max: ByteSize::bytes(10)
            })),
            None
        )
    );
    assert_eq!(ok_svg.0.map(|c| c.format), Ok(FileFormat::Svg));
    assert!(ok_svg.1.is_some());
    assert_eq!(
        declared,
        Err(rejected(ContentRejection::TooLarge {
            max: ByteSize::kib(64)
        }))
    );
}

#[tokio::test]
async fn exactly_holds_a_stream_to_its_size_without_looking_at_its_content() {
    let bytes = vec![7u8; 3000];
    async fn attempt(
        bytes: &[u8],
        size: i64,
        k: &str,
    ) -> (Result<ByteSize, BlobError>, Option<ByteSize>) {
        let store = InMemoryBlobStorage::new();
        let res = store
            .put(
                &key(k),
                &MediaType::octet_stream(),
                ContentIngest::exactly(chunked(bytes, 512, 1), ByteSize::from_bytes(size)),
            )
            .await;
        let left = store.stat(&key(k)).await.unwrap();
        (res.map(|i| i.size), left.map(|i| i.size))
    }
    let exact = attempt(&bytes, 3000, "p/exact").await;
    let over = attempt(&bytes, 2000, "p/over").await;
    let under = attempt(&bytes, 3001, "p/under").await;
    assert_eq!(
        exact,
        (Ok(ByteSize::bytes(3000)), Some(ByteSize::bytes(3000)))
    );
    assert_eq!(
        over,
        (
            Err(rejected(ContentRejection::SizeMismatch {
                declared: ByteSize::bytes(2000),
                received: ByteSize::bytes(2048)
            })),
            None
        )
    );
    assert_eq!(
        under,
        (
            Err(rejected(ContentRejection::SizeMismatch {
                declared: ByteSize::bytes(3001),
                received: ByteSize::bytes(3000)
            })),
            None
        )
    );
}

#[tokio::test]
async fn a_sink_that_does_not_drain_is_a_storage_failure() {
    let res = ContentIngest::verify(stream_of(pdf()), &pdf_only(), |_body| async { Ok(()) }).await;
    assert_eq!(
        res,
        Err(BlobError::StorageFailure(
            "the storage sink did not consume the whole upload".to_string()
        ))
    );
}

#[test]
fn rejection_messages_and_byte_size() {
    assert_eq!(
        ContentRejection::TooLarge {
            max: ByteSize::mib(64)
        }
        .message(),
        "The file exceeds the maximum of 64.mib"
    );
    assert_eq!(
        ContentRejection::UnsupportedFormat {
            detected: Some(FileFormat::Png),
            allowed: [FileFormat::Svg, FileFormat::Pdf].into()
        }
        .message(),
        "File type png is not accepted (allowed: pdf, svg)"
    );
    assert_eq!(ByteSize::ZERO.show(), "ByteSize.Zero");
    assert_eq!(ByteSize::bytes(1000).show(), "1000.bytes");
    assert_eq!(ByteSize::gib(1).show(), "1.gib");
    assert_eq!(ByteSize::kib(2048).show(), "2.mib");
    assert_eq!(ByteSize::bytes(-5), ByteSize::ZERO);
    assert_eq!(ByteSize::gib(i64::MAX), ByteSize::from_bytes(i64::MAX));
    assert_eq!(ByteSize::bytes(5) - ByteSize::bytes(10), ByteSize::ZERO);
    assert_eq!(
        ByteSize::from_bytes(i64::MAX) + ByteSize::bytes(1),
        ByteSize::from_bytes(i64::MAX)
    );
    assert_eq!(
        ContentRules::new([FileFormat::Pdf], ByteSize::kib(1))
            .with_declared_size(ByteSize::bytes(10))
            .limit(),
        ByteSize::bytes(10)
    );
}
