# mp-api-kernel

Rust port of `modules/api-kernel` (`ApiKernelModels.scala`, `UploadWire.scala`, `ApiKernelCodecs.scala`, JVM
`server/ApiServer.scala` + `server/RateLimiter.scala`): the transport kernel both BFF route crates and the server
build on. The HTTP side is a set of **axum 0.8** building blocks that reproduce what the Scala zio-http server
answers, byte for byte where the transcripts in `rust/fixtures/http/` recorded it.

Depends on `mp-shared`, `mp-identity` (`SessionToken`), `mp-artwork` (upload types), axum / http / tower.

| Rust | Scala |
|---|---|
| `models::{ApiError, HealthStatus, BlobPaths}`, `models::conventions::{API_VERSION, segment}` | `ApiKernelModels.scala` |
| `status::{status_of, status_of_json, status_for_case_name}` | `ApiConventions.statusOf` |
| `upload_wire::{BeginUploadRequest, UploadInstruction, UploadReceipt}` | `UploadWire.scala` + `ApiKernelCodecs` |
| `server::*` (extractors, `ApiFailure`, responses, size limit, fallbacks) | `ApiServer.scala` |
| `server::{RateLimit, RateLimiter, FixedWindowCounter, RateLimitLayer}` | `RateLimiter.scala` |

Everything in `models`, `status`, `upload_wire` is re-exported at the crate root; the HTTP helpers live in
`mp_api_kernel::server` (`use mp_api_kernel::server::*;`).

## Models & conventions

```rust
pub struct ApiError<E> { pub message: String, pub error: E }          // {"message": …, "error": …} (that order)
impl<E> ApiError<E> { pub fn new(message: impl Into<String>, error: E) -> ApiError<E> }
pub struct HealthStatus { pub status: String, pub storage: String, pub version: String }   // /healthz, /readyz

pub mod conventions {
    pub const API_VERSION: &str = "v1";
    pub fn segment(raw: &str) -> String;   // Java URLEncoder + "%20": keeps A-Za-z0-9.-*_ ; "a b+c" → "a%20b%2Bc"
}
pub struct BlobPaths;
impl BlobPaths {
    pub const BASE: &'static str = "/api/v1/blobs";
    pub fn download(key: &BlobKey) -> String;   // "/api/v1/blobs/" + each '/'-segment encoded with `segment`
}
```

## Status mapping (`ApiConventions.statusOf`)

```rust
pub fn status_of<E: Serialize + ?Sized>(error: &E) -> http::StatusCode;   // serializes, then status_of_json
pub fn status_of_json(error: &serde_json::Value) -> http::StatusCode;
pub fn status_for_case_name(name: &str) -> http::StatusCode;             // the name rules only
```

Works on the **wire JSON** of any error (`{"Case": {…}}`, or a bare string), so it needs nothing from the BFF error
types. Unwrapping: a case whose **only field is named `error` or `reason`** and holds a wrapped case
(`{"Inner": {…}}`) is replaced by that inner case, recursively (`StorefrontError.ArtworkFailure(error)`,
`ArtworkError.FileRejected(reason: ContentRejection)`). This is how Scala's "single field whose class name contains
`Error`/`Rejection`" rule plays out on the current error types: `NotFoundByIdentifier(identifier: …)` /
`AccountNotFound(identifier)` and `Unauthenticated(reason: String)` are *not* unwrapped. Name rules (innermost
case): 401 `Unauthenticated|InvalidCredentials|SessionExpired|SessionNotFound|SessionRevoked` (contains) → 403
`Forbidden|AccessDenied|NotOwned|NotACustomerSession|NotAShopperSession|NotAnEmployeeSession|AccountNotActive` →
410 `UploadExpired` → 429 `TooManyOpenUploads` → 404 `*NotFound*` → 413 `*TooLarge*` → 415 `UnsupportedFormat` →
422 `UnsafeContent` → 409 `Already|InUse|Conflict|Exists|Locked|NotEditable|PendingAssetUploads|UploadNotReceived|
PurposeMismatch|UnexpectedPart|TransferMismatch` → 503 `StorageUnavailable|RegistryUnavailable` → else 400.

