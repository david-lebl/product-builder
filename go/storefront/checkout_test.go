package storefront_test

import (
	"slices"
	"strings"
	"testing"

	"mpbuilder/modules/catalog"
	"mpbuilder/modules/customers"
	"mpbuilder/modules/ordering"
	"mpbuilder/shared"
	"mpbuilder/storefront"
	"mpbuilder/testkit"
)

func TestGuestChecksOutTheCart(t *testing.T) {
	a := emptyShop(t)
	token := a.guest(t)
	added := a.add(t, token, addRequest(flyers(250)))
	doubled := must(a.shop.UpdateCartLineCopies(a.ctx, token, added.Lines[0].LineId, storefront.UpdateCopiesRequest{Copies: 2}))(t)
	testkit.Equal(t, added.LinesNetTotal.Times(shared.Dec(2)).Rounded(), doubled.LinesNetTotal)
	promoted := must(a.shop.ApplyCartPromo(a.ctx, token, storefront.ApplyPromoRequest{Code: "FREESHIP"}))(t)
	testkit.Equal(t, true, promoted.AppliedPromo.FreeDelivery)

	options := must(a.shop.GetCheckoutOptions(a.ctx, token, storefront.CheckoutOptionsRequest{Source: cart, Currency: shared.CZK}))(t)
	invoice := slices.IndexFunc(options.PaymentOptions, func(o ordering.PaymentOption) bool {
		return o.Method == ordering.PayByInvoiceOnAccount
	})
	testkit.Equal(t, false, options.PaymentOptions[invoice].Available)
	standard := slices.IndexFunc(options.DeliveryOptions, func(o ordering.DeliveryOptionQuote) bool { return o.Id == standardCourier })
	if o := options.DeliveryOptions[standard]; !o.FreeShippingApplied || o.FeeNet.IsPositive() {
		t.Errorf("courier: %+v", o)
	}
	preview := must(a.shop.PreviewCheckout(a.ctx, token, storefront.CheckoutPreviewRequest{
		Source: cart, Currency: shared.CZK, DeliveryChoice: &courier,
	}))(t)
	testkit.Equal(t, shared.Money{}, preview.ShippingNet)

	refusedInvoice := onAccount(cart)
	refusedInvoice.DeliveryChoice = courier
	_, err := a.shop.SubmitCheckout(a.ctx, token, refusedInvoice)
	testkit.Equal(t, ordering.PayByInvoiceOnAccount, refusedWith[storefront.PaymentMethodNotAllowed](t, err).Method)

	cmd := byTransfer(cart)
	cmd.DeliveryChoice = courier
	confirmed := must(a.shop.SubmitCheckout(a.ctx, token, cmd))(t)
	testkit.Equal(t, ordering.StatusOf(ordering.AwaitingPayment{}), confirmed.Order.Status)
	testkit.Equal(t, preview.GrandTotalGross, confirmed.Order.Totals.GrandTotalGross)
	testkit.Equal(t, preview.TaxTotal, confirmed.Order.Totals.TaxTotal)
	transfer, ok := confirmed.PaymentInstructions.V.(ordering.BankTransferQR)
	if !ok || !strings.HasPrefix(transfer.QrPayload, "SPD*1.0*ACC:") {
		t.Errorf("payment: %+v", confirmed.PaymentInstructions.V)
	}
	testkit.Equal(t, confirmed.Order.Totals.GrandTotalGross, transfer.Amount)
	if c := must(a.shop.GetCart(a.ctx, token))(t); c.Cart != nil {
		t.Error("the cart was not cleared")
	}
	_, err = a.shop.SubmitCheckout(a.ctx, token, cmd)
	if _, empty := refusedWith[storefront.OrderFailure](t, err).Cause.V.(ordering.EmptyCart); !empty {
		t.Errorf("an empty cart: %v", err)
	}
}

