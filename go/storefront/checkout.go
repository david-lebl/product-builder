package storefront

import (
	"context"
	"fmt"
	"log/slog"
	"slices"
	"time"

	"mpbuilder/modules/artwork"
	"mpbuilder/modules/customers"
	"mpbuilder/modules/design"
	"mpbuilder/modules/identity"
	"mpbuilder/modules/ordering"
	"mpbuilder/shared"
	"mpbuilder/wire"
)

// checkout is what an order would consist of, before delivery.
type checkout struct {
	shopper  *shopper
	lines    []ordering.CartLine
	currency shared.Currency
	promo    *ordering.AppliedPromoSnapshot
	delivery ordering.DeliveryQuery
}

// A quick item gets this line id until it is ordered, so that previews do not use up the sequence.
func previewLineId(context.Context) (ordering.OrderLineId, error) { return "quick-preview", nil }

// checkoutLines are the cart's lines at the prices frozen when they were added, or the quick item at today's price.
func (f *Facade) checkoutLines(ctx context.Context, s *shopper, source CheckoutSource, quickLineId func(context.Context) (ordering.OrderLineId, error)) ([]ordering.CartLine, *ordering.AppliedPromoSnapshot, error) {
	switch src := source.V.(type) {
	case FromCart:
		cart, err := f.deps.Carts.GetCart(ctx, s.id)
		if err != nil || cart == nil {
			return nil, nil, wrapError(err)
		}
		return cart.Lines, cart.AppliedPromo, nil
	case QuickSingleLine:
		quoted, err := f.quoteItem(ctx, s.customer(), src.Item)
		if err != nil {
			return nil, nil, err
		}
		id, err := quickLineId(ctx)
		return []ordering.CartLine{cartLine(id, quoted, src.Item)}, nil, err
	default:
		panic(fmt.Sprintf("unknown checkout source %T", src))
	}
}

// checkoutOf evaluates promoCode, or else the promo of the cart, for the lines.
func (f *Facade) checkoutOf(ctx context.Context, s *shopper, lines []ordering.CartLine, cartPromo *ordering.AppliedPromoSnapshot, promoCode *string, currency shared.Currency) (*checkout, error) {
	c := &checkout{shopper: s, lines: lines, currency: currency}
	code := ""
	if promoCode != nil {
		code = wire.Trim(*promoCode)
	}
	if code == "" && cartPromo != nil {
		code = string(cartPromo.Code)
	}
	if code != "" && len(lines) > 0 {
		var err error
		if c.promo, err = f.evaluatePromo(ctx, code, lines, currency, s.customer()); err != nil {
			return nil, err
		}
	}
	c.delivery = ordering.DeliveryQuery{
		Currency:          currency,
		ItemsNetSubtotal:  itemsNet(lines),
		TotalWeightGrams:  totalWeight(lines),
		FreeDeliveryPromo: c.promo != nil && c.promo.FreeDelivery,
	}
	return c, nil
}

func (f *Facade) previewOf(ctx context.Context, token identity.SessionToken, source CheckoutSource, promoCode *string, currency shared.Currency) (*checkout, error) {
	s, err := f.shopper(ctx, token)
	if err != nil {
		return nil, err
	}
	lines, promo, err := f.checkoutLines(ctx, s, source, previewLineId)
	if err != nil {
		return nil, err
	}
	return f.checkoutOf(ctx, s, lines, promo, promoCode, currency)
}

// totalWeight is nil when the weight of a line is unknown or there is no line.
func totalWeight(lines []ordering.CartLine) *shared.Decimal {
	if len(lines) == 0 {
		return nil
	}
	total := shared.Dec(0)
	for i := range lines {
		w := lines[i].TotalWeightGrams()
		if w == nil {
			return nil
		}
		total = total.Add(*w)
	}
	return &total
}

// invoiceTerms are the days to pay, for a customer who may order on account.
func invoiceTerms(c *customers.View) (dueDays *int, approved bool) {
	if c == nil || c.Status != customers.Active {
		return nil, false
	}
	terms, ok := c.PaymentTerms.V.(customers.NetInvoice)
	if !ok {
		return nil, false
	}
	return &terms.DueDays, true
}

const cardPaymentEnabled = false

