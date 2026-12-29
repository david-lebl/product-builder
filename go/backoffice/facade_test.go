package backoffice_test

import (
	"bytes"
	"encoding/json/v2"
	"io"
	"slices"
	"testing"
	"time"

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
	"mpbuilder/testkit/httpreplay"
	"mpbuilder/wire"
)

func note(s string) *shared.NonEmptyString { return shared.Ptr(shared.NonEmptyString(s)) }

func login(email shared.EmailAddress, password shared.NonEmptyString) backoffice.StaffLoginRequest {
	return backoffice.StaffLoginRequest{Email: email, Password: password}
}

func TestCustomersCannotSignInToTheBackoffice(t *testing.T) {
	a := newApp(t)
	_, err := a.facade.LoginStaff(a.ctx, login(customerEmail, customerPassword))
	refusedWith[backoffice.NotAnEmployeeSession](t, err)
	_, err = a.facade.LoginStaff(a.ctx, login(adminEmail, "wrong"))
	causeIs[identity.InvalidCredentials](t, refusedWith[backoffice.IdentityFailure](t, err).Cause)
}

func TestAdminManagesStaffAccounts(t *testing.T) {
	a := newApp(t)
	token := a.staff(t, adminEmail)
	testkit.Equal(t, 3, len(must(a.facade.ListStaffMembers(a.ctx, token))(t)))

	const email, password = "jana@printshop.cz", "newpass123"
	created := must(a.facade.CreateStaffMember(a.ctx, token, identity.CreateStaffCmd{
		EmployeeId: "emp-10", DisplayName: "Jana Novotná", Email: email, Roles: []identity.EmployeeRole{operator},
		InitialPassword: password,
	}))(t)
	testkit.Equal(t, created.EmployeeId, must(a.facade.LoginStaff(a.ctx, login(email, password)))(t).Employee.EmployeeId)

	roles := []identity.EmployeeRole{operator, prepress}
	testkit.Equal(t, roles, must(a.facade.UpdateStaffRoles(a.ctx, token, "emp-10", roles))(t).Roles)

	if err := a.facade.ResetStaffPassword(a.ctx, token, backoffice.PasswordResetRequest{Email: email, NewPassword: "another12"}); err != nil {
		t.Fatal(err)
	}
	must(a.facade.LoginStaff(a.ctx, login(email, "another12")))(t)

	testkit.Equal(t, false, must(a.facade.SetStaffActive(a.ctx, token, "emp-10", false))(t).IsActive)
	_, err := a.facade.LoginStaff(a.ctx, login(email, "another12"))
	refusedWith[backoffice.IdentityFailure](t, err)
}

func (a *app) placeOrder(t *testing.T, name shared.NonEmptyString) *ordering.OrderView {
	t.Helper()
	like := must(a.Ordering.Orders.GetOrder(a.ctx, "ord-seed-0901"))(t)
	cmd := ordering.PlaceOrderCmd{
		OrderId: "ord-test", OrderNumber: "ORD-2025-0001", Customer: like.Customer, BillingAddress: like.BillingAddress,
		Delivery: like.Delivery, PaymentMethod: ordering.PayByBankTransferQR, Lines: slices.Clone(like.Lines),
	}
	cmd.Customer.FullName = name
	cmd.Lines[0].ArtworkIds = nil
	return must(a.Ordering.Orders.PlaceOrder(a.ctx, cmd))(t)
}

