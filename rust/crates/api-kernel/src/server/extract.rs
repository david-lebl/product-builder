//! Request extractors reproducing the zio-http endpoint decoding of the Scala server (`ApiServer`).

use std::convert::Infallible;
use std::fmt::Display;
use std::future::Future;
use std::marker::PhantomData;
use std::str::FromStr;
use std::sync::{Arc, Mutex};

use axum::body::{Body, BodyDataStream};
use axum::extract::{
    FromRequest, FromRequestParts, MatchedPath, OriginalUri, RawPathParams, Request,
};
use axum::response::Response;
use bytes::Bytes;
use futures::StreamExt;
use http::request::Parts;
use http::{HeaderMap, header};
use mp_identity::SessionToken;
use mp_shared::{BlobError, ByteSize, ByteStream};
use serde::de::DeserializeOwned;

use super::body_limit::{is_length_limit_error, payload_too_large};
use super::malformed::{
    malformed_body, malformed_content_type, malformed_json_body, malformed_path,
    malformed_path_segment,
};

// ── Headers ─────────────────────────────────────────────────────────────────

/// `Authorization: Bearer <token>` → session token (Scala `ApiServer.bearerToken`): the header is trimmed, must
/// start with `Bearer ` (case-insensitive), the rest is trimmed and validated as a [`SessionToken`]. Absent or
/// malformed → `None`.
pub fn bearer_token(header: Option<&str>) -> Option<SessionToken> {
    let h = header?.trim();
    let prefix = h.get(..7)?;
    if !prefix.eq_ignore_ascii_case("Bearer ") {
        return None;
    }
    SessionToken::new(h[7..].trim()).ok()
}

/// The first value of header `name` as text (`None` when absent or not valid UTF-8) — Scala
/// `HeaderCodec.headerAs[String](name).optional`.
pub fn header_string(headers: &HeaderMap, name: &str) -> Option<String> {
    headers
        .get(name)
        .and_then(|v| v.to_str().ok())
        .map(str::to_string)
}

/// Extractor: the bearer session token of the request, if any (never rejects; the handler decides whether a
/// missing token is a 401 and which error it is).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Bearer(pub Option<SessionToken>);

impl<S: Send + Sync> FromRequestParts<S> for Bearer {
    type Rejection = Infallible;

    async fn from_request_parts(parts: &mut Parts, _state: &S) -> Result<Bearer, Infallible> {
        let header = parts
            .headers
            .get(header::AUTHORIZATION)
            .and_then(|v| v.to_str().ok());
        Ok(Bearer(bearer_token(header)))
    }
}

// ── Path segments ───────────────────────────────────────────────────────────

/// How one path segment decodes (Scala `ApiServer.opaque` / `enumSegment` path codecs). The error text is the
/// `<detail>` of the `MalformedPath` message.
///
/// Implemented by **decoder marker types**, so a BFF crate can declare decoders for foreign types:
/// [`Parsed<T>`] covers every `T: FromStr` (all `string_id!` ids: the validator message; all `named_enum!` enums:
/// `unknown value '<raw>'`; `String`); for anything else write a local marker:
///
/// ```ignore
/// pub struct PartNo;
/// impl SegmentCodec for PartNo {
///     type Output = mp_artwork::PartNumber;
///     fn decode(raw: &str) -> Result<Self::Output, String> { mp_artwork::PartNumber::parse(raw) }
/// }
/// ```
pub trait SegmentCodec {
    type Output;
    fn decode(raw: &str) -> Result<Self::Output, String>;
}

/// Decodes a segment with `T::from_str`, the error's `Display` as the detail.
pub struct Parsed<T>(PhantomData<T>);

impl<T> SegmentCodec for Parsed<T>
where
    T: FromStr,
    T::Err: Display,
{
    type Output = T;
    fn decode(raw: &str) -> Result<T, String> {
        raw.parse::<T>().map_err(|e| e.to_string())
    }
}

/// A list of segment decoders, one per path parameter of the route, in path order (tuples of [`SegmentCodec`]s).
pub trait SegmentCodecs {
    type Output;
    /// Decodes `raws` in order; on failure, the index of the failing segment and the detail.
    fn decode_all(raws: &[&str]) -> Result<Self::Output, (usize, String)>;
}

macro_rules! segment_tuple {
    ($n:literal; $($c:ident $i:tt),+) => {
        impl<$($c: SegmentCodec),+> SegmentCodecs for ($($c,)+) {
            type Output = ($($c::Output,)+);
            fn decode_all(raws: &[&str]) -> Result<Self::Output, (usize, String)> {
                if raws.len() != $n {
                    return Err((0, format!("expected {} path segments, got {}", $n, raws.len())));
                }
                Ok(($($c::decode(raws[$i]).map_err(|e| ($i, e))?,)+))
            }
        }
    };
}
segment_tuple!(1; A 0);
segment_tuple!(2; A 0, B 1);
segment_tuple!(3; A 0, B 1, C 2);
segment_tuple!(4; A 0, B 1, C 2, D 3);

