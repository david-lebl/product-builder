package backoffice_test

import (
	"encoding/json/v2"
	"testing"

	"mpbuilder/apikernel"
	"mpbuilder/backoffice"
	"mpbuilder/modules/artwork"
	"mpbuilder/modules/catalog"
	"mpbuilder/modules/customers"
	"mpbuilder/modules/design"
	"mpbuilder/modules/identity"
	"mpbuilder/modules/ordering"
	"mpbuilder/modules/pricing"
	"mpbuilder/shared"
	"mpbuilder/testkit"
	"mpbuilder/wire"
)

func TestFixtures(t *testing.T) {
	testkit.RoundTrips(t, "backoffice", map[string]testkit.Codec{
		"ActiveRequest":                  testkit.Of[backoffice.ActiveRequest](),
		"AdvanceStageRequest":            testkit.Of[backoffice.AdvanceStageRequest](),
		"ApiError-BackofficeError":       testkit.Of[apikernel.ApiError[backoffice.Error]](),
		"ApproveArtworkRequest":          testkit.Of[backoffice.ApproveArtworkRequest](),
		"BackofficeDashboardSummary":     testkit.Of[backoffice.DashboardSummary](),
		"BackofficeError":                testkit.Of[wire.Sum[backoffice.Error]](),
		"CustomerDetailView":             testkit.Of[backoffice.CustomerDetailView](),
		"DeleteAgreementRequest":         testkit.Of[backoffice.DeleteAgreementRequest](),
		"GenerateProductionPdfRequest":   testkit.Of[backoffice.GenerateProductionPdfRequest](),
		"List-ArtworkSubmissionView":     testkit.Of[[]*artwork.SubmissionView](),
		"List-CourierServiceOption":      testkit.Of[[]ordering.CourierServiceOption](),
		"List-CustomerPriceAgreement":    testkit.Of[[]*pricing.CustomerPriceAgreement](),
		"List-CustomerView":              testkit.Of[[]*customers.View](),
		"List-DesignSnapshot":            testkit.Of[[]*design.Snapshot](),
		"List-OrderView":                 testkit.Of[[]*ordering.OrderView](),
		"List-Pricelist":                 testkit.Of[[]*pricing.Pricelist](),
		"List-ProductionCostSheet":       testkit.Of[[]*pricing.ProductionCostSheet](),
		"List-ProductionOutput":          testkit.Of[[]*design.ProductionOutput](),
		"List-ProductionProfile":         testkit.Of[[]design.ProductionProfile](),
		"List-PromoCode":                 testkit.Of[[]pricing.PromoCode](),
		"List-ShopPickupLocation":        testkit.Of[[]ordering.ShopPickupLocation](),
		"List-StaffMemberView":           testkit.Of[[]identity.StaffMemberView](),
		"Map-Currency-BankAccountConfig": testkit.Of[map[shared.Currency]ordering.BankAccountConfig](),
		"MarginSimulationCmd":            testkit.Of[backoffice.MarginSimulationCmd](),
		"MarginSimulationResult":         testkit.Of[backoffice.MarginSimulationResult](),
		"NoteRequest":                    testkit.Of[backoffice.NoteRequest](),
		"PasswordResetRequest":           testkit.Of[backoffice.PasswordResetRequest](),
		"PaymentStatusRequest":           testkit.Of[backoffice.PaymentStatusRequest](),
		"ReasonRequest":                  testkit.Of[backoffice.ReasonRequest](),
		"RolesRequest":                   testkit.Of[backoffice.RolesRequest](),
		"StaffArtworkUploadPayload":      testkit.Of[backoffice.StaffArtworkUploadPayload](),
		"StaffAuthResult":                testkit.Of[backoffice.StaffAuthResult](),
		"StaffLoginRequest":              testkit.Of[backoffice.StaffLoginRequest](),
		"StaffOrderLineArtworkRequest":   testkit.Of[backoffice.StaffOrderLineArtworkRequest](),
		"StoreDeliverySettingsView":      testkit.Of[backoffice.StoreDeliverySettingsView](),
		"TextRequest":                    testkit.Of[backoffice.TextRequest](),
		"TierRequest":                    testkit.Of[backoffice.TierRequest](),
	})
}