Proved (`tests/status_of.rs`) against every `rust/fixtures/**/*.messages.json` (all 13 error types, all contexts
and both BFFs), `rust/fixtures/{storefront,backoffice}/facade/errors.json`, and every envelope the real zio-http
server answered in `rust/fixtures/http/**`. **Rule for new error types**: name a wrapper's error field `error`
(or `reason`), and don't give a non-error single-field case a field called `error`/`reason` holding a sum type.

## Upload wire types

```rust
pub struct BeginUploadRequest { pub purpose: UploadPurpose, pub file_name: NonEmptyString, pub size_bytes: ByteSize }

#[serde(tag = "kind")]                    // flat objects, "kind" written first
pub enum UploadInstruction {
    Parts  { upload_id: UploadId, url: String, part_size: ByteSize, headers: BTreeMap<String, String>, expires_at: Instant }, // "parts"
    Single { upload_id: UploadId, method: TransferMethod, url: String, headers: BTreeMap<String, String>, expires_at: Instant }, // "single"
}
impl UploadInstruction {
    pub fn part_headers() -> BTreeMap<String, String>;                       // {"Content-Type": "application/octet-stream"}
    pub fn of(ticket: &UploadTicket, parts_url: impl Fn(&UploadId) -> String) -> UploadInstruction;
    pub fn upload_id(&self) -> &UploadId;
    pub fn expires_at(&self) -> Instant;
}
pub enum UploadReceipt {
    PartStored { upload_id: UploadId, next_part: PartNumber },                                   // "partStored"
    Complete { upload_id: UploadId, file_name: NonEmptyString, size_bytes: ByteSize, sha256: Sha256Digest, format: FileFormat }, // "complete"
}
impl UploadReceipt {
    pub fn of(progress: &UploadProgress) -> UploadReceipt;   // facade result → wire
    pub fn progress(&self) -> UploadProgress;                // wire → facade result (HTTP clients)
}
```

`parts_url` for the storefront: `|id| format!("/api/v1/storefront/uploads/{}/parts/", conventions::segment(id.value()))`
(Scala `StorefrontApi.uploadParts`; backoffice: `/api/v1/admin/uploads/…`).

## HTTP building blocks (`mp_api_kernel::server`)

### Error envelope

```rust
pub trait ApiErrorMessage { fn api_message(&self) -> String; }   // implement for your BFF error → `?` works
pub struct ApiFailure<E> { pub status: StatusCode, pub message: String, pub error: E }   // impl IntoResponse
impl<E: Serialize> ApiFailure<E> { pub fn of(error: E, message: impl Into<String>) -> Self }  // status = status_of(&error)
impl<E> ApiFailure<E> { pub fn with_status(status: StatusCode, message: impl Into<String>, error: E) -> Self }
impl<E: ApiErrorMessage + Serialize> From<E> for ApiFailure<E>
pub fn error_response<E: Serialize + ?Sized>(status: StatusCode, message: &str, error: &E) -> Response;
```

The response is `status` + `content-type: application/json` + `{"message":…,"error":…}` (Scala
`Failure.of` + `errorResponse`; the per-status `Failure.*` case classes collapse into the `status` field).

### Success responses

```rust
pub fn json_response<T: Serialize + ?Sized>(status: StatusCode, value: &T) -> Response; // content-type: application/json
pub fn created<T: Serialize + ?Sized>(value: &T) -> Response;   // 201 + JSON (POST …/uploads)
pub fn no_content() -> Response;                                // 204, content-type: application/json, no body (all Unit routes)
pub fn not_found() -> Response;                                 // 404, empty body
pub fn download(content: BlobContent, headers: &[(&str, &str)]) -> Response;
```

A plain 200 JSON answer is just `axum::Json(value)` (same bytes and `content-type: application/json`).
`download` streams `content.body` with `content-type` = the stored type, `content-length` = `info.size` and the
extra headers (e.g. `Content-Disposition`, `X-Content-Type-Options`, `Content-Security-Policy`, `Cache-Control`,
`Cross-Origin-Resource-Policy`); a store error mid-stream aborts the body.