func TestQuickOrderOnAccountWithASingleUsePromo(t *testing.T) {
	a := emptyShop(t)
	token := a.signIn(t, b2bEmail).Token()
	a.add(t, token, addRequest(flyers(500)))
	source := quick(quickItem(flyers(1000)))
	options := must(a.shop.GetCheckoutOptions(a.ctx, token, storefront.CheckoutOptionsRequest{Source: source, Currency: shared.CZK}))(t)
	testkit.Equal(t, true, options.Prefill.InvoiceApproved)
	testkit.Equal(t, shared.Ptr(14), options.Prefill.InvoiceDueDays)

	cmd := onAccount(source)
	cmd.PromoCode = shared.Ptr(" ONEUSE ")
	first := must(a.shop.SubmitCheckout(a.ctx, token, cmd))(t)
	testkit.Equal(t, ordering.StatusOf(ordering.Confirmed{}), first.Order.Status)
	testkit.Equal(t, true, first.Order.Totals.PromoDiscountNet.IsPositive())
	testkit.Equal(t, ordering.PaymentInstructions{V: ordering.InvoiceScheduled{
		DueDays: 14, InvoiceReference: shared.NonEmptyString(first.Order.OrderNumber),
	}}, first.PaymentInstructions)
	// The price comes from the configuration; the client sends none.
	quoted := must(a.shop.ConfigureAndQuote(a.ctx, token, quoteRequest(flyers(1000))))(t)
	testkit.Equal(t, quoted.Pricing.EffectiveQuote.NetTotal, first.Order.Lines[0].Price.NetAmount)

	if c := must(a.shop.GetCart(a.ctx, token))(t); c.Cart == nil || len(c.Cart.Lines) != 1 {
		t.Error("the quick order touched the cart")
	}
	reused := onAccount(cart)
	reused.PromoCode = shared.Ptr("ONEUSE")
	if _, err := a.shop.SubmitCheckout(a.ctx, token, reused); err == nil {
		t.Error("ONEUSE worked twice")
	}
	second := a.order(t, token, onAccount(cart))
	var ids []shared.OrderId
	for _, o := range must(a.shop.ListMyOrders(a.ctx, token))(t) {
		ids = append(ids, o.Id)
	}
	slices.Sort(ids)
	want := []shared.OrderId{first.Order.Id, second.Id}
	slices.Sort(want)
	testkit.Equal(t, want, ids)
}

func TestCompanyIdsAtCheckout(t *testing.T) {
	a := emptyShop(t)
	token := a.guest(t)
	order := func(country, ico shared.NonEmptyString, dic *shared.NonEmptyString) storefront.SubmitCheckoutCmd {
		cmd := byTransfer(quick(quickItem(flyers(250))))
		cmd.BillingAddress.CountryCode = country
		cmd.Customer.Segment, cmd.Customer.CompanyRegNo, cmd.Customer.VatId = shared.SegmentBusiness, &ico, dic
		return cmd
	}
	_, err := a.shop.SubmitCheckout(a.ctx, token, order("CZ", "289 911 26", nil))
	if _, ok := refusedWith[storefront.CustomerFailure](t, err).Cause.V.(customers.InvalidCompanyIdentifier); !ok {
		t.Errorf("a wrong check digit: %v", err)
	}
	czech := a.order(t, token, order("CZ", "289 911 25", shared.Ptr[shared.NonEmptyString]("cz28991125"))).Customer
	testkit.Equal(t, "28991125", string(*czech.CompanyRegNo))
	testkit.Equal(t, "CZ28991125", string(*czech.VatId))
	german := a.order(t, token, order("DE", "HRB 12345", nil)).Customer
	testkit.Equal(t, "HRB12345", string(*german.CompanyRegNo))
}

func TestTheWholeConfigurationIsFrozen(t *testing.T) {
	a := emptyShop(t)
	booklet := must(a.shop.GetCatalog(a.ctx))(t).Categories["cat-booklets"].Presets[0]
	cmd := flyers(500)
	cmd.CategoryId, cmd.Components, cmd.Specs = "cat-booklets", nil, booklet.DefaultSpecs
	for _, c := range booklet.Components {
		cmd.Components = append(cmd.Components, catalog.ComponentSelection(c))
	}
	cmd.Specs.Orientation = shared.Ptr(catalog.OrientationLandscape)
	cmd.Specs.Bleed = shared.Ptr(shared.UncheckedNonNegativeMm(shared.Dec(2)))
	token := a.guest(t)
	product := a.add(t, token, addRequest(cmd)).Lines[0].Product

	testkit.Equal(t, ordering.Dimensions{V: ordering.Flat2D{Size: shared.Dim(210, 297)}}, product.Specs.Dimensions)
	testkit.Equal(t, "Landscape", string(*product.Specs.Orientation))
	testkit.Equal(t, shared.Dec(2), product.Specs.Bleed.DecimalValue())
	testkit.Equal(t, 16, product.Specs.Binding.TotalPages)
	testkit.Equal(t, "Lamination", product.Component(shared.ComponentCover).Finishes[0].FinishType)
	testkit.Equal(t, 12, product.ExpectedArtworkPages(shared.ComponentBody)) // without the separate cover of 4 pages
	testkit.Equal(t, 2, product.ExpectedArtworkPages(shared.ComponentCover))
	testkit.Equal(t, product, a.order(t, token, byTransfer(cart)).Lines[0].Product)

	plain := a.add(t, a.guest(t), addRequest(flyers(500))).Lines[0].Product
	testkit.Equal(t, shared.Dec(3), plain.Specs.Bleed.DecimalValue()) // of digital print
}
