package core

import (
	"mpbuilder/modules/ordering"
	"mpbuilder/shared"
)

type taxedAmount struct {
	net  shared.Money
	rate shared.TaxRate
}

// linesTotals sums the lines, caps the promo discount at that sum, and taxes what is left. With a single tax rate the
// tax is computed from the total; with several the discount is spread over the lines in proportion to their net value.
func linesTotals(lines []taxedAmount, promo *ordering.AppliedPromoSnapshot) (net, discount, tax shared.Money) {
	for _, l := range lines {
		net = net.Add(l.net)
	}
	net = net.Rounded()
	if promo != nil {
		discount = promo.DiscountNet
	}
	discount = discount.AtMost(net).AtLeast(shared.Money{}).Rounded()
	discounted := net.Sub(discount).Rounded()
	if !net.IsPositive() || !discounted.IsPositive() {
		return net, discount, shared.Money{}
	}
	if singleRate(lines) {
		return net, discount, lines[0].rate.TaxOnNet(discounted)
	}
	ratio := discounted.Value().Div(net.Value())
	for _, l := range lines {
		tax = tax.Add(l.rate.TaxOnNet(l.net.Times(ratio).Rounded()))
	}
	return net, discount, tax
}

func singleRate(lines []taxedAmount) bool {
	for _, l := range lines {
		if !l.rate.Equal(lines[0].rate) {
			return false
		}
	}
	return true
}

func orderTotals(lines []ordering.OrderLine, delivery ordering.DeliverySelection, promo *ordering.AppliedPromoSnapshot) ordering.OrderTotals {
	amounts := make([]taxedAmount, len(lines))
	for i := range lines {
		amounts[i] = taxedAmount{lines[i].LineNetTotal(), lines[i].Price.TaxRate}
	}
	net, discount, tax := linesTotals(amounts, promo)
	var shippingNet, shippingTax shared.Money
	if courier, ok := delivery.V.(ordering.Courier); ok {
		shippingNet = courier.ShippingFeeNet.Rounded()
		shippingTax = courier.ShippingTaxRate.TaxOnNet(courier.ShippingFeeNet)
	}
	tax = tax.Add(shippingTax).Rounded()
	return ordering.OrderTotals{
		LinesNetTotal:    net,
		ShippingNet:      shippingNet,
		TaxTotal:         tax,
		GrandTotalGross:  net.Sub(discount).Add(shippingNet).Add(tax).Rounded(),
		Currency:         lines[0].Price.Currency,
		PromoDiscountNet: discount,
	}
}
