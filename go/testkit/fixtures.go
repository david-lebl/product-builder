// Package testkit supports tests across the module: golden fixtures recorded from the Scala stack, JSON comparison and
// throwaway databases. Only tests import it.
package testkit

import (
	"encoding/json/jsontext"
	"encoding/json/v2"
	"fmt"
	"maps"
	"os"
	"path/filepath"
	"reflect"
	"runtime"
	"slices"
	"strings"
	"testing"

	"github.com/google/go-cmp/cmp"
	"mpbuilder/wire"
)

// FixtureDir is the absolute path of go/fixtures.
func FixtureDir() string {
	_, file, _, _ := runtime.Caller(0)
	return filepath.Join(filepath.Dir(file), "..", "fixtures")
}

// Fixture reads fixtures/<relative>.
func Fixture(t testing.TB, relative string) []byte {
	t.Helper()
	b, err := os.ReadFile(filepath.Join(FixtureDir(), relative))
	if err != nil {
		t.Fatal(err)
	}
	return b
}

// JSON parses b into maps, slices and scalars.
func JSON(t testing.TB, b []byte) any {
	t.Helper()
	var v any
	if err := json.Unmarshal(b, &v); err != nil {
		t.Fatalf("not JSON: %v\n%s", err, b)
	}
	return v
}

// Encode marshals v or fails the test.
func Encode(t testing.TB, v any) []byte {
	t.Helper()
	b, err := json.Marshal(v)
	if err != nil {
		t.Fatalf("cannot encode %T: %v", v, err)
	}
	return b
}

// EqualJSON compares two documents as values (key order ignored).
func EqualJSON(t testing.TB, what string, want, got []byte) {
	t.Helper()
	if d := cmp.Diff(JSON(t, want), JSON(t, got)); d != "" {
		t.Errorf("%s (-want +got):\n%s", what, d)
	}
}

// Equal compares values with their Equal methods (decimals ignore the scale) and reports a diff.
func Equal(t testing.TB, want, got any) {
	t.Helper()
	if d := cmp.Diff(want, got); d != "" {
		t.Errorf("(-want +got):\n%s", d)
	}
}

// Codec checks that one JSON sample survives decode → encode.
type Codec struct {
	name  string
	check func(testing.TB, string, []byte)
}

// Of is the round-trip check for T; it decodes strictly, like a request body.
func Of[T any]() Codec {
	return Codec{reflect.TypeFor[T]().String(), func(t testing.TB, what string, sample []byte) {
		t.Helper()
		v, err := wire.Decode[T](sample)
		if err != nil {
			t.Errorf("%s: cannot decode %s: %v", what, sample, err)
			return
		}
		EqualJSON(t, what, sample, Encode(t, v))
	}}
}

// RoundTrips checks every sample of every file in fixtures/<dir> against codecs, keyed by file name without ".json".
// A file without a codec fails the test unless skip lists it. *.messages.json files are left to [Messages].
func RoundTrips(t *testing.T, dir string, codecs map[string]Codec, skip ...string) {
	t.Helper()
	entries, err := os.ReadDir(filepath.Join(FixtureDir(), dir))
	if err != nil {
		t.Fatal(err)
	}
	unused := maps.Clone(codecs)
	for _, e := range entries {
		name, isJSON := strings.CutSuffix(e.Name(), ".json")
		if e.IsDir() || !isJSON || strings.HasSuffix(name, ".messages") || slices.Contains(skip, name) {
			continue
		}
		codec, ok := codecs[name]
		if !ok {
			t.Errorf("fixture %s/%s has no codec", dir, name)
			continue
		}
		delete(unused, name)
		t.Run(name, func(t *testing.T) {
			for i, sample := range Samples(t, dir+"/"+e.Name()) {
				codec.check(t, fmt.Sprintf("%s[%d]", codec.name, i), sample)
			}
		})
	}
	for name := range unused {
		t.Errorf("codec %q has no fixture in %s", name, dir)
	}
}

// Samples splits a fixture file (an array of samples) into raw values.
func Samples(t testing.TB, relative string) []jsontext.Value {
	t.Helper()
	var samples []jsontext.Value
	if err := json.Unmarshal(Fixture(t, relative), &samples); err != nil {
		t.Fatalf("%s: %v", relative, err)
	}
	return samples
}

// Messages checks the message text of every error in an <Error>.messages.json fixture.
func Messages[I error](t *testing.T, relative string) {
	t.Helper()
	for _, m := range ErrorSamples[I](t, relative) {
		if got := m.Error.V.Error(); got != m.Message {
			t.Errorf("%s:\nwant %q\ngot  %q", m.Error.CaseName(), m.Message, got)
		}
	}
}

// ErrorSample is a typed error with the message and HTTP status Scala gives it.
type ErrorSample[I any] struct {
	Error   wire.Sum[I] `json:"value"`
	Message string      `json:"message"`
	Status  int         `json:"status"`
}

func ErrorSamples[I any](t testing.TB, relative string) []ErrorSample[I] {
	t.Helper()
	var samples []ErrorSample[I]
	if err := json.Unmarshal(Fixture(t, relative), &samples); err != nil {
		t.Fatalf("%s: %v", relative, err)
	}
	if len(samples) == 0 {
		t.Fatalf("%s is empty", relative)
	}
	return samples
}
