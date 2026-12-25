//! Port of `RateLimiter.scala`: fixed-window throttling of a group of routes (429 + `Retry-After`).

use std::collections::HashMap;
use std::sync::{Arc, Mutex};
use std::task::{Context, Poll};

use axum::body::Body;
use axum::response::{IntoResponse, Response};
use futures::future::BoxFuture;
use http::{HeaderMap, HeaderValue, Request, StatusCode, header};
use tower::{Layer, Service};

/// Fixed-window throttling settings for a group of routes.
///
/// Behind a reverse proxy the peer address is the proxy's, so a per-client budget needs a proxy that sets
/// `X-Real-IP` / `X-Forwarded-For` (`trust_proxy_headers = true`; never enable it without such a proxy, the headers
/// are client-controlled otherwise). The global budget always applies and caps the total volume.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct RateLimit {
    pub per_client_max_requests: i32,
    pub global_max_requests: i32,
    pub window_seconds: i32,
    pub trust_proxy_headers: bool,
}

impl RateLimit {
    /// Artwork uploads: announcements and parts alike (200 per client / 6000 overall per 10 minutes).
    pub const UPLOADS: RateLimit = RateLimit {
        per_client_max_requests: 200,
        global_max_requests: 6000,
        window_seconds: 600,
        trust_proxy_headers: false,
    };

    /// Guest sessions (`POST /storefront/session`): every one is a database row until it expires (30 per client /
    /// 3000 overall per 10 minutes).
    pub const GUEST_SESSIONS: RateLimit = RateLimit {
        per_client_max_requests: 30,
        global_max_requests: 3000,
        window_seconds: 600,
        trust_proxy_headers: false,
    };
}

#[derive(Debug, Clone, Copy)]
struct Window {
    start: i64,
    seen: i32,
}

/// Fixed-window request counter per key (thread-safe, in-process — one budget per server instance).
#[derive(Debug)]
pub struct FixedWindowCounter {
    max_requests: i32,
    window_millis: i64,
    windows: Mutex<HashMap<String, Window>>,
}

impl FixedWindowCounter {
    pub fn new(max_requests: i32, window_millis: i64) -> FixedWindowCounter {
        FixedWindowCounter {
            max_requests,
            window_millis,
            windows: Mutex::new(HashMap::new()),
        }
    }

    /// Counts a request for `key` at `now_millis`; `false` = budget exhausted for the current window.
    pub fn try_acquire(&self, key: &str, now_millis: i64) -> bool {
        let mut windows = self.windows.lock().expect("rate limiter lock");
        if windows.len() > 50_000 {
            windows.retain(|_, w| now_millis - w.start < self.window_millis);
        }
        let entry = windows.entry(key.to_string()).or_insert(Window {
            start: now_millis,
            seen: 0,
        });
        if now_millis - entry.start >= self.window_millis {
            *entry = Window {
                start: now_millis,
                seen: 0,
            };
        }
        entry.seen = (entry.seen + 1).min(self.max_requests.saturating_add(1));
        entry.seen <= self.max_requests
    }
}

type Clock = Arc<dyn Fn() -> i64 + Send + Sync>;

/// Answers `429 Too Many Requests` (empty body, `Retry-After: <window seconds>`) once a client's or the global
/// budget is spent. Use [`RateLimiter::layer`] on the throttled routes.
pub struct RateLimiter {
    cfg: RateLimit,
    per_client: FixedWindowCounter,
    global: FixedWindowCounter,
    clock: Clock,
}

impl std::fmt::Debug for RateLimiter {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("RateLimiter")
            .field("cfg", &self.cfg)
            .finish()
    }
}

impl RateLimiter {
    /// A limiter on the system clock.
    pub fn new(cfg: RateLimit) -> RateLimiter {
        RateLimiter::with_clock(cfg, || {
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .map(|d| d.as_millis() as i64)
                .unwrap_or(0)
        })
    }

    /// A limiter reading the time (epoch milliseconds) from `clock` (tests).
    pub fn with_clock(
        cfg: RateLimit,
        clock: impl Fn() -> i64 + Send + Sync + 'static,
    ) -> RateLimiter {
        let window_millis = cfg.window_seconds as i64 * 1000;
        RateLimiter {
            cfg,
            per_client: FixedWindowCounter::new(cfg.per_client_max_requests, window_millis),
            global: FixedWindowCounter::new(cfg.global_max_requests, window_millis),
            clock: Arc::new(clock),
        }
    }

    pub fn config(&self) -> RateLimit {
        self.cfg
    }

