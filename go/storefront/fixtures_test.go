package storefront_test

import (
	"encoding/json/v2"
	"testing"

	"mpbuilder/apikernel"
	"mpbuilder/modules/artwork"
	"mpbuilder/modules/catalog"
	"mpbuilder/modules/customers"
	"mpbuilder/modules/design"
	"mpbuilder/modules/identity"
	"mpbuilder/modules/ordering"
	"mpbuilder/shared"
	"mpbuilder/storefront"
	"mpbuilder/testkit"
	"mpbuilder/wire"
)

func TestFixtures(t *testing.T) {
	testkit.RoundTrips(t, "storefront", map[string]testkit.Codec{
		"AddToCartRequest":           testkit.Of[storefront.AddToCartRequest](),
		"ApiError-StorefrontError":   testkit.Of[apikernel.ApiError[storefront.Error]](),
		"ApplyPromoRequest":          testkit.Of[storefront.ApplyPromoRequest](),
		"ArtworkUploadPayload":       testkit.Of[storefront.ArtworkUploadPayload](),
		"CartLineConfiguration":      testkit.Of[storefront.CartLineConfiguration](),
		"CartResponse":               testkit.Of[storefront.CartResponse](),
		"CheckDesignAssetsRequest":   testkit.Of[storefront.CheckDesignAssetsRequest](),
		"CheckDesignAssetsResponse":  testkit.Of[storefront.CheckDesignAssetsResponse](),
		"CheckoutConfirmation":       testkit.Of[storefront.CheckoutConfirmation](),
		"CheckoutOptionsRequest":     testkit.Of[storefront.CheckoutOptionsRequest](),
		"CheckoutOptionsView":        testkit.Of[storefront.CheckoutOptionsView](),
		"CheckoutPreview":            testkit.Of[storefront.CheckoutPreview](),
		"CheckoutPreviewRequest":     testkit.Of[storefront.CheckoutPreviewRequest](),
		"CheckoutSource":             testkit.Of[storefront.CheckoutSource](),
		"CompatibleFinishesRequest":  testkit.Of[storefront.CompatibleFinishesRequest](),
		"ConfigureAndQuoteRequest":   testkit.Of[storefront.ConfigureAndQuoteRequest](),
		"CreateDesignRequest":        testkit.Of[storefront.CreateDesignRequest](),
		"DraftArtworkRequest":        testkit.Of[storefront.DraftArtworkRequest](),
		"DuplicateDesignRequest":     testkit.Of[storefront.DuplicateDesignRequest](),
		"ExchangeRateQuote":          testkit.Of[storefront.ExchangeRateQuote](),
		"FinishLimitsRequest":        testkit.Of[storefront.FinishLimitsRequest](),
		"List-ArtworkSubmissionView": testkit.Of[[]*artwork.SubmissionView](),
		"List-DesignSummary":         testkit.Of[[]design.Summary](),
		"List-Finish":                testkit.Of[[]catalog.Finish](),
		"List-OrderView":             testkit.Of[[]*ordering.OrderView](),
		"List-ShowcaseListing":       testkit.Of[[]catalog.ShowcaseListing](),
		"Map-FinishType-BigDecimal":  testkit.Of[map[catalog.FinishType]shared.Decimal](),
		"OrderLineArtworkRequest":    testkit.Of[storefront.OrderLineArtworkRequest](),
		"OtpRequest":                 testkit.Of[storefront.OtpRequest](),
		"OtpVerifyRequest":           testkit.Of[storefront.OtpVerifyRequest](),
		"PasswordLoginRequest":       testkit.Of[storefront.PasswordLoginRequest](),
		"PriceMatrix":                testkit.Of[storefront.PriceMatrix](),
		"PriceMatrixRequest":         testkit.Of[storefront.PriceMatrixRequest](),
		"PricePresetRequest":         testkit.Of[storefront.PricePresetRequest](),
		"ProductBuilderQuoteResult":  testkit.Of[storefront.ProductBuilderQuoteResult](),
		"ProductionNoteRequest":      testkit.Of[storefront.ProductionNoteRequest](),
		"RegisterDesignAssetRequest": testkit.Of[storefront.RegisterDesignAssetRequest](),
		"RenameDesignRequest":        testkit.Of[storefront.RenameDesignRequest](),
		"SaveDesignRequest":          testkit.Of[storefront.SaveDesignRequest](),
		"ShopperSession":             testkit.Of[storefront.ShopperSession](),
		"SignedIn":                   testkit.Of[storefront.SignedIn](),
		"StorefrontError":            testkit.Of[wire.Sum[storefront.Error]](),
		"SubmitCheckoutCmd":          testkit.Of[storefront.SubmitCheckoutCmd](),
		"UpdateAddressesRequest":     testkit.Of[storefront.UpdateAddressesRequest](),
		"UpdateCartLineRequest":      testkit.Of[storefront.UpdateCartLineRequest](),
		"UpdateCopiesRequest":        testkit.Of[storefront.UpdateCopiesRequest](),
	})
}

