package ordering_test

import (
	"testing"

	"mpbuilder/modules/ordering"
	"mpbuilder/shared"
)

func delivery(subtotal string, grams int64, freePromo bool) ordering.DeliveryQuery {
	return ordering.DeliveryQuery{
		Currency: shared.CZK, ItemsNetSubtotal: shared.MoneyOf(subtotal), TotalWeightGrams: shared.Ptr(shared.Dec(grams)), FreeDeliveryPromo: freePromo,
	}
}

func TestDeliveryOptions(t *testing.T) {
	b := newBench(t)
	options := func(q ordering.DeliveryQuery) []ordering.DeliveryOptionQuote {
		return ok[[]ordering.DeliveryOptionQuote](t)(b.CheckoutOptions.AvailableDeliveryOptions(b.ctx, q))
	}
	all := options(delivery("4999.99", 20000, false))
	if len(all) != 2 || all[0].Id != "shop-prague" || !all[0].IsPickup || all[1].Id != "courier-standard" || all[1].IsPickup {
		t.Fatalf("inactive options or the wrong order: %v", all)
	}
	equal(t, shared.LocalizedEn("Wenceslas Sq 1"), all[0].Description)
	money(t, "pickup", "0", all[0].FeeGross)
	money(t, "net", "100.00", all[1].FeeNet)
	money(t, "gross", "121.00", all[1].FeeGross)
	if !all[1].Available || all[1].FreeShippingApplied {
		t.Errorf("%+v", all[1])
	}
	for name, q := range map[string]ordering.DeliveryQuery{"threshold": delivery("5000", 1, false), "promo": delivery("1", 1, true)} {
		courier := options(q)[1]
		money(t, name, "0", courier.FeeNet)
		money(t, name, "0.00", courier.FeeGross)
		if !courier.FreeShippingApplied {
			t.Errorf("%s: not marked as free", name)
		}
	}
	q := delivery("1", 1, false)
	q.Currency = shared.EUR
	if quotes := options(q); len(quotes) != 1 || quotes[0].Currency != shared.EUR {
		t.Errorf("couriers of another currency: %v", quotes)
	}
	q = delivery("1", 1, false)
	q.TotalWeightGrams = nil
	if !options(q)[1].Available {
		t.Error("an unknown weight is refused")
	}
}

func TestResolveDelivery(t *testing.T) {
	b := newBench(t)
	address := shared.Address{Street: "Karlova 12", City: "Praha", PostalCode: "11000", CountryCode: "CZ"}
	courier := func(id ordering.DeliveryOptionId) ordering.DeliveryOptionChoice {
		return ordering.DeliveryOptionChoice{V: ordering.ChosenCourier{ServiceId: id, ShippingAddress: address}}
	}
	pickup := func(id ordering.DeliveryOptionId) ordering.DeliveryOptionChoice {
		return ordering.DeliveryOptionChoice{V: ordering.ChosenPickup{LocationId: id}}
	}
	q := delivery("1000", 500, false)
	resolved := ok[ordering.DeliverySelection](t)
	equal(t, ordering.DeliverySelection{V: ordering.ShopPickup{LocationId: "shop-prague"}}, resolved(b.CheckoutOptions.ResolveDelivery(b.ctx, pickup("shop-prague"), q)))
	equal(t, ordering.DeliverySelection{V: ordering.Courier{
		ServiceId: "courier-standard", ShippingAddress: address, ShippingFeeNet: shared.MoneyInt(100), ShippingTaxRate: shared.TaxCzStandard,
	}}, resolved(b.CheckoutOptions.ResolveDelivery(b.ctx, courier("courier-standard"), q)))

	for _, choice := range []ordering.DeliveryOptionChoice{
		pickup("shop-closed"), pickup("courier-standard"), courier("courier-off"), courier("shop-prague"), courier("nope"),
	} {
		_, err := b.CheckoutOptions.ResolveDelivery(b.ctx, choice, q)
		if _, isNotFound := err.(ordering.DeliveryOptionNotFound); !isNotFound {
			t.Errorf("%v: %v", choice, err)
		}
	}
	heavy := delivery("1000", 1, false)
	heavy.TotalWeightGrams = shared.Ptr(shared.MustDec("20000.10"))
	refused[ordering.DeliverySelection](t, ordering.DeliveryOptionUnavailable{
		OptionId: "courier-standard", Reason: "Shipment weight (20001 g) exceeds courier limit (20000 g)",
	})(b.CheckoutOptions.ResolveDelivery(b.ctx, courier("courier-standard"), heavy))
}