func TestOrderFlowsFromIntakeToCompletion(t *testing.T) {
	a := newApp(t)
	token := a.staff(t, adminEmail)
	id := a.placeOrder(t, "Tereza Horáková").Id

	found := must(a.facade.ListOrders(a.ctx, token, ordering.OrderFilter{Query: shared.Ptr("tereza")}))(t)
	if len(found) != 1 || found[0].Id != id {
		t.Fatalf("intake shows %d orders", len(found))
	}
	advance := func(s ordering.OrderStatusCase) func() (*ordering.OrderView, error) {
		return func() (*ordering.OrderView, error) {
			return a.facade.AdvanceOrderStage(a.ctx, token, id, backoffice.AdvanceStageRequest{Target: ordering.StatusOf(s)})
		}
	}
	var last *ordering.OrderView
	for _, step := range []struct {
		do   func() (*ordering.OrderView, error)
		want ordering.OrderStatusKind
	}{
		{func() (*ordering.OrderView, error) { return a.facade.AcceptOrder(a.ctx, token, id, note("Artwork OK")) }, ordering.KindAccepted},
		{func() (*ordering.OrderView, error) {
			return a.facade.ConfirmOrderPayment(a.ctx, token, id, note("TX-5501"))
		}, ordering.KindAccepted},
		{func() (*ordering.OrderView, error) { return a.facade.PutOrderOnHold(a.ctx, token, id, "Paper finish") }, ordering.KindOnHold},
		{func() (*ordering.OrderView, error) { return a.facade.ResumeOrderFromHold(a.ctx, token, id, nil) }, ordering.KindAccepted},
		{advance(ordering.InProduction{}), ordering.KindInProduction},
		{advance(ordering.ReadyForDispatch{}), ordering.KindReadyForDispatch},
		{advance(ordering.Completed{}), ordering.KindCompleted},
	} {
		last = must(step.do())(t)
		testkit.Equal(t, step.want, ordering.KindOf(last.Status))
	}
	testkit.Equal(t, ordering.PaymentConfirmed, last.Payment.Status)
	testkit.Equal(t, 8, len(last.StatusHistory))

	_, err := a.facade.CancelOrder(a.ctx, token, id, "too late")
	refusedWith[backoffice.OrderFailure](t, err)
}

func TestPaymentAndLineCorrectionsKeepTheStage(t *testing.T) {
	a := newApp(t)
	token := a.staff(t, managerEmail)
	before := must(a.facade.GetOrder(a.ctx, token, "ord-seed-0902"))(t)
	for _, status := range []ordering.PaymentStatus{ordering.PaymentConfirmed, ordering.PaymentPending} {
		order := must(a.facade.MarkOrderPaymentStatus(a.ctx, token, before.Id,
			backoffice.PaymentStatusRequest{Status: status, Note: note("Manual bank match")}))(t)
		testkit.Equal(t, status, order.Payment.Status)
		testkit.Equal(t, before.Status, order.Status)
	}
	edited := must(a.facade.EditOrderLine(a.ctx, token, ordering.EditOrderLineCmd{
		OrderId: before.Id, LineId: before.Lines[0].LineId, Copies: shared.Ptr(shared.Quantity(2)),
		Speed:    shared.Ptr(shared.SpeedEconomy),
		SpecNote: wire.OptOf[ordering.NoteEditCase](ordering.SetNote{Value: "Use Pantone 286C match"}),
	}))(t)
	testkit.Equal(t, 2, int(edited.Lines[0].Copies))
	testkit.Equal(t, shared.Ptr("Use Pantone 286C match"), edited.Lines[0].SpecNote)
	if edited.Totals.LinesNetTotal.Cmp(before.Totals.LinesNetTotal) <= 0 {
		t.Errorf("total %v did not grow from %v", edited.Totals.LinesNetTotal, before.Totals.LinesNetTotal)
	}
}

func TestCatalogEditsRespectUsage(t *testing.T) {
	a := newApp(t)
	token := a.staff(t, managerEmail)
	initial := must(a.facade.GetCatalog(a.ctx, token))(t)
	inUse := initial.Categories["cat-business-cards"].Components[0].AllowedMaterialIds[0]
	_, err := a.facade.DeleteMaterial(a.ctx, token, inUse)
	causeIs[catalog.EntityInUse](t, refusedWith[backoffice.CatalogFailure](t, err).Cause)

	bamboo := initial.Materials[inUse]
	bamboo.Id = "mat-bamboo-300"
	added := must(a.facade.UpsertMaterial(a.ctx, token, bamboo))(t)
	if _, ok := added.Materials[bamboo.Id]; !ok || added.Version == initial.Version {
		t.Errorf("version %s: material added: %t", added.Version, ok)
	}
	if _, ok := must(a.facade.DeleteMaterial(a.ctx, token, bamboo.Id))(t).Materials[bamboo.Id]; ok {
		t.Error("the material is still there")
	}
}

