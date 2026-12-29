package apikernel

import (
	"net/http"
	"strings"
	"sync"
	"time"

	"mpbuilder/shared"
)

// RateLimit is a budget of requests per fixed window, for each client and in total.
type RateLimit struct {
	PerClient int
	Global    int
	Window    time.Duration
	// TrustProxyHeaders identifies clients by X-Real-IP or X-Forwarded-For. Without it only the global budget applies:
	// behind a proxy every request has the proxy's address, and without a proxy the client controls the headers.
	TrustProxyHeaders bool
}

var (
	// UploadsLimit covers announcing a file and sending each of its parts.
	UploadsLimit = RateLimit{PerClient: 200, Global: 6000, Window: 10 * time.Minute}
	// GuestSessionsLimit covers starting a guest session, which stores a row until it expires.
	GuestSessionsLimit = RateLimit{PerClient: 30, Global: 3000, Window: 10 * time.Minute}
)

// RateLimiter answers 429 once a budget is spent. All routes sharing a budget share one limiter. A nil limiter allows
// everything.
type RateLimiter struct {
	limit   RateLimit
	mu      sync.Mutex
	global  window
	clients map[string]window
}

type window struct {
	start shared.Instant
	seen  int
}

func NewRateLimiter(limit RateLimit) *RateLimiter {
	return &RateLimiter{limit: limit, clients: map[string]window{}}
}

// Limit guards an endpoint.
func (l *RateLimiter) Limit(e Endpoint) Endpoint {
	if l == nil {
		return e
	}
	return func(r *http.Request) (any, error) {
		if !l.allow(r) {
			return nil, throttled(l.limit.Window / time.Second)
		}
		return e(r)
	}
}

// Windows of departed clients are dropped only when there are this many.
const maxClientWindows = 50_000

// allow checks the client first, so that one client cannot drain the global budget.
func (l *RateLimiter) allow(r *http.Request) bool {
	now := shared.Now(r.Context())
	client := l.client(r.Header)
	l.mu.Lock()
	defer l.mu.Unlock()
	if client != "" {
		if len(l.clients) > maxClientWindows {
			for key, w := range l.clients {
				if now.Since(w.start) >= l.limit.Window {
					delete(l.clients, key)
				}
			}
		}
		w := l.count(l.clients[client], now)
		l.clients[client] = w
		if w.seen > l.limit.PerClient {
			return false
		}
	}
	l.global = l.count(l.global, now)
	return l.global.seen <= l.limit.Global
}

func (l *RateLimiter) count(w window, now shared.Instant) window {
	if now.Since(w.start) >= l.limit.Window {
		return window{now, 1}
	}
	w.seen++
	return w
}

func (l *RateLimiter) client(h http.Header) string {
	if !l.limit.TrustProxyHeaders {
		return ""
	}
	if ip := strings.TrimSpace(h.Get("X-Real-IP")); ip != "" {
		return ip
	}
	first, _, _ := strings.Cut(h.Get("X-Forwarded-For"), ",")
	return strings.TrimSpace(first)
}
