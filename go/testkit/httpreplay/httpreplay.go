// Package httpreplay replays the HTTP exchanges recorded from the Scala server (fixtures/http) against a handler.
//
//	exchanges := httpreplay.Load(t, "http/storefront")
//	p := &httpreplay.Replayer{Handler: handler, Context: ctx} // ctx carries the manual clock
//	p.Token = func(e httpreplay.Exchange) string { return p.TokenFrom(signedInBy[e.Number]) }
//	for _, e := range exchanges {
//		clock.Set(…)
//		p.Replay(t, e)
//	}
//
// Values that are random in every run (upload ids, session tokens, order access keys, ids of staff artwork) are paired
// up when a recorded and a live response hold them at the same place. Later requests are sent with the live value, and
// live responses are compared with the recorded one in its place.
package httpreplay

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"fmt"
	"net/http"
	"net/http/httptest"
	"os"
	"path"
	"path/filepath"
	"slices"
	"strconv"
	"strings"
	"testing"

	"github.com/google/go-cmp/cmp"

	"mpbuilder/testkit"
)

// Exchange is one recorded request and its answer. Change it before Replay to send something else.
type Exchange struct {
	File   string `json:"-"` // "185-POST-builder_quote.json"
	Number int    `json:"-"` // 185

	Note              string            `json:"note"`
	Method            string            `json:"method"`
	Path              string            `json:"path"` // with the query
	RequestHeaders    map[string]string `json:"requestHeaders"`
	RequestBody       jsontext.Value    `json:"requestBody"` // a string holds text that is not JSON
	RequestBodyBytes  *Bytes            `json:"requestBodyBytes"`
	Status            int               `json:"status"`
	ResponseHeaders   map[string]string `json:"responseHeaders"`
	ResponseBody      jsontext.Value    `json:"responseBody"`
	ResponseBodyBytes *Bytes            `json:"responseBodyBytes"`
}

// Bytes describes a binary body; Base64 is absent for a large one.
type Bytes struct {
	Length int    `json:"length"`
	Sha256 string `json:"sha256"`
	Base64 string `json:"base64"`
}

// Load reads fixtures/<folder> in recorded order.
func Load(t testing.TB, folder string) []Exchange {
	t.Helper()
	files, err := os.ReadDir(filepath.Join(testkit.FixtureDir(), folder))
	if err != nil {
		t.Fatal(err)
	}
	var exchanges []Exchange
	for _, f := range files { // sorted by name, so by number
		exchanges = append(exchanges, LoadOne(t, path.Join(folder, f.Name())))
	}
	return exchanges
}

// LoadOne reads fixtures/<file>.
func LoadOne(t testing.TB, file string) Exchange {
	t.Helper()
	var e Exchange
	if err := json.Unmarshal(testkit.Fixture(t, file), &e); err != nil {
		t.Fatalf("%s: %v", file, err)
	}
	e.File = path.Base(file)
	number, _, _ := strings.Cut(e.File, "-")
	var err error
	if e.Number, err = strconv.Atoi(number); err != nil {
		t.Fatalf("%s has no number", file)
	}
	return e
}

// Response is the live answer.
type Response struct {
	Status int
	Header http.Header
	Body   []byte
}

// Replayer sends exchanges to Handler and remembers the answers.
type Replayer struct {
	Handler http.Handler
	// Context is the base context of the requests; nil means the test's.
	Context context.Context
	// Token is the bearer token of a request, which the recording redacts: normally p.TokenFrom(the exchange that signed
	// in), or a literal for an unknown token. It is called only for requests with a redacted token.
	Token func(Exchange) string
	// Sets are the names of further JSON fields whose arrays are compared without regard to order.
	Sets []string

	aliases   aliases
	responses map[int]Response
}

// Fields that hold a Scala Set.
var setFields = []string{"allowed", "tags", "requiredRoles"}