func TestPromoCodes(t *testing.T) {
	a := newApp(t)
	token := a.staff(t, managerEmail)
	before := must(a.facade.ListPromoCodes(a.ctx, token))(t)
	promo := pricing.PromoCode{
		Id: "promo-newest", Code: "NEWEST99", IsActive: true, CreatedAt: pricing.Epoch,
		Benefit: wire.Of[pricing.PromoBenefitCase](pricing.PercentageOff{Percent: shared.UncheckedPercentage(shared.Dec(10))}),
	}
	a.clock.Set(shared.MustInstant("2026-07-01T12:00:00Z"))
	token = a.staff(t, managerEmail)
	must(a.facade.SavePromoCode(a.ctx, token, promo))(t)
	after := must(a.facade.ListPromoCodes(a.ctx, token))(t)
	testkit.Equal(t, len(before)+1, len(after))
	testkit.Equal(t, promo.Code, after[0].Code)
	testkit.Equal(t, false, must(a.facade.SetPromoCodeActive(a.ctx, token, promo.Id, false))(t).IsActive)
	if err := a.facade.DeletePromoCode(a.ctx, token, promo.Id); err != nil {
		t.Fatal(err)
	}
	_, err := a.facade.SetPromoCodeActive(a.ctx, token, promo.Id, true)
	refusedWith[backoffice.PricingFailure](t, err)
}

func TestMarginSimulation(t *testing.T) {
	a := newApp(t)
	token := a.staff(t, prepressEmail)
	cmd := backoffice.MarginSimulationCmd{
		CategoryId: "cat-business-cards", PresetId: "preset-bc-basic", Quantity: 500, Currency: shared.CZK,
		Speed: shared.SpeedStandard,
	}
	result := must(a.facade.SimulateMargin(a.ctx, token, cmd))(t)
	if result.Quote.NetTotal.Sign() <= 0 || result.SheetsUsedTotal <= 0 {
		t.Errorf("price %v for %d sheets", result.Quote.NetTotal, result.SheetsUsedTotal)
	}
	testkit.Equal(t, result.Quote.NetTotal, result.Margin.SellingPriceNet)

	cmd.PresetId = "nope"
	_, err := a.facade.SimulateMargin(a.ctx, token, cmd)
	testkit.Equal(t, backoffice.PresetNotFound{CategoryId: cmd.CategoryId, PresetId: "nope"}, refusedWith[backoffice.PresetNotFound](t, err))
}

func TestPendingCompanyIsApprovedAndGetsCredit(t *testing.T) {
	a := newApp(t)
	token := a.staff(t, managerEmail)
	const id = "cust-pending-co"
	pending := must(a.facade.ListCustomers(a.ctx, token, customers.Filter{Status: shared.Ptr(customers.PendingApproval)}))(t)
	testkit.Equal(t, len(pending), must(a.facade.GetDashboardSummary(a.ctx, token))(t).PendingB2BCustomers)
	if !slices.ContainsFunc(pending, func(c *customers.View) bool { return c.Id == id }) {
		t.Fatalf("%s is not pending", id)
	}
	testkit.Equal(t, customers.Active, must(a.facade.ApproveCustomer(a.ctx, token, id))(t).Status)
	testkit.Equal(t, shared.TierGold, must(a.facade.ChangeCustomerTier(a.ctx, token, id, shared.TierGold))(t).Tier)
	terms := wire.Of[customers.PaymentTermsCase](customers.NetInvoice{DueDays: 14, CreditLimit: shared.NewPrice(shared.MoneyInt(50000), shared.CZK)})
	testkit.Equal(t, terms, must(a.facade.GrantCustomerPaymentTerms(a.ctx, token, id, terms))(t).PaymentTerms)
	must(a.facade.AddCustomerNote(a.ctx, token, id, "Verified VAT registration"))(t)

	detail := must(a.facade.GetCustomerDetail(a.ctx, token, id))(t).Customer
	testkit.Equal(t, shared.NonEmptyString("Verified VAT registration"), detail.Notes[len(detail.Notes)-1].Text)
	if author, ok := detail.AuditLog[len(detail.AuditLog)-1].Actor.V.(customers.Employee); !ok || author.EmployeeId != "emp-3" {
		t.Errorf("the last change was made by %v", detail.AuditLog[len(detail.AuditLog)-1].Actor)
	}
}