    /// Client key from proxy headers, when trusted: `X-Real-IP`, else the first `X-Forwarded-For` entry (trimmed,
    /// non-empty).
    pub fn client_key(&self, headers: &HeaderMap) -> Option<String> {
        if !self.cfg.trust_proxy_headers {
            return None;
        }
        let text = |name: &str| headers.get(name).and_then(|v| v.to_str().ok());
        text("X-Real-IP")
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .or_else(|| {
                text("X-Forwarded-For")
                    .and_then(|v| v.split(',').next())
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
            })
            .map(str::to_string)
    }

    /// Counts one request; `false` = reject. The per-client budget is checked first so one client cannot drain the
    /// global one.
    pub fn allow(&self, headers: &HeaderMap) -> bool {
        let now = (self.clock)();
        let client_ok = match self.client_key(headers) {
            Some(k) => self.per_client.try_acquire(&k, now),
            None => true,
        };
        client_ok && self.global.try_acquire("*", now)
    }

    /// The 429 answer: empty body, `Retry-After: <window seconds>`.
    pub fn too_many_requests(&self) -> Response {
        let mut response = StatusCode::TOO_MANY_REQUESTS.into_response();
        response.headers_mut().insert(
            header::RETRY_AFTER,
            HeaderValue::from(self.cfg.window_seconds),
        );
        response
    }

    /// The tower layer throttling the routes it wraps (e.g. `post(handler).layer(limiter.layer())`; the limiter is
    /// shared by every route the same `Arc` is layered on).
    pub fn layer(self: &Arc<Self>) -> RateLimitLayer {
        RateLimitLayer {
            limiter: self.clone(),
        }
    }
}

#[derive(Debug, Clone)]
pub struct RateLimitLayer {
    limiter: Arc<RateLimiter>,
}

impl RateLimitLayer {
    pub fn new(limiter: Arc<RateLimiter>) -> RateLimitLayer {
        RateLimitLayer { limiter }
    }
}

impl<S> Layer<S> for RateLimitLayer {
    type Service = RateLimited<S>;
    fn layer(&self, inner: S) -> Self::Service {
        RateLimited {
            inner,
            limiter: self.limiter.clone(),
        }
    }
}

#[derive(Debug, Clone)]
pub struct RateLimited<S> {
    inner: S,
    limiter: Arc<RateLimiter>,
}

impl<S> Service<Request<Body>> for RateLimited<S>
where
    S: Service<Request<Body>, Response = Response> + Clone + Send + 'static,
    S::Future: Send + 'static,
{
    type Response = Response;
    type Error = S::Error;
    type Future = BoxFuture<'static, Result<Response, S::Error>>;

    fn poll_ready(&mut self, cx: &mut Context<'_>) -> Poll<Result<(), Self::Error>> {
        self.inner.poll_ready(cx)
    }

    fn call(&mut self, req: Request<Body>) -> Self::Future {
        if !self.limiter.allow(req.headers()) {
            let response = self.limiter.too_many_requests();
            return Box::pin(async move { Ok(response) });
        }
        Box::pin(self.inner.call(req))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::atomic::{AtomicI64, Ordering};

    fn headers(ip: &str) -> HeaderMap {
        let mut h = HeaderMap::new();
        h.insert("X-Real-IP", ip.parse().unwrap());
        h
    }

    /// Port of `UploadLimitsSpec` (the rate-limiter part).
    #[test]
    fn per_client_then_global_budget_with_window_reset() {
        let now = Arc::new(AtomicI64::new(0));
        let clock = now.clone();
        let limiter = RateLimiter::with_clock(
            RateLimit {
                per_client_max_requests: 1,
                global_max_requests: 3,
                window_seconds: 10,
                trust_proxy_headers: true,
            },
            move || clock.load(Ordering::SeqCst),
        );
        assert!(limiter.allow(&headers("1.1.1.1")));
        assert!(!limiter.allow(&headers("1.1.1.1"))); // per-client budget spent
        assert!(limiter.allow(&headers("2.2.2.2")));
        assert!(limiter.allow(&headers("3.3.3.3")));
        assert!(!limiter.allow(&headers("4.4.4.4"))); // global budget spent
        now.store(10_000, Ordering::SeqCst); // next window
        assert!(limiter.allow(&headers("1.1.1.1")));
    }

    #[test]
    fn proxy_headers_are_ignored_unless_trusted() {
        let untrusted = RateLimiter::new(RateLimit::UPLOADS);
        assert_eq!(untrusted.client_key(&headers("1.1.1.1")), None);
        let trusted = RateLimiter::new(RateLimit {
            trust_proxy_headers: true,
            ..RateLimit::UPLOADS
        });
        let mut h = HeaderMap::new();
        h.insert("X-Forwarded-For", " 5.5.5.5 , 6.6.6.6".parse().unwrap());
        assert_eq!(trusted.client_key(&h), Some("5.5.5.5".to_string()));
        assert_eq!(
            trusted.client_key(&headers(" 7.7.7.7 ")),
            Some("7.7.7.7".to_string())
        );
    }
}