func TestPaymentOptions(t *testing.T) {
	b := newBench(t)
	equal(t, []ordering.PaymentOption{
		{Method: ordering.PayByBankTransferQR, Available: true},
		{Method: ordering.PayByCard, UnavailableReason: shared.Ptr("Online card payment coming soon")},
		{Method: ordering.PayByInvoiceOnAccount, UnavailableReason: shared.Ptr("Available only for approved corporate accounts with NetInvoice terms")},
	}, b.CheckoutOptions.AvailablePaymentOptions(false, false))
	equal(t, []ordering.PaymentOption{
		{Method: ordering.PayByBankTransferQR, Available: true},
		{Method: ordering.PayByCard, Available: true},
		{Method: ordering.PayByInvoiceOnAccount, Available: true},
	}, b.CheckoutOptions.AvailablePaymentOptions(true, true))
}

func TestPaymentInstructions(t *testing.T) {
	b := newBench(t)
	generate := func(number ordering.OrderNumber, method ordering.PaymentMethod, currency shared.Currency, dueDays *int) ordering.PaymentInstructionsCase {
		return ok[ordering.PaymentInstructions](t)(b.CheckoutOptions.GeneratePaymentInstructions(
			b.ctx, number, method, shared.MoneyOf("1331.005"), currency, dueDays)).V
	}
	equal(t, ordering.PaymentInstructionsCase(ordering.BankTransferQR{
		Iban: "CZ6508000000192000145399", Bic: shared.Ptr(shared.NonEmptyString("GIBACZPX")), AccountHolder: "PrintShop s.r.o.",
		VariableSymbol: "20260042", Amount: shared.MoneyOf("1331.01"), Currency: shared.CZK,
		QrPayload: "SPD*1.0*ACC:CZ6508000000192000145399*AM:1331.01*CC:CZK*X-VS:20260042*MSG:Order ORD-2026-0042",
	}), generate("ORD-2026-0042", ordering.PayByBankTransferQR, shared.CZK, nil))

	configured := generate("ORD-2026-1234567", ordering.PayByBankTransferQR, shared.EUR, nil).(ordering.BankTransferQR)
	equal(t, shared.NonEmptyString("DE89370400440532013000"), configured.Iban)
	equal(t, shared.NonEmptyString("0261234567"), configured.VariableSymbol)
	equal(t, shared.NonEmptyString("0"), generate("ORD", ordering.PayByBankTransferQR, shared.EUR, nil).(ordering.BankTransferQR).VariableSymbol)

	equal(t, ordering.PaymentInstructionsCase(ordering.CardPending{Message: "Redirect to card payment gateway"}), generate("1", ordering.PayByCard, shared.CZK, nil))
	equal(t, ordering.PaymentInstructionsCase(ordering.InvoiceScheduled{DueDays: 14, InvoiceReference: "ORD-1"}), generate("ORD-1", ordering.PayByInvoiceOnAccount, shared.CZK, nil))
	equal(t, ordering.PaymentInstructionsCase(ordering.InvoiceScheduled{DueDays: 30, InvoiceReference: "ORD-1"}), generate("ORD-1", ordering.PayByInvoiceOnAccount, shared.CZK, shared.Ptr(30)))
}