func TestOnlyCompaniesHaveSeveralContacts(t *testing.T) {
	a := newApp(t)
	token := a.staff(t, managerEmail)
	company := must(a.facade.GetCustomerDetail(a.ctx, token, "cust-print-shop-pro"))(t).Customer
	extra := []customers.ContactPerson{{FirstName: "Eva", LastName: "Nováková", Email: "eva@printshoppro.cz"}}
	profile := func(c *customers.View) customers.UpdateProfileCmd {
		return customers.UpdateProfileCmd{
			Id: c.Id, Company: c.Company, Contact: c.Contact, BillingAddress: c.BillingAddress, Tags: c.Tags,
			AdditionalContacts: extra,
			Actor:              customers.SystemActor, // replaced by the caller
		}
	}
	edited := must(a.facade.UpdateCustomerProfile(a.ctx, token, profile(company)))(t)
	testkit.Equal(t, extra, edited.AdditionalContacts)
	if _, ok := edited.AuditLog[len(edited.AuditLog)-1].Actor.V.(customers.Employee); !ok {
		t.Errorf("the change was made by %v", edited.AuditLog[len(edited.AuditLog)-1].Actor)
	}

	person := must(a.facade.RegisterCustomer(a.ctx, token, customers.RegisterCmd{
		Id: "cust-anna", Segment: shared.SegmentIndividual, BillingAddress: company.BillingAddress,
		Contact: customers.ContactPerson{FirstName: "Anna", LastName: "Svobodová", Email: "anna@example.cz"},
	}))(t)
	_, err := a.facade.UpdateCustomerProfile(a.ctx, token, profile(person))
	causeIs[customers.MultipleContactsNotAllowed](t, refusedWith[backoffice.CustomerFailure](t, err).Cause)
}

func TestCompanyLookup(t *testing.T) {
	a := newApp(t)
	token := a.staff(t, prepressEmail)
	company := must(a.facade.LookupCompany(a.ctx, token, "28991125"))(t)
	testkit.Equal(t, shared.NonEmptyString("28991125"), company.RegistrationNumber)
	_, err := a.facade.LookupCompany(a.ctx, token, "123")
	causeIs[customers.InvalidIdentifier](t, refusedWith[backoffice.CompanyLookupFailure](t, err).Cause)
}

func TestStoreSettings(t *testing.T) {
	a := newApp(t)
	token := a.staff(t, managerEmail)
	before := must(a.facade.GetStoreDeliverySettings(a.ctx, token))(t)
	shop := ordering.ShopPickupLocation{
		Id: "shop-plzen", Name: shared.LocalizedEn("Plzeň"), Address: shared.LocalizedEn("Republic Square 2"), IsActive: true,
	}
	testkit.Equal(t, len(before.PickupLocations)+1, len(must(a.facade.UpsertPickupLocation(a.ctx, token, shop))(t)))
	testkit.Equal(t, before.PickupLocations, must(a.facade.DeletePickupLocation(a.ctx, token, shop.Id))(t))

	czk := before.CouriersByCurrency[shared.CZK]
	courier := czk[0]
	courier.Id = "courier-test"
	testkit.Equal(t, append(slices.Clone(czk), courier), must(a.facade.UpsertCourierOption(a.ctx, token, courier))(t))
	testkit.Equal(t, czk, must(a.facade.DeleteCourierOption(a.ctx, token, shared.CZK, courier.Id))(t))

	account := ordering.BankAccountConfig{Iban: "DE89370400440532013000", AccountHolder: "MP PrintShop s.r.o."}
	testkit.Equal(t, account, must(a.facade.UpsertBankAccount(a.ctx, token, shared.EUR, account))(t)[shared.EUR])
}

