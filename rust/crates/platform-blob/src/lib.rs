//! mp-platform-blob — Rust port of `platform/blob`: the local-filesystem ([`LocalFileBlobStorage`]) and Google Cloud
//! Storage ([`GcsBlobStorage`]) adapters of the [`mp_shared::BlobStorage`] port. See `README.md`.

mod byte_channels;
pub mod gcs;
pub mod local;

pub use byte_channels::READ_CHUNK_SIZE;
pub use gcs::{GcsBlobConfig, GcsBlobStorage};
pub use local::LocalFileBlobStorage;