### Extractors

| Extractor / fn | Behaviour (zio-http equivalent) |
|---|---|
| `Bearer(Option<SessionToken>)` | `Authorization` trimmed, case-insensitive `Bearer ` prefix, rest trimmed and validated; anything else → `None`. Never rejects (the handler answers the BFF-specific 401). |
| `bearer_token(Option<&str>) -> Option<SessionToken>` | the same as a function (Scala `bearerToken`) |
| `header_string(&HeaderMap, name) -> Option<String>` | an optional header as text (e.g. `X-Order-Key`) |
| `Seg<C>(C::Output)` / `Segs<(C1, C2, …)>((O1, O2, …))` | typed path parameters of an **endpoint** route, decoded in path order; first failure → 400 `{"name":"MalformedPath","message":"Malformed path <percent-decoded path> failed to decode using <route template>: <detail>"}` |
| `PlainSeg<C>` / `PlainSegs<(…)>` | the same for **plain** (download) routes → 400 `"Malformed path segment '<raw>': <detail>"` |
| `JsonBody<T>(T)` | JSON body via serde. Non-JSON `Content-Type` → 400 `MalformedBody` (`"…: MediaType: Some(MediaType(text,plain,…))"`); undecodable / empty → 400 `{"name":"MalformedBody","message":"Malformed request body failed to decode: <jsoniter reason>, offset: 0x…, buf:\n<hex dump>"}`; over the size limit → 413 empty. Missing `Content-Type` = JSON. |
| `read_body(Body) -> Result<Bytes, Response>` | buffer a body with the same 413 / 400 mapping |
| `body_stream(Body) -> ByteStream` | raw octets as `mp_shared::ByteStream` (read errors → `BlobError::StorageFailure`) |
| `consuming_body(body, max_discarded: ByteSize, f: FnOnce(ByteStream) -> Fut<Result<A, E>>) -> Result<A, E>` | Scala `consumingBody`: runs `f`; if it fails, reads and drops up to `max_discarded` more bytes before returning |
| `decode_path::<C, K, S>(&mut Parts, &S)` | the decoder behind the path extractors (`K` = `EndpointRoute` / `PlainRoute`) |

Segment decoders implement `SegmentCodec { type Output; fn decode(raw: &str) -> Result<Output, String> }` on
**marker types** (so a BFF crate can write decoders for foreign types). `Parsed<T>` covers every `T: FromStr` with a
`Display` error — all `string_id!` ids (detail = validator message, e.g. `OrderId must not be empty`,
`Invalid upload id: 'x'`), all `named_enum!` enums (`unknown value 'XYZ'`, = Scala `enumSegment`), `String` (Scala
`cap[String]`). Anything else gets a local marker:

```rust
pub struct PartNo;
impl SegmentCodec for PartNo {
    type Output = mp_artwork::PartNumber;
    fn decode(raw: &str) -> Result<Self::Output, String> { mp_artwork::PartNumber::parse(raw) } // "Invalid part number: 'first'"
}
```

**Argument order** = zio-http's decoding order: path extractors first, then `Bearer` / headers, then `JsonBody` /
`Body` last. Route templates use axum 0.8 `{name}` syntax (the `MalformedPath` message prints the matched template,
nesting prefixes included — use `Router::nest("/api/v1/storefront", …)` freely).

### Router-level pieces

```rust
pub fn api_fallbacks<S: Clone + Send + Sync + 'static>(router: Router<S>) -> Router<S>;
    // unknown path → 404 empty; known path + unsupported method → 404 empty (not axum's 405). Call on the final router.
pub fn request_body_limit(max_bytes: usize) -> RequestBodyLimitLayer;
    // Content-Length > max → 413 empty before routing; streamed bodies are cut at max (JsonBody → 413).
    // Scala: ArtworkStoragePolicy.uploadPartSize + 1 MiB (ApiHttpServer.RequestHeadroom).
pub fn payload_too_large() -> Response;               // 413, empty
pub fn is_length_limit_error(&axum::Error) -> bool;
pub const API_BASE: &str = "/api/v1";
```

### Rate limiting