func (a *app) stage(t *testing.T, token identity.SessionToken, purpose artwork.UploadPurpose, name shared.NonEmptyString, content []byte) artwork.UploadId {
	t.Helper()
	ticket := must(a.facade.BeginUpload(a.ctx, token, purpose, name, shared.ByteSize(len(content))))(t)
	var progress artwork.UploadProgress
	part := artwork.PartNumber(0)
	for chunk := range slices.Chunk(content, httpreplay.UploadPartSize) {
		progress = must(a.facade.ReceiveUpload(a.ctx, token, ticket.Id, part, bytes.NewReader(chunk)))(t)
		part++
	}
	if _, ok := progress.(artwork.UploadComplete); !ok {
		t.Fatalf("the upload ended with %T", progress)
	}
	return ticket.Id
}

func TestStaffCorrectArtwork(t *testing.T) {
	a := newApp(t)
	token := a.staff(t, adminEmail)
	const order = "ord-seed-0902"
	pdf, svg := httpreplay.Files()[0], httpreplay.Files()[2]
	before := must(a.facade.ListOrderArtwork(a.ctx, token, order))(t)[0]
	pages := before.LatestRevision.ExtractedSpecs.PageCount

	file := artwork.FileUpload{
		Original: a.stage(t, token, artwork.PurposeOriginal, "prepress-fixed-v3.pdf", pdf),
		Preview:  shared.Ptr(a.stage(t, token, artwork.PurposePreview, "preview.svg", svg)),
	}
	payload := backoffice.NewStaffArtworkUploadPayload(file)
	payload.PageCount = &pages
	fixed := must(a.facade.UploadStaffArtworkRevision(a.ctx, token, order, before.Id, payload))(t)
	testkit.Equal(t, shared.NonEmptyString("prepress-fixed-v3.pdf"), fixed.LatestRevision.File.FileName)
	testkit.Equal(t, before.RevisionCount+1, fixed.RevisionCount)
	testkit.Equal(t, "PreflightPassed", fixed.Status.CaseName())

	rerun := must(a.facade.RerunArtworkPreflight(a.ctx, token, order, before.Id))(t)
	testkit.Equal(t, fixed.RevisionCount, rerun.RevisionCount)
	testkit.Equal(t, true, rerun.LatestRevision.Preflight.IsCleanPass())

	upload := func(component shared.ComponentKey) *artwork.SubmissionView {
		return must(a.facade.UploadStaffOrderLineArtwork(a.ctx, token, order, backoffice.StaffOrderLineArtworkRequest{
			ComponentKey: component,
			Payload: backoffice.NewStaffArtworkUploadPayload(
				artwork.FileUpload{Original: a.stage(t, token, artwork.PurposeOriginal, "more.pdf", pdf)}),
		}))(t)
	}
	cover := upload(shared.ComponentCover)
	testkit.Equal(t, shared.ComponentCover, cover.ComponentKey)
	detail := must(a.facade.GetCustomerDetail(a.ctx, token, "cust-print-shop-pro"))(t)
	if !slices.ContainsFunc(detail.Artworks, func(e backoffice.CustomerArtworkEntry) bool { return e.Artwork.Id == cover.Id }) {
		t.Error("the customer does not show the new artwork")
	}
	if !slices.IsSortedFunc(detail.Artworks, func(x, y backoffice.CustomerArtworkEntry) int {
		return y.Artwork.CreatedAt.Compare(x.Artwork.CreatedAt)
	}) {
		t.Error("the artwork is not sorted by date")
	}

	testkit.Equal(t, before.Id, upload(before.ComponentKey).Id) // a new revision …
	must(a.facade.ApproveArtwork(a.ctx, token, before.Id, true))(t)
	if replacement := upload(before.ComponentKey); replacement.Id == before.Id {
		t.Error("approved artwork was changed")
	}
}

