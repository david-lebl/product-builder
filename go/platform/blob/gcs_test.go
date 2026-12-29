package blob

import (
	"bytes"
	"context"
	"crypto"
	"crypto/rand"
	"crypto/rsa"
	"crypto/sha256"
	"crypto/x509"
	"encoding/base64"
	"encoding/json/v2"
	"encoding/pem"
	"fmt"
	"io"
	"maps"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"sync"
	"testing"
	"time"

	"mpbuilder/shared"
	"mpbuilder/testkit"
)

type fakeObject struct {
	contentType string
	data        []byte
}

// fakeGcs implements the part of the JSON API the adapter uses, for the bucket "bucket", and issues tokens.
type fakeGcs struct {
	mu       sync.Mutex
	objects  map[string]fakeObject
	sessions map[string]*fakeObject
	token    string // required bearer token, if any
	issued   int
	tokenReq *http.Request
	fail     int // status answered to every storage request, if any

	finished  map[string]fakeObject                                  // by finalised upload session
	keep      int                                                    // the next chunk is stored only up to this length, if set
	ranges    []string                                               // the Content-Range of every upload request
	intercept func(http.ResponseWriter, *http.Request, http.Handler) // instead of the handler, if set
}

func (f *fakeGcs) handler() http.Handler {
	mux := http.NewServeMux()
	const objects = "/storage/v1/b/bucket/o/{name}"
	mux.HandleFunc("POST /token", f.issue)
	mux.HandleFunc("GET /computeMetadata/v1/instance/service-accounts/default/token", f.issue)
	mux.HandleFunc("GET "+objects, func(w http.ResponseWriter, r *http.Request) {
		o, ok := f.objects[r.PathValue("name")]
		switch {
		case !ok:
			f.refuse(w, http.StatusNotFound, "No such object")
		case r.FormValue("alt") == "media":
			w.Header().Set("Content-Type", o.contentType)
			w.Header().Set("Content-Length", fmt.Sprint(len(o.data)))
			w.Write(o.data)
		default:
			f.describe(w, o)
		}
	})
	mux.HandleFunc("DELETE "+objects, func(w http.ResponseWriter, r *http.Request) {
		if _, ok := f.objects[r.PathValue("name")]; !ok {
			f.refuse(w, http.StatusNotFound, "No such object")
			return
		}
		delete(f.objects, r.PathValue("name"))
		w.WriteHeader(http.StatusNoContent)
	})
	mux.HandleFunc("POST "+objects+"/rewriteTo/b/bucket/o/{target}", func(w http.ResponseWriter, r *http.Request) {
		o, ok := f.objects[r.PathValue("name")]
		if !ok {
			f.refuse(w, http.StatusNotFound, "No such object")
			return
		}
		if r.FormValue("rewriteToken") == "" { // every rewrite takes two calls
			io.WriteString(w, `{"done":false,"rewriteToken":"more+/"}`)
			return
		}
		var metadata struct {
			ContentType string `json:"contentType"`
		}
		if err := json.UnmarshalRead(r.Body, &metadata); err != nil || r.FormValue("rewriteToken") != "more+/" {
			f.refuse(w, http.StatusBadRequest, "bad rewrite")
			return
		}
		if metadata.ContentType != "" {
			o.contentType = metadata.ContentType
		}
		f.objects[r.PathValue("target")] = o
		io.WriteString(w, `{"done":true,"resource":`)
		f.describe(w, o)
		io.WriteString(w, `}`)
	})
	mux.HandleFunc("POST /upload/storage/v1/b/bucket/o", func(w http.ResponseWriter, r *http.Request) {
		name := r.FormValue("name")
		delete(f.finished, name)
		f.sessions[name] = &fakeObject{contentType: r.Header.Get("X-Upload-Content-Type")}
		w.Header().Set("Location", "http://"+r.Host+"/session?name="+strings.ReplaceAll(name, "/", "%2F"))
	})
	mux.HandleFunc("PUT /session", f.receive)
	mux.HandleFunc("DELETE /session", func(w http.ResponseWriter, r *http.Request) {
		delete(f.sessions, r.FormValue("name"))
		w.WriteHeader(499)
	})
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		body, err := io.ReadAll(r.Body) // before locking: a cancelled client must not block the others
		if err != nil {
			return
		}
		r.Body = io.NopCloser(bytes.NewReader(body))
		f.mu.Lock()
		defer f.mu.Unlock()
		isToken := strings.Contains(r.URL.Path, "token")
		switch {
		case !isToken && f.fail != 0:
			f.refuse(w, f.fail, "Backend Error")
		case !isToken && f.token != "" && r.Header.Get("Authorization") != "Bearer "+f.token:
			f.refuse(w, http.StatusUnauthorized, "Invalid Credentials")
		case f.intercept != nil:
			f.intercept(w, r, mux)
		default:
			mux.ServeHTTP(w, r)
		}
	})
}

