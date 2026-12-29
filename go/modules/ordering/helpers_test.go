package ordering_test

import (
	"context"
	"strings"
	"testing"

	"mpbuilder/modules/ordering"
	"mpbuilder/modules/ordering/memory"
	"mpbuilder/shared"
	"mpbuilder/testkit"
)

type bench struct {
	ordering.Services
	t     *testing.T
	ctx   context.Context
	clock *shared.ManualClock
	bus   *shared.EventBus
}

func newBench(t *testing.T) bench {
	bus := shared.NewEventBus()
	ctx, clock := shared.WithManualClock(t.Context(), shared.MustInstant("2026-03-10T10:00:00Z"))
	return bench{memory.New(bus, ordering.InitialData{
		PickupLocations: []ordering.ShopPickupLocation{
			{Id: "shop-prague", Name: shared.Localized("Prague HQ", "Praha HQ"), Address: shared.LocalizedEn("Wenceslas Sq 1"), IsActive: true},
			{Id: "shop-closed", Name: shared.LocalizedEn("Closed"), Address: shared.LocalizedEn("Nowhere")},
		},
		CourierOptions: map[shared.Currency][]ordering.CourierServiceOption{shared.CZK: {
			{
				Id: "courier-standard", Name: shared.LocalizedEn("Standard"), EstimatedDelivery: shared.LocalizedEn("2-3 days"),
				FeeNet: shared.MoneyInt(100), Currency: shared.CZK, TaxRate: shared.TaxCzStandard, IsActive: true,
				FreeShippingThresholdNet: shared.Ptr(shared.MoneyInt(5000)), MaxWeightGrams: shared.Ptr(shared.Dec(20000)),
			},
			{Id: "courier-off", Name: shared.LocalizedEn("Off"), EstimatedDelivery: shared.LocalizedEn("never"), Currency: shared.CZK},
		}},
		BankAccounts: map[shared.Currency]ordering.BankAccountConfig{
			shared.EUR: {Iban: "DE89370400440532013000", AccountHolder: "PrintShop GmbH"},
		},
	}), t, ctx, clock, bus}
}

// ok unwraps the result of a call that must succeed.
func ok[T any](t *testing.T) func(T, error) T {
	return func(v T, err error) T {
		t.Helper()
		if err != nil {
			t.Fatal(err)
		}
		return v
	}
}

func (b bench) cart(v *ordering.CartView, err error) *ordering.CartView {
	b.t.Helper()
	return ok[*ordering.CartView](b.t)(v, err)
}

func (b bench) order(v *ordering.OrderView, err error) *ordering.OrderView {
	b.t.Helper()
	return ok[*ordering.OrderView](b.t)(v, err)
}

// refused checks the error of a call; its result is ignored.
func refused[T any](t *testing.T, want error) func(T, error) {
	return func(_ T, err error) {
		t.Helper()
		if err != want {
			t.Errorf("want %v, got %v", want, err)
		}
	}
}

func sampleProduct() ordering.ProductSnapshot {
	cmyk := ordering.SideInkSnapshot{Process: ordering.InkProcess{V: ordering.InkCMYK{}}}
	return ordering.ProductSnapshot{
		CategoryId:     "business-cards",
		CategoryName:   shared.Localized("Business Cards", "Vizitky"),
		CatalogVersion: "2026.1",
		Components: []ordering.ComponentSnapshot{{
			Key:          shared.ComponentMain,
			MaterialId:   "art-350",
			MaterialName: shared.LocalizedEn("Art 350g"),
			Ink:          &ordering.InkSnapshot{Front: cmyk, Back: cmyk},
			FlatSize:     shared.Dim(90, 50),
			FinishedSize: shared.Dim(90, 50),
			SheetsUsed:   25,
		}},
		Specs: ordering.ProductSpecSnapshot{
			Dimensions:     ordering.Dimensions{V: ordering.Flat2D{Size: shared.Dim(90, 50)}},
			Bleed:          shared.UncheckedNonNegativeMm(shared.Dec(3)),
			DeliveryFormat: ordering.DeliveryFormat{V: ordering.CutSingles{}},
		},
	}
}

func cartLine(id ordering.OrderLineId, currency shared.Currency, net string) ordering.CartLine {
	amount := shared.MoneyOf(net)
	return ordering.CartLine{
		LineId:       id,
		Product:      sampleProduct(),
		RunQuantity:  500,
		VersionCount: 1,
		Speed:        shared.SpeedStandard,
		Price: ordering.LinePriceSnapshot{
			QuoteId: "q", PricelistId: "czk-2026", PricelistVersion: "2026.1", Currency: currency, NetAmount: amount,
			TaxRate: shared.TaxCzStandard, TaxAmount: shared.TaxCzStandard.TaxOnNet(amount), GrossAmount: shared.TaxCzStandard.NetToGross(amount),
		},
		Copies: 1,
	}
}

func withArtwork(l ordering.CartLine, id shared.ArtworkId) ordering.CartLine {
	l.ArtworkIds = map[shared.ComponentKey]shared.ArtworkId{shared.ComponentMain: id}
	return l
}

func placeCmd(id shared.OrderId, method ordering.PaymentMethod, lines ...ordering.CartLine) ordering.PlaceOrderCmd {
	cmd := ordering.PlaceOrderCmd{
		OrderId:     id,
		OrderNumber: ordering.OrderNumber("ORD-" + id),
		Customer: ordering.OrderCustomerSnapshot{
			CustomerId: shared.Ptr(shared.CustomerId("cust-1")), Segment: shared.SegmentBusiness, FullName: "Petra Svobodová",
			Email: "petra@agency.cz", CompanyName: shared.Ptr(shared.NonEmptyString("Agency s.r.o.")), Language: shared.Cs,
		},
		BillingAddress: shared.Address{Street: "Karlova 12", City: "Praha", PostalCode: "11000", CountryCode: "CZ"},
		Delivery:       ordering.DeliverySelection{V: ordering.ShopPickup{LocationId: "shop-prague"}},
		PaymentMethod:  method,
	}
	for _, l := range lines {
		cmd.Lines = append(cmd.Lines, l.ToOrderLine())
	}
	return cmd
}

// recorded tells the prices of the Scala scenarios from those of the generated samples, whose amounts are arbitrary.
func recorded(p ordering.LinePriceSnapshot) bool {
	return strings.HasPrefix(string(p.QuoteId), "q-")
}

func money(t *testing.T, what, want string, got shared.Money) {
	t.Helper()
	if got.String() != want {
		t.Errorf("%s: want %s, got %s", what, want, got)
	}
}

func lineIds(lines []ordering.CartLine) (ids []ordering.OrderLineId) {
	for _, l := range lines {
		ids = append(ids, l.LineId)
	}
	return ids
}

func orderIds(orders []*ordering.OrderView) (ids []shared.OrderId) {
	for _, o := range orders {
		ids = append(ids, o.Id)
	}
	return ids
}

var equal = testkit.Equal
