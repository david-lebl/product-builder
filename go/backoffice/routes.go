package backoffice

import (
	"context"
	"fmt"
	"io"
	"net/http"
	"strings"

	"mpbuilder/apikernel"
	"mpbuilder/modules/artwork"
	"mpbuilder/modules/catalog"
	"mpbuilder/modules/customers"
	"mpbuilder/modules/design"
	"mpbuilder/modules/identity"
	"mpbuilder/modules/ordering"
	"mpbuilder/modules/pricing"
	"mpbuilder/shared"
)

const BasePath = "/api/v1/admin"

// session is the bearer token. The facade checks it.
func session(r *http.Request) (identity.SessionToken, error) {
	if token := apikernel.Bearer(r); token != "" {
		return identity.SessionToken(token), nil
	}
	return "", Unauthenticated{"Authentication required"}
}

// field is the argument taken from a request body T with a single field.
func field[T, A any](get func(T) A) apikernel.Arg[A] {
	return func(r *http.Request) (A, error) {
		body, err := apikernel.Body[T](r)
		return get(body), err
	}
}

// Register adds the routes of the staff application to mux. The upload routes share the budget of uploads.
func (f *Facade) Register(mux *http.ServeMux, uploads *apikernel.RateLimiter) {
	api := apikernel.NewRoutes[Error](mux, BasePath)

	note := field(func(b NoteRequest) *shared.NonEmptyString { return b.Note })
	reason := field(func(b ReasonRequest) shared.NonEmptyString { return b.Reason })
	text := field(func(b TextRequest) shared.NonEmptyString { return b.Text })
	active := field(func(b ActiveRequest) bool { return b.Active })
	override := field(func(b ApproveArtworkRequest) bool { return b.OverrideFailures })
	tier := field(func(b TierRequest) shared.CustomerTier { return b.Tier })
	roles := field(func(b RolesRequest) []identity.EmployeeRole { return b.Roles })

	orderId := apikernel.Path("orderId", shared.NewOrderId)
	artworkId := apikernel.Path("artworkId", shared.NewArtworkId)
	customerId := apikernel.Path("customerId", shared.NewCustomerId)
	employeeId := apikernel.Path("employeeId", shared.NewEmployeeId)
	promoId := apikernel.Path("id", shared.NewDiscountCodeId)
	deliveryId := apikernel.Path("id", ordering.NewDeliveryOptionId)
	currency := apikernel.Path("currency", apikernel.Enum(shared.Currencies))

	api.Handle("POST /auth/login", apikernel.Route1(apikernel.Body[StaffLoginRequest], f.LoginStaff))
	api.Handle("GET /auth/session", apikernel.Route1(session, f.ValidateStaffSession))
	api.Handle("POST /auth/logout", apikernel.Do1(session, f.LogoutStaff))
	api.Handle("GET /dashboard", apikernel.Route1(session, f.GetDashboardSummary))

	api.Handle("POST /orders/search", apikernel.Route2(session, apikernel.Body[ordering.OrderFilter], f.ListOrders))
	api.Handle("GET /orders/{orderId}", apikernel.Route2(session, orderId, f.GetOrder))
	api.Handle("POST /orders/{orderId}/accept", apikernel.Route3(session, orderId, note, f.AcceptOrder))
	api.Handle("POST /orders/{orderId}/hold", apikernel.Route3(session, orderId, reason, f.PutOrderOnHold))
	api.Handle("POST /orders/{orderId}/resume", apikernel.Route3(session, orderId, note, f.ResumeOrderFromHold))
	api.Handle("POST /orders/{orderId}/advance", apikernel.Route3(session, orderId, apikernel.Body[AdvanceStageRequest], f.AdvanceOrderStage))
	api.Handle("POST /orders/{orderId}/payment/confirm", apikernel.Route3(session, orderId, note, f.ConfirmOrderPayment))
	api.Handle("POST /orders/{orderId}/payment/status", apikernel.Route3(session, orderId, apikernel.Body[PaymentStatusRequest], f.MarkOrderPaymentStatus))
	api.Handle("POST /orders/line-edits", apikernel.Route2(session, apikernel.Body[ordering.EditOrderLineCmd], f.EditOrderLine))
	api.Handle("POST /orders/{orderId}/cancel", apikernel.Route3(session, orderId, reason, f.CancelOrder))
	api.Handle("POST /orders/{orderId}/notes", apikernel.Route3(session, orderId, text, f.AddOrderInternalNote))

	api.Handle("POST /uploads", uploads.Limit(apikernel.Created(apikernel.Route2(session, apikernel.Body[beginUploadRequest], f.beginUpload))))
	api.Handle("PUT /uploads/{uploadId}/parts/{part}", uploads.Limit(apikernel.Route4(session, apikernel.Path("uploadId", artwork.NewUploadId), apikernel.Path("part", artwork.ParsePartNumber), apikernel.Stream, f.receiveUpload)))
	api.Handle("GET /orders/{orderId}/artwork", apikernel.Route2(session, orderId, f.ListOrderArtwork))
	api.Handle("POST /orders/{orderId}/artwork", apikernel.Route3(session, orderId, apikernel.Body[StaffOrderLineArtworkRequest], f.UploadStaffOrderLineArtwork))
	api.Handle("POST /orders/{orderId}/artwork/{artworkId}/revisions", apikernel.Route4(session, orderId, artworkId, apikernel.Body[StaffArtworkUploadPayload], f.UploadStaffArtworkRevision))
	api.Handle("POST /orders/{orderId}/artwork/{artworkId}/preflight", apikernel.Route3(session, orderId, artworkId, f.RerunArtworkPreflight))
	api.Handle("POST /artwork/{artworkId}/approve", apikernel.Route3(session, artworkId, override, f.ApproveArtwork))
	api.Handle("POST /artwork/{artworkId}/request-changes", apikernel.Route3(session, artworkId, text, f.RequestArtworkChanges))
	api.Handle("POST /artwork/{artworkId}/reject", apikernel.Route3(session, artworkId, reason, f.RejectArtwork))

	api.Handle("GET /production-profiles", apikernel.Route1(session, f.ListProductionProfiles))
	api.Handle("GET /orders/{orderId}/design-snapshots", apikernel.Route2(session, orderId, f.ListOrderDesignSnapshots))
	api.Handle("GET /orders/{orderId}/production-outputs", apikernel.Route2(session, orderId, f.ListOrderProductionOutputs))
	api.Handle("POST /orders/{orderId}/production-outputs", apikernel.Route3(session, orderId, apikernel.Body[GenerateProductionPdfRequest], f.GenerateProductionPdf))
	api.Handle("GET /production-outputs/{outputId}/files/{role}", apikernel.Route3(session, apikernel.PathSegment("outputId", design.NewProductionOutputId), apikernel.PathSegment("role", apikernel.Enum(design.ProductionFileRoles)), f.productionFile))

	api.Handle("GET /catalog", apikernel.Route1(session, f.GetCatalog))
	api.Handle("GET /catalog/ruleset", apikernel.Route1(session, f.GetRuleset))
	api.Handle("PUT /catalog/categories", apikernel.Route2(session, apikernel.Body[catalog.ProductCategory], f.UpsertCategory))
	api.Handle("DELETE /catalog/categories/{id}", apikernel.Route2(session, apikernel.Path("id", shared.NewCategoryId), f.DeleteCategory))
	api.Handle("PUT /catalog/materials", apikernel.Route2(session, apikernel.Body[catalog.Material], f.UpsertMaterial))
	api.Handle("DELETE /catalog/materials/{id}", apikernel.Route2(session, apikernel.Path("id", shared.NewMaterialId), f.DeleteMaterial))
	api.Handle("PUT /catalog/finishes", apikernel.Route2(session, apikernel.Body[catalog.Finish], f.UpsertFinish))
	api.Handle("DELETE /catalog/finishes/{id}", apikernel.Route2(session, apikernel.Path("id", shared.NewFinishId), f.DeleteFinish))
	api.Handle("PUT /catalog/printing-methods", apikernel.Route2(session, apikernel.Body[catalog.PrintingMethod], f.UpsertPrintingMethod))
	api.Handle("DELETE /catalog/printing-methods/{id}", apikernel.Route2(session, apikernel.Path("id", shared.NewPrintingMethodId), f.DeletePrintingMethod))
	api.Handle("PUT /catalog/showcases", apikernel.Route2(session, apikernel.Body[catalog.ShowcaseListing], f.UpsertShowcaseListing))
	api.Handle("DELETE /catalog/showcases/{categoryId}", apikernel.Route2(session, apikernel.Path("categoryId", shared.NewCategoryId), f.DeleteShowcaseListing))
	api.Handle("PUT /catalog/rules", apikernel.Route2(session, apikernel.Body[catalog.CompatibilityRule], f.UpsertRule))
	api.Handle("DELETE /catalog/rules/{id}", apikernel.Route2(session, apikernel.Path("id", catalog.NewRuleId), f.DeleteRule))

	api.Handle("GET /pricing/pricelists", apikernel.Route1(session, f.ListPricelists))
	api.Handle("PUT /pricing/pricelists", apikernel.Route2(session, apikernel.Body[*pricing.Pricelist], f.SavePricelist))
	api.Handle("GET /pricing/agreements", apikernel.Route1(session, f.ListAgreements))
	api.Handle("PUT /pricing/agreements", apikernel.Route2(session, apikernel.Body[*pricing.CustomerPriceAgreement], f.SaveAgreement))
	api.Handle("POST /pricing/agreements/delete", apikernel.Do2(session, apikernel.Body[DeleteAgreementRequest], f.DeleteAgreement))
	api.Handle("GET /pricing/promo-codes", apikernel.Route1(session, f.ListPromoCodes))
	api.Handle("PUT /pricing/promo-codes", apikernel.Route2(session, apikernel.Body[pricing.PromoCode], f.SavePromoCode))
	api.Handle("POST /pricing/promo-codes/{id}/active", apikernel.Route3(session, promoId, active, f.SetPromoCodeActive))
	api.Handle("DELETE /pricing/promo-codes/{id}", apikernel.Do2(session, promoId, f.DeletePromoCode))
	api.Handle("GET /pricing/cost-sheets", apikernel.Route1(session, f.ListCostSheets))
	api.Handle("PUT /pricing/cost-sheets", apikernel.Route2(session, apikernel.Body[*pricing.ProductionCostSheet], f.SaveCostSheet))
	api.Handle("POST /pricing/margin-simulation", apikernel.Route2(session, apikernel.Body[MarginSimulationCmd], f.SimulateMargin))

	api.Handle("POST /customers/search", apikernel.Route2(session, apikernel.Body[customers.Filter], f.ListCustomers))
	api.Handle("GET /customers/{customerId}", apikernel.Route2(session, customerId, f.GetCustomerDetail))
	api.Handle("GET /company-registry/{query}", apikernel.Route2(session, apikernel.Path("query", anyText), f.LookupCompany))
	api.Handle("POST /customers", apikernel.Route2(session, apikernel.Body[customers.RegisterCmd], f.RegisterCustomer))
	api.Handle("POST /customers/{customerId}/approve", apikernel.Route2(session, customerId, f.ApproveCustomer))
	api.Handle("POST /customers/{customerId}/suspend", apikernel.Route3(session, customerId, reason, f.SuspendCustomer))
	api.Handle("POST /customers/{customerId}/deactivate", apikernel.Route3(session, customerId, reason, f.DeactivateCustomer))
	api.Handle("POST /customers/{customerId}/tier", apikernel.Route3(session, customerId, tier, f.ChangeCustomerTier))
	api.Handle("POST /customers/{customerId}/payment-terms", apikernel.Route3(session, customerId, apikernel.Body[customers.PaymentTerms], f.GrantCustomerPaymentTerms))
	api.Handle("PUT /customers/profile", apikernel.Route2(session, apikernel.Body[customers.UpdateProfileCmd], f.UpdateCustomerProfile))
	api.Handle("POST /customers/{customerId}/notes", apikernel.Route3(session, customerId, text, f.AddCustomerNote))

	api.Handle("GET /staff", apikernel.Route1(session, f.ListStaffMembers))
	api.Handle("POST /staff", apikernel.Route2(session, apikernel.Body[identity.CreateStaffCmd], f.CreateStaffMember))
	api.Handle("PUT /staff/{employeeId}/roles", apikernel.Route3(session, employeeId, roles, f.UpdateStaffRoles))
	api.Handle("POST /staff/{employeeId}/active", apikernel.Route3(session, employeeId, active, f.SetStaffActive))
	api.Handle("POST /staff/password-reset", apikernel.Do2(session, apikernel.Body[PasswordResetRequest], f.ResetStaffPassword))

	api.Handle("GET /settings/delivery", apikernel.Route1(session, f.GetStoreDeliverySettings))
	api.Handle("PUT /settings/pickup-locations", apikernel.Route2(session, apikernel.Body[ordering.ShopPickupLocation], f.UpsertPickupLocation))
	api.Handle("DELETE /settings/pickup-locations/{id}", apikernel.Route2(session, deliveryId, f.DeletePickupLocation))
	api.Handle("PUT /settings/couriers", apikernel.Route2(session, apikernel.Body[ordering.CourierServiceOption], f.UpsertCourierOption))
	api.Handle("DELETE /settings/couriers/{currency}/{id}", apikernel.Route3(session, currency, deliveryId, f.DeleteCourierOption))
	api.Handle("PUT /settings/bank-accounts/{currency}", apikernel.Route3(session, currency, apikernel.Body[ordering.BankAccountConfig], f.UpsertBankAccount))
}

