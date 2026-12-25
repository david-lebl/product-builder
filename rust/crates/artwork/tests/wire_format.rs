//! Wire compatibility with the Scala codecs (`modules/json/ArtworkCodecs.scala`): every golden fixture in
//! `rust/fixtures/artwork/` round-trips, every `*.messages.json` text matches `message()`, and the exporter's demo
//! data (`rust/crates/demo-data/data/artwork-*`) decodes and seeds the in-memory service.

use std::path::PathBuf;
use std::sync::Arc;

use pretty_assertions::assert_eq;
use serde::Serialize;
use serde::de::DeserializeOwned;
use serde_json::{Value, json};

use mp_artwork::*;
use mp_shared::testing::{fixture_path, json_diff, read_fixture, roundtrip_value};
use mp_shared::{
    ArtworkId, BlobKey, BlobStorage, ByteSize, EventBus, InMemoryBlobStorage, MediaType, Sha256,
    Sha256Digest,
};

/// Round-trips every sample of the fixture as `T` (arrays compared as multisets when `unordered`: Scala sets).
fn check<T: Serialize + DeserializeOwned>(rel: &str, unordered: bool) {
    let Value::Array(samples) = read_fixture(rel) else {
        panic!("{rel} is not an array")
    };
    assert!(!samples.is_empty(), "{rel} has no samples");
    for (i, sample) in samples.iter().enumerate() {
        let back = roundtrip_value::<T>(sample);
        let diffs = json_diff(sample, &back, unordered);
        assert!(
            diffs.is_empty(),
            "{rel}[{i}] as {}:\n  {}",
            std::any::type_name::<T>(),
            diffs.join("\n  ")
        );
    }
}

/// `X.messages.json`: each value round-trips and its `message()` is the Scala text.
fn check_messages<T: Serialize + DeserializeOwned>(rel: &str, message: impl Fn(&T) -> String) {
    let Value::Array(items) = read_fixture(rel) else {
        panic!("{rel} is not an array")
    };
    for (i, item) in items.iter().enumerate() {
        let value = &item["value"];
        let back = roundtrip_value::<T>(value);
        assert!(
            json_diff(value, &back, true).is_empty(),
            "{rel}[{i}] does not round-trip"
        );
        let decoded: T = serde_json::from_value(value.clone()).unwrap();
        assert_eq!(
            message(&decoded),
            item["message"].as_str().unwrap(),
            "{rel}[{i}] message"
        );
    }
}

/// The one fixture value the Scala codec itself re-encodes differently (EXPORT_REPORT.md): an empty
/// `allowedColorSpaces` decodes to the default set.
fn check_preflight_requirement(rel: &str) {
    let Value::Array(samples) = read_fixture(rel) else {
        panic!("{rel} is not an array")
    };
    for (i, sample) in samples.iter().enumerate() {
        let mut expected = sample.clone();
        if expected["allowedColorSpaces"] == json!([]) {
            expected["allowedColorSpaces"] = json!(["CMYK", "Grayscale", "CMYKWithSpot"]);
        }
        let back = roundtrip_value::<PreflightRequirement>(sample);
        let diffs = json_diff(&expected, &back, false);
        assert!(diffs.is_empty(), "{rel}[{i}]:\n  {}", diffs.join("\n  "));
    }
}

fn roundtrip(name: &str, rel: &str) -> bool {
    match name {
        "ArtworkError" => check::<ArtworkError>(rel, true),
        "ArtworkError.messages" => check_messages::<ArtworkError>(rel, |e| e.message()),
        "ArtworkOwner" => check::<ArtworkOwner>(rel, false),
        "ArtworkRevision" => check::<ArtworkRevision>(rel, false),
        "ArtworkSource" => check::<ArtworkSource>(rel, false),
        "ArtworkStatus" => check::<ArtworkStatus>(rel, false),
        "ArtworkSubmissionView" => check::<ArtworkSubmissionView>(rel, false),
        "AssetFileMetadata" => check::<AssetFileMetadata>(rel, false),
        "CheckOutcome" => check::<CheckOutcome>(rel, false),
        "ColorSpace" => check::<ColorSpace>(rel, false),
        "ExtractedFileSpecs" => check::<ExtractedFileSpecs>(rel, false),
        "FileUpload" => check::<FileUpload>(rel, false),
        "PartNumber" => check::<PartNumber>(rel, false),
        "PreflightCheckKind" => check::<PreflightCheckKind>(rel, false),
        "PreflightReport" => check::<PreflightReport>(rel, false),
        "PreflightRequirement" => check_preflight_requirement(rel),
        "ReceivedUpload" => check::<ReceivedUpload>(rel, false),
        "StoredFile" => check::<StoredFile>(rel, false),
        "UploadId" => check::<UploadId>(rel, false),
        "UploadOwner" => check::<UploadOwner>(rel, false),
        "UploadPurpose" => check::<UploadPurpose>(rel, false),
        "UploadTarget" => check::<UploadTarget>(rel, false),
        "UploadTicket" => check::<UploadTicket>(rel, false),
        _ => return false,
    }
    true
}

