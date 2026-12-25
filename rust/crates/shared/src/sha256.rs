//! Scala `Sha256.scala`: `Sha256Digest` and an incremental SHA-256 (backed by the `sha2` crate).

use sha2::Digest as _;

use crate::string_id;

string_id! {
    /// A lowercase hex SHA-256 digest (64 characters). `new` trims and lowercases.
    pub Sha256Digest, validate = |raw: &str| {
        let normalized = raw.trim().to_lowercase();
        if normalized.len() == 64 && normalized.bytes().all(|b| b.is_ascii_digit() || (b'a'..=b'f').contains(&b)) {
            Ok(normalized)
        } else {
            Err(format!("Invalid SHA-256 digest: '{raw}'"))
        }
    }
}

/// One-shot helpers (Scala `object Sha256`).
pub struct Sha256;

impl Sha256 {
    /// A fresh incremental state.
    pub fn empty() -> Sha256State {
        Sha256State::default()
    }

    pub fn digest(input: &[u8]) -> Sha256Digest {
        Sha256::empty().update(input).digest()
    }

    /// Hex digest of `input` as a plain `String` (e.g. migration checksums).
    pub fn hex(input: &[u8]) -> String {
        Sha256::digest(input).into_inner()
    }
}

/// Incremental SHA-256 state (Scala `Sha256.State`). `update` consumes and returns the state (cheap); clone it to
/// fork; `digest` leaves the state usable.
#[derive(Clone, Default)]
pub struct Sha256State {
    hasher: sha2::Sha256,
    length: u64,
}

impl Sha256State {
    #[must_use]
    pub fn update(mut self, bytes: &[u8]) -> Sha256State {
        self.hasher.update(bytes);
        self.length += bytes.len() as u64;
        self
    }

    /// In-place variant of [`Sha256State::update`].
    pub fn update_mut(&mut self, bytes: &[u8]) {
        self.hasher.update(bytes);
        self.length += bytes.len() as u64;
    }

    /// Number of bytes folded in so far.
    pub fn length(&self) -> u64 {
        self.length
    }

    /// The digest of every byte folded in so far.
    pub fn digest(&self) -> Sha256Digest {
        Sha256Digest::unchecked(hex::encode(self.hasher.clone().finalize()))
    }
}

impl std::fmt::Debug for Sha256State {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("Sha256State")
            .field("length", &self.length)
            .finish_non_exhaustive()
    }
}
