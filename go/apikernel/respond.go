package apikernel

import (
	"bytes"
	"encoding/json/v2"
	"errors"
	"io"
	"log/slog"
	"net/http"
	"runtime/debug"
	"strconv"
	"strings"
	"sync"

	"mpbuilder/wire"
)

// Routes registers the endpoints of one BFF; E is its sealed error interface.
type Routes[E error] struct {
	mux  *http.ServeMux
	base string
}

// NewRoutes mounts under base ("/api/v1/storefront").
func NewRoutes[E error](mux *http.ServeMux, base string) Routes[E] { return Routes[E]{mux, base} }

// Handle registers an endpoint for "METHOD /path", the path relative to the base.
func (s Routes[E]) Handle(pattern string, e Endpoint) {
	method, path, ok := strings.Cut(pattern, " ")
	if !ok {
		panic("apikernel: pattern without a method: " + pattern)
	}
	s.mux.Handle(method+" "+s.base+path, route{e, envelope[E]})
}

// Handle registers an endpoint that has no typed errors.
func Handle(mux *http.ServeMux, pattern string, e Endpoint) {
	mux.Handle(pattern, route{e, func(error) (int, any) { return 0, nil }})
}

type route struct {
	endpoint Endpoint
	envelope func(error) (status int, body any) // 0 for an error that is not the BFF's
}

func envelope[E error](err error) (int, any) {
	typed, ok := errors.AsType[E](err)
	if !ok {
		return 0, nil
	}
	body := ApiError[E]{Message: typed.Error(), Error: wire.Of(typed)}
	return StatusOf(body.Error), body
}

// Status is an error answered with that status and an empty body.
type Status int

func (s Status) Error() string { return http.StatusText(int(s)) }

// throttled is a 429 with its Retry-After seconds.
type throttled int

func (throttled) Error() string { return http.StatusText(http.StatusTooManyRequests) }

func isProtocolError(err error) bool {
	switch err.(type) {
	case nil:
		return false
	case *Malformed, Status, throttled, *http.MaxBytesError:
		return true
	}
	return false
}

func (h route) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	defer func() {
		if p := recover(); p != nil {
			if p == http.ErrAbortHandler {
				panic(p)
			}
			slog.ErrorContext(r.Context(), "request panicked", "route", r.Pattern, "panic", p, "stack", string(debug.Stack()))
			w.WriteHeader(http.StatusInternalServerError)
		}
	}()
	v, err := h.endpoint(r)
	if err != nil {
		h.fail(w, r, err)
		return
	}
	respond(w, r, http.StatusOK, v)
}

func (h route) fail(w http.ResponseWriter, r *http.Request, err error) {
	// A client still sending its body would not read the answer. HandlerConfig.MaxRequestBytes bounds this.
	_, _ = io.Copy(io.Discard, r.Body)

	if malformed, ok := errors.AsType[*Malformed](err); ok {
		respond(w, r, http.StatusBadRequest, malformed)
		return
	}
	if status, ok := errors.AsType[Status](err); ok {
		w.WriteHeader(int(status))
		return
	}
	if seconds, ok := errors.AsType[throttled](err); ok {
		w.Header().Set("Retry-After", strconv.Itoa(int(seconds)))
		w.WriteHeader(http.StatusTooManyRequests)
		return
	}
	if _, ok := errors.AsType[*http.MaxBytesError](err); ok {
		w.WriteHeader(http.StatusRequestEntityTooLarge)
		return
	}
	if status, body := h.envelope(err); status != 0 {
		respond(w, r, status, body)
		return
	}
	internalError(w, r, err)
}

func internalError(w http.ResponseWriter, r *http.Request, err error) {
	if r.Context().Err() != nil {
		slog.DebugContext(r.Context(), "client went away", "route", r.Pattern, "error", err)
	} else {
		slog.ErrorContext(r.Context(), "request failed", "route", r.Pattern, "error", err)
	}
	w.WriteHeader(http.StatusInternalServerError)
}

// Header values are shared between responses: net/http only reads them.
var jsonContentType = []string{"application/json"}

func respond(w http.ResponseWriter, r *http.Request, status int, v any) {
	switch v := v.(type) {
	case NoContent:
		w.Header()["Content-Type"] = jsonContentType
		w.WriteHeader(http.StatusNoContent)
	case withStatus:
		respond(w, r, v.status, v.value)
	case Raw:
		contentType := jsonContentType
		if v.ContentType != "" {
			contentType = []string{v.ContentType}
		}
		write(w, status, contentType, v.Body)
	case Download:
		download(w, r, v)
	default:
		buf := getBuffer()
		defer putBuffer(buf)
		if err := json.MarshalWrite(buf, v); err != nil {
			internalError(w, r, err)
			return
		}
		write(w, status, jsonContentType, buf.Bytes())
	}
}

func write(w http.ResponseWriter, status int, contentType []string, body []byte) {
	h := w.Header()
	h["Content-Type"] = contentType
	h["Content-Length"] = []string{strconv.Itoa(len(body))}
	w.WriteHeader(status)
	_, _ = w.Write(body) // fails only when the client is gone
}

func download(w http.ResponseWriter, r *http.Request, d Download) {
	defer d.Content.Body.Close()
	h := w.Header()
	for name, value := range d.Headers {
		h.Set(name, value)
	}
	h.Set("Content-Type", string(d.Content.Info.ContentType))
	h.Set("Content-Length", strconv.FormatInt(int64(d.Content.Info.Size), 10))
	w.WriteHeader(http.StatusOK)
	if r.Method == http.MethodHead {
		return
	}
	if _, err := io.Copy(w, d.Content.Body); err != nil {
		if r.Context().Err() == nil {
			slog.WarnContext(r.Context(), "download failed", "key", d.Content.Info.Key, "error", err)
		}
		panic(http.ErrAbortHandler) // the client must see a truncated transfer, not a complete one
	}
}

var buffers = sync.Pool{New: func() any { return new(bytes.Buffer) }}

func getBuffer() *bytes.Buffer { return buffers.Get().(*bytes.Buffer) }

// putBuffer drops the buffers of exceptionally large documents.
func putBuffer(b *bytes.Buffer) {
	if b.Cap() <= 4<<20 {
		b.Reset()
		buffers.Put(b)
	}
}
