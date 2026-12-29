package apikernel_test

import (
	"context"
	"errors"
	"io"
	"net/http"
	"strconv"
	"strings"
	"testing"

	"mpbuilder/apikernel"
	"mpbuilder/shared"
	"mpbuilder/testkit"
	"mpbuilder/testkit/httpreplay"
	"mpbuilder/wire"
)

// A small BFF with the shapes of the real ones.

type testError interface {
	error
	isTestError()
}

type artworkError interface {
	error
	isArtworkError()
}

type (
	ArtworkFailure struct {
		Error_ wire.Sum[artworkError] `json:"error"`
	}
	OrderNotOwned struct {
		OrderId string `json:"orderId"`
	}
	Unauthenticated struct {
		Reason string `json:"reason"`
	}
	NotAnEmployeeSession struct{}

	FileRejected struct {
		Reason shared.ContentRejection `json:"reason"`
	}
	NotFound struct {
		Id string `json:"id"`
	}
)

func (ArtworkFailure) isTestError()       {}
func (OrderNotOwned) isTestError()        {}
func (Unauthenticated) isTestError()      {}
func (NotAnEmployeeSession) isTestError() {}
func (FileRejected) isArtworkError()      {}
func (NotFound) isArtworkError()          {}

func (e ArtworkFailure) Error() string     { return e.Error_.V.Error() }
func (e OrderNotOwned) Error() string      { return "Order '" + e.OrderId + "' is not yours" }
func (e Unauthenticated) Error() string    { return e.Reason }
func (NotAnEmployeeSession) Error() string { return "Backoffice requires an employee account" }
func (e FileRejected) Error() string       { return e.Reason.V.Error() }
func (e NotFound) Error() string           { return "Artwork '" + e.Id + "' not found" }

var _ = wire.Register(
	wire.Case[ArtworkFailure, testError]("ArtworkFailure"),
	wire.Case[OrderNotOwned, testError]("OrderNotOwned"),
	wire.Case[Unauthenticated, testError]("Unauthenticated"),
	wire.Case[NotAnEmployeeSession, testError]("NotAnEmployeeSession"),
)

var _ = wire.Register(
	wire.Case[FileRejected, artworkError]("FileRejected"),
	wire.Case[NotFound, artworkError]("NotFound"),
)

type orderStatus interface{ isOrderStatus() }

type InProduction struct{}

func (InProduction) isOrderStatus() {}

var _ = wire.Register(wire.Case[InProduction, orderStatus]("InProduction"))

type tier string

func (x *tier) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "PricingTier", b, []tier{"Standard", "Gold"})
}

type loginBody struct {
	Email    shared.EmailAddress `json:"email"`
	Password string              `json:"password"`
}

type quoteBody struct {
	Cmd struct {
		ConfigurationId string `json:"configurationId"`
	} `json:"cmd"`
}

type tierBody struct {
	Tier tier `json:"tier"`
}

type advanceBody struct {
	Target wire.Sum[orderStatus] `json:"target"`
}

type bankAccountBody struct {
	Iban          string `json:"iban"`
	AccountHolder string `json:"accountHolder"`
}

func session(r *http.Request) (string, error) {
	if token := apikernel.Bearer(r); token != "" {
		return token, nil
	}
	return "", Unauthenticated{"Authentication required"}
}

func staff(ctx context.Context, token string) error {
	if !strings.HasPrefix(token, "staff") {
		return NotAnEmployeeSession{}
	}
	return nil
}

func assetId(raw string) (string, error) { return wire.NonBlank[string]("AssetId", raw) }

func uploadId(raw string) (string, error) {
	if !strings.HasPrefix(raw, "upl_") {
		return "", errors.New("Invalid upload id: '" + raw + "'")
	}
	return raw, nil
}

func part(raw string) (int, error) {
	n, err := strconv.Atoi(raw)
	if err != nil {
		return 0, errors.New("Invalid part number: '" + raw + "'")
	}
	return n, nil
}

func ok[A any](context.Context, string, A) error { return nil }

const uploadPartSize = httpreplay.UploadPartSize

var config = apikernel.HandlerConfig{
	MaxRequestBytes: uploadPartSize + 1<<20,
	CorsOrigin:      "*",
	CorsHeaders:     []string{"Content-Type", "Authorization", "X-Order-Key"},
}

