//! Ported Scala specs that need crate-private items (engines, repositories). Fixture round-trips live in
//! `tests/wire_format.rs`.

mod contract_spec;
mod domain_spec;
mod engine_details;
mod sample_catalog_validation;

use crate::{CompatibilityRuleset, ProductCatalog};

/// `rust/crates/seed/data/<file>` (the Scala `SampleCatalog` / `SampleRules` exported as JSON), read directly.
pub(crate) fn seed_json(file: &str) -> String {
    let path = std::path::Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("../seed/data")
        .join(file);
    std::fs::read_to_string(&path).unwrap_or_else(|e| panic!("cannot read {}: {e}", path.display()))
}

pub(crate) fn sample_catalog() -> ProductCatalog {
    serde_json::from_str(&seed_json("catalog.json")).expect("seed catalog.json decodes")
}

pub(crate) fn sample_ruleset() -> CompatibilityRuleset {
    serde_json::from_str(&seed_json("ruleset.json")).expect("seed ruleset.json decodes")
}
