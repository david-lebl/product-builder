package httpreplay

import (
	"io"
	"net/http"
	"strings"
	"testing"

	"mpbuilder/testkit"
)

func TestEveryRequestCanBeRebuilt(t *testing.T) {
	bodies := 0
	for _, folder := range []string{"http/storefront", "http/backoffice", "http/system"} {
		for i, e := range Load(t, folder) {
			if e.Number != i+1 {
				t.Fatalf("%s/%s is out of order", folder, e.File)
			}
			new(Replayer).requestBody(t, e)
			if e.RequestBodyBytes != nil {
				bodies++
			}
		}
	}
	if bodies == 0 {
		t.Error("no binary request bodies")
	}
}

func TestRandomValuesAreTranslated(t *testing.T) {
	const recorded, live = "upl_00000000000000000000000000000001", "upl_ffffffffffffffffffffffffffffffff"
	liveKey, recordedKey := strings.Repeat("a", 64), strings.Repeat("b", 64)
	mux := http.NewServeMux()
	mux.HandleFunc("POST /uploads", func(w http.ResponseWriter, _ *http.Request) {
		_, _ = io.WriteString(w, `{"uploadId":"`+live+`","url":"/uploads/`+live+`/parts/","session":{"token":"sess-token-9"},"accessKey":"`+liveKey+`","tags":["b","a"]}`)
	})
	mux.HandleFunc("PUT /uploads/{id}", func(w http.ResponseWriter, r *http.Request) {
		body, _ := io.ReadAll(r.Body)
		testkit.Equal(t, live, r.PathValue("id"))
		testkit.Equal(t, "Bearer sess-token-9", r.Header.Get("Authorization"))
		testkit.Equal(t, liveKey, r.Header.Get("X-Order-Key"))
		_, _ = w.Write(body)
	})
	p := &Replayer{Handler: mux}
	p.Token = func(Exchange) string { return p.TokenFrom(1) }
	contentType := map[string]string{"content-type": "text/plain; charset=utf-8"}
	p.Replay(t, Exchange{
		Number: 1, Method: "POST", Path: "/uploads", Status: 200, ResponseHeaders: contentType,
		ResponseBody: []byte(`{"uploadId":"` + recorded + `","url":"/uploads/` + recorded + `/parts/","session":{"token":"sess-token-1"},"accessKey":"` + recordedKey + `","tags":["a","b"]}`),
	})
	p.Replay(t, Exchange{
		Number: 2, Method: "PUT", Path: "/uploads/" + recorded, Status: 200, ResponseHeaders: contentType,
		RequestHeaders: map[string]string{"Authorization": "Bearer <token>", "X-Order-Key": recordedKey},
		RequestBody:    []byte(`{"id":"` + recorded + `"}`), ResponseBody: []byte(`{"id":"` + recorded + `"}`),
	})
}

func TestDifferencesAreReported(t *testing.T) {
	p := new(Replayer)
	for name, c := range map[string]struct {
		recorded, live string
		same           bool
	}{
		"key order":     {`{"a":1,"b":2}`, `{"b":2,"a":1}`, true},
		"value":         {`{"a":1}`, `{"a":2}`, false},
		"extra member":  {`{"a":1}`, `{"a":1,"b":null}`, false},
		"list order":    {`{"lines":[1,2]}`, `{"lines":[2,1]}`, false},
		"unexpected":    {`null`, `{}`, false},
		"missing":       {`{}`, ``, false},
		"text":          {`"a"`, `a`, true},
		"text differs":  {`"a"`, `b`, false},
		"new random id": {`{"id":"upl_00000000000000000000000000000001"}`, `{"id":"upl_00000000000000000000000000000002"}`, false},
	} {
		if d := p.diffBody(t, Exchange{ResponseBody: []byte(c.recorded)}, []byte(c.live)); (d == "") != c.same {
			t.Errorf("%s: %q", name, d)
		}
	}
}
