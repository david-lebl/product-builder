//! Scala `DesignCodecs` entry points. The serde derives on the model types are the codecs themselves; these helpers
//! add the document format-version handling and the post-decode structural validation.
//!
//! Evolution rule: new fields get a default value (old documents keep decoding); anything else bumps
//! [`DesignDocument::CURRENT_FORMAT_VERSION`] and adds a JSON-level migration step in [`decode_document`].

use crate::api::DesignProject;
use crate::model::DesignDocument;
use crate::validation;

pub fn encode_document(doc: &DesignDocument) -> String {
    serde_json::to_string(doc).expect("DesignDocument serializes")
}

/// Decodes a stored document, applying format migrations (none yet: version 1 is current, newer versions are
/// rejected by the validation with `Unsupported format version N`), then the structural validation. Errors are
/// the decoder message or the validation errors joined with `"; "`.
pub fn decode_document(json: &str) -> Result<DesignDocument, String> {
    let doc: DesignDocument = serde_json::from_str(json).map_err(|e| e.to_string())?;
    validation::validate(doc).map_err(|errs| errs.join("; "))
}

pub fn encode_project(project: &DesignProject) -> String {
    serde_json::to_string(project).expect("DesignProject serializes")
}

pub fn decode_project(json: &str) -> Result<DesignProject, String> {
    serde_json::from_str(json).map_err(|e| e.to_string())
}