func (f *Facade) GetCheckoutOptions(ctx context.Context, token identity.SessionToken, r CheckoutOptionsRequest) (*CheckoutOptionsView, error) {
	c, err := f.previewOf(ctx, token, r.Source, r.PromoCode, r.Currency)
	if err != nil {
		return nil, err
	}
	deliveries, err := f.deps.CheckoutOptions.AvailableDeliveryOptions(ctx, c.delivery)
	if err != nil {
		return nil, wrapError(err)
	}
	prefill := prefillFor(c.shopper.customer())
	return &CheckoutOptionsView{
		Prefill:         prefill,
		DeliveryOptions: deliveries,
		PaymentOptions:  f.deps.CheckoutOptions.AvailablePaymentOptions(prefill.InvoiceApproved, cardPaymentEnabled),
	}, nil
}

func prefillFor(c *customers.View) CheckoutPrefill {
	if c == nil {
		return CheckoutPrefill{}
	}
	p := CheckoutPrefill{Customer: c, BillingAddress: &c.BillingAddress, ShippingAddresses: c.ShippingAddresses}
	p.InvoiceDueDays, p.InvoiceApproved = invoiceTerms(c)
	if i := c.DefaultShippingIndex; i != nil && *i >= 0 && *i < len(c.ShippingAddresses) {
		first := c.ShippingAddresses[*i]
		p.ShippingAddresses = slices.Insert(slices.Delete(slices.Clone(c.ShippingAddresses), *i, *i+1), 0, first)
	}
	return p
}

func (f *Facade) PreviewCheckout(ctx context.Context, token identity.SessionToken, r CheckoutPreviewRequest) (*CheckoutPreview, error) {
	c, err := f.previewOf(ctx, token, r.Source, r.PromoCode, r.Currency)
	if err != nil {
		return nil, err
	}
	preview := &CheckoutPreview{
		Lines: c.lines, Currency: c.currency, ItemsNetTotal: c.delivery.ItemsNetSubtotal, AppliedPromo: c.promo,
		TotalWeightGrams: c.delivery.TotalWeightGrams,
	}
	var shippingTax shared.Money
	if r.DeliveryChoice != nil {
		selection, err := f.deps.CheckoutOptions.ResolveDelivery(ctx, *r.DeliveryChoice, c.delivery)
		if err != nil {
			return nil, wrapError(err)
		}
		preview.Delivery = &selection
		if courier, ok := selection.V.(ordering.Courier); ok {
			preview.ShippingNet = courier.ShippingFeeNet.Rounded()
			shippingTax = courier.ShippingTaxRate.TaxOnNet(courier.ShippingFeeNet)
		}
	}
	preview.PromoDiscountNet = shared.Money{}.Rounded()
	if c.promo != nil {
		preview.PromoDiscountNet = c.promo.DiscountNet.AtMost(preview.ItemsNetTotal).Rounded()
	}
	discounted := preview.ItemsNetTotal.Sub(preview.PromoDiscountNet).Rounded()
	preview.TaxTotal = linesTax(c.lines, preview.ItemsNetTotal, discounted).Add(shippingTax).Rounded()
	preview.GrandTotalGross = shared.SumMoney(discounted, preview.ShippingNet, preview.TaxTotal).Rounded()
	return preview, nil
}

// linesTax spreads the promo discount over the lines when they have different tax rates.
func linesTax(lines []ordering.CartLine, net, discounted shared.Money) shared.Money {
	if !net.IsPositive() || !discounted.IsPositive() {
		return shared.Money{}
	}
	rate := lines[0].Price.TaxRate
	if !slices.ContainsFunc(lines, func(l ordering.CartLine) bool { return !l.Price.TaxRate.Equal(rate) }) {
		return rate.TaxOnNet(discounted)
	}
	ratio := discounted.Value().Div(net.Value())
	var tax shared.Money
	for i := range lines {
		tax = tax.Add(lines[i].Price.TaxRate.TaxOnNet(lines[i].LineNetTotal().Times(ratio).Rounded()))
	}
	return tax.Rounded()
}