func (f *fakeGcs) receive(w http.ResponseWriter, r *http.Request) {
	name, contentRange := r.FormValue("name"), r.Header.Get("Content-Range")
	f.ranges = append(f.ranges, contentRange)
	if o, ok := f.finished[name]; ok {
		f.describe(w, o)
		return
	}
	o := f.sessions[name]
	if o == nil {
		f.refuse(w, http.StatusNotFound, "no session")
		return
	}
	chunk, _ := io.ReadAll(r.Body)
	span, total, _ := strings.Cut(strings.TrimPrefix(contentRange, "bytes "), "/")
	if want := fmt.Sprintf("%d-%d", len(o.data), len(o.data)+len(chunk)-1); span != want && (span != "*" || len(chunk) > 0) {
		f.refuse(w, http.StatusBadRequest, "bad range "+contentRange)
		return
	}
	if f.keep > 0 && len(chunk) > 0 {
		chunk, f.keep = chunk[:f.keep], 0
	}
	o.data = append(o.data, chunk...)
	if total == fmt.Sprint(len(o.data)) {
		f.objects[name], f.finished[name] = *o, *o
		delete(f.sessions, name)
		f.describe(w, *o)
		return
	}
	if len(o.data) > 0 {
		w.Header().Set("Range", fmt.Sprintf("bytes=0-%d", len(o.data)-1))
	}
	w.WriteHeader(http.StatusPermanentRedirect)
}

func (f *fakeGcs) issue(w http.ResponseWriter, r *http.Request) {
	r.ParseForm()
	f.issued++
	f.tokenReq = r
	f.token = fmt.Sprintf("token-%d", f.issued)
	fmt.Fprintf(w, `{"access_token":%q,"expires_in":3599,"token_type":"Bearer"}`, f.token)
}

func (f *fakeGcs) describe(w io.Writer, o fakeObject) {
	fmt.Fprintf(w, `{"kind":"storage#object","contentType":%q,"size":"%d","generation":"7"}`, o.contentType, len(o.data))
}

func (f *fakeGcs) refuse(w http.ResponseWriter, status int, message string) {
	w.WriteHeader(status)
	fmt.Fprintf(w, `{"error":{"code":%d,"message":%q}}`, status, message)
}

func startFakeGcs(t *testing.T) (*fakeGcs, *httptest.Server) {
	f := &fakeGcs{objects: map[string]fakeObject{}, sessions: map[string]*fakeObject{}, finished: map[string]fakeObject{}}
	server := httptest.NewServer(f.handler())
	t.Cleanup(server.Close)
	return f, server
}

func gcsStore(t *testing.T) (store, *fakeGcs) {
	t.Helper()
	f, server := startFakeGcs(t)
	g, err := NewGcs(GcsConfig{Bucket: "bucket", KeyPrefix: " /env/dev/ ", Endpoint: server.URL + "/"})
	if err != nil {
		t.Fatal(err)
	}
	g.chunkSize = 4096
	g.retries.sleep = func(ctx context.Context, _ time.Duration) error { return ctx.Err() }
	return store{g, func() []string {
		f.mu.Lock()
		defer f.mu.Unlock()
		names := slices.AppendSeq(slices.Collect(maps.Keys(f.objects)), maps.Keys(f.sessions))
		slices.Sort(names)
		return names
	}}, f
}

