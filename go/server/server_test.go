package server

import (
	"bytes"
	"context"
	"encoding/json/v2"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"testing/synctest"
	"time"

	"mpbuilder/apikernel"
	"mpbuilder/modules/artwork"
	"mpbuilder/shared"
	"mpbuilder/testkit"
	"mpbuilder/testkit/httpreplay"
	"mpbuilder/wiring"
)

type app struct {
	*httptest.Server
	contexts *wiring.Contexts
}

// serve runs the in-memory application over real connections, with parts small enough to exceed the body limit.
func serve(t *testing.T, origin string, change func(*artwork.StoragePolicy), limits Throttles) app {
	t.Helper()
	policy := artwork.DefaultStoragePolicy()
	policy.UploadPartSize = 256 * shared.KiB
	if change != nil {
		change(&policy)
	}
	contexts, err := wiring.Memory(t.Context(), wiring.Options{ArtworkPolicy: &policy})
	if err != nil {
		t.Fatal(err)
	}
	server := httptest.NewServer(NewHandler(contexts, origin, policy, limits, contexts.Ready))
	t.Cleanup(server.Close)
	return app{server, contexts}
}

type reply struct {
	status int
	header http.Header
	body   []byte
}

func (a app) send(t *testing.T, method, path string, body io.Reader, headers ...string) reply {
	t.Helper()
	request, err := http.NewRequestWithContext(t.Context(), method, a.URL+path, body)
	if err != nil {
		t.Fatal(err)
	}
	for i := 0; i < len(headers); i += 2 {
		request.Header.Set(headers[i], headers[i+1])
	}
	response, err := a.Client().Do(request)
	if err != nil {
		t.Fatal(err)
	}
	defer response.Body.Close()
	content, err := io.ReadAll(response.Body)
	if err != nil {
		t.Fatal(err)
	}
	return reply{response.StatusCode, response.Header, content}
}

func (r reply) is(t *testing.T, status int, containing string) {
	t.Helper()
	if r.status != status || !strings.Contains(string(r.body), containing) {
		t.Errorf("got %d %s, want %d %s", r.status, r.body, status, containing)
	}
}

func decode[T any](t *testing.T, r reply) T {
	t.Helper()
	var v T
	if err := json.Unmarshal(r.body, &v, json.MatchCaseInsensitiveNames(true)); err != nil {
		t.Fatalf("%v in %s", err, r.body)
	}
	return v
}

func TestSystemTranscripts(t *testing.T) {
	a := serve(t, "*", nil, Throttles{})
	exchanges := httpreplay.Load(t, "http/system")
	if len(exchanges) != 11 {
		t.Fatalf("%d exchanges", len(exchanges))
	}
	files := httpreplay.Files()
	for key, file := range map[string]struct {
		contentType shared.MediaType
		content     []byte
	}{
		"artwork/art-34/r1-upl_54ff453046c94626b12c77d89f3ce174":                          {shared.MediaPdf, files[0]},
		"artwork/art-34/r1-upl_62218652a6a04391af411cc1a81c8eee":                          {shared.MediaSvg, files[2]},
		"designs/assets/3220fc7838ccdab0a3a21b5d8498275c7abe6930abbb059e9fdb4939bba8c2fd": {shared.MediaPng, files[4]},
		"production/ord-57/pout-61/print.pdf":                                             {shared.MediaPdf, files[0]},
	} {
		if _, err := a.contexts.Blobs.Put(t.Context(), shared.BlobKey(key), file.contentType, bytes.NewReader(file.content)); err != nil {
			t.Fatal(err)
		}
	}
	p := &httpreplay.Replayer{Handler: a.Config.Handler}
	for _, e := range exchanges {
		p.Replay(t, e)
	}
}

func TestPreflightTranscripts(t *testing.T) {
	p := &httpreplay.Replayer{Handler: serve(t, "*", nil, Throttles{}).Config.Handler}
	for _, file := range []string{
		"storefront/178-OPTIONS-builder_quote", "storefront/179-OPTIONS-order-link", "backoffice/162-OPTIONS-orders_search",
	} {
		p.Replay(t, httpreplay.LoadOne(t, "http/"+file+".json"))
	}
}