// newApi serves the routes the protocol transcripts call.
func newApi(t *testing.T, c apikernel.HandlerConfig) http.Handler {
	t.Helper()
	blobs := shared.NewMemoryBlobs()
	const logo = shared.BlobKey("designs/assets/logo")
	if _, err := blobs.Put(t.Context(), logo, "image/png", strings.NewReader(string(httpreplay.Files()[4]))); err != nil {
		t.Fatal(err)
	}
	once := apikernel.RateLimit{PerClient: 1, Global: 10, Window: apikernel.UploadsLimit.Window, TrustProxyHeaders: true}
	limiter := apikernel.NewRateLimiter(once)

	mux := http.NewServeMux()
	api := apikernel.NewRoutes[testError](mux, "/api/v1/storefront")
	orderId := apikernel.Path("orderId", shared.NewOrderId)
	currencies := apikernel.Enum(shared.Currencies)

	api.Handle("GET /me/orders/{orderId}", apikernel.Do2(session, orderId, ok[shared.OrderId]))
	api.Handle("GET /currency/rate/{from}/{to}", apikernel.Route2(
		apikernel.Path("from", currencies), apikernel.Path("to", currencies),
		func(_ context.Context, from, to shared.Currency) ([]shared.Currency, error) {
			return []shared.Currency{from, to}, nil
		}))
	api.Handle("GET /catalog", apikernel.Route0(func(context.Context) (map[string]string, error) {
		return map[string]string{"version": "1"}, nil
	}))
	api.Handle("POST /builder/quote", apikernel.Route1(apikernel.Body[quoteBody], func(_ context.Context, q quoteBody) (quoteBody, error) {
		return q, nil
	}))
	api.Handle("POST /session", limiter.Limit(apikernel.Route0(func(ctx context.Context) (map[string]any, error) {
		return map[string]any{"startedAt": shared.Now(ctx)}, nil
	})))
	api.Handle("PUT /uploads/{uploadId}/parts/{part}", apikernel.Route4(
		session, apikernel.Path("uploadId", uploadId), apikernel.Path("part", part), apikernel.Stream,
		func(_ context.Context, _, id string, part int, body io.Reader) (apikernel.UploadReceipt, error) {
			_, err := io.Copy(io.Discard, body)
			return apikernel.PartStored(id, part+1), err
		}))
	api.Handle("GET /designs/assets/{assetId}", apikernel.Route2(session, apikernel.PathSegment("assetId", assetId),
		func(ctx context.Context, _, id string) (apikernel.Download, error) {
			content, err := blobs.Open(ctx, logo)
			return apikernel.Download{Content: content, Headers: map[string]string{
				"Cache-Control":           "private, max-age=3600",
				"Content-Disposition":     `inline; filename="logo.png"`,
				"Content-Security-Policy": "default-src 'none'; style-src 'unsafe-inline'; img-src data:; sandbox",
				"X-Content-Type-Options":  "nosniff",
			}}, err
		}))
	api.Handle("POST /created", apikernel.Created(apikernel.Route0(func(context.Context) (int, error) { return 7, nil })))
	api.Handle("DELETE /things/{id}", apikernel.Do2(session, apikernel.Path("id", assetId), func(_ context.Context, _, id string) error {
		switch id {
		case "panic":
			panic("boom")
		case "unknown":
			return errors.New("disk on fire")
		case "typed":
			return OrderNotOwned{"ord-1"}
		}
		return nil
	}))

	admin := apikernel.NewRoutes[testError](mux, "/api/v1/admin")
	admin.Handle("GET /dashboard", apikernel.Do1(session, staff))
	admin.Handle("POST /auth/login", apikernel.Do2(func(*http.Request) (string, error) { return "", nil }, apikernel.Body[loginBody], ok[loginBody]))
	admin.Handle("POST /customers/{id}/tier", apikernel.Do2(session, apikernel.Body[tierBody], ok[tierBody]))
	admin.Handle("POST /orders/{id}/advance", apikernel.Do2(session, apikernel.Body[advanceBody], ok[advanceBody]))
	admin.Handle("PUT /settings/bank-accounts/{currency}", apikernel.Do2(session, apikernel.Body[bankAccountBody], ok[bankAccountBody]))
	admin.Handle("POST /orders/search", apikernel.Do2(session, apikernel.Body[struct{}], ok[struct{}]))
	admin.Handle("GET /production-outputs/{id}/files/{role}", apikernel.Do2(session,
		apikernel.PathSegment("role", apikernel.Enum([]string{"Print", "Combined"})),
		func(ctx context.Context, token, _ string) error { return staff(ctx, token) }))
	return apikernel.NewHandler(mux, c)
}

func TestFixturesRoundTrip(t *testing.T) {
	testkit.RoundTrips(t, "api-kernel", map[string]testkit.Codec{
		"BeginUploadRequest": testkit.Of[apikernel.BeginUploadRequest[string]](),
		"HealthStatus":       testkit.Of[apikernel.HealthStatus](),
		"UploadInstruction":  testkit.Of[apikernel.UploadInstruction](),
		"UploadReceipt":      testkit.Of[apikernel.UploadReceipt](),
	})
}

func TestBlobDownloadUrl(t *testing.T) {
	testkit.Equal(t, "a%20b%2Bc%2Fd", apikernel.EncodeSegment("a b+c/d"))
	testkit.Equal(t, "x.y*z_%7E%21", apikernel.EncodeSegment("x.y*z_~!"))
	testkit.Equal(t, "/api/v1/blobs/artwork/art-1/r1-upl_ab", apikernel.BlobDownloadUrl("artwork/art-1/r1-upl_ab"))
}
