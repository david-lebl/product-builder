// Package apikernel is what the HTTP interfaces of the storefront, the backoffice and the server share: the error
// envelope and its statuses, the upload wire types, and the net/http helpers.
//
// A route is an [Endpoint]: argument decoders plus a facade method. The returned value is written as JSON, the returned
// error as the BFF's envelope.
//
//	mux := http.NewServeMux()
//	api := apikernel.NewRoutes[Error](mux, "/api/v1/storefront")
//	orderId := apikernel.Path("orderId", shared.NewOrderId)
//	api.Handle("GET /me/orders/{orderId}", apikernel.Route2(session, orderId, facade.GetMyOrder))
//	api.Handle("DELETE /designs/{designId}", apikernel.Do2(session, designId, facade.DeleteDesign)) // 204
//	api.Handle("POST /session", limiter.Limit(apikernel.Route0(facade.StartSession)))
//	server.Handler = apikernel.NewHandler(mux, apikernel.HandlerConfig{…})
//
// Bodies zio-http produces itself (malformed requests) are part of the contract with the frontend and are reproduced.
package apikernel

import (
	"net/url"
	"strings"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

// ApiError is the error envelope; E is the BFF's sealed error interface.
type ApiError[E any] struct {
	Message string      `json:"message"`
	Error   wire.Sum[E] `json:"error"`
}

// HealthStatus is the answer of /healthz and /readyz.
type HealthStatus struct {
	Status  string `json:"status"`
	Storage string `json:"storage"`
	Version string `json:"version"`
}

// EncodeSegment percent-encodes one path segment like java.net.URLEncoder, with %20 for a space.
func EncodeSegment(raw string) string {
	return urlEncoderDifferences.Replace(url.QueryEscape(raw))
}

var urlEncoderDifferences = strings.NewReplacer("+", "%20", "~", "%7E", "%2A", "*")

const BlobsPath = "/api/v1/blobs"

// BlobDownloadUrl is the root-relative URL of a stored file. Links are derived from keys here and never persisted.
func BlobDownloadUrl(key shared.BlobKey) string {
	var b strings.Builder
	b.WriteString(BlobsPath)
	for segment := range strings.SplitSeq(string(key), "/") {
		b.WriteString("/")
		b.WriteString(EncodeSegment(segment))
	}
	return b.String()
}
