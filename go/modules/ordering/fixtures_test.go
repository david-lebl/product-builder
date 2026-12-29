package ordering_test

import (
	"encoding/json/v2"
	"os"
	"testing"

	"mpbuilder/modules/ordering"
	"mpbuilder/shared"
	"mpbuilder/testkit"
	"mpbuilder/wire"
)

func TestFixtures(t *testing.T) {
	testkit.RoundTrips(t, "ordering", map[string]testkit.Codec{
		"AppliedPromoSnapshot":               testkit.Of[ordering.AppliedPromoSnapshot](),
		"BankAccountConfig":                  testkit.Of[ordering.BankAccountConfig](),
		"CartLine":                           testkit.Of[ordering.CartLine](),
		"CartView":                           testkit.Of[ordering.CartView](),
		"ComponentSnapshot":                  testkit.Of[ordering.ComponentSnapshot](),
		"CourierServiceOption":               testkit.Of[ordering.CourierServiceOption](),
		"DeliveryOptionChoice":               testkit.Of[ordering.DeliveryOptionChoice](),
		"DeliveryOptionId":                   testkit.Of[ordering.DeliveryOptionId](),
		"DeliveryOptionQuote":                testkit.Of[ordering.DeliveryOptionQuote](),
		"DeliverySelection":                  testkit.Of[ordering.DeliverySelection](),
		"EditOrderLineCmd":                   testkit.Of[ordering.EditOrderLineCmd](),
		"FinishSnapshot.FoilColor":           testkit.Of[ordering.FoilColor](),
		"FinishSnapshot.Params":              testkit.Of[ordering.FinishParams](),
		"FinishSnapshot.Side":                testkit.Of[ordering.FinishSide](),
		"LinePriceSnapshot":                  testkit.Of[ordering.LinePriceSnapshot](),
		"OrderAccessKey":                     testkit.Of[ordering.OrderAccessKey](),
		"OrderActor":                         testkit.Of[ordering.OrderActor](),
		"OrderCustomerSnapshot":              testkit.Of[ordering.OrderCustomerSnapshot](),
		"OrderError":                         testkit.Of[wire.Sum[ordering.Error]](),
		"OrderFilter":                        testkit.Of[ordering.OrderFilter](),
		"OrderInternalNote":                  testkit.Of[ordering.OrderInternalNote](),
		"OrderLine":                          testkit.Of[ordering.OrderLine](),
		"OrderLineId":                        testkit.Of[ordering.OrderLineId](),
		"OrderNumber":                        testkit.Of[ordering.OrderNumber](),
		"OrderPriority":                      testkit.Of[ordering.OrderPriority](),
		"OrderStatus":                        testkit.Of[ordering.OrderStatus](),
		"OrderStatusEvent":                   testkit.Of[ordering.OrderStatusEvent](),
		"OrderStatusKind":                    testkit.Of[ordering.OrderStatusKind](),
		"OrderTotals":                        testkit.Of[ordering.OrderTotals](),
		"OrderView":                          testkit.Of[ordering.OrderView](),
		"PaymentInstructions":                testkit.Of[ordering.PaymentInstructions](),
		"PaymentMethod":                      testkit.Of[ordering.PaymentMethod](),
		"PaymentOption":                      testkit.Of[ordering.PaymentOption](),
		"PaymentRecord":                      testkit.Of[ordering.PaymentRecord](),
		"PaymentStatus":                      testkit.Of[ordering.PaymentStatus](),
		"PlaceOrderCmd":                      testkit.Of[ordering.PlaceOrderCmd](),
		"ProductSnapshot":                    testkit.Of[ordering.ProductSnapshot](),
		"ProductSpecSnapshot.BindingMethod":  testkit.Of[ordering.BindingMethod](),
		"ProductSpecSnapshot.DeliveryFormat": testkit.Of[ordering.DeliveryFormat](),
		"ProductSpecSnapshot.Dimensions":     testkit.Of[ordering.Dimensions](),
		"ProductSpecSnapshot.FoldType":       testkit.Of[ordering.FoldType](),
		"ProductSpecSnapshot.Orientation":    testkit.Of[ordering.Orientation](),
		"ShopPickupLocation":                 testkit.Of[ordering.ShopPickupLocation](),
		"SideInkSnapshot.Process":            testkit.Of[ordering.InkProcess](),
		"SideInkSnapshot.SpecialInk":         testkit.Of[ordering.SpecialInk](),
	})
}

func TestErrorMessages(t *testing.T) {
	testkit.Messages[ordering.Error](t, "ordering/OrderError.messages.json")
}

func roundTrip[T any](t *testing.T, name, in, want string) {
	t.Helper()
	v, err := wire.Decode[T]([]byte(in))
	if err != nil {
		t.Errorf("%s: %v", name, err)
		return
	}
	testkit.EqualJSON(t, name, []byte(want), testkit.Encode(t, v))
}

func demoFile(t *testing.T, name string) []byte {
	t.Helper()
	b, err := os.ReadFile("../../demodata/data/" + name)
	if err != nil {
		t.Fatal(err)
	}
	return b
}

func demo[T any](t *testing.T, name string) (v T) {
	t.Helper()
	if err := json.Unmarshal(demoFile(t, name), &v); err != nil {
		t.Fatal(err)
	}
	return v
}

