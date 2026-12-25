//! Proves `status_of` (the JSON port of `ApiConventions.statusOf`) against every status the Scala side recorded:
//! all `*.messages.json` of every context and both BFFs, the BFF facade error fixtures, and every error envelope
//! the real zio-http server answered in the HTTP transcripts.

use std::path::Path;

use mp_api_kernel::status_of_json;
use mp_shared::testing::{fixtures_dir, read_fixture};
use serde_json::Value;

fn files_under(dir: &Path, pred: &dyn Fn(&str) -> bool, out: &mut Vec<std::path::PathBuf>) {
    for entry in std::fs::read_dir(dir).unwrap() {
        let path = entry.unwrap().path();
        if path.is_dir() {
            files_under(&path, pred, out);
        } else if pred(&path.file_name().unwrap().to_string_lossy()) {
            out.push(path);
        }
    }
}

fn relative(path: &Path) -> String {
    path.strip_prefix(fixtures_dir())
        .unwrap()
        .to_string_lossy()
        .into_owned()
}

#[test]
fn every_messages_fixture_status() {
    let mut files = Vec::new();
    files_under(
        &fixtures_dir(),
        &|n| n.ends_with(".messages.json"),
        &mut files,
    );
    files.sort();
    let contexts: Vec<String> = files.iter().map(|f| relative(f)).collect();
    for expected in [
        "artwork/ArtworkError.messages.json",
        "backoffice/BackofficeError.messages.json",
        "catalog/CatalogError.messages.json",
        "customers/CustomerError.messages.json",
        "customers/CompanyLookupError.messages.json",
        "design/DesignError.messages.json",
        "identity/IdentityError.messages.json",
        "manufacturing/ManufacturingError.messages.json",
        "notifications/NotificationError.messages.json",
        "ordering/OrderError.messages.json",
        "pricing/PricingError.messages.json",
        "shared/ContentRejection.messages.json",
        "storefront/StorefrontError.messages.json",
    ] {
        assert!(contexts.iter().any(|c| c == expected), "missing {expected}");
    }

    let mut checked = 0;
    let mut failures = Vec::new();
    for file in &files {
        let rel = relative(file);
        for entry in read_fixture(&rel).as_array().unwrap() {
            let expected = entry["status"].as_u64().unwrap() as u16;
            let actual = status_of_json(&entry["value"]).as_u16();
            if actual != expected {
                failures.push(format!(
                    "{rel}: {} → {actual}, Scala {expected}",
                    entry["value"]
                ));
            }
            checked += 1;
        }
    }
    assert!(
        failures.is_empty(),
        "status mismatches:\n{}",
        failures.join("\n")
    );
    assert!(checked > 300, "only {checked} errors checked");
}

#[test]
fn facade_error_fixtures_status() {
    for file in [
        "storefront/facade/errors.json",
        "backoffice/facade/errors.json",
    ] {
        let entries = read_fixture(file);
        for entry in entries.as_array().unwrap() {
            let expected = entry["status"].as_u64().unwrap() as u16;
            assert_eq!(
                status_of_json(&entry["envelope"]["error"]).as_u16(),
                expected,
                "{file}: {}",
                entry["envelope"]
            );
        }
    }
}

#[test]
fn every_http_transcript_envelope_status() {
    let mut files = Vec::new();
    files_under(
        &fixtures_dir().join("http"),
        &|n| n.ends_with(".json") && n != "openapi.json",
        &mut files,
    );
    let mut checked = 0;
    for file in files {
        let t: Value = serde_json::from_str(&std::fs::read_to_string(&file).unwrap()).unwrap();
        let status = t["status"].as_u64().unwrap() as u16;
        let body = &t["responseBody"];
        if status >= 400
            && let Some(obj) = body.as_object()
            && obj.contains_key("message")
            && obj.contains_key("error")
        {
            assert_eq!(
                status_of_json(&body["error"]).as_u16(),
                status,
                "{}",
                file.display()
            );
            checked += 1;
        }
    }
    assert!(checked > 60, "only {checked} envelopes checked");
}