```rust
pub struct RateLimit { pub per_client_max_requests: i32, pub global_max_requests: i32, pub window_seconds: i32,
                       pub trust_proxy_headers: bool }
impl RateLimit { pub const UPLOADS: RateLimit /* 200 / 6000 / 600 s */; pub const GUEST_SESSIONS: RateLimit /* 30 / 3000 / 600 s */; }
pub struct RateLimiter;  // fixed windows, per client (X-Real-IP, else first X-Forwarded-For, only if trusted) + global "*"
impl RateLimiter {
    pub fn new(cfg: RateLimit) -> RateLimiter;                                         // system clock
    pub fn with_clock(cfg: RateLimit, clock: impl Fn() -> i64 + Send + Sync + 'static) -> RateLimiter; // epoch ms
    pub fn client_key(&self, &HeaderMap) -> Option<String>;
    pub fn allow(&self, &HeaderMap) -> bool;        // per-client first, then global (short-circuit like Scala)
    pub fn too_many_requests(&self) -> Response;    // 429, empty body, retry-after: <window_seconds>
    pub fn layer(self: &Arc<Self>) -> RateLimitLayer;   // tower layer for a MethodRouter / Router
}
pub struct FixedWindowCounter;  // new(max, window_ms), try_acquire(key, now_ms) -> bool
```

Like Scala, **one limiter instance per budget** is shared by every route it guards: the server builds
`Arc::new(RateLimiter::new(RateLimit::UPLOADS))` and `…GUEST_SESSIONS` once and hands them to both BFF route
builders; uploads (announcement + parts, storefront and backoffice) use the first, `POST /storefront/session` the
second. Tests pass tiny budgets (`RateLimit { per_client_max_requests: 1, trust_proxy_headers: true, ..RateLimit::GUEST_SESSIONS }`).

### Example handlers

```rust
use axum::{Json, Router, body::Body, routing::{get, post, put}};
use mp_api_kernel::server::*;
use mp_api_kernel::{BeginUploadRequest, UploadInstruction, UploadReceipt, conventions};

impl ApiErrorMessage for StorefrontError { fn api_message(&self) -> String { self.message() } }
type Failure = ApiFailure<StorefrontError>;

fn session_missing() -> Failure {
    let e = StorefrontError::IdentityFailure { error: IdentityError::SessionNotFound {} };
    let m = e.message();
    ApiFailure::of(e, m)                                    // 401 {"message":"Session not found or has been revoked",…}
}

// GET /api/v1/storefront/me/orders/{orderId}
async fn get_my_order(
    State(f): State<Arc<dyn StorefrontFacade>>,
    Seg(order_id): Seg<Parsed<OrderId>>,                   // 400 MalformedPath on " "
    Bearer(token): Bearer,
) -> Result<Json<OrderView>, Failure> {
    let token = token.ok_or_else(session_missing)?;
    Ok(Json(f.get_my_order(&token, &order_id).await?))     // `?`: StorefrontError → ApiFailure (status_of)
}

// POST /api/v1/storefront/uploads  (201, rate limited)
async fn begin_upload(
    State(f): State<Arc<dyn StorefrontFacade>>, Bearer(token): Bearer, JsonBody(r): JsonBody<BeginUploadRequest>,
) -> Result<Response, Failure> {
    let token = token.ok_or_else(session_missing)?;
    let ticket = f.begin_upload(&token, r.purpose, r.file_name, r.size_bytes).await?;
    let parts = |id: &UploadId| format!("/api/v1/storefront/uploads/{}/parts/", conventions::segment(id.value()));
    Ok(created(&UploadInstruction::of(&ticket, parts)))
}

// PUT /api/v1/storefront/uploads/{uploadId}/parts/{part}  (raw octets, rate limited)
async fn receive_part(
    State(f): State<Arc<dyn StorefrontFacade>>,
    Segs((upload_id, part)): Segs<(Parsed<UploadId>, PartNo)>,
    Bearer(token): Bearer,
    body: Body,
) -> Result<Json<UploadReceipt>, Failure> {
    consuming_body(body, part_size, |bytes| async move {
        let token = token.ok_or_else(session_missing)?;
        let progress = f.receive_upload(&token, &upload_id, part, bytes).await?;
        Ok(Json(UploadReceipt::of(&progress)))
    }).await
}

// DELETE … → 204
async fn delete_draft(/* … */) -> Result<Response, Failure> { /* f.delete_draft_artwork(…).await?; */ Ok(no_content()) }

let uploads = Arc::new(RateLimiter::new(RateLimit::UPLOADS));       // built once by the server
let sessions = Arc::new(RateLimiter::new(RateLimit::GUEST_SESSIONS));
let storefront = Router::new()
    .route("/me/orders/{orderId}", get(get_my_order))
    .route("/uploads", post(begin_upload).layer(uploads.layer()))
    .route("/uploads/{uploadId}/parts/{part}", put(receive_part).layer(uploads.layer()))
    .route("/session", post(create_session).layer(sessions.layer()))
    .with_state(facade);
let app = api_fallbacks(Router::new().nest("/api/v1/storefront", storefront))
    .layer(request_body_limit(part_size_bytes + 1024 * 1024));    // CORS etc. outside (server crate)
```

