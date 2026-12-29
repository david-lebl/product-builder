package storefront_test

import (
	"bytes"
	"testing"

	"mpbuilder/backoffice"
	"mpbuilder/demodata"
	"mpbuilder/modules/artwork"
	"mpbuilder/modules/catalog"
	"mpbuilder/modules/identity"
	"mpbuilder/modules/ordering"
	"mpbuilder/shared"
	"mpbuilder/storefront"
	"mpbuilder/wire"
	"mpbuilder/wiring"
)

const (
	b2bEmail        = "jan@printshoppro.cz" // invoices due in 14 days
	noSuchToken     = "non-existent-token"
	unknownKey      = "not-the-right-order-key"
	standardCourier = "courier-standard"
)

var (
	sessionNotFound = storefront.IdentityFailure{Cause: wire.Of[identity.Error](identity.SessionNotFound{})}
	linkNotFound    = storefront.OrderFailure{Cause: wire.Of[ordering.Error](ordering.OrderLinkNotFound{})}

	prague = shared.Address{Street: "Vinohradská 10", City: "Praha", PostalCode: "12000", CountryCode: "CZ"}
	anna   = ordering.OrderCustomerSnapshot{
		Segment: shared.SegmentIndividual, FullName: "Anna Nová", Email: "anna@example.com",
		Phone: shared.Ptr[shared.NonEmptyString]("+420 600 111 222"), Language: shared.Cs,
	}
	pickup  = ordering.DeliveryOptionChoice{V: ordering.ChosenPickup{LocationId: "shop-prague"}}
	courier = ordering.DeliveryOptionChoice{V: ordering.ChosenCourier{ServiceId: standardCourier, ShippingAddress: prague}}
	cart    = storefront.CheckoutSource{V: storefront.FromCart{}}
)

func emptyShop(t *testing.T) *app { return newApp(t, wiring.Options{NoSampleOrders: true}) }

func flyers(quantity shared.Quantity) catalog.ConfigureProductCmd {
	ink := catalog.SideInk{Process: catalog.ProcessInk{V: catalog.InkCMYK{}}}
	specs := catalog.NewProductSpecs(catalog.Flat2D{Size: shared.Dim(148, 210)}, quantity)
	specs.Orientation = shared.Ptr(catalog.OrientationPortrait)
	return catalog.ConfigureProductCmd{
		ConfigurationId: "cfg-flyers", CategoryId: "cat-flyers", Specs: specs,
		Components: []catalog.ComponentSelection{{
			Key: shared.ComponentMain, MaterialId: "mat-coated-glossy-170gsm",
			PrintingMethodId: shared.Ptr[shared.PrintingMethodId]("pm-digital"),
			InkConfiguration: &catalog.InkConfiguration{Front: ink, Back: ink},
		}},
	}
}

func addRequest(cmd catalog.ConfigureProductCmd) storefront.AddToCartRequest {
	return storefront.AddToCartRequest{Cmd: cmd, Currency: shared.CZK, Speed: shared.SpeedStandard, Copies: 1}
}

func quickItem(cmd catalog.ConfigureProductCmd) storefront.QuickOrderItem {
	return storefront.QuickOrderItem{Cmd: cmd, Currency: shared.CZK, Speed: shared.SpeedStandard, Copies: 1}
}

func quick(item storefront.QuickOrderItem) storefront.CheckoutSource {
	return storefront.CheckoutSource{V: storefront.QuickSingleLine{Item: item}}
}

func onMain(id shared.ArtworkId) map[shared.ComponentKey]shared.ArtworkId {
	return map[shared.ComponentKey]shared.ArtworkId{shared.ComponentMain: id}
}

// byTransfer is an order of Anna's, collected in Prague and paid by bank transfer.
func byTransfer(source storefront.CheckoutSource) storefront.SubmitCheckoutCmd {
	return storefront.SubmitCheckoutCmd{
		Source: source, Customer: anna, BillingAddress: prague, DeliveryChoice: pickup, PaymentMethod: ordering.PayByBankTransferQR,
	}
}

func onAccount(source storefront.CheckoutSource) storefront.SubmitCheckoutCmd {
	cmd := byTransfer(source)
	cmd.PaymentMethod = ordering.PayByInvoiceOnAccount
	return cmd
}