func TestOneCorsOrigin(t *testing.T) {
	a := serve(t, "https://shop.example.com", nil, Throttles{})
	for origin, allowed := range map[string]string{
		"https://shop.example.com": "https://shop.example.com", "https://evil.example.com": "",
	} {
		r := a.send(t, "GET", "/healthz", nil, "Origin", origin)
		if got := r.header.Get("Access-Control-Allow-Origin"); r.status != 200 || got != allowed {
			t.Errorf("%s: %d, allowed origin %q", origin, r.status, got)
		}
	}
}

// Requests the recorded exchanges do not contain.
func TestUnusualRequests(t *testing.T) {
	a := serve(t, "*", nil, Throttles{})
	login := a.send(t, "POST", "/api/v1/admin/auth/login",
		strings.NewReader(`{"email":"admin@printshop.cz","password":"staff1234"}`), "Content-Type", "application/json")
	token := "Bearer " + login.token(t)
	for _, c := range []struct {
		method, path, body string
		status             int
		containing         string
	}{
		{"PUT", "/api/v1/admin/pricing/agreements", "null", 400, "expected '{'"},
		{"PUT", "/api/v1/admin/pricing/promo-codes", `{"id":"p","code":"P","benefit":{"PercentageOff":{"percent":"15"}},` +
			`"constraints":{"maxUses":99999999999,"currentUses":0},"isActive":true,"createdAt":"1970-01-01T00:00:00Z"}`,
			400, "value is too large for int"},
		{"PUT", "/api/v1/admin/settings/pickup-locations",
			`{"id":"s2","name":{"En":null,"Cs":"b"},"address":{"En":"a","Cs":"b"}}`, 400, "MalformedBody"},
		{"POST", "/api/v1/admin/orders/ord-seed-0901/notes", `{"text":"\u0000ab"}`, 200, `"ab"`},
		{"GET", "/api/v1/storefront/currency/rate/CZK/%ff", "", 400, "MalformedPath"},
		{"GET", "/api/v1/storefront/company-registry/%ff%fe", "", 401, ""},
		{"GET", "/api/v1/storefront/catalog/", "", 200, `"categories"`},
		{"HEAD", "/api/v1/storefront/catalog", "", 404, ""},
		{"GET", "/api/v1/blobs", "", 404, ""},
		{"GET", "/api/v1/blobs/", "", 404, ""},
	} {
		headers := []string{"Content-Type", "application/json"}
		if strings.Contains(c.path, "/admin/") {
			headers = append(headers, "Authorization", token)
		}
		t.Run(c.method+" "+c.path, func(t *testing.T) {
			a.send(t, c.method, c.path, strings.NewReader(c.body), headers...).is(t, c.status, c.containing)
		})
	}
}

func TestBrokenChunkedBody(t *testing.T) {
	a := serve(t, "*", nil, Throttles{})
	connection, err := net.Dial("tcp", a.Listener.Addr().String())
	if err != nil {
		t.Fatal(err)
	}
	defer connection.Close()
	fmt.Fprint(connection, "POST /api/v1/storefront/auth/otp/request HTTP/1.1\r\nHost: h\r\n"+
		"Content-Type: application/json\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\nzz\r\n")
	answer, _ := io.ReadAll(connection)
	if !strings.HasPrefix(string(answer), "HTTP/1.1 400 ") {
		t.Errorf("got %s", answer)
	}
}

func TestReadinessDoesNotWaitForAHangingDatabase(t *testing.T) {
	synctest.Test(t, func(t *testing.T) {
		mux := http.NewServeMux()
		registerSystem(mux, shared.NewMemoryBlobs(), "postgres", func(ctx context.Context) error {
			<-ctx.Done()
			return ctx.Err()
		})
		w := httptest.NewRecorder()
		mux.ServeHTTP(w, httptest.NewRequest("GET", "/readyz", nil))
		if w.Code != 503 {
			t.Errorf("got %d", w.Code)
		}
	})
}

func TestNotReady(t *testing.T) {
	mux := http.NewServeMux()
	registerSystem(mux, shared.NewMemoryBlobs(), "postgres", func(context.Context) error { return errors.New("down") })
	w := httptest.NewRecorder()
	mux.ServeHTTP(w, httptest.NewRequest("GET", "/readyz", nil))
	if w.Code != 503 || w.Body.String() != `{"status":"unavailable","storage":"postgres","version":"1.0.0"}` {
		t.Errorf("got %d %s", w.Code, w.Body)
	}
}