func demoData(t *testing.T) ordering.InitialData {
	return ordering.InitialData{
		PickupLocations: demo[[]ordering.ShopPickupLocation](t, "pickup-locations.json"),
		CourierOptions:  demo[map[shared.Currency][]ordering.CourierServiceOption](t, "couriers-by-currency.json"),
		BankAccounts:    demo[map[shared.Currency]ordering.BankAccountConfig](t, "bank-accounts.json"),
		Orders:          demo[[]ordering.OrderRecord](t, "orders.json"),
	}
}

func TestDemoDataRoundTrips(t *testing.T) {
	check := func(name string, roundTrip func(t *testing.T, name, in, want string)) {
		b := string(demoFile(t, name))
		roundTrip(t, name, b, b)
	}
	check("orders.json", roundTrip[[]ordering.OrderRecord])
	check("pickup-locations.json", roundTrip[[]ordering.ShopPickupLocation])
	check("couriers-by-currency.json", roundTrip[map[shared.Currency][]ordering.CourierServiceOption])
	check("bank-accounts.json", roundTrip[map[shared.Currency]ordering.BankAccountConfig])
}

func TestMissingFieldsTakeTheirDefaults(t *testing.T) {
	roundTrip[ordering.ShopPickupLocation](t, "location", `{"id":"p","name":{"En":"P"},"address":{"En":"A"}}`,
		`{"id":"p","name":{"En":"P"},"address":{"En":"A"},"isActive":true}`)
	roundTrip[ordering.CourierServiceOption](t, "courier",
		`{"id":"c","name":{"En":"C"},"estimatedDelivery":{"En":"D"},"feeNet":"1","currency":"CZK","taxRate":"21"}`,
		`{"id":"c","name":{"En":"C"},"estimatedDelivery":{"En":"D"},"feeNet":"1","currency":"CZK","taxRate":"21","isActive":true}`)
	roundTrip[ordering.OrderCustomerSnapshot](t, "customer", `{"segment":"Individual","fullName":"A","email":"a@b.cz"}`,
		`{"segment":"Individual","fullName":"A","email":"a@b.cz","language":"Cs"}`)
	roundTrip[ordering.SideInkSnapshot](t, "ink", `{"process":{"CMYK":{}},"specialInks":["White","White"]}`,
		`{"process":{"CMYK":{}},"spotColors":0,"specialInks":["White"]}`)
	line := func(rest string) string {
		return `{"lineId":"l","runQuantity":1,"versionCount":1,"speed":"Economy",
		  "price":{"quoteId":"q","pricelistId":"p","pricelistVersion":"1","currency":"CZK","netAmount":"1","taxRate":"0","taxAmount":"0","grossAmount":"1"},
		  "product":{"categoryId":"c","categoryName":{"En":"C"},"catalogVersion":"1","specs":{"dimensions":{"Circular":{"diameter":"5"}},
		    "bleed":"0","deliveryFormat":{"CutSingles":{}}},
		    "components":[{"key":"main","materialId":"m","materialName":{"En":"M"},"finishes":[],"sheetsUsed":1,
		      "flatSize":{"width":"5","height":"5"},"finishedSize":{"width":"5","height":"5"}}]}` + rest + `}`
	}
	roundTrip[ordering.CartLine](t, "cart line", line(""), line(`,"artworkIds":{},"copies":1`))
	roundTrip[ordering.OrderLine](t, "order line", line(""), line(`,"artworkIds":{},"copies":1`))
}

func TestSpecNoteDistinguishesKeepingFromClearing(t *testing.T) {
	for in, want := range map[string]*ordering.NoteEdit{
		`{"orderId":"o","lineId":"l"}`:                                   nil,
		`{"orderId":"o","lineId":"l","specNote":{"None":{}}}`:            wire.OptOf[ordering.NoteEditCase](ordering.ClearNote{}),
		`{"orderId":"o","lineId":"l","specNote":{"Some":{"value":"x"}}}`: wire.OptOf[ordering.NoteEditCase](ordering.SetNote{Value: "x"}),
	} {
		cmd, err := wire.Decode[ordering.EditOrderLineCmd]([]byte(in))
		if err != nil {
			t.Fatal(err)
		}
		testkit.Equal(t, want, cmd.SpecNote)
		testkit.EqualJSON(t, "command", []byte(in), testkit.Encode(t, cmd))
	}
}

func TestMalformedValuesAreRefused(t *testing.T) {
	refused := func(what string, err error) {
		if err == nil {
			t.Errorf("%s was accepted", what)
		}
	}
	_, err := wire.Decode[ordering.OrderStatus]([]byte(`"Accepted"`))
	refused("a bare status", err)
	_, err = wire.Decode[ordering.OrderLineId]([]byte(`" "`))
	refused("a blank line id", err)
	for _, key := range []string{`"too-short"`, `"has spaces in it okay?"`} {
		_, err = wire.Decode[ordering.OrderAccessKey]([]byte(key))
		refused("access key "+key, err)
	}
	_, err = wire.Decode[ordering.EditOrderLineCmd]([]byte(`{"orderId":"o","lineId":"l","runQuantity":0}`))
	refused("quantity 0", err)
}