## Tests

- `tests/wire_format.rs` — every file of `rust/fixtures/api-kernel/` (and a check that none is left without a
  test), the BFF `ApiError-*.json` envelopes, `kind` first, `UploadInstruction::of` (= the Scala fixture),
  `UploadReceipt::of` ⇄ `progress`.
- `tests/status_of.rs` — `status_of` vs every recorded Scala status (see above).
- `tests/http_transcripts.rs` — replays transcripts through a router built from these helpers and compares status,
  `content-type` / `retry-after` / `content-length` and body: all 10 malformed-body cases (incomplete JSON, missing
  field, refused opaque value, unknown enum case, unknown wrapped-sum case, bare string for a wrapped sum, wrong
  field types, `text/plain`, empty body), all 6 malformed path cases (endpoint + plain routes), unknown route,
  unsupported method, 413, 429 + `retry-after`, an error envelope via `?`; plus `consuming_body` draining, bearer
  parsing, `download` headers, 204 answers, 413 for streamed JSON over the limit.
- Unit tests: `segment` (Java `URLEncoder`), `BlobPaths`, the rate limiter (port of `UploadLimitsSpec`'s limiter
  case), jsoniter token offsets, zio-http `MediaType` text.

## Deviations / left out

- **jsoniter error texts** are reconstructed from serde's error (kind, position): exact for every malformed body
  recorded from Scala (see above), the closest jsoniter reason otherwise (`expected '"'`, `expected '{'`,
  `expected '[' or null`, `illegal number`, `illegal boolean`, `illegal discriminator`, `missing required field
  "x"`, `duplicated field "x"`, `expected end of input`; validation messages of opaque types pass through). Clients
  only show / log these texts.
- **zio-http `MediaType` text** for a refused content type is exact for `text/plain` (recorded) and a few common
  types; others print `MediaType(<main>,<sub>,false,false,List(),Map(),Map(<params>))`.
- **Oversized bodies without `Content-Length`** (chunked): `JsonBody` answers 413 like Scala; a streamed octet body
  ends with a `BlobError::StorageFailure` instead (zio-http, with request streaming disabled, refuses such a body
  with 413 before the handler). The frontend always sends `Content-Length`.
- The octet body's `Content-Type` is not checked (zio-http's `octets` codec only declares
  `application/octet-stream`; the frontend always sends it).
- `status_of` uses the field-name rule above instead of runtime class names (equivalent on all current types).
- `Failure.*` per-status classes, `RouteRegistry`, `withErrors` and the zio-schema `HttpContentCodec` plumbing are
  zio-http specifics with no axum counterpart; the `RateLimiter` reads the system clock (as Scala) — tests inject a
  clock with `with_clock`.
- **OpenAPI** (`RouteRegistry` → `/openapi.json`, `/docs`) is not ported. Follow-up: serve the recorded document
  `rust/fixtures/http/openapi.json` statically from the server, or generate one (e.g. `utoipa`) once the BFF routes
  exist.
