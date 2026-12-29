package storefront

import (
	"net/http"

	"mpbuilder/apikernel"
	"mpbuilder/modules/artwork"
	"mpbuilder/modules/design"
	"mpbuilder/modules/identity"
	"mpbuilder/modules/ordering"
	"mpbuilder/shared"
)

const BasePath = "/api/v1/storefront"

// OrderKeyHeader carries the secret of a guest order link, which must not end up in the URLs of access logs.
const OrderKeyHeader = "X-Order-Key"

func session(r *http.Request) (identity.SessionToken, error) {
	if token := apikernel.Bearer(r); token != "" {
		return identity.SessionToken(token), nil
	}
	return "", wrapError(identity.SessionNotFound{})
}

func optionalSession(r *http.Request) (identity.SessionToken, error) {
	return identity.SessionToken(apikernel.Bearer(r)), nil
}

// orderLink takes a missing or malformed key for an unknown one.
func orderLink(r *http.Request) (Link, error) {
	key, err := ordering.NewOrderAccessKey(r.Header.Get(OrderKeyHeader))
	if err != nil {
		return Link{}, wrapError(ordering.OrderLinkNotFound{})
	}
	return Link{key}, nil
}

func linkedOrder(r *http.Request) (OrderAccess, error) { return orderLink(r) }

// linkSession reports an unknown link before a missing session.
func linkSession(r *http.Request) (identity.SessionToken, error) {
	if _, err := orderLink(r); err != nil {
		return "", err
	}
	return session(r)
}