func pdf(size int) []byte {
	return fmt.Appendf(nil, "%%PDF-1.7\n%s\n%%%%EOF", strings.Repeat("x", size-15))
}

func (a app) guest(t *testing.T, headers ...string) string {
	t.Helper()
	r := a.send(t, "POST", "/api/v1/storefront/session", nil, headers...)
	if r.status != 200 {
		t.Fatalf("no session: %d %s", r.status, r.body)
	}
	return "Bearer " + r.token(t)
}

func (r reply) token(t *testing.T) string {
	t.Helper()
	return decode[struct{ Session struct{ Token string } }](t, r).Session.Token
}

func (a app) begin(t *testing.T, token string, size int) reply {
	t.Helper()
	body := fmt.Sprintf(`{"purpose":"Original","fileName":"big flyer.pdf","sizeBytes":%d}`, size)
	return a.send(t, "POST", "/api/v1/storefront/uploads", strings.NewReader(body),
		"Authorization", token, "Content-Type", "application/json")
}

func (a app) part(t *testing.T, token string, u apikernel.UploadInstruction, file []byte, n int) reply {
	t.Helper()
	size := int(u.PartSize)
	part := file[n*size : min(len(file), (n+1)*size)]
	return a.send(t, "PUT", fmt.Sprintf("%s%d", u.Url, n), bytes.NewReader(part), "Authorization", token)
}

func TestUploadLargerThanTheBodyLimit(t *testing.T) {
	a := serve(t, "*", nil, Throttles{})
	token, file := a.guest(t), pdf(11*256*1024+1000)
	begun := a.begin(t, token, len(file))
	begun.is(t, 201, `"kind":"parts"`)
	u := decode[apikernel.UploadInstruction](t, begun)
	for n := range 11 {
		a.part(t, token, u, file, n).is(t, 200, fmt.Sprintf(`"nextPart":%d`, n+1))
	}
	last := a.part(t, token, u, file, 11)
	last.is(t, 200, `"kind":"complete"`)
	again := a.part(t, token, u, file, 11)
	testkit.EqualJSON(t, "the last part sent twice", last.body, again.body)

	staged := a.send(t, "GET", "/api/v1/blobs/Staging/"+u.UploadId, nil)
	staged.is(t, 404, "")

	claimed := a.send(t, "POST", "/api/v1/storefront/artwork/drafts", strings.NewReader(fmt.Sprintf(
		`{"componentKey":"main","expectedTrimSize":{"width":"148","height":"210"},"expectedPageCount":2,"payload":{"file":{"original":%q}}}`,
		u.UploadId)), "Authorization", token, "Content-Type", "application/json")
	claimed.is(t, 200, "big flyer.pdf")
	key := decode[struct {
		LatestRevision struct {
			File struct{ Original struct{ Key string } }
		}
	}](t, claimed).LatestRevision.File.Original.Key
	download := a.send(t, "GET", "/api/v1/blobs/"+key, nil)
	if download.status != 200 || !bytes.Equal(download.body, file) {
		t.Errorf("download: %d, %d bytes", download.status, len(download.body))
	}
}

func TestRefusedUploads(t *testing.T) {
	a := serve(t, "*", func(p *artwork.StoragePolicy) { p.MaxOpenUploads = 2 }, Throttles{})
	token, file := a.guest(t), pdf(600*1024)
	u := decode[apikernel.UploadInstruction](t, a.begin(t, token, len(file)))

	a.begin(t, token, 1<<40).is(t, 413, "")
	a.part(t, "", u, file, 0).is(t, 401, "")
	a.part(t, token, u, file, 1).is(t, 409, "UnexpectedPart")
	a.send(t, "PUT", u.Url+"0", bytes.NewReader(file[:1000]), "Authorization", token).is(t, 400, "SizeMismatch")
	a.send(t, "PUT", u.Url+"-1", nil, "Authorization", token).is(t, 400, "")
	unknown := "/api/v1/storefront/uploads/upl_" + strings.Repeat("0", 32) + "/parts/0"
	a.send(t, "PUT", unknown, bytes.NewReader(file[:1000]), "Authorization", token).is(t, 404, "")

	// Without a length the whole part is sent before the answer can be read.
	html := bytes.Repeat([]byte("<html></html> "), 256*1024/14+1)[:256*1024]
	other := a.guest(t)
	v := decode[apikernel.UploadInstruction](t, a.begin(t, other, 2*len(html)))
	a.send(t, "PUT", v.Url+"0", io.MultiReader(bytes.NewReader(html)), "Authorization", other).is(t, 415, "")

	a.begin(t, token, len(file)).is(t, 201, "")
	a.begin(t, token, len(file)).is(t, 429, "TooManyOpenUploads")

	tooLong := bytes.NewReader(make([]byte, 256*1024+1<<20+1))
	a.send(t, "PUT", u.Url+"0", tooLong, "Authorization", token).is(t, 413, "")
}