func TestGcsPrefixesObjectNames(t *testing.T) {
	s, f := gcsStore(t)
	if _, err := s.Put(t.Context(), "a/b.pdf", shared.MediaPdf, strings.NewReader("x")); err != nil {
		t.Fatal(err)
	}
	if o := f.objects["env/dev/a/b.pdf"]; o.contentType != "application/pdf" || string(o.data) != "x" {
		t.Errorf("stored %v", f.objects)
	}
}

func TestGcsReportsFailures(t *testing.T) {
	s, f := gcsStore(t)
	f.fail = http.StatusServiceUnavailable
	_, put := s.Put(t.Context(), "a", shared.MediaPdf, strings.NewReader("x"))
	_, open := s.Open(t.Context(), "a")
	_, move := s.Move(t.Context(), "a", "b", shared.MediaPdf)
	for _, err := range []error{put, open, move, s.Delete(t.Context(), "a")} {
		if err == nil || err.Error() != "GCS (503): Backend Error" {
			t.Errorf("got %v", err)
		}
	}
}

func serviceAccountKey(t *testing.T, tokenUri string) (*rsa.PrivateKey, []byte) {
	t.Helper()
	key, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		t.Fatal(err)
	}
	der, err := x509.MarshalPKCS8PrivateKey(key)
	if err != nil {
		t.Fatal(err)
	}
	return key, testkit.Encode(t, map[string]string{
		"type": "service_account", "client_email": "sa@p.iam.gserviceaccount.com", "private_key_id": "kid-1", "token_uri": tokenUri,
		"private_key": string(pem.EncodeToMemory(&pem.Block{Type: "PRIVATE KEY", Bytes: der})),
	})
}

func TestGcsServiceAccount(t *testing.T) {
	f, server := startFakeGcs(t)
	key, credentials := serviceAccountKey(t, server.URL+"/token")
	file := filepath.Join(t.TempDir(), "key.json")
	if err := os.WriteFile(file, credentials, 0o600); err != nil {
		t.Fatal(err)
	}
	for _, config := range []GcsConfig{{CredentialsFile: file}, {CredentialsJson: string(credentials)}} {
		config.Bucket, config.Endpoint = "bucket", server.URL
		g, err := NewGcs(config)
		if err != nil {
			t.Fatal(err)
		}
		ctx, clock := shared.WithManualClock(t.Context(), shared.MustInstant("2025-06-15T12:00:00Z"))
		before := f.issued
		stat := func() {
			t.Helper()
			if _, err := g.Stat(ctx, "a"); err != nil {
				t.Fatal(err)
			}
		}
		stat()
		clock.Advance(58 * time.Minute)
		stat()
		if f.issued != before+1 {
			t.Errorf("%d tokens fetched, want 1", f.issued-before)
		}
		checkAssertion(t, f.tokenReq.PostFormValue("assertion"), key, server.URL+"/token", clock.Now().Plus(-58*time.Minute))
		clock.Advance(time.Minute)
		stat()
		if f.issued != before+2 {
			t.Error("the token was not renewed before it expired")
		}
	}
}

func checkAssertion(t *testing.T, jwt string, key *rsa.PrivateKey, audience string, issued shared.Instant) {
	t.Helper()
	parts := strings.Split(jwt, ".")
	if len(parts) != 3 {
		t.Fatalf("not a JWT: %q", jwt)
	}
	decode := func(s string) []byte {
		b, err := base64.RawURLEncoding.DecodeString(s)
		if err != nil {
			t.Fatal(err)
		}
		return b
	}
	testkit.EqualJSON(t, "header", []byte(`{"alg":"RS256","typ":"JWT","kid":"kid-1"}`), decode(parts[0]))
	iat := issued.Time().Unix()
	testkit.EqualJSON(t, "claims", fmt.Appendf(nil,
		`{"iss":"sa@p.iam.gserviceaccount.com","scope":%q,"aud":%q,"iat":%d,"exp":%d}`, storageScope, audience, iat, iat+3600), decode(parts[1]))
	digest := sha256.Sum256([]byte(parts[0] + "." + parts[1]))
	if err := rsa.VerifyPKCS1v15(&key.PublicKey, crypto.SHA256, digest[:], decode(parts[2])); err != nil {
		t.Error(err)
	}
}

