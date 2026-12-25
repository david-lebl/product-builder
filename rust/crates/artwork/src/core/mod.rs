//! Implementation (Scala `mpbuilder.artwork.core`): preflight, the submission aggregate, staged uploads and the
//! service.

pub(crate) mod live;
pub(crate) mod preflight;
pub(crate) mod staged;
pub mod submission;

pub use submission::ArtworkSubmission;