/// Which zio-http route kind a path extractor imitates (its `MalformedPath` message differs).
pub trait RouteKind {
    fn rejection(parts: &Parts, raw: &str, detail: &str) -> Response;
}

/// Endpoint routes (`Endpoint(Method.GET / … / cap[X]("x"))`): 400 `"Malformed path <decoded path> failed to
/// decode using <route template>: <detail>"`.
pub struct EndpointRoute;

/// Plain routes (Scala `ApiServer.pathSegment`, used by the streamed downloads): 400
/// `"Malformed path segment '<raw>': <detail>"`.
pub struct PlainRoute;

impl RouteKind for EndpointRoute {
    fn rejection(parts: &Parts, _raw: &str, detail: &str) -> Response {
        let uri = parts
            .extensions
            .get::<OriginalUri>()
            .map(|o| o.0.clone())
            .unwrap_or_else(|| parts.uri.clone());
        let path = percent_decode(uri.path());
        let template = parts
            .extensions
            .get::<MatchedPath>()
            .map(|m| m.as_str().to_string())
            .unwrap_or_else(|| uri.path().to_string());
        malformed_path(&path, &template, detail)
    }
}

impl RouteKind for PlainRoute {
    fn rejection(_parts: &Parts, raw: &str, detail: &str) -> Response {
        malformed_path_segment(raw, detail)
    }
}

/// Decodes the route's path parameters with the tuple of [`SegmentCodec`]s `C` (one per parameter, in path
/// order); the first segment that fails is answered with zio-http's 400 `MalformedPath` body for route kind `K`
/// ([`EndpointRoute`] / [`PlainRoute`]). The extractors [`Seg`], [`Segs`], [`PlainSeg`], [`PlainSegs`] call it.
pub async fn decode_path<C, K, S>(parts: &mut Parts, state: &S) -> Result<C::Output, Response>
where
    C: SegmentCodecs,
    K: RouteKind,
    S: Send + Sync,
{
    let params = match RawPathParams::from_request_parts(parts, state).await {
        Ok(params) => params,
        Err(rejection) => {
            let raw = parts.uri.path().to_string();
            return Err(K::rejection(parts, &raw, &rejection.body_text()));
        }
    };
    let raws: Vec<&str> = params.iter().map(|(_, v)| v).collect();
    C::decode_all(&raws).map_err(|(i, detail)| {
        let raw = raws.get(i).copied().unwrap_or("");
        K::rejection(parts, raw, &detail)
    })
}

/// Extractor: the only path parameter of an **endpoint** route, e.g. `Seg(order_id): Seg<Parsed<OrderId>>`.
/// Put path extractors **first** in the handler's arguments (zio-http decodes the path before headers / body).
pub struct Seg<C: SegmentCodec>(pub C::Output);

/// Extractor: several path parameters of an **endpoint** route, as a tuple in path order, e.g.
/// `Segs((from, to)): Segs<(Parsed<Currency>, Parsed<Currency>)>`.
pub struct Segs<C: SegmentCodecs>(pub C::Output);

/// Extractor: the only path parameter of a **plain** (download) route (`"Malformed path segment '<raw>': …"`).
pub struct PlainSeg<C: SegmentCodec>(pub C::Output);

/// Extractor: several path parameters of a **plain** (download) route.
pub struct PlainSegs<C: SegmentCodecs>(pub C::Output);

impl<C: SegmentCodec, S: Send + Sync> FromRequestParts<S> for Seg<C> {
    type Rejection = Response;
    async fn from_request_parts(parts: &mut Parts, state: &S) -> Result<Self, Response> {
        let (out,) = decode_path::<(C,), EndpointRoute, S>(parts, state).await?;
        Ok(Seg(out))
    }
}

impl<C: SegmentCodecs, S: Send + Sync> FromRequestParts<S> for Segs<C> {
    type Rejection = Response;
    async fn from_request_parts(parts: &mut Parts, state: &S) -> Result<Self, Response> {
        decode_path::<C, EndpointRoute, S>(parts, state)
            .await
            .map(Segs)
    }
}

impl<C: SegmentCodec, S: Send + Sync> FromRequestParts<S> for PlainSeg<C> {
    type Rejection = Response;
    async fn from_request_parts(parts: &mut Parts, state: &S) -> Result<Self, Response> {
        let (out,) = decode_path::<(C,), PlainRoute, S>(parts, state).await?;
        Ok(PlainSeg(out))
    }
}

impl<C: SegmentCodecs, S: Send + Sync> FromRequestParts<S> for PlainSegs<C> {
    type Rejection = Response;
    async fn from_request_parts(parts: &mut Parts, state: &S) -> Result<Self, Response> {
        decode_path::<C, PlainRoute, S>(parts, state)
            .await
            .map(PlainSegs)
    }
}

