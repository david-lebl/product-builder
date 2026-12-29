package apikernel_test

import (
	"context"
	"errors"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"mpbuilder/apikernel"
	"mpbuilder/shared"
	"mpbuilder/testkit"
	"mpbuilder/testkit/httpreplay"
)

func exchange(t *testing.T, folder string, number int) httpreplay.Exchange {
	t.Helper()
	for _, e := range httpreplay.Load(t, folder) {
		if e.Number == number {
			return e
		}
	}
	t.Fatalf("no exchange %d in %s", number, folder)
	return httpreplay.Exchange{}
}

func TestProtocolTranscripts(t *testing.T) {
	p := &httpreplay.Replayer{Handler: newApi(t, config), Token: func(httpreplay.Exchange) string { return "sess-1" }}
	for folder, numbers := range map[string][]int{
		"http/storefront": {155, 178, 179, 185, 186, 187, 188, 189, 190, 191, 192, 193, 194},
		"http/backoffice": {162, 163, 164, 165, 166, 167, 168, 169, 171, 172, 173, 174, 175, 176},
	} {
		for _, number := range numbers {
			p.Replay(t, exchange(t, folder, number))
		}
	}
	// The bodies of these belong to the BFFs.
	catalog := exchange(t, "http/storefront", 180)
	catalog.ResponseBody = []byte(`{"version":"1"}`)
	p.Replay(t, catalog)
	first := exchange(t, "http/storefront", 200)
	if got := p.Send(t, first); got.Status != 200 {
		t.Errorf("first guest session: %d", got.Status)
	}
	p.Replay(t, exchange(t, "http/storefront", 201))
	if got := p.Send(t, exchange(t, "http/backoffice", 170)); got.Status != 204 {
		t.Errorf("unknown fields: %d %s", got.Status, got.Body)
	}
}

func call(h http.Handler, method, path string, body io.Reader, headers ...string) *httptest.ResponseRecorder {
	r := httptest.NewRequest(method, path, body)
	for i := 0; i < len(headers); i += 2 {
		r.Header.Set(headers[i], headers[i+1])
	}
	w := httptest.NewRecorder()
	h.ServeHTTP(w, r)
	return w
}

func TestResponses(t *testing.T) {
	h := newApi(t, config)
	const things = "/api/v1/storefront/things/"
	for _, c := range []struct {
		name, method, path string
		token              string
		status             int
		contentType, body  string
	}{
		{"created", "POST", "/api/v1/storefront/created", "", 201, "application/json", "7"},
		{"no content", "DELETE", things + "a", "t", 204, "application/json", ""},
		{"panic", "DELETE", things + "panic", "t", 500, "", ""},
		{"unknown error", "DELETE", things + "unknown", "t", 500, "", ""},
		{"typed error", "DELETE", things + "typed", "t", 403, "application/json",
			`{"message":"Order 'ord-1' is not yours","error":{"OrderNotOwned":{"orderId":"ord-1"}}}`},
		{"malformed before unauthenticated", "DELETE", things + "%20", "", 400, "application/json",
			`{"name":"MalformedPath","message":"Malformed path /api/v1/storefront/things/  failed to decode using /api/v1/storefront/things/{id}: AssetId must not be empty"}`},
		{"unclean path", "GET", "/api/v1//storefront/catalog", "", 404, "", ""},
		{"dot segment", "GET", "/api/v1/storefront/../storefront/catalog", "", 404, "", ""},
		{"head", "HEAD", "/api/v1/storefront/catalog", "", 200, "application/json", `{"version":"1"}`}, // net/http drops the body
	} {
		t.Run(c.name, func(t *testing.T) {
			w := call(h, c.method, c.path, nil, "Authorization", "Bearer "+c.token)
			testkit.Equal(t, c.status, w.Code)
			testkit.Equal(t, c.contentType, w.Header().Get("Content-Type"))
			testkit.Equal(t, c.body, w.Body.String())
		})
	}
}

// chunked hides the length of a body from net/http.
type chunked struct{ io.Reader }

func TestBodyLimitWithoutContentLength(t *testing.T) {
	c := config
	c.MaxRequestBytes = 10
	server := httptest.NewServer(newApi(t, c))
	defer server.Close()
	for body, want := range map[string]int{`{"cmd":{}}`: 400, `{"cmd":{} }`: 413} {
		resp, err := http.Post(server.URL+"/api/v1/storefront/builder/quote", "application/json", chunked{strings.NewReader(body)})
		if err != nil {
			t.Fatal(err)
		}
		resp.Body.Close()
		testkit.Equal(t, want, resp.StatusCode)
	}
}

func TestRefusedUploadIsReadToTheEnd(t *testing.T) {
	body := strings.NewReader(strings.Repeat("x", uploadPartSize))
	w := call(newApi(t, config), "PUT", "/api/v1/storefront/uploads/upl_1/parts/0", body)
	testkit.Equal(t, 401, w.Code)
	testkit.Equal(t, 0, body.Len())
}