// SubmitCheckout places the order. Everything that can be refused is checked before.
func (f *Facade) SubmitCheckout(ctx context.Context, token identity.SessionToken, r SubmitCheckoutCmd) (*CheckoutConfirmation, error) {
	s, err := f.shopper(ctx, token)
	if err != nil {
		return nil, err
	}
	buyer, err := normalizedCompany(r.Customer, r.BillingAddress)
	if err != nil {
		return nil, err
	}
	lines, cartPromo, err := f.checkoutLines(ctx, s, r.Source, func(ctx context.Context) (ordering.OrderLineId, error) {
		return nextId[ordering.OrderLineId](ctx, f, "line")
	})
	if err != nil {
		return nil, err
	}
	if len(lines) == 0 {
		return nil, wrapError(ordering.EmptyCart{})
	}
	c, err := f.checkoutOf(ctx, s, lines, cartPromo, r.PromoCode, lines[0].Price.Currency)
	if err != nil {
		return nil, err
	}
	delivery, err := f.deps.CheckoutOptions.ResolveDelivery(ctx, r.DeliveryChoice, c.delivery)
	if err != nil {
		return nil, wrapError(err)
	}
	dueDays, invoiceApproved := invoiceTerms(s.customer())
	if err := f.verifyPayment(r.PaymentMethod, invoiceApproved); err != nil {
		return nil, err
	}
	artworks, err := f.attachedArtworks(ctx, s, r.Source, lines)
	if err != nil {
		return nil, err
	}

	if customer := s.customer(); customer != nil {
		buyer.CustomerId, buyer.Segment = &customer.Id, customer.Segment
	}
	cmd := ordering.PlaceOrderCmd{
		Customer: buyer, BillingAddress: r.BillingAddress, Delivery: delivery, PaymentMethod: r.PaymentMethod,
		InvoiceApproved: invoiceApproved, CustomerNote: r.CustomerNote, AppliedPromo: c.promo,
	}
	for i := range lines {
		cmd.Lines = append(cmd.Lines, lines[i].ToOrderLine())
	}
	order, err := f.placeOrder(ctx, cmd)
	if err != nil {
		return nil, err
	}
	for _, a := range artworks {
		if err := f.submitArtwork(ctx, s, order.Id, a); err != nil {
			return nil, wrapError(err)
		}
	}
	if c.promo != nil {
		if err := f.deps.Pricing.RedeemPromoCode(ctx, c.promo.CodeId); err != nil {
			return nil, wrapError(err)
		}
	}
	if _, fromCart := r.Source.V.(FromCart); fromCart {
		if err := f.deps.Carts.ClearCart(ctx, s.id); err != nil {
			return nil, wrapError(err)
		}
	}
	instructions, err := f.deps.CheckoutOptions.GeneratePaymentInstructions(ctx, order.OrderNumber, r.PaymentMethod,
		order.Totals.GrandTotalGross, order.Totals.Currency, dueDays)
	if err != nil {
		return nil, wrapError(err)
	}
	return &CheckoutConfirmation{order, instructions}, nil
}

func (f *Facade) placeOrder(ctx context.Context, cmd ordering.PlaceOrderCmd) (*ordering.OrderView, error) {
	var err error
	if cmd.OrderId, err = nextId[shared.OrderId](ctx, f, "ord"); err != nil {
		return nil, err
	}
	n, err := f.deps.Ids.Next(ctx)
	if err != nil {
		return nil, err
	}
	cmd.OrderNumber = ordering.OrderNumber(fmt.Sprintf("ORD-%d-%04d", shared.Now(ctx).Time().In(time.UTC).Year(), n))
	return wrap(f.deps.Orders.PlaceOrder(ctx, cmd))
}

// normalizedCompany applies the rules of customer accounts to the company ids typed at checkout: Czech ones must be
// valid, foreign ones are only stripped of spaces.
func normalizedCompany(c ordering.OrderCustomerSnapshot, billing shared.Address) (ordering.OrderCustomerSnapshot, error) {
	czech := customers.IsCzech(string(billing.CountryCode))
	normalize := func(raw *shared.NonEmptyString, validate func(string) (string, error)) (*shared.NonEmptyString, error) {
		if raw == nil {
			return nil, nil
		}
		id := customers.CompactCompanyId(string(*raw))
		if czech {
			var err error
			if id, err = validate(id); err != nil {
				return nil, wrapError(customers.InvalidCompanyIdentifier{Detail: err.Error()})
			}
		}
		return shared.Ptr(shared.NonEmptyString(id)), nil
	}
	var err error
	if c.CompanyRegNo, err = normalize(c.CompanyRegNo, func(id string) (string, error) {
		ico, err := customers.NewIco(id)
		return string(ico), err
	}); err != nil {
		return c, err
	}
	c.VatId, err = normalize(c.VatId, customers.ValidateDic)
	return c, err
}

