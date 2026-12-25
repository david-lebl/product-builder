//! The HTTP server assembly (Scala `apps/server/core` `ApiHttpServer`, `SystemRoutes`, `HttpConfig`, `Throttles`):
//! both BFF routers + the system routes on one axum router, the request body limit, CORS, and binding.

use std::net::SocketAddr;
use std::sync::Arc;

use axum::Router;
use axum::body::Body;
use axum::extract::{Path, Request, State};
use axum::middleware::{self, Next};
use axum::response::{IntoResponse, Response};
use axum::routing::get;
use http::{HeaderMap, HeaderValue, Method, StatusCode, header};
use mp_api_kernel::HealthStatus;
use mp_api_kernel::server::{
    RateLimit, RateLimiter, api_fallbacks, download, json_response, not_found, request_body_limit,
};
use mp_artwork::{ArtworkStoragePolicy, StagingArea};
use mp_backoffice::BackofficeFacade;
use mp_design::{DesignAssetArea, ProductionArea};
use mp_shared::{BlobContent, BlobInfo, BlobKey, BlobStorage, ByteSize, FileFormat};
use mp_storefront::StorefrontFacade;
use mp_wiring::Readiness;
use tokio::net::TcpListener;

/// Scala `ApiHttpServer.ApiTitle`.
pub const API_TITLE: &str = "PrintCraft Platform API";
/// Scala `ApiHttpServer.ApiVersion` (reported by `/healthz` / `/readyz`).
pub const API_VERSION: &str = "1.0.0";

/// Where the server listens, and which browser origin CORS allows.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct HttpConfig {
    pub host: String,
    /// `0` binds a free port (tests); the env reader only accepts 1..65535.
    pub port: u16,
    /// Allowed browser origin for CORS: `*` (any) or exactly one origin.
    pub cors_origin: String,
}

impl Default for HttpConfig {
    fn default() -> Self {
        HttpConfig {
            host: "0.0.0.0".to_string(),
            port: 8080,
            cors_origin: "*".to_string(),
        }
    }
}

/// Rate limiters of the throttled route groups (one shared instance per budget, like Scala).
#[derive(Clone, Default)]
pub struct Throttles {
    /// `POST …/uploads` + `PUT …/uploads/{id}/parts/{n}` of both BFFs.
    pub uploads: Option<Arc<RateLimiter>>,
    /// `POST /api/v1/storefront/session`.
    pub guest_sessions: Option<Arc<RateLimiter>>,
}

impl Throttles {
    /// No throttling (tests that are not about it).
    pub fn off() -> Throttles {
        Throttles::default()
    }

    pub fn new(uploads: RateLimit, guest_sessions: RateLimit) -> Throttles {
        Throttles {
            uploads: Some(Arc::new(RateLimiter::new(uploads))),
            guest_sessions: Some(Arc::new(RateLimiter::new(guest_sessions))),
        }
    }

    /// The production budgets (`RateLimit.uploads`, `RateLimit.guestSessions`).
    pub fn standard() -> Throttles {
        Self::new(RateLimit::UPLOADS, RateLimit::GUEST_SESSIONS)
    }
}

/// Headroom above one upload part for every other body (JSON requests are a few KiB).
pub const REQUEST_HEADROOM: ByteSize = ByteSize::mib(1);

/// Largest request body the server accepts: one upload part plus [`REQUEST_HEADROOM`].
pub fn max_request_bytes(policy: &ArtworkStoragePolicy) -> usize {
    (policy.upload_part_size.to_bytes() + REQUEST_HEADROOM.to_bytes()).clamp(0, i32::MAX as i64)
        as usize
}

/// Every route: storefront + backoffice BFFs, the system routes (`/healthz`, `/readyz`, blob downloads) and the
/// API docs (`/openapi.json`, `/docs`), with zio-http's routing misses (empty 404s). The body limit and CORS are
/// added by [`app`].
pub fn routes(
    storefront: Arc<dyn StorefrontFacade>,
    backoffice: Arc<dyn BackofficeFacade>,
    blobs: Arc<dyn BlobStorage>,
    storage_label: &str,
    readiness: Readiness,
    throttles: &Throttles,
    policy: &ArtworkStoragePolicy,
) -> Router {
    let sf = mp_storefront::http::routes(
        storefront,
        throttles.uploads.clone(),
        throttles.guest_sessions.clone(),
        policy.upload_part_size,
    );
    let bo = mp_backoffice::routes(
        backoffice,
        throttles.uploads.clone(),
        policy.upload_part_size,
    );
    let system = system_routes(blobs, storage_label, readiness);
    api_fallbacks(sf.merge(bo).merge(system).merge(docs_routes()))
}