/// Percent-decodes a URI path (invalid UTF-8 replaced), as zio-http prints a request path.
pub fn percent_decode(path: &str) -> String {
    let bytes = path.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%'
            && i + 2 < bytes.len()
            && let (Some(h), Some(l)) = (hex_val(bytes[i + 1]), hex_val(bytes[i + 2]))
        {
            out.push(h << 4 | l);
            i += 3;
            continue;
        }
        out.push(bytes[i]);
        i += 1;
    }
    String::from_utf8_lossy(&out).into_owned()
}

fn hex_val(b: u8) -> Option<u8> {
    match b {
        b'0'..=b'9' => Some(b - b'0'),
        b'a'..=b'f' => Some(b - b'a' + 10),
        b'A'..=b'F' => Some(b - b'A' + 10),
        _ => None,
    }
}

// ── JSON bodies ─────────────────────────────────────────────────────────────

/// Extractor: a JSON request body decoded with serde, refused exactly like zio-http + jsoniter refuse it:
/// a non-JSON `Content-Type` → 400 `MalformedBody` (`"MediaType: Some(MediaType(text,plain,…))"`), undecodable
/// bytes (also an empty body) → 400 `MalformedBody` with the jsoniter message and hex dump, a body over the
/// [`request_body_limit`](super::request_body_limit) → 413 with an empty body. A missing `Content-Type` is read as
/// JSON. Use it as the **last** handler argument.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct JsonBody<T>(pub T);

impl<T, S> FromRequest<S> for JsonBody<T>
where
    T: DeserializeOwned,
    S: Send + Sync,
{
    type Rejection = Response;

    async fn from_request(req: Request, _state: &S) -> Result<Self, Response> {
        if let Some(ct) = req.headers().get(header::CONTENT_TYPE) {
            let text = String::from_utf8_lossy(ct.as_bytes()).into_owned();
            let essence = text.split(';').next().unwrap_or("").trim();
            if !essence.eq_ignore_ascii_case("application/json") {
                return Err(malformed_content_type(&text));
            }
        }
        let bytes = read_body(req.into_body()).await?;
        serde_json::from_slice::<T>(&bytes)
            .map(JsonBody)
            .map_err(|e| malformed_json_body(&e, &bytes))
    }
}

/// Buffers a request body; a body over the configured limit → 413 (empty), any other read failure → 400
/// `MalformedBody`.
pub async fn read_body(body: Body) -> Result<Bytes, Response> {
    axum::body::to_bytes(body, usize::MAX).await.map_err(|e| {
        if is_length_limit_error(&e) {
            payload_too_large()
        } else {
            malformed_body(&e.to_string())
        }
    })
}

// ── Streamed octet bodies ───────────────────────────────────────────────────

/// A raw request body as a [`ByteStream`] (chunks as they arrive; a read failure — client gone, size limit —
/// ends the stream with `BlobError::StorageFailure`).
pub fn body_stream(body: Body) -> ByteStream {
    Box::pin(body.into_data_stream().map(|r| r.map_err(body_error)))
}

fn body_error(e: axum::Error) -> BlobError {
    BlobError::StorageFailure(format!("Reading the request body failed: {e}"))
}

/// Runs `f` over a streamed request `body` and, when it fails, reads and drops what is left of the body (up to
/// `max_discarded` bytes — the most a well-behaved client sends, e.g. one upload part) before the failure is
/// answered, so a client still sending the rest reads the answer instead of stalling on a full socket
/// (Scala `ApiServer.consumingBody`).
pub async fn consuming_body<A, E, F, Fut>(body: Body, max_discarded: ByteSize, f: F) -> Result<A, E>
where
    F: FnOnce(ByteStream) -> Fut,
    Fut: Future<Output = Result<A, E>>,
{
    let shared: Arc<Mutex<Option<BodyDataStream>>> =
        Arc::new(Mutex::new(Some(body.into_data_stream())));
    let stream: ByteStream = Box::pin(futures::stream::unfold(
        (shared.clone(), false),
        |(shared, failed)| async move {
            if failed {
                return None;
            }
            let mut inner = shared.lock().expect("body lock").take()?;
            let next = inner.next().await;
            shared.lock().expect("body lock").replace(inner);
            match next? {
                Ok(chunk) => Some((Ok(chunk), (shared, false))),
                Err(e) => Some((Err(body_error(e)), (shared, true))),
            }
        },
    ));
    let result = f(stream).await;
    if result.is_err() {
        let rest = shared.lock().expect("body lock").take();
        if let Some(mut rest) = rest {
            let max = max_discarded.to_bytes().max(0) as u64;
            let mut seen: u64 = 0;
            while seen < max {
                match rest.next().await {
                    Some(Ok(chunk)) => seen += chunk.len() as u64,
                    _ => break,
                }
            }
        }
    }
    result
}
