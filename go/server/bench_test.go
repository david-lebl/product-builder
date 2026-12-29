package server

import (
	"log/slog"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"mpbuilder/modules/artwork"
	"mpbuilder/wiring"
)

func benchmarkHandler(b *testing.B) http.Handler {
	b.Helper()
	slog.SetDefault(slog.New(slog.DiscardHandler))
	contexts, err := wiring.Memory(b.Context(), wiring.Options{})
	if err != nil {
		b.Fatal(err)
	}
	return NewHandler(contexts, "*", artwork.DefaultStoragePolicy(), Throttles{}, contexts.Ready)
}

func BenchmarkCatalog(b *testing.B) {
	h := benchmarkHandler(b)
	b.ReportAllocs()
	b.RunParallel(func(pb *testing.PB) {
		for pb.Next() {
			h.ServeHTTP(httptest.NewRecorder(), httptest.NewRequest("GET", "/api/v1/storefront/catalog", nil))
		}
	})
}

func BenchmarkPresetQuote(b *testing.B) {
	h := benchmarkHandler(b)
	const body = `{"categoryId":"cat-tshirts","presetId":"preset-tshirt-dtg-cotton","currency":"CZK"}`
	b.ReportAllocs()
	b.RunParallel(func(pb *testing.PB) {
		for pb.Next() {
			w := httptest.NewRecorder()
			r := httptest.NewRequest("POST", "/api/v1/storefront/builder/preset-quote", strings.NewReader(body))
			r.Header.Set("Content-Type", "application/json")
			h.ServeHTTP(w, r)
			if w.Code != 200 {
				b.Fatal(w.Code, w.Body)
			}
		}
	})
}