func (f *Facade) verifyPayment(method ordering.PaymentMethod, invoiceApproved bool) error {
	for _, o := range f.deps.CheckoutOptions.AvailablePaymentOptions(invoiceApproved, cardPaymentEnabled) {
		if o.Method != method {
			continue
		}
		if o.Available {
			return nil
		}
		reason := "Not available"
		if o.UnavailableReason != nil {
			reason = *o.UnavailableReason
		}
		return PaymentMethodNotAllowed{method, reason}
	}
	return PaymentMethodNotAllowed{method, "Unknown payment method"}
}

// lineArtwork is a draft that becomes the artwork of a line of the new order.
type lineArtwork struct {
	line      *ordering.CartLine
	lineIndex int
	component shared.ComponentKey
	view      *artwork.SubmissionView
}

// attachedArtworks checks that every artwork is still a draft, and that the photos of every Design Studio design are
// uploaded. Artworks of cart lines were checked for their owner when the line was added.
func (f *Facade) attachedArtworks(ctx context.Context, s *shopper, source CheckoutSource, lines []ordering.CartLine) ([]lineArtwork, error) {
	if quick, ok := source.V.(QuickSingleLine); ok {
		if err := f.verifyOwnDrafts(ctx, s.id, quick.Item.ArtworkIds); err != nil {
			return nil, err
		}
	}
	var artworks []lineArtwork
	for i := range lines {
		for _, key := range byComponent(lines[i].ArtworkIds) {
			id := lines[i].ArtworkIds[key]
			view, err := f.findArtwork(ctx, id)
			if err != nil {
				return nil, err
			}
			if view == nil || !artwork.IsDraft(view.Owner) {
				return nil, DraftArtworkNotOwned{id}
			}
			artworks = append(artworks, lineArtwork{&lines[i], i, key, view})
		}
	}
	for _, a := range artworks {
		studio, ok := a.view.Source.V.(artwork.DesignStudio)
		if !ok {
			continue
		}
		project, err := f.deps.Designs.Get(ctx, studio.DesignId, s.id)
		if err != nil {
			return nil, wrapError(err)
		}
		if pending := project.Document.PendingUploads(); len(pending) > 0 {
			return nil, wrapError(design.PendingAssetUploads{DesignId: studio.DesignId, AssetIds: pending})
		}
	}
	return artworks, nil
}

// submitArtwork hands a draft over to its order line. A Design Studio design is frozen, and its manufacturing PDF is
// queued.
func (f *Facade) submitArtwork(ctx context.Context, s *shopper, orderId shared.OrderId, a lineArtwork) error {
	if _, err := f.deps.Artwork.ReassignOwner(ctx, a.view.Id, artwork.OrderLine(orderId, a.lineIndex)); err != nil {
		return err
	}
	studio, ok := a.view.Source.V.(artwork.DesignStudio)
	if !ok {
		return nil
	}
	snapshotId, err := nextId[shared.DesignSnapshotId](ctx, f, "dsnap")
	if err != nil {
		return err
	}
	snapshot, err := f.deps.Designs.CreateSnapshot(ctx, design.CreateSnapshotCmd{
		SnapshotId: snapshotId, DesignId: studio.DesignId, Requester: s.id, OrderId: orderId, LineIndex: a.lineIndex,
		ComponentKey: a.component, ArtworkId: a.view.Id,
	})
	if err != nil {
		return err
	}
	if _, err := f.deps.Artwork.AttachDesignSnapshot(ctx, a.view.Id, snapshot.Id); err != nil {
		return err
	}
	outputId, err := nextId[design.ProductionOutputId](ctx, f, "pout")
	if err != nil {
		return err
	}
	component := a.line.Product.Component(a.component)
	_, err = f.deps.Production.Enqueue(ctx, design.GenerateProductionPdfCmd{
		OutputId: outputId, SnapshotId: snapshot.Id, ProfileId: design.RecommendProfile(&snapshot.Document).Id,
		IncludeWhiteUnderprint: printsWhite(component.Ink),
	})
	if err != nil { // staff can generate the PDF again; the order must not fail for it
		slog.WarnContext(ctx, "manufacturing PDF not queued", "snapshot", snapshot.Id, "error", err)
	}
	return nil
}

func printsWhite(ink *ordering.InkSnapshot) bool {
	return ink != nil && (slices.Contains(ink.Front.SpecialInks, ordering.SpecialWhite) ||
		slices.Contains(ink.Back.SpecialInks, ordering.SpecialWhite))
}