func TestFacadeResultFixtures(t *testing.T) {
	order := testkit.Of[ordering.OrderView]()
	submission := testkit.Of[artwork.SubmissionView]()
	customer := testkit.Of[customers.View]()
	staffMember := testkit.Of[identity.StaffMemberView]()
	auth := testkit.Of[backoffice.StaffAuthResult]()
	products := testkit.Of[catalog.ProductCatalog]()
	ruleset := testkit.Of[catalog.CompatibilityRuleset]()
	locations := testkit.Of[[]ordering.ShopPickupLocation]()
	couriers := testkit.Of[[]ordering.CourierServiceOption]()
	testkit.RoundTrips(t, "backoffice/facade", map[string]testkit.Codec{
		"acceptOrder": order, "addOrderInternalNote": order, "advanceOrderStage": order, "cancelOrder": order,
		"confirmOrderPayment": order, "editOrderLine": order, "getOrder": order, "markOrderPaymentStatus": order,
		"putOrderOnHold": order, "resumeOrderFromHold": order, "listOrders": testkit.Of[[]*ordering.OrderView](),

		"approveArtwork": submission, "rejectArtwork": submission, "requestArtworkChanges": submission,
		"rerunArtworkPreflight": submission, "uploadStaffArtworkRevision": submission,
		"uploadStaffOrderLineArtwork": submission, "listOrderArtwork": testkit.Of[[]*artwork.SubmissionView](),
		"beginUpload":   testkit.Of[apikernel.UploadInstruction](),
		"receiveUpload": testkit.Of[apikernel.UploadReceipt](),

		"addCustomerNote": customer, "approveCustomer": customer, "changeCustomerTier": customer,
		"deactivateCustomer": customer, "grantCustomerPaymentTerms": customer, "registerCustomer": customer,
		"suspendCustomer": customer, "updateCustomerProfile": customer,
		"listCustomers":     testkit.Of[[]*customers.View](),
		"getCustomerDetail": testkit.Of[backoffice.CustomerDetailView](),
		"lookupCompany":     testkit.Of[customers.RegisteredCompany](),

		"getCatalog": products, "upsertCategory": products, "deleteCategory": products, "upsertMaterial": products,
		"deleteMaterial": products, "upsertFinish": products, "deleteFinish": products, "upsertPrintingMethod": products,
		"deletePrintingMethod": products, "upsertShowcaseListing": products, "deleteShowcaseListing": products,
		"getRuleset": ruleset, "upsertRule": ruleset, "deleteRule": ruleset,

		"listAgreements": testkit.Of[[]*pricing.CustomerPriceAgreement](), "saveAgreement": testkit.Of[pricing.CustomerPriceAgreement](),
		"listCostSheets": testkit.Of[[]*pricing.ProductionCostSheet](), "saveCostSheet": testkit.Of[pricing.ProductionCostSheet](),
		"listPricelists": testkit.Of[[]*pricing.Pricelist](), "savePricelist": testkit.Of[pricing.Pricelist](),
		"listPromoCodes": testkit.Of[[]pricing.PromoCode](), "savePromoCode": testkit.Of[pricing.PromoCode](),
		"setPromoCodeActive": testkit.Of[pricing.PromoCode](), "simulateMargin": testkit.Of[backoffice.MarginSimulationResult](),

		"loginStaff": auth, "validateStaffSession": auth, "createStaffMember": staffMember, "setStaffActive": staffMember,
		"updateStaffRoles": staffMember, "listStaffMembers": testkit.Of[[]identity.StaffMemberView](),
		"getDashboardSummary": testkit.Of[backoffice.DashboardSummary](),

		"getStoreDeliverySettings": testkit.Of[backoffice.StoreDeliverySettingsView](),
		"upsertPickupLocation":     locations, "deletePickupLocation": locations,
		"upsertCourierOption": couriers, "deleteCourierOption": couriers,
		"upsertBankAccount": testkit.Of[map[shared.Currency]ordering.BankAccountConfig](),

		"generateProductionPdf":      testkit.Of[design.ProductionOutput](),
		"listOrderDesignSnapshots":   testkit.Of[[]*design.Snapshot](),
		"listOrderProductionOutputs": testkit.Of[[]*design.ProductionOutput](),
		"listProductionProfiles":     testkit.Of[[]design.ProductionProfile](),
	}, "errors")
}

func TestErrorMessages(t *testing.T) {
	testkit.Messages[backoffice.Error](t, "backoffice/BackofficeError.messages.json")
}

func TestErrorStatuses(t *testing.T) {
	for _, s := range testkit.ErrorSamples[backoffice.Error](t, "backoffice/BackofficeError.messages.json") {
		if got := apikernel.StatusOf(s.Error); got != s.Status {
			t.Errorf("%s: status %d, want %d", s.Message, got, s.Status)
		}
	}
	var refusals []struct {
		Method   string                               `json:"method"`
		Status   int                                  `json:"status"`
		Envelope apikernel.ApiError[backoffice.Error] `json:"envelope"`
	}
	if err := json.Unmarshal(testkit.Fixture(t, "backoffice/facade/errors.json"), &refusals); err != nil {
		t.Fatal(err)
	}
	for _, r := range refusals {
		testkit.Equal(t, r.Status, apikernel.StatusOf(r.Envelope.Error))
		testkit.Equal(t, r.Envelope.Message, r.Envelope.Error.V.Error())
	}
}

func TestRequestDefaults(t *testing.T) {
	payload, err := wire.Decode[backoffice.StaffArtworkUploadPayload](
		[]byte(`{"file":{"original":"upl_0123456789abcdef0123456789abcdef"}}`))
	if err != nil {
		t.Fatal(err)
	}
	testkit.Equal(t, backoffice.NewStaffArtworkUploadPayload(
		artwork.FileUpload{Original: "upl_0123456789abcdef0123456789abcdef"}), payload)
	margin, err := wire.Decode[backoffice.MarginSimulationCmd](
		[]byte(`{"categoryId":"c","presetId":"p","quantity":1,"currency":"CZK"}`))
	if err != nil {
		t.Fatal(err)
	}
	testkit.Equal(t, shared.SpeedStandard, margin.Speed)
	approve, err := wire.Decode[backoffice.ApproveArtworkRequest]([]byte(`{}`))
	if err != nil || approve.OverrideFailures {
		t.Errorf("approve: %v, %v", approve, err)
	}
}