// Replay sends the exchange and reports every difference from the recorded status, headers and body.
func (p *Replayer) Replay(t testing.TB, e Exchange) Response {
	t.Helper()
	got := p.Send(t, e)
	if got.Status != e.Status {
		t.Errorf("%s: status %d, want %d", e.File, got.Status, e.Status)
	}
	if d := cmp.Diff(recordedHeaders(e), liveHeaders(got.Header)); d != "" {
		t.Errorf("%s: headers (-want +got):\n%s", e.File, d)
	}
	if length := got.Header.Get("Content-Length"); length != "" && length != strconv.Itoa(len(got.Body)) {
		t.Errorf("%s: Content-Length %s for %d bytes", e.File, length, len(got.Body))
	}
	if d := p.diffBody(t, e, got.Body); d != "" {
		t.Errorf("%s: body: %s", e.File, d)
	}
	return got
}

// Send sends the exchange without checking the answer.
func (p *Replayer) Send(t testing.TB, e Exchange) Response {
	t.Helper()
	ctx := p.Context
	if ctx == nil {
		ctx = t.Context()
	}
	req := httptest.NewRequestWithContext(ctx, e.Method, p.aliases.live(e.Path), bytes.NewReader(p.requestBody(t, e)))
	for name, value := range e.RequestHeaders {
		if value == "Bearer <token>" {
			if p.Token == nil {
				t.Fatalf("%s needs a token: set Replayer.Token", e.File)
			}
			value = "Bearer " + p.Token(e)
		}
		req.Header.Set(name, p.aliases.live(value))
	}
	recorder := httptest.NewRecorder()
	p.Handler.ServeHTTP(recorder, req)
	got := Response{recorder.Code, recorder.Result().Header, recorder.Body.Bytes()}
	if p.responses == nil {
		p.responses = map[int]Response{}
	}
	p.responses[e.Number] = got
	if isDocument(e.ResponseBody) && jsontext.Value(got.Body).IsValid() {
		p.aliases.learnFrom(testkit.JSON(t, e.ResponseBody), testkit.JSON(t, got.Body), "")
	}
	return got
}

// ResponseTo is the live answer to an exchange of the folder replayed last.
func (p *Replayer) ResponseTo(number int) Response { return p.responses[number] }

// TokenFrom is the first session token in the live answer to an earlier exchange, or "".
func (p *Replayer) TokenFrom(number int) string {
	var body any
	if json.Unmarshal(p.responses[number].Body, &body) != nil {
		return ""
	}
	return firstToken(body)
}

func firstToken(v any) string {
	switch v := v.(type) {
	case map[string]any:
		if token, ok := v["token"].(string); ok {
			return token
		}
		for _, member := range v {
			if token := firstToken(member); token != "" {
				return token
			}
		}
	case []any:
		for _, item := range v {
			if token := firstToken(item); token != "" {
				return token
			}
		}
	}
	return ""
}

// Alias pairs a recorded random value with its live counterpart, for values that did not come through a response.
func (p *Replayer) Alias(recorded, live string) { p.aliases.learn(recorded, live) }

// Live replaces the recorded random values in text by the live ones.
func (p *Replayer) Live(text string) string { return p.aliases.live(text) }

func (p *Replayer) requestBody(t testing.TB, e Exchange) []byte {
	t.Helper()
	switch {
	case e.RequestBodyBytes != nil:
		return e.RequestBodyBytes.content(t, e.File)
	case e.RequestBody.Kind() == '"':
		var text string
		if err := json.Unmarshal(e.RequestBody, &text); err != nil {
			t.Fatal(err)
		}
		return []byte(text)
	case !isDocument(e.RequestBody):
		return nil
	}
	// The malformed-request messages dump the body, so the spacing must be the recorded client's.
	body := e.RequestBody.Clone()
	if err := body.Format(jsontext.SpaceAfterColon(true), jsontext.SpaceAfterComma(true), jsontext.Multiline(false)); err != nil {
		t.Fatal(err)
	}
	return []byte(p.aliases.live(string(body)))
}

func isDocument(v jsontext.Value) bool { return v.Kind() == '{' || v.Kind() == '[' }

const openApiPlaceholder = "<the generated OpenAPI document"

