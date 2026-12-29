package apikernel_test

import (
	"encoding/json/jsontext"
	"encoding/json/v2"
	"os"
	"path/filepath"
	"testing"

	"mpbuilder/apikernel"
	"mpbuilder/shared"
	"mpbuilder/testkit"
	"mpbuilder/testkit/httpreplay"
	"mpbuilder/wire"
)

// innermost is the case name StatusOf uses: that of the innermost error wrapped by cases with that single field.
func innermost(t *testing.T, encoded jsontext.Value) string {
	t.Helper()
	var sum map[string]map[string]jsontext.Value
	if err := json.Unmarshal(encoded, &sum); err != nil || len(sum) != 1 {
		t.Fatalf("not a wrapped case: %s", encoded)
	}
	for name, fields := range sum {
		for _, wrapper := range []string{"error", "reason"} {
			if inner := fields[wrapper]; len(fields) == 1 && inner.Kind() == '{' {
				return innermost(t, inner)
			}
		}
		return name
	}
	return ""
}

func checkStatus(t *testing.T, where string, encoded jsontext.Value, want int) {
	t.Helper()
	if name := innermost(t, encoded); apikernel.StatusOfCase(name) != want {
		t.Errorf("%s: %s is %d, want %d", where, name, apikernel.StatusOfCase(name), want)
	}
}

func TestStatusOfEveryRecordedError(t *testing.T) {
	files, err := filepath.Glob(filepath.Join(testkit.FixtureDir(), "*", "*.messages.json"))
	if err != nil || len(files) < 10 {
		t.Fatalf("%d message files, %v", len(files), err)
	}
	for _, file := range files {
		content, err := os.ReadFile(file)
		if err != nil {
			t.Fatal(err)
		}
		var samples []struct {
			Value  jsontext.Value `json:"value"`
			Status int            `json:"status"`
		}
		if err := json.Unmarshal(content, &samples); err != nil {
			t.Fatal(err)
		}
		for _, s := range samples {
			checkStatus(t, filepath.Base(file), s.Value, s.Status)
		}
	}
	for _, bff := range []string{"storefront", "backoffice"} {
		var refusals []struct {
			Method   string `json:"method"`
			Status   int    `json:"status"`
			Envelope struct {
				Error jsontext.Value `json:"error"`
			} `json:"envelope"`
		}
		if err := json.Unmarshal(testkit.Fixture(t, bff+"/facade/errors.json"), &refusals); err != nil {
			t.Fatal(err)
		}
		for _, r := range refusals {
			checkStatus(t, bff+"."+r.Method, r.Envelope.Error, r.Status)
		}
		for _, e := range httpreplay.Load(t, "http/"+bff) {
			var envelope struct {
				Error jsontext.Value `json:"error"`
			}
			if e.Status >= 400 && json.Unmarshal(e.ResponseBody, &envelope) == nil && envelope.Error != nil {
				checkStatus(t, e.File, envelope.Error, e.Status)
			}
		}
	}
}

func TestStatusOfUnwrapsNestedErrors(t *testing.T) {
	for _, c := range []struct {
		err  testError
		want int
	}{
		{ArtworkFailure{wire.Of[artworkError](FileRejected{shared.ContentRejection{V: shared.ContentTooLarge{}}})}, 413},
		{ArtworkFailure{wire.Of[artworkError](NotFound{"art-1"})}, 404},
		{OrderNotOwned{"ord-1"}, 403},
		{Unauthenticated{}, 401},
	} {
		if got := apikernel.StatusOf(wire.Of(c.err)); got != c.want {
			t.Errorf("%#v: %d, want %d", c.err, got, c.want)
		}
	}
}