/// The service a server runs: `routes` + CORS (route responses) + the request body limit, with CORS preflights
/// answered before anything else (Scala `routes @@ cors(cfg)` on a server with `disableRequestStreaming(max)`).
pub fn app(routes: Router, http: &HttpConfig, policy: &ArtworkStoragePolicy) -> Router {
    let cors = Arc::new(Cors::new(&http.cors_origin));
    // `Router::layer` wraps every route separately (inside its method router), so the limit and the preflight
    // handling sit on an outer router whose only route is the inner one: they run before any routing.
    let inner = routes.route_layer(middleware::from_fn_with_state(cors.clone(), cors_headers));
    Router::new()
        .fallback_service(inner)
        .layer(request_body_limit(max_request_bytes(policy)))
        .layer(middleware::from_fn_with_state(cors, cors_preflight))
}

/// Binds `http.host:http.port` (port 0 = any free port); returns the listener and the bound address.
pub async fn bind(http: &HttpConfig) -> std::io::Result<(TcpListener, SocketAddr)> {
    let listener = TcpListener::bind((http.host.as_str(), http.port)).await?;
    let addr = listener.local_addr()?;
    Ok((listener, addr))
}

// ── System routes ───────────────────────────────────────────────────────────

#[derive(Clone)]
struct SystemState {
    blobs: Arc<dyn BlobStorage>,
    storage_label: String,
    readiness: Readiness,
}

impl SystemState {
    fn status(&self, s: &str) -> HealthStatus {
        HealthStatus {
            status: s.to_string(),
            storage: self.storage_label.clone(),
            version: API_VERSION.to_string(),
        }
    }
}

/// Health/readiness probes and public blob downloads (Scala `SystemRoutes`).
pub fn system_routes(
    blobs: Arc<dyn BlobStorage>,
    storage_label: &str,
    readiness: Readiness,
) -> Router {
    let state = SystemState {
        blobs,
        storage_label: storage_label.to_string(),
        readiness,
    };
    Router::new()
        .route("/healthz", get(healthz))
        .route("/readyz", get(readyz))
        .route("/api/v1/blobs/{*key}", get(blob_download))
        .with_state(state)
}

async fn healthz(State(s): State<SystemState>) -> Response {
    json_response(StatusCode::OK, &s.status("ok"))
}

async fn readyz(State(s): State<SystemState>) -> Response {
    match (s.readiness)().await {
        Ok(()) => json_response(StatusCode::OK, &s.status("ready")),
        Err(_) => json_response(StatusCode::SERVICE_UNAVAILABLE, &s.status("unavailable")),
    }
}

/// `GET /api/v1/blobs/<storage key…>` streams a stored file straight from the store — never staged uploads
/// (`staging/`), private Design Studio photo originals (`designs/`) or backoffice-only manufacturing PDFs
/// (`production/`), which require authenticated BFF download endpoints.
async fn blob_download(State(s): State<SystemState>, Path(key): Path<String>) -> Response {
    let key = match BlobKey::new(key.trim_end_matches('/')) {
        Ok(k)
            if !StagingArea::contains(&k)
                && !DesignAssetArea::contains(&k)
                && !ProductionArea::contains(&k) =>
        {
            k
        }
        _ => return not_found(),
    };
    match s.blobs.open(&key).await {
        Ok(Some(content)) => serve_blob(content),
        Ok(None) => not_found(),
        Err(e) => {
            tracing::warn!("Blob download of '{}' failed: {}", key.value(), e.message());
            StatusCode::SERVICE_UNAVAILABLE.into_response()
        }
    }
}

/// No scripts, plugins or network access for anything opened straight from the blob endpoint.
pub const BLOB_CSP: &str = "default-src 'none'; style-src 'unsafe-inline'; img-src data:; sandbox";

