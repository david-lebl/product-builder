package server

import (
	"context"
	_ "embed"
	"log/slog"
	"net/http"
	"regexp"
	"strings"
	"time"

	"mpbuilder/apikernel"
	"mpbuilder/modules/artwork"
	"mpbuilder/modules/design"
	"mpbuilder/shared"
)

const apiVersion = "1.0.0"

// readyTimeout is below the 5 s that the container health check waits.
const readyTimeout = 3 * time.Second

//go:embed swagger.html
var swaggerUi []byte

// openApi is the document of the Scala server, whose endpoint definitions generate it. A test compares it with
// fixtures/http.
//
//go:embed openapi.json
var openApi []byte

// registerSystem adds the probes, the public file downloads and the API documentation.
func registerSystem(mux *http.ServeMux, blobs shared.BlobStorage, storage string, ready func(context.Context) error) {
	health := func(status string) apikernel.HealthStatus {
		return apikernel.HealthStatus{Status: status, Storage: storage, Version: apiVersion}
	}
	apikernel.Handle(mux, "GET /healthz", apikernel.Route0(func(context.Context) (any, error) {
		return health("ok"), nil
	}))
	apikernel.Handle(mux, "GET /readyz", apikernel.Route0(func(ctx context.Context) (any, error) {
		ctx, cancel := context.WithTimeout(ctx, readyTimeout)
		defer cancel()
		if err := ready(ctx); err != nil {
			slog.WarnContext(ctx, "not ready", "error", err)
			return apikernel.WithStatus(http.StatusServiceUnavailable, health("unavailable")), nil
		}
		return health("ready"), nil
	}))
	apikernel.Handle(mux, "GET "+apikernel.BlobsPath+"/{key...}", publicBlob(blobs))
	apikernel.Handle(mux, "GET "+apikernel.BlobsPath, func(*http.Request) (any, error) { // or ServeMux redirects
		return nil, apikernel.Status(http.StatusNotFound)
	})

	apikernel.Handle(mux, "GET /openapi.json", func(*http.Request) (any, error) {
		return apikernel.Raw{Body: openApi}, nil
	})
	apikernel.Handle(mux, "GET /docs", func(*http.Request) (any, error) {
		return apikernel.Raw{ContentType: "text/html; charset=utf-8", Body: swaggerUi}, nil
	})
}

// Nothing opened straight from the store may run scripts or plugins, or reach the network.
const sandboxPolicy = "default-src 'none'; style-src 'unsafe-inline'; img-src data:; sandbox"

// publicBlob serves artwork. Staged uploads, photo originals and manufacturing PDFs are private: they have
// authenticated routes in the BFFs, and here they do not exist.
func publicBlob(blobs shared.BlobStorage) apikernel.Endpoint {
	return func(r *http.Request) (any, error) {
		key, err := shared.NewBlobKey(r.PathValue("key"))
		if err != nil || artwork.IsStaged(key) || design.IsAssetKey(key) || design.IsProductionKey(key) {
			return nil, apikernel.Status(http.StatusNotFound)
		}
		content, err := blobs.Open(r.Context(), key)
		if err != nil {
			slog.WarnContext(r.Context(), "blob download failed", "key", key, "error", err)
			return nil, apikernel.Status(http.StatusServiceUnavailable)
		}
		if content == nil {
			return nil, apikernel.Status(http.StatusNotFound)
		}
		return apikernel.Download{Content: content, Headers: blobHeaders(content.Info)}, nil
	}
}

var unsafeInFileName = regexp.MustCompile(`[^A-Za-z0-9._-]`)

func blobHeaders(info shared.BlobInfo) map[string]string {
	disposition := "attachment"
	format, known := shared.FormatOfMediaType(info.ContentType)
	if known && format.InlineSafe() {
		disposition = "inline"
	}
	fileName := string(info.Key[strings.LastIndexByte(string(info.Key), '/')+1:])
	headers := map[string]string{
		"Content-Disposition":          disposition + `; filename="` + unsafeInFileName.ReplaceAllString(fileName, "_") + `"`,
		"X-Content-Type-Options":       "nosniff",
		"Cross-Origin-Resource-Policy": "cross-origin",
		"Cache-Control":                "private, max-age=3600",
	}
	// A sandbox breaks the PDF viewers built into browsers.
	if format != shared.FormatPdf {
		headers["Content-Security-Policy"] = sandboxPolicy
	}
	return headers
}
