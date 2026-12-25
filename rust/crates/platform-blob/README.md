# mp-platform-blob

Rust port of `platform/blob`: the two production adapters of the `mp_shared::BlobStorage` port (`put` / `stat` /
`open` / `copy` / `move_to` / `delete`, streaming `ByteStream` bodies). The in-memory adapter lives in `mp-shared`
(`InMemoryBlobStorage`).

## Public API

```rust
// Local filesystem (Scala LocalFileBlobStorage) — BLOB_STORAGE=file, BLOB_DIR=<root>
pub struct LocalFileBlobStorage;            // Clone, Debug
impl LocalFileBlobStorage {
    pub fn new(root: impl AsRef<Path>) -> LocalFileBlobStorage;   // root created on first write; relative → absolute
    pub fn root(&self) -> &Path;
}
impl BlobStorage for LocalFileBlobStorage

// Google Cloud Storage (Scala GcsBlobStorage + GcsBlobConfig) — BLOB_STORAGE=gcs
pub struct GcsBlobConfig {                  // Default; Display/Debug = Scala toString, credentials_json redacted
    pub bucket: String,                     // GCS_BUCKET (required)
    pub project_id: Option<String>,         // GCS_PROJECT_ID
    pub key_prefix: Option<String>,         // GCS_KEY_PREFIX
    pub credentials_file: Option<PathBuf>,  // GCS_CREDENTIALS_FILE
    pub credentials_json: Option<String>,   // GCS_CREDENTIALS_JSON
    pub endpoint: Option<String>,           // GCS_ENDPOINT (e.g. http://localhost:4443 for fake-gcs-server)
}
impl GcsBlobConfig { pub fn new(bucket) -> GcsBlobConfig }
pub struct GcsBlobStorage;                  // Clone (shares one HTTP client + token cache), Debug
impl GcsBlobStorage {
    pub fn make(config: &GcsBlobConfig) -> Result<GcsBlobStorage, BlobError>;  // sync; no network call
    pub fn object_name(&self, key: &BlobKey) -> String;                       // "<prefix>/<key>"
}
impl BlobStorage for GcsBlobStorage
pub mod gcs { pub const DEFAULT_ENDPOINT: &str; pub const UPLOAD_CHUNK_SIZE: usize /* 8 MiB */; }
pub const READ_CHUNK_SIZE: usize;           // 64 KiB
```

The env-var names are the Scala `ConfigReaders` ones (mapping env → config is the server's job; this crate reads no
env except for ADC below). "At most one of `GCS_CREDENTIALS_FILE` / `GCS_CREDENTIALS_JSON`": `make` fails with
`StorageFailure("Specify at most one of credentialsFile or credentialsJson")`.

### LocalFileBlobStorage

Layout `<root>/<key>` (bytes) + `<root>/<key>.meta` (content type; missing → `application/octet-stream`, invalid →
`StorageFailure("Corrupt metadata for '<key>': …")`). Keys are resolved lexically inside `root` (escaping →
`InvalidKey(raw)`). Writes stream into `.upload-*.tmp` beside the target (unaddressable through a `BlobKey`) and
are committed by atomic rename after the `.meta` sidecar; the temp file is removed on every exit — `Err` from the
body (returned unchanged), panic, or dropped future. `open` streams lazily in 64 KiB spans. `copy` is a staged
file copy; `move_to` rewrites the sidecar then renames. `delete` is idempotent. I/O errors →
`StorageFailure(<io::Error text>)`.

### GcsBlobStorage

GCS JSON API over `reqwest` (no Google SDK):

- **Auth** (precedence = Scala): `credentials_file` / `credentials_json` (`service_account` → RS256 JWT-bearer grant
  signed with `ring`; `authorized_user` → refresh-token grant); else anonymous when `endpoint` is set (emulators);
  else **ADC**: `GOOGLE_APPLICATION_CREDENTIALS`, then `$CLOUDSDK_CONFIG` / `~/.config/gcloud/application_default_credentials.json`,
  then the metadata server (`GCE_METADATA_HOST`, default `metadata.google.internal`: GCE, Cloud Run, GKE Workload
  Identity). Scope `devstorage.full_control`; tokens cached until 60 s before expiry.
- `put`: resumable upload session, 8 MiB spans (`Content-Range`), finalised only after the body completed; a body
  `Err` cancels the session (best effort) and is returned unchanged; a dropped future abandons it — the object
  never appears.
- `stat`/`open`: object metadata (`404` → `None`); `open` pins the stat-ed `generation` and requests
  `alt=media` on first poll.
- `copy` / `move_to`: server-side `rewriteTo` loops (`move_to` sets the new `contentType`, then deletes the source
  unless `from == to`); missing source → `NotFound(from)`. `delete`: `404` ignored.
- Errors: `StorageFailure("GCS (<status>): <error.message>")` (`GCS (0): …` for transport failures).
- `project_id` is accepted but unused (object operations don't need it).

## Tests

`tests/blob_storage.rs` ports `BlobStorageSpec` + `BlobStorageContract`: the 8 contract scenarios run against the
in-memory reference, `LocalFileBlobStorage`, and `GcsBlobStorage` **only when `GCS_TEST_ENDPOINT` is set** (Scala has
no GCS tests; the scenarios print "skipped" otherwise), plus local-specific tests (64 KiB spans + sidecar, root
escapes, missing/corrupt sidecar) and a GCS large-upload test (> 2 resumable spans, empty body). Verified locally
against `fsouza/fake-gcs-server`:

```bash
docker run -d --rm -p 4443:4443 fsouza/fake-gcs-server -scheme http -port 4443
GCS_TEST_ENDPOINT=http://localhost:4443 cargo test -p mp-platform-blob   # bucket: GCS_TEST_BUCKET (default blob-contract)
```

Unit tests cover config redaction, prefix normalisation / URL encoding, credential parsing, and RS256 assertion
signing (with a throwaway `openssl`-generated key; skipped without `openssl`).

## Deviations

- No Google Cloud SDK: a small JSON-API client. Credential types beyond `service_account` / `authorized_user` /
  metadata server (e.g. `external_account` workload identity federation, impersonation) are refused with
  `Unsupported credentials type: …`.
- `make` is synchronous and doesn't need a scope (Rust drops the client with the value); ADC problems surface on
  the first request as `StorageFailure("GCS (401): …")` rather than at construction.
- A failed GCS `put` body cancels its resumable session (Scala only abandons it).
- A Rust `ByteStream` runs once: the contract's "the body can be run again" became "the object can be opened again".
- `DirectUploads` (presigned URLs) is not implemented — the Scala `GcsBlobStorage` doesn't implement it either.
- Read spans from GCS follow the HTTP body chunks (not re-chunked to 64 KiB).