func TestFacadeResultFixtures(t *testing.T) {
	session := testkit.Of[storefront.ShopperSession]()
	signedIn := testkit.Of[storefront.SignedIn]()
	quote := testkit.Of[storefront.ProductBuilderQuoteResult]()
	cart := testkit.Of[ordering.CartView]()
	cartResponse := testkit.Of[storefront.CartResponse]()
	order := testkit.Of[ordering.OrderView]()
	submission := testkit.Of[artwork.SubmissionView]()
	project := testkit.Of[design.Project]()
	testkit.RoundTrips(t, "storefront/facade", map[string]testkit.Codec{
		"startSession": session, "currentSession": session, "logout": session, "loginWithPassword": signedIn, "verifyOtp": signedIn,
		"requestCustomerOtp": testkit.Of[identity.OtpChallengeView](),
		"lookupCompany":      testkit.Of[customers.RegisteredCompany](),

		"getCatalog": testkit.Of[catalog.ProductCatalog](), "listShowcaseListings": testkit.Of[[]catalog.ShowcaseListing](),
		"compatibleFinishes":    testkit.Of[[]catalog.Finish](),
		"finishParameterLimits": testkit.Of[map[catalog.FinishType]shared.Decimal](),
		"configureAndQuote":     quote, "pricePreset": quote, "quotePriceMatrix": testkit.Of[storefront.PriceMatrix](),
		"getExchangeRate": testkit.Of[storefront.ExchangeRateQuote](),

		"addConfiguredProductToCart": cart, "applyCartPromo": cart, "updateCartLineConfiguration": cart, "updateCartLineCopies": cart,
		"getCart": cartResponse, "removeCartLine": cartResponse, "removeCartPromo": cartResponse,
		"getCartLineConfiguration": testkit.Of[storefront.CartLineConfiguration](),

		"getCheckoutOptions": testkit.Of[storefront.CheckoutOptionsView](), "previewCheckout": testkit.Of[storefront.CheckoutPreview](),
		"submitCheckout": testkit.Of[storefront.CheckoutConfirmation](),

		"getOrder": order, "linkGuestOrderToAccount": order, "updateOrderLineProductionNote": order,
		"listMyOrders":                testkit.Of[[]*ordering.OrderView](),
		"getOrderPaymentInstructions": testkit.Of[ordering.PaymentInstructions](), "updateMyAddresses": testkit.Of[customers.View](),

		"beginUpload": testkit.Of[apikernel.UploadInstruction](), "receiveUpload": testkit.Of[apikernel.UploadReceipt](),
		"uploadDraftArtwork": submission, "uploadOrderLineArtwork": submission, "reuploadOrderArtwork": submission,
		"listOrderArtworks": testkit.Of[[]*artwork.SubmissionView](),

		"createDesign": project, "getDesign": project, "saveDesign": project, "renameDesign": project, "duplicateDesign": project,
		"listMyDesigns": testkit.Of[[]design.Summary](), "registerDesignAsset": testkit.Of[design.AssetRecord](),
		"checkDesignAssets": testkit.Of[storefront.CheckDesignAssetsResponse](),
	}, "errors")
}

func TestErrorMessages(t *testing.T) {
	testkit.Messages[storefront.Error](t, "storefront/StorefrontError.messages.json")
}

func TestErrorStatuses(t *testing.T) {
	for _, s := range testkit.ErrorSamples[storefront.Error](t, "storefront/StorefrontError.messages.json") {
		if got := apikernel.StatusOf(s.Error); got != s.Status {
			t.Errorf("%s: status %d, want %d", s.Message, got, s.Status)
		}
	}
	var refusals []struct {
		Method   string                               `json:"method"`
		Status   int                                  `json:"status"`
		Envelope apikernel.ApiError[storefront.Error] `json:"envelope"`
	}
	if err := json.Unmarshal(testkit.Fixture(t, "storefront/facade/errors.json"), &refusals); err != nil {
		t.Fatal(err)
	}
	for _, r := range refusals {
		testkit.Equal(t, r.Status, apikernel.StatusOf(r.Envelope.Error))
		testkit.Equal(t, r.Envelope.Message, r.Envelope.Error.V.Error())
	}
}

func TestRequestDefaults(t *testing.T) {
	const upload = "upl_0123456789abcdef0123456789abcdef"
	payload, err := wire.Decode[storefront.ArtworkUploadPayload]([]byte(`{"file":{"original":"` + upload + `"}}`))
	if err != nil {
		t.Fatal(err)
	}
	testkit.Equal(t, storefront.NewArtworkUploadPayload(artwork.FileUpload{Original: upload}), payload)
	otp, err := wire.Decode[storefront.OtpRequest]([]byte(`{"identifier":{"Email":{"email":"a@b.cz"}}}`))
	if err != nil {
		t.Fatal(err)
	}
	preset, err := wire.Decode[storefront.PricePresetRequest]([]byte(`{"categoryId":"c","presetId":"p","currency":"CZK"}`))
	if err != nil {
		t.Fatal(err)
	}
	if otp.Language == "" || preset.Speed != shared.SpeedStandard || preset.Lang == "" {
		t.Errorf("defaults: %+v, %+v", otp, preset)
	}
}