// Register adds the routes of the storefront to mux. uploads limits announcing files and sending their parts,
// guestSessions starting sessions; nil allows everything.
func (f *Facade) Register(mux *http.ServeMux, uploads, guestSessions *apikernel.RateLimiter) {
	api := apikernel.NewRoutes[Error](mux, BasePath)

	currency := apikernel.Enum(shared.Currencies)
	lineId := apikernel.Path("lineId", ordering.NewOrderLineId)
	myOrder := apikernel.Path("orderId", func(raw string) (OrderAccess, error) {
		id, err := shared.NewOrderId(raw)
		return Mine{id}, err
	})
	artworkId := apikernel.Path("artworkId", shared.NewArtworkId)
	designId := apikernel.Path("designId", shared.NewDesignId)
	uploadId := apikernel.Path("uploadId", artwork.NewUploadId)
	part := apikernel.Path("part", artwork.ParsePartNumber)
	assetId := apikernel.PathSegment("assetId", design.NewAssetId)
	companyId := func(r *http.Request) (string, error) { return r.PathValue("query"), nil }

	api.Handle("GET /catalog", apikernel.Route0(f.GetCatalog))
	api.Handle("GET /showcases", apikernel.Route0(f.ListShowcaseListings))
	api.Handle("GET /currency/rate/{from}/{to}", apikernel.Route2(apikernel.Path("from", currency), apikernel.Path("to", currency), f.GetExchangeRate))
	api.Handle("POST /builder/compatible-finishes", apikernel.Route1(apikernel.Body[CompatibleFinishesRequest], f.CompatibleFinishes))
	api.Handle("POST /builder/finish-limits", apikernel.Route1(apikernel.Body[FinishLimitsRequest], f.FinishParameterLimits))
	api.Handle("POST /builder/quote", apikernel.Route2(optionalSession, apikernel.Body[ConfigureAndQuoteRequest], f.ConfigureAndQuote))
	api.Handle("POST /builder/preset-quote", apikernel.Route2(optionalSession, apikernel.Body[PricePresetRequest], f.PricePreset))
	api.Handle("POST /builder/price-matrix", apikernel.Route2(optionalSession, apikernel.Body[PriceMatrixRequest], f.QuotePriceMatrix))

	api.Handle("POST /session", guestSessions.Limit(apikernel.Route0(f.StartSession)))
	api.Handle("GET /session", apikernel.Route1(session, f.CurrentSession))
	api.Handle("POST /auth/login", apikernel.Route2(session, apikernel.Body[PasswordLoginRequest], f.LoginWithPassword))
	api.Handle("POST /auth/otp/request", apikernel.Route1(apikernel.Body[OtpRequest], f.RequestCustomerOtp))
	api.Handle("POST /auth/otp/verify", apikernel.Route2(session, apikernel.Body[OtpVerifyRequest], f.VerifyOtp))
	api.Handle("POST /auth/logout", apikernel.Route1(session, f.Logout))
	api.Handle("GET /company-registry/{query}", apikernel.Route2(session, companyId, f.LookupCompany))

	api.Handle("GET /cart", apikernel.Route1(session, f.GetCart))
	api.Handle("POST /cart/lines", apikernel.Route2(session, apikernel.Body[AddToCartRequest], f.AddToCart))
	api.Handle("DELETE /cart/lines", apikernel.Do1(session, f.ClearCart))
	api.Handle("GET /cart/lines/{lineId}/configuration", apikernel.Route2(session, lineId, f.GetCartLineConfiguration))
	api.Handle("PUT /cart/lines/{lineId}/configuration", apikernel.Route3(session, lineId, apikernel.Body[UpdateCartLineRequest], f.UpdateCartLineConfiguration))
	api.Handle("PATCH /cart/lines/{lineId}", apikernel.Route3(session, lineId, apikernel.Body[UpdateCopiesRequest], f.UpdateCartLineCopies))
	api.Handle("DELETE /cart/lines/{lineId}", apikernel.Route2(session, lineId, f.RemoveCartLine))
	api.Handle("PUT /cart/promo", apikernel.Route2(session, apikernel.Body[ApplyPromoRequest], f.ApplyCartPromo))
	api.Handle("DELETE /cart/promo", apikernel.Route1(session, f.RemoveCartPromo))

	api.Handle("POST /checkout/options", apikernel.Route2(session, apikernel.Body[CheckoutOptionsRequest], f.GetCheckoutOptions))
	api.Handle("POST /checkout/preview", apikernel.Route2(session, apikernel.Body[CheckoutPreviewRequest], f.PreviewCheckout))
	api.Handle("POST /checkout", apikernel.Route2(session, apikernel.Body[SubmitCheckoutCmd], f.SubmitCheckout))

	api.Handle("GET /me/orders", apikernel.Route1(session, f.ListMyOrders))
	api.Handle("PUT /me/addresses", apikernel.Route2(session, apikernel.Body[UpdateAddressesRequest], f.UpdateMyAddresses))
	api.Handle("GET /me/orders/{orderId}", apikernel.Route2(session, myOrder, f.GetOrder))
	api.Handle("GET /me/orders/{orderId}/payment-instructions", apikernel.Route2(session, myOrder, f.GetOrderPaymentInstructions))
	api.Handle("PUT /me/orders/{orderId}/lines/{lineId}/production-note", apikernel.Route4(session, myOrder, lineId, apikernel.Body[ProductionNoteRequest], f.UpdateOrderLineProductionNote))
	api.Handle("GET /me/orders/{orderId}/artwork", apikernel.Route2(session, myOrder, f.ListOrderArtworks))
	api.Handle("POST /me/orders/{orderId}/artwork", apikernel.Route3(session, myOrder, apikernel.Body[OrderLineArtworkRequest], f.UploadOrderLineArtwork))
	api.Handle("POST /me/orders/{orderId}/artwork/{artworkId}/revisions", apikernel.Route4(session, myOrder, artworkId, apikernel.Body[ArtworkUploadPayload], f.ReuploadOrderArtwork))

	api.Handle("GET /order-link", apikernel.Route2(linkSession, linkedOrder, f.GetOrder))
	api.Handle("GET /order-link/payment-instructions", apikernel.Route2(linkSession, linkedOrder, f.GetOrderPaymentInstructions))
	api.Handle("PUT /order-link/lines/{lineId}/production-note", apikernel.Route4(linkSession, linkedOrder, lineId, apikernel.Body[ProductionNoteRequest], f.UpdateOrderLineProductionNote))
	api.Handle("GET /order-link/artwork", apikernel.Route2(linkSession, linkedOrder, f.ListOrderArtworks))
	api.Handle("POST /order-link/artwork", apikernel.Route3(linkSession, linkedOrder, apikernel.Body[OrderLineArtworkRequest], f.UploadOrderLineArtwork))
	api.Handle("POST /order-link/artwork/{artworkId}/revisions", apikernel.Route4(linkSession, linkedOrder, artworkId, apikernel.Body[ArtworkUploadPayload], f.ReuploadOrderArtwork))
	api.Handle("POST /order-link/claim", apikernel.Route2(linkSession, orderLink, f.LinkGuestOrderToAccount))

	api.Handle("POST /uploads", uploads.Limit(apikernel.Created(apikernel.Route2(session, apikernel.Body[BeginUploadRequest], f.BeginUpload))))
	api.Handle("PUT /uploads/{uploadId}/parts/{part}", uploads.Limit(apikernel.Route4(session, uploadId, part, apikernel.Stream, f.ReceiveUpload)))
	api.Handle("POST /artwork/drafts", apikernel.Route2(session, apikernel.Body[DraftArtworkRequest], f.UploadDraftArtwork))
	api.Handle("DELETE /artwork/drafts/{artworkId}", apikernel.Do2(session, artworkId, f.DeleteDraftArtwork))

	api.Handle("GET /designs", apikernel.Route1(session, f.ListMyDesigns))
	api.Handle("POST /designs", apikernel.Route2(session, apikernel.Body[CreateDesignRequest], f.CreateDesign))
	api.Handle("GET /designs/{designId}", apikernel.Route2(session, designId, f.GetDesign))
	api.Handle("PUT /designs/{designId}", apikernel.Route3(session, designId, apikernel.Body[SaveDesignRequest], f.SaveDesign))
	api.Handle("DELETE /designs/{designId}", apikernel.Do2(session, designId, f.DeleteDesign))
	api.Handle("PATCH /designs/{designId}/name", apikernel.Route3(session, designId, apikernel.Body[RenameDesignRequest], f.RenameDesign))
	api.Handle("POST /designs/{designId}/duplicate", apikernel.Route3(session, designId, apikernel.Body[DuplicateDesignRequest], f.DuplicateDesign))
	api.Handle("POST /designs/assets", apikernel.Route2(session, apikernel.Body[RegisterDesignAssetRequest], f.RegisterDesignAsset))
	api.Handle("POST /designs/assets/check", apikernel.Route2(session, apikernel.Body[CheckDesignAssetsRequest], f.CheckDesignAssets))
	api.Handle("GET /designs/assets/{assetId}", apikernel.Route2(session, assetId, f.downloadDesignAsset))
}