func (p *Replayer) diffBody(t testing.TB, e Exchange, got []byte) string {
	t.Helper()
	if want := e.ResponseBodyBytes; want != nil {
		if len(got) != want.Length || digest(got) != want.Sha256 {
			return fmt.Sprintf("%d bytes with SHA-256 %s, want %d with %s", len(got), digest(got), want.Length, want.Sha256)
		}
		return ""
	}
	want := e.ResponseBody
	if want.Kind() == '"' {
		var text string
		if err := json.Unmarshal(want, &text); err != nil {
			t.Fatal(err)
		}
		if !strings.HasPrefix(text, openApiPlaceholder) {
			return cmp.Diff(text, string(got))
		}
		want = testkit.Fixture(t, "http/openapi.json")
	}
	if !isDocument(want) {
		if len(got) != 0 {
			return fmt.Sprintf("want none, got %.300s", got)
		}
		return ""
	}
	if !jsontext.Value(got).IsValid() {
		return fmt.Sprintf("not JSON: %.300s", got)
	}
	return cmp.Diff(p.normal(testkit.JSON(t, want)), p.normal(testkit.JSON(t, []byte(p.aliases.recorded(string(got))))))
}

// normal sorts the arrays that are sets.
func (p *Replayer) normal(v any) any {
	switch v := v.(type) {
	case map[string]any:
		for name, member := range v {
			v[name] = p.normal(member)
			if items, ok := v[name].([]any); ok && (slices.Contains(setFields, name) || slices.Contains(p.Sets, name)) {
				slices.SortFunc(items, func(a, b any) int { return bytes.Compare(sortKey(a), sortKey(b)) })
			}
		}
	case []any:
		for i := range v {
			v[i] = p.normal(v[i])
		}
	}
	return v
}

func sortKey(v any) []byte {
	b, _ := json.Marshal(v, json.Deterministic(true)) // v was decoded from JSON, so it encodes
	return b
}

// Headers that say nothing about the contract: the length of a JSON body depends on key order and number format.
var ignoredHeaders = []string{"Content-Length", "Date", "Connection"}

func recordedHeaders(e Exchange) map[string]string {
	headers := map[string]string{}
	for name, value := range e.ResponseHeaders {
		if name = http.CanonicalHeaderKey(name); !slices.Contains(ignoredHeaders, name) {
			headers[name] = value
		}
	}
	return headers
}

func liveHeaders(h http.Header) map[string]string {
	headers := map[string]string{}
	for name, values := range h {
		if !slices.Contains(ignoredHeaders, name) {
			headers[name] = strings.Join(values, ", ")
		}
	}
	return headers
}

func digest(b []byte) string {
	sum := sha256.Sum256(b)
	return hex.EncodeToString(sum[:])
}

// UploadPartSize is the part size of the recorded server.
const UploadPartSize = 4096

// Files are the files the recorded scenario uploads: a 9015-byte PDF, a small PDF, an SVG, an HTML page and a PNG.
func Files() [][]byte {
	png, _ := base64.StdEncoding.DecodeString("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVQI12P4z8AAAAMBAQAY3Y2wAAAAAElFTkSuQmCC")
	return [][]byte{
		[]byte("%PDF-1.7\n" + strings.Repeat("x", 9000) + "\n%%EOF"),
		[]byte("%PDF-1.7\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF"),
		[]byte(`<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"/>`),
		[]byte("<html><script>alert(1)</script></html>"),
		png,
	}
}

// content returns the recorded bytes. A large body is a part of one of Files, or the filler of the size limit check.
func (b *Bytes) content(t testing.TB, file string) []byte {
	t.Helper()
	if b.Base64 != "" {
		content, err := base64.StdEncoding.DecodeString(b.Base64)
		if err != nil {
			t.Fatalf("%s: %v", file, err)
		}
		return content
	}
	candidates := [][]byte{bytes.Repeat([]byte{1}, b.Length)}
	for _, f := range Files() {
		candidates = slices.AppendSeq(candidates, slices.Chunk(f, UploadPartSize))
	}
	for _, c := range candidates {
		if len(c) == b.Length && digest(c) == b.Sha256 {
			return c
		}
	}
	t.Fatalf("%s: unknown request body of %d bytes", file, b.Length)
	return nil
}
