//! Test support for every crate of the rewrite (public, not `cfg(test)`): golden-fixture round trips.
//!
//! Fixture paths are relative to `rust/fixtures/` (written by the Scala exporter, see `rust/fixtures/README.md`).
//!
//! ```no_run
//! use mp_shared::testing::{assert_json_roundtrip, assert_json_roundtrip_all};
//! assert_json_roundtrip::<mp_shared::Price>("shared/price.json");          // the file is one value
//! assert_json_roundtrip_all::<mp_shared::Price>("shared/prices.json");     // the file is an array of samples
//! ```

use std::fmt::Write as _;
use std::path::{Path, PathBuf};

use serde::Serialize;
use serde::de::DeserializeOwned;
use serde_json::Value;

/// `rust/fixtures/`.
pub fn fixtures_dir() -> PathBuf {
    Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("..")
        .join("..")
        .join("fixtures")
}

/// `rust/fixtures/<relative>`.
pub fn fixture_path(relative: impl AsRef<Path>) -> PathBuf {
    fixtures_dir().join(relative)
}

/// Whether `rust/fixtures/<relative>` exists (to skip tests while fixtures are not exported yet).
pub fn fixture_exists(relative: impl AsRef<Path>) -> bool {
    fixture_path(relative).exists()
}

/// Reads and parses a fixture file; panics with the path when it is missing or malformed.
pub fn read_fixture(relative: impl AsRef<Path>) -> Value {
    let path = fixture_path(relative);
    let text = std::fs::read_to_string(&path)
        .unwrap_or_else(|e| panic!("cannot read fixture {}: {e}", path.display()));
    serde_json::from_str(&text)
        .unwrap_or_else(|e| panic!("fixture {} is not JSON: {e}", path.display()))
}

/// Decodes `json` as `T` and encodes it again. Panics (with the decode error) when `json` is not a valid `T`.
pub fn roundtrip_value<T: Serialize + DeserializeOwned>(json: &Value) -> Value {
    let decoded: T = serde_json::from_value(json.clone()).unwrap_or_else(|e| {
        panic!(
            "cannot decode {} from {}: {e}",
            std::any::type_name::<T>(),
            truncate(&json.to_string())
        )
    });
    serde_json::to_value(&decoded)
        .unwrap_or_else(|e| panic!("cannot encode {}: {e}", std::any::type_name::<T>()))
}

/// Asserts that `json` survives decode → encode unchanged (as `serde_json::Value`s; object key order ignored).
pub fn assert_roundtrip_value<T: Serialize + DeserializeOwned>(json: &Value) {
    let back = roundtrip_value::<T>(json);
    assert_same_json(json, &back, std::any::type_name::<T>(), false);
}

/// Decodes the whole fixture file as one `T`, encodes it again and compares (object key order ignored).
pub fn assert_json_roundtrip<T: Serialize + DeserializeOwned>(relative: impl AsRef<Path>) {
    let relative = relative.as_ref();
    let json = read_fixture(relative);
    let back = roundtrip_value::<T>(&json);
    assert_same_json(
        &json,
        &back,
        &format!("{} ({})", std::any::type_name::<T>(), relative.display()),
        false,
    );
}

/// The fixture file is a JSON array of samples: round-trips each element as a `T` separately.
pub fn assert_json_roundtrip_all<T: Serialize + DeserializeOwned>(relative: impl AsRef<Path>) {
    let relative = relative.as_ref();
    let json = read_fixture(relative);
    let Value::Array(samples) = &json else {
        panic!("fixture {} is not a JSON array", relative.display());
    };
    for (i, sample) in samples.iter().enumerate() {
        let back = roundtrip_value::<T>(sample);
        assert_same_json(
            sample,
            &back,
            &format!(
                "{} ({}[{i}])",
                std::any::type_name::<T>(),
                relative.display()
            ),
            false,
        );
    }
}