func quoteRequest(cmd catalog.ConfigureProductCmd) storefront.ConfigureAndQuoteRequest {
	return storefront.ConfigureAndQuoteRequest{Cmd: cmd, Currency: shared.CZK, Speed: shared.SpeedStandard, Lang: shared.En}
}

func (a *app) guest(t *testing.T) identity.SessionToken {
	t.Helper()
	return must(a.shop.StartSession(a.ctx))(t).Token()
}

func (a *app) signIn(t *testing.T, email shared.EmailAddress) storefront.ShopperSession {
	t.Helper()
	return must(a.shop.LoginWithPassword(a.ctx, a.guest(t), login(email, demodata.CustomerPassword)))(t).Session
}

func login(email shared.EmailAddress, password shared.NonEmptyString) storefront.PasswordLoginRequest {
	return storefront.PasswordLoginRequest{Email: email, Password: password}
}

func (a *app) admin(t *testing.T) identity.SessionToken {
	t.Helper()
	return must(a.staff.LoginStaff(a.ctx, backoffice.StaffLoginRequest{
		Email: "admin@printshop.cz", Password: demodata.EmployeePassword,
	}))(t).Session.Token
}

func (a *app) add(t *testing.T, token identity.SessionToken, r storefront.AddToCartRequest) *ordering.CartView {
	t.Helper()
	return must(a.shop.AddToCart(a.ctx, token, r))(t)
}

func (a *app) order(t *testing.T, token identity.SessionToken, cmd storefront.SubmitCheckoutCmd) *ordering.OrderView {
	t.Helper()
	return must(a.shop.SubmitCheckout(a.ctx, token, cmd))(t).Order
}

var pdf = []byte("%PDF-1.7\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF")

func (a *app) begin(token identity.SessionToken, purpose artwork.UploadPurpose, name shared.NonEmptyString, size shared.ByteSize) (artwork.UploadId, error) {
	u, err := a.shop.BeginUpload(a.ctx, token, storefront.BeginUploadRequest{Purpose: purpose, FileName: name, SizeBytes: size})
	return artwork.UploadId(u.UploadId), err
}

func (a *app) send(token identity.SessionToken, id artwork.UploadId, file []byte) error {
	_, err := a.shop.ReceiveUpload(a.ctx, token, id, 0, bytes.NewReader(file))
	return err
}

func (a *app) stage(t *testing.T, token identity.SessionToken, purpose artwork.UploadPurpose, name shared.NonEmptyString, file []byte) artwork.UploadId {
	t.Helper()
	id := must(a.begin(token, purpose, name, shared.ByteSize(len(file))))(t)
	if err := a.send(token, id, file); err != nil {
		t.Fatal(err)
	}
	return id
}

// upload stages a two-page PDF.
func (a *app) upload(t *testing.T, token identity.SessionToken, name shared.NonEmptyString) storefront.ArtworkUploadPayload {
	t.Helper()
	return twoPages(artwork.FileUpload{Original: a.stage(t, token, artwork.PurposeOriginal, name, pdf)})
}

func twoPages(file artwork.FileUpload) storefront.ArtworkUploadPayload {
	payload := storefront.NewArtworkUploadPayload(file)
	payload.PageCount = shared.Ptr(2)
	return payload
}

func draftRequest(payload storefront.ArtworkUploadPayload) storefront.DraftArtworkRequest {
	return storefront.DraftArtworkRequest{
		ComponentKey: shared.ComponentMain, ExpectedTrimSize: shared.Dim(148, 210), ExpectedPageCount: shared.Ptr(2), Payload: payload,
	}
}

func (a *app) draft(t *testing.T, token identity.SessionToken) *artwork.SubmissionView {
	t.Helper()
	return must(a.shop.UploadDraftArtwork(a.ctx, token, draftRequest(a.upload(t, token, "flyer.pdf"))))(t)
}

func forLine(i int, payload storefront.ArtworkUploadPayload) storefront.OrderLineArtworkRequest {
	return storefront.OrderLineArtworkRequest{LineIndex: i, ComponentKey: shared.ComponentMain, Payload: payload}
}