func anyText(raw string) (string, error) { return raw, nil }

type beginUploadRequest = apikernel.BeginUploadRequest[artwork.UploadPurpose]

func (f *Facade) beginUpload(ctx context.Context, token identity.SessionToken, cmd beginUploadRequest) (apikernel.UploadInstruction, error) {
	ticket, err := f.BeginUpload(ctx, token, cmd.Purpose, cmd.FileName, cmd.SizeBytes)
	if err != nil {
		return apikernel.UploadInstruction{}, err
	}
	switch target := ticket.Target.V.(type) {
	case artwork.ThroughApi:
		partsUrl := BasePath + "/uploads/" + apikernel.EncodeSegment(string(ticket.Id)) + "/parts/"
		return apikernel.UploadInParts(string(ticket.Id), partsUrl, target.PartSize, ticket.ExpiresAt), nil
	case artwork.Direct:
		return apikernel.UploadInOneRequest(string(ticket.Id), target.Request), nil
	default:
		panic(fmt.Sprintf("unknown upload target %T", target))
	}
}

func (f *Facade) receiveUpload(ctx context.Context, token identity.SessionToken, id artwork.UploadId, part artwork.PartNumber, body io.Reader) (apikernel.UploadReceipt, error) {
	progress, err := f.ReceiveUpload(ctx, token, id, part, body)
	if err != nil {
		return apikernel.UploadReceipt{}, err
	}
	switch p := progress.(type) {
	case artwork.PartStored:
		return apikernel.PartStored(string(p.Id), int(p.Next)), nil
	case artwork.UploadComplete:
		return apikernel.UploadComplete(string(p.Upload.Id), p.Upload.FileName, p.Upload.Content), nil
	default:
		panic(fmt.Sprintf("unknown upload progress %T", p))
	}
}

func (f *Facade) productionFile(ctx context.Context, token identity.SessionToken, id design.ProductionOutputId, role design.ProductionFileRole) (apikernel.Download, error) {
	file, content, err := f.DownloadProductionFile(ctx, token, id, role)
	if err != nil {
		return apikernel.Download{}, err
	}
	return apikernel.Download{Content: content, Headers: map[string]string{
		"Content-Disposition":    `attachment; filename="` + strings.Map(headerSafe, string(file.FileName)) + `"`,
		"X-Content-Type-Options": "nosniff",
		"Cache-Control":          "private, no-store",
	}}, nil
}

func headerSafe(r rune) rune {
	if r >= 'a' && r <= 'z' || r >= 'A' && r <= 'Z' || r >= '0' && r <= '9' || strings.ContainsRune("._-", r) {
		return r
	}
	return '_'
}