/// Like [`assert_json_roundtrip`], but every array is compared as a multiset — for Scala `Set`s, whose JSON order
/// is the (unspecified) hash order while Rust `BTreeSet`s are sorted.
pub fn assert_json_roundtrip_unordered<T: Serialize + DeserializeOwned>(
    relative: impl AsRef<Path>,
) {
    let relative = relative.as_ref();
    let json = read_fixture(relative);
    let back = roundtrip_value::<T>(&json);
    assert_same_json(
        &json,
        &back,
        &format!("{} ({})", std::any::type_name::<T>(), relative.display()),
        true,
    );
}

/// Asserts that `value` encodes to exactly `expected`.
pub fn assert_encodes<T: Serialize>(value: &T, expected: &Value) {
    let actual = serde_json::to_value(value).unwrap_or_else(|e| panic!("cannot encode: {e}"));
    assert_same_json(expected, &actual, std::any::type_name::<T>(), false);
}

/// The differences between two JSON values, one line per path (`$.a[1].b: expected …, got …`). Empty = equal.
/// With `unordered_arrays`, arrays are compared as multisets.
pub fn json_diff(expected: &Value, actual: &Value, unordered_arrays: bool) -> Vec<String> {
    let mut out = Vec::new();
    diff_at("$", expected, actual, unordered_arrays, &mut out);
    out
}

fn assert_same_json(expected: &Value, actual: &Value, what: &str, unordered: bool) {
    let diffs = json_diff(expected, actual, unordered);
    if !diffs.is_empty() {
        let mut msg = format!(
            "JSON round trip of {what} differs ({} difference(s)):\n",
            diffs.len()
        );
        for d in diffs.iter().take(50) {
            let _ = writeln!(msg, "  {d}");
        }
        panic!("{msg}");
    }
}

fn canonical(v: &Value) -> String {
    match v {
        Value::Array(items) => {
            let mut parts: Vec<String> = items.iter().map(canonical).collect();
            parts.sort();
            format!("[{}]", parts.join(","))
        }
        Value::Object(map) => {
            let mut parts: Vec<String> = map
                .iter()
                .map(|(k, v)| format!("{k:?}:{}", canonical(v)))
                .collect();
            parts.sort();
            format!("{{{}}}", parts.join(","))
        }
        other => other.to_string(),
    }
}

fn diff_at(path: &str, expected: &Value, actual: &Value, unordered: bool, out: &mut Vec<String>) {
    match (expected, actual) {
        (Value::Object(e), Value::Object(a)) => {
            for (k, ev) in e {
                match a.get(k) {
                    Some(av) => diff_at(&format!("{path}.{k}"), ev, av, unordered, out),
                    None => out.push(format!(
                        "{path}.{k}: missing (expected {})",
                        truncate(&ev.to_string())
                    )),
                }
            }
            for (k, av) in a {
                if !e.contains_key(k) {
                    out.push(format!(
                        "{path}.{k}: unexpected {}",
                        truncate(&av.to_string())
                    ));
                }
            }
        }
        (Value::Array(e), Value::Array(a)) if unordered => {
            let mut es: Vec<String> = e.iter().map(canonical).collect();
            let mut as_: Vec<String> = a.iter().map(canonical).collect();
            es.sort();
            as_.sort();
            if es != as_ {
                out.push(format!(
                    "{path}: arrays differ as multisets: expected {}, got {}",
                    truncate(&expected.to_string()),
                    truncate(&actual.to_string())
                ));
            }
        }
        (Value::Array(e), Value::Array(a)) => {
            if e.len() != a.len() {
                out.push(format!(
                    "{path}: expected {} element(s), got {}",
                    e.len(),
                    a.len()
                ));
            }
            for (i, (ev, av)) in e.iter().zip(a.iter()).enumerate() {
                diff_at(&format!("{path}[{i}]"), ev, av, unordered, out);
            }
        }
        (e, a) if e == a => {}
        (e, a) => out.push(format!(
            "{path}: expected {}, got {}",
            truncate(&e.to_string()),
            truncate(&a.to_string())
        )),
    }
}

fn truncate(s: &str) -> String {
    if s.chars().count() > 200 {
        format!("{}…", s.chars().take(200).collect::<String>())
    } else {
        s.to_string()
    }
}
