package apikernel

import (
	"net/http"
	"net/textproto"
	"slices"
	"strings"
)

type HandlerConfig struct {
	// MaxRequestBytes is the largest request body; a larger one is a 413.
	MaxRequestBytes int64
	// CorsOrigin is "*" or the one origin browsers may call from.
	CorsOrigin string
	// CorsHeaders are the request headers a preflight may ask for, in canonical spelling.
	CorsHeaders []string
}

// NewHandler puts what applies to every request in front of mux: the body limit, CORS, and an empty 404 for anything
// that is not a route, a wrong method on a known path included.
func NewHandler(mux *http.ServeMux, c HandlerConfig) http.Handler {
	// The catch-all keeps ServeMux from answering 405.
	mux.HandleFunc("/", func(w http.ResponseWriter, _ *http.Request) {
		for name := range corsHeaders {
			w.Header().Del(name) // CORS belongs to routes only
		}
		w.WriteHeader(http.StatusNotFound)
	})
	h := &handler{mux: mux, limit: c.MaxRequestBytes, origin: c.CorsOrigin}
	for _, name := range c.CorsHeaders {
		h.allowed = append(h.allowed, textproto.CanonicalMIMEHeaderKey(name), strings.ToLower(name))
	}
	return h
}

type handler struct {
	mux     *http.ServeMux
	limit   int64
	origin  string
	allowed []string
}

var corsHeaders = map[string][]string{
	"Access-Control-Allow-Origin":      {"*"},
	"Access-Control-Allow-Methods":     {"*"},
	"Access-Control-Allow-Credentials": {"false"},
	"Access-Control-Expose-Headers":    {"*"},
}

func (h *handler) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	switch {
	case r.ContentLength > h.limit:
		w.WriteHeader(http.StatusRequestEntityTooLarge)
		return
	case r.ContentLength < 0:
		r.Body = http.MaxBytesReader(w, r.Body, h.limit)
	}
	origin := r.Header["Origin"]
	if r.Method == http.MethodOptions {
		h.preflight(w, r, origin)
		return
	}
	if r.Method == http.MethodHead { // ServeMux would run the GET route
		w.WriteHeader(http.StatusNotFound)
		return
	}
	if len(r.URL.Path) > 1 && strings.HasSuffix(r.URL.Path, "/") {
		r = withoutTrailingSlash(r)
	}
	// ServeMux would redirect a path it can clean up.
	if path := r.URL.Path; strings.Contains(path, "//") || strings.Contains(path, "/.") {
		w.WriteHeader(http.StatusNotFound)
		return
	}
	if len(origin) > 0 && h.permits(origin[0]) {
		h.allow(w.Header(), origin)
	}
	h.mux.ServeHTTP(w, r)
}

func withoutTrailingSlash(r *http.Request) *http.Request {
	trimmed := *r
	url := *r.URL
	url.Path, url.RawPath = strings.TrimRight(url.Path, "/"), strings.TrimRight(url.RawPath, "/")
	trimmed.URL = &url
	return &trimmed
}

func (h *handler) permits(origin string) bool { return h.origin == "*" || h.origin == origin }

func (h *handler) allow(header http.Header, origin []string) {
	for name, value := range corsHeaders {
		header[name] = value
	}
	if h.origin != "*" {
		header["Access-Control-Allow-Origin"] = origin
	}
}

// preflight allows the requested headers it knows, spelled as the client did. The comparison is case-sensitive: browsers
// send lower case, other clients the canonical spelling.
func (h *handler) preflight(w http.ResponseWriter, r *http.Request, origin []string) {
	if len(origin) == 0 || !h.permits(origin[0]) || r.Header.Get("Access-Control-Request-Method") == "" {
		w.WriteHeader(http.StatusNotFound)
		return
	}
	h.allow(w.Header(), origin)
	w.Header().Del("Access-Control-Expose-Headers")
	var names []string
	for name := range strings.SplitSeq(strings.Join(r.Header["Access-Control-Request-Headers"], ","), ",") {
		if name = strings.TrimSpace(name); slices.Contains(h.allowed, name) && !slices.Contains(names, name) {
			names = append(names, name)
		}
	}
	if len(names) > 0 {
		w.Header().Set("Access-Control-Allow-Headers", strings.Join(names, ", "))
	}
	w.WriteHeader(http.StatusNoContent)
}