func TestGcsDefaultCredentials(t *testing.T) {
	f, server := startFakeGcs(t)
	home := t.TempDir()
	t.Setenv("CLOUDSDK_CONFIG", home)
	t.Setenv("GOOGLE_APPLICATION_CREDENTIALS", "")
	t.Setenv("GCE_METADATA_HOST", strings.TrimPrefix(server.URL, "http://"))
	use := func() *http.Request {
		t.Helper()
		g, err := NewGcs(GcsConfig{Bucket: "bucket"})
		if err != nil {
			t.Fatal(err)
		}
		g.endpoint = server.URL
		if _, err := g.Stat(t.Context(), "a"); err != nil {
			t.Fatal(err)
		}
		return f.tokenReq
	}

	if r := use(); r.Header.Get("Metadata-Flavor") != "Google" || r.FormValue("scopes") != storageScope {
		t.Errorf("metadata request %v", r)
	}

	user := fmt.Sprintf(`{"type":"authorized_user","client_id":"c","client_secret":"s","refresh_token":"r","token_uri":%q}`, server.URL+"/token")
	if err := os.WriteFile(filepath.Join(home, "application_default_credentials.json"), []byte(user), 0o600); err != nil {
		t.Fatal(err)
	}
	if r := use(); r.PostFormValue("grant_type") != "refresh_token" || r.PostFormValue("refresh_token") != "r" {
		t.Errorf("user request %v", r.PostForm)
	}

	_, account := serviceAccountKey(t, server.URL+"/token")
	file := filepath.Join(home, "explicit.json")
	if err := os.WriteFile(file, account, 0o600); err != nil {
		t.Fatal(err)
	}
	t.Setenv("GOOGLE_APPLICATION_CREDENTIALS", file)
	if r := use(); r.PostFormValue("assertion") == "" {
		t.Errorf("service account request %v", r.PostForm)
	}
}

func TestGcsRefusesBadCredentials(t *testing.T) {
	for want, c := range map[string]GcsConfig{
		"Specify at most one of credentialsFile or credentialsJson":        {CredentialsFile: "a", CredentialsJson: "b"},
		"Invalid credentials JSON":                                         {CredentialsJson: "{"},
		"Unsupported credentials type: 'external_account'":                 {CredentialsJson: `{"type":"external_account"}`},
		"User credentials need client_id, client_secret and refresh_token": {CredentialsJson: `{"type":"authorized_user","client_id":"c"}`},
		"Invalid service account private key: not a PEM block":             {CredentialsJson: `{"type":"service_account","client_email":"a","private_key":"x"}`},
		"open /does/not/exist: no such file or directory":                  {CredentialsFile: "/does/not/exist"},
	} {
		if _, err := NewGcs(c); err == nil || err.Error() != want {
			t.Errorf("got %v, want %s", err, want)
		}
	}
}

func TestGcsTokenWaitRespectsCancellation(t *testing.T) {
	s := newTokenSource(http.DefaultClient, metadataServer{"unused"}, &retries{sleep})
	s.turn <- struct{}{} // another caller is fetching
	ctx, cancel := context.WithCancel(t.Context())
	cancel()
	if _, err := s.get(ctx); err != context.Canceled {
		t.Errorf("got %v", err)
	}
}

func TestGcsConfigHidesCredentials(t *testing.T) {
	c := GcsConfig{Bucket: "b", CredentialsJson: "secret"}
	want := "GcsBlobConfig(bucket=b, projectId=-, prefix=-, credentialsFile=-, credentialsJson=***, endpoint=-)"
	if got := fmt.Sprintf("%v", c); got != want {
		t.Error(got)
	}
}