func TestBrokenDownloadIsAborted(t *testing.T) {
	mux := http.NewServeMux()
	apikernel.Handle(mux, "GET /file", apikernel.Route0(func(context.Context) (apikernel.Download, error) {
		body := io.MultiReader(strings.NewReader("half"), failingReader{})
		return apikernel.Download{Content: &shared.BlobContent{
			Info: shared.BlobInfo{ContentType: "application/pdf", Size: 8}, Body: io.NopCloser(body),
		}}, nil
	}))
	server := httptest.NewServer(apikernel.NewHandler(mux, config))
	defer server.Close()
	resp, err := http.Get(server.URL + "/file")
	if err != nil {
		return // the connection may be cut before the headers are flushed
	}
	defer resp.Body.Close()
	if _, err := io.ReadAll(resp.Body); err == nil {
		t.Error("the truncated download looks complete")
	}
}

type failingReader struct{}

func (failingReader) Read([]byte) (int, error) { return 0, errors.New("disk on fire") }

func TestBearer(t *testing.T) {
	for header, want := range map[string]string{
		"": "", "Bearer abc": "abc", "bearer  abc ": "abc", "Bearer": "", "Bearer ": "", "Basic abc": "", "Bearerabc": "",
	} {
		r := httptest.NewRequest("GET", "/", nil)
		r.Header.Set("Authorization", header)
		if got := apikernel.Bearer(r); got != want {
			t.Errorf("Bearer(%q) = %q, want %q", header, got, want)
		}
	}
}

func TestCorsForOneOrigin(t *testing.T) {
	c := config
	c.CorsOrigin = "https://shop.example"
	h := newApi(t, c)
	for origin, want := range map[string]string{"https://shop.example": "https://shop.example", "https://evil.example": ""} {
		w := call(h, "GET", "/api/v1/storefront/catalog", nil, "Origin", origin)
		testkit.Equal(t, 200, w.Code)
		testkit.Equal(t, want, w.Header().Get("Access-Control-Allow-Origin"))
	}
	w := call(h, "OPTIONS", "/api/v1/storefront/catalog", nil, "Origin", "https://evil.example", "Access-Control-Request-Method", "GET")
	testkit.Equal(t, 404, w.Code)
}

func TestRateLimiter(t *testing.T) {
	limiter := apikernel.NewRateLimiter(apikernel.RateLimit{PerClient: 2, Global: 3, Window: time.Minute, TrustProxyHeaders: true})
	mux := http.NewServeMux()
	apikernel.Handle(mux, "POST /", limiter.Limit(apikernel.Do1(session, func(context.Context, string) error { return nil })))
	ctx, clock := shared.WithManualClock(t.Context(), shared.MustInstant("2025-06-15T12:00:00Z"))
	send := func(headers ...string) int {
		r := httptest.NewRequestWithContext(ctx, "POST", "/", nil)
		r.Header.Set("Authorization", "Bearer t")
		for i := 0; i < len(headers); i += 2 {
			r.Header.Set(headers[i], headers[i+1])
		}
		w := httptest.NewRecorder()
		mux.ServeHTTP(w, r)
		return w.Code
	}
	testkit.Equal(t, 204, send("X-Real-IP", "a"))
	testkit.Equal(t, 204, send("X-Forwarded-For", "a, proxy"))
	testkit.Equal(t, 429, send("X-Real-IP", "a")) // does not use up the global budget
	testkit.Equal(t, 204, send("X-Real-IP", "b"))
	testkit.Equal(t, 429, send("X-Real-IP", "c")) // the global budget is spent
	clock.Advance(time.Minute)
	testkit.Equal(t, 204, send("X-Real-IP", "a"))
}

func BenchmarkRoute(b *testing.B) {
	mux := http.NewServeMux()
	api := apikernel.NewRoutes[testError](mux, "/api")
	order := map[string]string{"id": "ord-1"}
	api.Handle("GET /orders/{orderId}", apikernel.Route2(session, apikernel.Path("orderId", shared.NewOrderId),
		func(context.Context, string, shared.OrderId) (map[string]string, error) { return order, nil }))
	h := apikernel.NewHandler(mux, config)
	r := httptest.NewRequest("GET", "/api/orders/ord-1", nil)
	r.Header.Set("Authorization", "Bearer t")
	w := discard{http.Header{}}
	b.ReportAllocs()
	for b.Loop() {
		h.ServeHTTP(w, r)
	}
}

type discard struct{ header http.Header }

func (d discard) Header() http.Header       { return d.header }
func (discard) Write(b []byte) (int, error) { return len(b), nil }
func (discard) WriteHeader(int)             {}