/// The streaming response for a stored object: its stored type, inline only for inline-safe formats and as an
/// attachment otherwise (SVG included), never sniffable, sandboxed (except PDFs: a sandbox CSP breaks the browsers'
/// built-in PDF viewers).
pub fn serve_blob(content: BlobContent) -> Response {
    let (content_type, disposition) = serving_headers(&content.info);
    let mut headers = vec![
        ("Content-Disposition", disposition.as_str()),
        ("X-Content-Type-Options", "nosniff"),
        ("Cross-Origin-Resource-Policy", "cross-origin"),
        ("Cache-Control", "private, max-age=3600"),
    ];
    if content_type != FileFormat::Pdf.mime_type() {
        headers.push(("Content-Security-Policy", BLOB_CSP));
    }
    download(content, &headers)
}

/// `Content-Type` and `Content-Disposition` for a stored object; the file name is the key's last segment.
pub fn serving_headers(info: &BlobInfo) -> (String, String) {
    let inline = FileFormat::from_media_type(&info.content_type).is_some_and(|f| f.inline_safe());
    let file_name: String = info
        .key
        .file_name()
        .chars()
        .map(|c| {
            if c.is_ascii_alphanumeric() || matches!(c, '.' | '_' | '-') {
                c
            } else {
                '_'
            }
        })
        .collect();
    let kind = if inline { "inline" } else { "attachment" };
    (
        info.content_type.value().to_string(),
        format!("{kind}; filename=\"{file_name}\""),
    )
}

// ── API docs ────────────────────────────────────────────────────────────────

/// The OpenAPI document of the Scala server (`rust/fixtures/http/openapi.json`, exported from the zio-http
/// endpoints) — a **static snapshot** served as is: regenerate the fixtures when routes change.
const OPENAPI_SNAPSHOT: &str = include_str!("../../../fixtures/http/openapi.json");

/// The snapshot, compacted like zio-http's `OpenAPI.toJson`.
pub fn openapi_json() -> &'static str {
    static COMPACT: std::sync::LazyLock<String> = std::sync::LazyLock::new(|| {
        let value: serde_json::Value =
            serde_json::from_str(OPENAPI_SNAPSHOT).expect("the OpenAPI snapshot is JSON");
        serde_json::to_string(&value).expect("JSON values serialize")
    });
    &COMPACT
}

/// Swagger UI (from a CDN) rendering `/openapi.json` (Scala `SystemRoutes.swaggerUi`).
pub const SWAGGER_UI: &str = r##"<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8"/>
  <meta name="viewport" content="width=device-width, initial-scale=1"/>
  <title>PrintCraft Platform API</title>
  <link rel="stylesheet" href="https://cdn.jsdelivr.net/npm/swagger-ui-dist@5.17.14/swagger-ui.css"/>
</head>
<body>
  <div id="swagger-ui"></div>
  <script src="https://cdn.jsdelivr.net/npm/swagger-ui-dist@5.17.14/swagger-ui-bundle.js"></script>
  <script>window.ui = SwaggerUIBundle({ url: "/openapi.json", dom_id: "#swagger-ui" });</script>
</body>
</html>
"##;

/// `/openapi.json` and the Swagger UI page at `/docs` (Scala `SystemRoutes.docs`).
pub fn docs_routes() -> Router {
    Router::new()
        .route(
            "/openapi.json",
            get(|| async {
                (
                    [(
                        header::CONTENT_TYPE,
                        HeaderValue::from_static("application/json"),
                    )],
                    openapi_json(),
                )
                    .into_response()
            }),
        )
        .route(
            "/docs",
            get(|| async {
                (
                    [(
                        header::CONTENT_TYPE,
                        HeaderValue::from_static("text/html; charset=utf-8"),
                    )],
                    SWAGGER_UI,
                )
                    .into_response()
            }),
        )
}

// ── CORS (zio-http `Middleware.cors` with the Scala `ApiHttpServer.cors` config) ──

/// Header names a preflight may ask for. zio-http compares them case-sensitively against this list, so both the
/// canonical and the lower-case spelling are listed (browsers send lower case, other clients canonical).
const ALLOWED_HEADER_NAMES: [&str; 3] = ["Content-Type", "Authorization", "X-Order-Key"];

struct Cors {
    /// `None` = any origin (`*`).
    origin: Option<String>,
    allowed_headers: Vec<String>,
}