func TestStaffUploadsAreTheirOwn(t *testing.T) {
	a := newApp(t)
	foreign := a.stage(t, a.staff(t, prepressEmail), artwork.PurposeOriginal, "a.pdf", httpreplay.Files()[1])
	_, err := a.facade.UploadStaffArtworkRevision(a.ctx, a.staff(t, adminEmail), "ord-seed-0902", "art-seed-0902",
		backoffice.NewStaffArtworkUploadPayload(artwork.FileUpload{Original: foreign}))
	cause := refusedWith[backoffice.ArtworkFailure](t, err).Cause
	testkit.Equal(t, artwork.Error(artwork.UploadNotFound{Id: foreign}), cause.V)
}

func TestArtworkForAMissingLine(t *testing.T) {
	a := newApp(t)
	for _, line := range []int{-1, 1} {
		_, err := a.facade.UploadStaffOrderLineArtwork(a.ctx, a.staff(t, adminEmail), "ord-seed-0902",
			backoffice.StaffOrderLineArtworkRequest{LineIndex: line, ComponentKey: "main"})
		causeIs[ordering.OrderLineNotFound](t, refusedWith[backoffice.OrderFailure](t, err).Cause)
	}
}

// snapshot freezes a design made in the studio for the first line of an order.
func (a *app) snapshot(t *testing.T, order shared.OrderId) *design.Snapshot {
	t.Helper()
	var request struct {
		Document design.Document `json:"document"`
	}
	recorded := httpreplay.LoadOne(t, "http/storefront/145-POST-designs.json")
	if err := json.Unmarshal(recorded.RequestBody, &request); err != nil {
		t.Fatal(err)
	}
	owner := shared.CustomerShopper("cust-print-shop-pro")
	must(a.Design.Designs.Create(a.ctx, design.CreateCmd{Id: "design-1", Owner: owner, Name: "Calendar", Document: request.Document}))(t)
	return must(a.Design.Designs.CreateSnapshot(a.ctx, design.CreateSnapshotCmd{
		SnapshotId: "snap-1", DesignId: "design-1", Requester: owner, OrderId: order, ComponentKey: "main", ArtworkId: "art-seed-0902",
	}))(t)
}

func TestProductionPdf(t *testing.T) {
	a := newApp(t)
	a.clock.Advance(time.Second)
	token := a.staff(t, prepressEmail)
	snapshot := a.snapshot(t, "ord-seed-0902")
	generate := func(order shared.OrderId, id shared.DesignSnapshotId) (*design.ProductionOutput, error) {
		return a.facade.GenerateProductionPdf(a.ctx, token, order, backoffice.GenerateProductionPdfRequest{
			SnapshotId: id, ProfileId: must(a.facade.ListProductionProfiles(a.ctx, token))(t)[0].Id,
		})
	}
	output := must(generate("ord-seed-0902", snapshot.Id))(t)
	testkit.Equal(t, shared.Ptr(shared.EmployeeId("emp-2")), output.RequestedBy)
	testkit.Equal(t, 1, len(must(a.facade.ListOrderDesignSnapshots(a.ctx, token, "ord-seed-0902"))(t)))
	testkit.Equal(t, 1, len(must(a.facade.ListOrderProductionOutputs(a.ctx, token, "ord-seed-0902"))(t)))

	_, content, err := a.facade.DownloadProductionFile(a.ctx, token, output.Id, output.Files[0].Role)
	if err != nil {
		t.Fatal(err)
	}
	defer content.Body.Close()
	testkit.Equal(t, int(output.Files[0].Size), len(must(io.ReadAll(content.Body))(t)))

	_, err = generate("ord-seed-0901", snapshot.Id) // the snapshot of another order
	causeIs[design.SnapshotNotFound](t, refusedWith[backoffice.DesignFailure](t, err).Cause)
}