#[test]
fn every_artwork_fixture_round_trips() {
    let dir = fixture_path("artwork");
    let mut entries: Vec<PathBuf> = std::fs::read_dir(&dir)
        .unwrap_or_else(|e| panic!("{}: {e}", dir.display()))
        .map(|e| e.unwrap().path())
        .filter(|p| p.extension().and_then(|e| e.to_str()) == Some("json"))
        .collect();
    entries.sort();
    let mut unknown = Vec::new();
    for path in &entries {
        let name = path.file_stem().unwrap().to_str().unwrap();
        let rel = format!("artwork/{}", path.file_name().unwrap().to_str().unwrap());
        if !roundtrip(name, &rel) {
            unknown.push(name.to_string());
        }
    }
    assert!(
        unknown.is_empty(),
        "fixtures without a Rust type mapping: {unknown:?}"
    );
    assert_eq!(entries.len(), 23);
}

#[test]
fn decoding_refuses_invalid_values() {
    assert!(serde_json::from_value::<UploadId>(json!("upl_XYZ")).is_err());
    assert!(serde_json::from_value::<PartNumber>(json!(-1)).is_err());
    assert!(serde_json::from_value::<ArtworkStatus>(json!("Uploaded")).is_err());
    assert!(serde_json::from_value::<ColorSpace>(json!("Lab")).is_err());
    // Defaults of omitted fields.
    let req: PreflightRequirement = serde_json::from_value(json!({
        "expectedTrimSize": {"width": "148", "height": "210"}, "requiredBleed": "3"
    }))
    .unwrap();
    assert_eq!(
        req,
        PreflightRequirement::new(
            mp_shared::Dimension2D::a5(),
            mp_shared::NonNegativeMm::unchecked_int(3)
        )
    );
    let view: Value = serde_json::to_value(PreflightRequirement::new(
        mp_shared::Dimension2D::a5(),
        mp_shared::NonNegativeMm::unchecked_int(3),
    ))
    .unwrap();
    assert_eq!(
        view["allowedColorSpaces"],
        json!(["CMYK", "Grayscale", "CMYKWithSpot"])
    );
    assert_eq!(view.get("expectedPageCount"), None);
}

// ── Demo data (exporter-derived `ArtworkSubmission` codec + blob manifest) ──────────────────────────────────────

fn demo_data_dir() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../demo-data/data")
}

fn demo_submissions() -> (Value, Vec<ArtworkSubmission>) {
    let text = std::fs::read_to_string(demo_data_dir().join("artwork-submissions.json")).unwrap();
    let json: Value = serde_json::from_str(&text).unwrap();
    let subs: Vec<ArtworkSubmission> = serde_json::from_str(&text).unwrap();
    (json, subs)
}

#[test]
fn demo_artwork_submissions_decode_and_round_trip() {
    let (json, subs) = demo_submissions();
    let back = serde_json::to_value(&subs).unwrap();
    let diffs = json_diff(&json, &back, false);
    assert!(diffs.is_empty(), "{}", diffs.join("\n"));
    assert_eq!(subs.len(), 4);
    assert_eq!(subs[0].id.value(), "art-seed-0901");
}

#[derive(serde::Deserialize)]
#[serde(rename_all = "camelCase")]
struct ManifestEntry {
    key: BlobKey,
    content_type: MediaType,
    size: ByteSize,
    sha256: Sha256Digest,
    path: String,
}

#[tokio::test]
async fn demo_artwork_seeds_the_in_memory_service() {
    let (_, subs) = demo_submissions();
    let manifest: Vec<ManifestEntry> = serde_json::from_str(
        &std::fs::read_to_string(demo_data_dir().join("artwork-files.json")).unwrap(),
    )
    .unwrap();
    let blobs = Arc::new(InMemoryBlobStorage::new());
    for f in &manifest {
        let bytes = std::fs::read(demo_data_dir().join(&f.path)).unwrap();
        assert_eq!(Sha256::digest(&bytes), f.sha256);
        assert_eq!(bytes.len() as i64, f.size.to_bytes());
        blobs
            .put(&f.key, &f.content_type, mp_shared::blob::stream_of(bytes))
            .await
            .unwrap();
    }
    let svc = memory::service(
        EventBus::new(),
        blobs.clone(),
        ArtworkStoragePolicy::default(),
        subs.clone(),
    );
    for s in &subs {
        let view = svc.get_by_id(&s.id).await.unwrap();
        assert_eq!(view, s.to_view());
        for f in view.latest_revision.file.stored_files() {
            let info = blobs.stat(&f.key).await.unwrap().expect("seeded file");
            assert_eq!(info.size, f.size);
        }
    }
    let line = &subs[0].owner;
    assert_eq!(svc.list_by_owner(line).await.len(), 1);
    assert!(
        svc.get_by_id(&ArtworkId::unchecked("art-missing"))
            .await
            .is_err()
    );
}