impl Cors {
    fn new(cors_origin: &str) -> Cors {
        let allowed_headers = ALLOWED_HEADER_NAMES
            .iter()
            .map(|n| n.to_string())
            .chain(ALLOWED_HEADER_NAMES.iter().map(|n| n.to_lowercase()))
            .collect();
        Cors {
            origin: (cors_origin != "*").then(|| cors_origin.to_string()),
            allowed_headers,
        }
    }

    /// `Access-Control-Allow-Origin` for a request's `Origin`, or `None` when the origin is not allowed.
    fn allow_origin(&self, headers: &HeaderMap) -> Option<HeaderValue> {
        let origin = headers.get(header::ORIGIN)?;
        match &self.origin {
            None => Some(HeaderValue::from_static("*")),
            Some(allowed) => {
                let raw = origin.to_str().ok()?.trim();
                (raw == allowed).then(|| origin.clone())
            }
        }
    }

    fn common_headers(target: &mut HeaderMap, allow_origin: HeaderValue) {
        target.insert(header::ACCESS_CONTROL_ALLOW_ORIGIN, allow_origin);
        target.insert(
            header::ACCESS_CONTROL_ALLOW_METHODS,
            HeaderValue::from_static("*"),
        );
        target.insert(
            header::ACCESS_CONTROL_ALLOW_CREDENTIALS,
            HeaderValue::from_static("false"),
        );
    }
}

/// `OPTIONS` on any path: a preflight (`Origin` + `Access-Control-Request-Method`) from an allowed origin → 204 with
/// the CORS headers and the requested headers that are allowed; anything else → empty 404.
async fn cors_preflight(State(cors): State<Arc<Cors>>, request: Request, next: Next) -> Response {
    if request.method() != Method::OPTIONS {
        let mut response = next.run(request).await;
        // A known path with an unsupported method is a routing miss in zio-http (empty 404, no handler ran):
        // drop what axum's method router adds to it (`allow`, and the route's CORS headers).
        if response.status() == StatusCode::NOT_FOUND
            && response.headers().contains_key(header::ALLOW)
        {
            let h = response.headers_mut();
            for name in [
                header::ALLOW,
                header::ACCESS_CONTROL_ALLOW_ORIGIN,
                header::ACCESS_CONTROL_ALLOW_METHODS,
                header::ACCESS_CONTROL_ALLOW_CREDENTIALS,
                header::ACCESS_CONTROL_EXPOSE_HEADERS,
            ] {
                h.remove(name);
            }
        }
        return response;
    }
    let headers = request.headers();
    let method_ok = headers
        .get(header::ACCESS_CONTROL_REQUEST_METHOD)
        .and_then(|v| v.to_str().ok())
        .is_some_and(|m| Method::from_bytes(m.trim().as_bytes()).is_ok());
    let allow_origin = cors.allow_origin(headers);
    let (true, Some(allow_origin)) = (method_ok, allow_origin) else {
        return not_found();
    };
    let mut requested: Vec<&str> = Vec::new();
    for value in headers.get_all(header::ACCESS_CONTROL_REQUEST_HEADERS) {
        for name in value.to_str().unwrap_or("").split(',') {
            let name = name.trim();
            if !name.is_empty() && !requested.contains(&name) {
                requested.push(name);
            }
        }
    }
    let allowed: Vec<&str> = requested
        .into_iter()
        .filter(|n| cors.allowed_headers.iter().any(|a| a == n))
        .collect();
    let mut response = Response::new(Body::empty());
    *response.status_mut() = StatusCode::NO_CONTENT;
    let h = response.headers_mut();
    Cors::common_headers(h, allow_origin);
    if !allowed.is_empty()
        && let Ok(v) = HeaderValue::from_str(&allowed.join(", "))
    {
        h.insert(header::ACCESS_CONTROL_ALLOW_HEADERS, v);
    }
    response
}

/// Route responses to a request from an allowed origin carry the CORS headers plus `Access-Control-Expose-Headers: *`.
async fn cors_headers(State(cors): State<Arc<Cors>>, request: Request, next: Next) -> Response {
    let allow_origin = cors.allow_origin(request.headers());
    let mut response = next.run(request).await;
    if let Some(allow_origin) = allow_origin {
        let h = response.headers_mut();
        Cors::common_headers(h, allow_origin);
        h.insert(
            header::ACCESS_CONTROL_EXPOSE_HEADERS,
            HeaderValue::from_static("*"),
        );
    }
    response
}