func TestThrottles(t *testing.T) {
	budget := apikernel.RateLimit{PerClient: 1, Global: 2, Window: 10 * time.Minute, TrustProxyHeaders: true}
	a := serve(t, "*", nil, Throttles{apikernel.NewRateLimiter(budget), apikernel.NewRateLimiter(budget)})
	token := a.guest(t, "X-Forwarded-For", "10.0.0.1")
	refused := a.send(t, "POST", "/api/v1/storefront/session", nil, "X-Forwarded-For", "10.0.0.1")
	refused.is(t, 429, "")
	if got := refused.header.Get("Retry-After"); got != "600" {
		t.Errorf("Retry-After: %q", got)
	}
	a.guest(t, "X-Forwarded-For", "10.0.0.2")
	a.send(t, "POST", "/api/v1/storefront/session", nil, "X-Forwarded-For", "10.0.0.3").is(t, 429, "")

	a.begin(t, token, 100).is(t, 201, "")
	a.begin(t, token, 100).is(t, 201, "")
	a.begin(t, token, 100).is(t, 429, "")
}

func TestRunStopsWhenAskedAndLeavesNothingListening(t *testing.T) {
	ctx, stop := context.WithCancel(t.Context())
	started, finished := make(chan string, 1), make(chan error, 1)
	c := Config{Http: HttpConfig{Host: "127.0.0.1", CorsOrigin: "*"}, DemoCompanies: true}
	go func() { finished <- Run(ctx, c, Throttles{}, func(url string) { started <- url }) }()
	var url string
	select {
	case url = <-started:
	case err := <-finished:
		t.Fatal(err)
	}
	response, err := http.Get(url + "/healthz")
	if err != nil {
		t.Fatal(err)
	}
	response.Body.Close()
	http.DefaultClient.CloseIdleConnections()
	stop()
	if err := <-finished; err != nil || response.StatusCode != 200 {
		t.Errorf("status %d, finished with %v", response.StatusCode, err)
	}
	if connection, err := net.Dial("tcp", strings.TrimPrefix(url, "http://")); err == nil {
		connection.Close()
		t.Error("still listening")
	}
}

// Orders and files must survive a restart, and seeding again must change nothing.
func TestRestartOnPostgres(t *testing.T) {
	database := testkit.DatabaseConfig(t)
	c := Config{Database: &database, Blobs: BlobConfig{Dir: t.TempDir()}, DemoCompanies: true, DemoData: true}
	var catalogs, summaries [][]byte
	for range 2 {
		contexts, closeDatabase, err := c.open(t.Context())
		if err != nil {
			t.Fatal(err)
		}
		server := httptest.NewServer(NewHandler(contexts, "*", artwork.DefaultStoragePolicy(), Throttles{}, contexts.Ready))
		a := app{server, contexts}
		a.send(t, "GET", "/readyz", nil).is(t, 200, `"storage":"postgres"`)
		a.send(t, "GET", "/api/v1/blobs/artwork/art-seed-0901/r1-preview.svg", nil).is(t, 200, "<svg")
		catalogs = append(catalogs, a.send(t, "GET", "/api/v1/storefront/catalog", nil).body)
		login := a.send(t, "POST", "/api/v1/admin/auth/login",
			strings.NewReader(`{"email":"admin@printshop.cz","password":"staff1234"}`), "Content-Type", "application/json")
		login.is(t, 200, "")
		token := login.token(t)
		summaries = append(summaries, a.send(t, "GET", "/api/v1/admin/dashboard", nil, "Authorization", "Bearer "+token).body)
		server.Close()
		closeDatabase()
	}
	testkit.EqualJSON(t, "catalog", catalogs[0], catalogs[1])
	testkit.EqualJSON(t, "dashboard", summaries[0], summaries[1])
}
