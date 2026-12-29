package ordering_test

import (
	"encoding/json/v2"
	"fmt"
	"sync"
	"testing"

	"mpbuilder/modules/ordering"
	"mpbuilder/shared"
	"mpbuilder/testkit"
)

var guest, customer = shared.GuestShopper("guest-1"), shared.CustomerShopper("cust-1")

func TestCartTotals(t *testing.T) {
	b := newBench(t)
	line := cartLine("l1", shared.CZK, "1000")
	line.WeightGrams = shared.Ptr(shared.Dec(500))
	first := b.cart(b.Carts.AddLine(b.ctx, guest, line))
	money(t, "one copy", "1000.00", first.NetTotal)
	equal(t, shared.CZK, first.Currency)

	b.cart(b.Carts.UpdateLineCopies(b.ctx, guest, "l1", 2))
	v := b.cart(b.Carts.ApplyPromo(b.ctx, guest, ordering.AppliedPromoSnapshot{CodeId: "p", Code: "SAVE10", DiscountNet: shared.MoneyInt(200)}))
	money(t, "lines", "2000.00", v.LinesNetTotal)
	money(t, "discount", "200.00", v.PromoDiscountNet)
	money(t, "net", "1800.00", v.NetTotal)
	money(t, "tax", "378.00", v.TaxTotal)
	money(t, "gross", "2178.00", v.GrossTotal)
	equal(t, shared.Ptr(shared.Dec(1000)), v.TotalWeightGrams)

	b.cart(b.Carts.AddLine(b.ctx, guest, cartLine("l2", shared.CZK, "1")))
	v = b.cart(b.Carts.RemovePromo(b.ctx, guest))
	if v.AppliedPromo != nil || v.TotalWeightGrams != nil {
		t.Errorf("promo %v, weight %v", v.AppliedPromo, v.TotalWeightGrams)
	}
	money(t, "without promo", "2001.00", v.NetTotal)
}

func TestMixedTaxRatesShareTheDiscount(t *testing.T) {
	b := newBench(t)
	standard, reduced := cartLine("l1", shared.CZK, "100.05"), cartLine("l2", shared.CZK, "33.33")
	reduced.Price.TaxRate = shared.TaxCzReduced
	b.cart(b.Carts.AddLine(b.ctx, guest, standard))
	v := b.cart(b.Carts.AddLine(b.ctx, guest, reduced))
	money(t, "tax", "25.01", v.TaxTotal) // 21.01 + 4.00

	v = b.cart(b.Carts.ApplyPromo(b.ctx, guest, ordering.AppliedPromoSnapshot{CodeId: "p", Code: "P", DiscountNet: shared.MoneyOf("33.335")}))
	// 100.04 of 133.38 is left: 75.04 at 21 % and 25.00 at 12 %.
	money(t, "discount", "33.34", v.PromoDiscountNet)
	money(t, "tax", "18.76", v.TaxTotal)
	money(t, "gross", "118.80", v.GrossTotal)
}

func TestTaxRounding(t *testing.T) {
	for _, c := range []struct {
		name, first, second, discount string
		secondRate                    shared.TaxRate
		tax                           string
	}{
		{"one rate: tax of the total, not 0.21 per line", "1.02", "1.02", "0", shared.TaxCzStandard, "0.43"},
		{"several rates: the share of a line is rounded before its tax", "1.02", "3.33", "1", shared.TaxCzReduced, "0.48"},
	} {
		b := newBench(t)
		second := cartLine("l2", shared.CZK, c.second)
		second.Price.TaxRate = c.secondRate
		b.cart(b.Carts.AddLine(b.ctx, guest, cartLine("l1", shared.CZK, c.first)))
		b.cart(b.Carts.AddLine(b.ctx, guest, second))
		v := b.cart(b.Carts.ApplyPromo(b.ctx, guest, ordering.AppliedPromoSnapshot{CodeId: "p", Code: "P", DiscountNet: shared.MoneyOf(c.discount)}))
		money(t, c.name, c.tax, v.TaxTotal)
	}
}

func TestDiscountNeverExceedsTheCart(t *testing.T) {
	b := newBench(t)
	b.cart(b.Carts.AddLine(b.ctx, guest, cartLine("l1", shared.CZK, "10")))
	for discount, want := range map[string][3]string{"50": {"10.00", "0", "0.00"}, "-5": {"0.00", "2.10", "12.10"}} {
		v := b.cart(b.Carts.ApplyPromo(b.ctx, guest, ordering.AppliedPromoSnapshot{CodeId: "p", Code: "P", DiscountNet: shared.MoneyOf(discount)}))
		money(t, "discount", want[0], v.PromoDiscountNet)
		money(t, "tax", want[1], v.TaxTotal)
		money(t, "gross", want[2], v.GrossTotal)
	}
}

// The recorded carts are results of the Scala service, so the same lines must give the same amounts with the same scales.
func TestRecordedCartsAreReproduced(t *testing.T) {
	checked := 0
	for _, sample := range testkit.Samples(t, "ordering/CartView.json") {
		var want ordering.CartView
		if err := json.Unmarshal(sample, &want); err != nil {
			t.Fatal(err)
		}
		if len(want.Lines) == 0 || !recorded(want.Lines[0].Price) {
			continue // generated samples have arbitrary amounts
		}
		b := newBench(t)
		var got *ordering.CartView
		for _, l := range want.Lines {
			got = b.cart(b.Carts.AddLine(b.ctx, want.Owner, l))
		}
		if want.AppliedPromo != nil {
			got = b.cart(b.Carts.ApplyPromo(b.ctx, want.Owner, *want.AppliedPromo))
		}
		testkit.EqualJSON(t, "cart", sample, testkit.Encode(t, got))
		checked++
	}
	if checked < 5 {
		t.Errorf("only %d carts checked", checked)
	}
}

func TestCartLinesShareOneCurrencyAndNoArtwork(t *testing.T) {
	b := newBench(t)
	b.cart(b.Carts.AddLine(b.ctx, guest, withArtwork(cartLine("l1", shared.CZK, "10"), "art-1")))
	no := refused[*ordering.CartView]
	no(t, ordering.CurrencyMismatch{Expected: shared.CZK, Actual: shared.EUR})(b.Carts.AddLine(b.ctx, guest, cartLine("l2", shared.EUR, "10")))
	no(t, ordering.ArtworkAlreadyInCart{ArtworkId: "art-1"})(b.Carts.AddLine(b.ctx, guest, withArtwork(cartLine("l2", shared.CZK, "10"), "art-1")))
	equal(t, []ordering.OrderLineId{"l1"}, lineIds(b.cart(b.Carts.GetCart(b.ctx, guest)).Lines))
	b.cart(b.Carts.AddLine(b.ctx, customer, withArtwork(cartLine("l1", shared.EUR, "10"), "art-1"))) // another cart
}

func TestReplaceLineKeepsItsPositionAndTheCartRules(t *testing.T) {
	b := newBench(t)
	b.cart(b.Carts.AddLine(b.ctx, guest, cartLine("e1", shared.CZK, "100")))
	b.cart(b.Carts.AddLine(b.ctx, guest, withArtwork(cartLine("e2", shared.CZK, "100"), "art-e2")))
	b.cart(b.Carts.AddLine(b.ctx, guest, cartLine("e3", shared.CZK, "100")))
	replacement := cartLine("e1", shared.CZK, "250")
	replacement.Copies, replacement.ProductionNote = 3, shared.Ptr("  ")
	v := b.cart(b.Carts.ReplaceLine(b.ctx, guest, replacement))
	equal(t, []ordering.OrderLineId{"e1", "e2", "e3"}, lineIds(v.Lines))
	replacement.ProductionNote = nil
	equal(t, replacement, v.Lines[0])

	no := refused[*ordering.CartView]
	no(t, ordering.CartLineNotFound{LineId: "nope"})(b.Carts.ReplaceLine(b.ctx, guest, cartLine("nope", shared.CZK, "1")))
	no(t, ordering.ArtworkAlreadyInCart{ArtworkId: "art-e2"})(b.Carts.ReplaceLine(b.ctx, guest, withArtwork(cartLine("e1", shared.CZK, "1"), "art-e2")))
	no(t, ordering.CurrencyMismatch{Expected: shared.CZK, Actual: shared.EUR})(b.Carts.ReplaceLine(b.ctx, guest, cartLine("e1", shared.EUR, "1")))
	b.cart(b.Carts.ReplaceLine(b.ctx, guest, withArtwork(cartLine("e2", shared.CZK, "1"), "art-e2"))) // its own artwork

	b.cart(b.Carts.AddLine(b.ctx, customer, cartLine("only", shared.CZK, "1")))
	v = b.cart(b.Carts.ReplaceLine(b.ctx, customer, cartLine("only", shared.EUR, "1")))
	equal(t, shared.EUR, v.Currency) // the only line decides the currency
}

func TestCartExistsOnlyWhileItHasLines(t *testing.T) {
	b := newBench(t)
	absent := func() {
		t.Helper()
		if v := b.cart(b.Carts.GetCart(b.ctx, guest)); v != nil {
			t.Error("there is a cart")
		}
	}
	absent()
	no := refused[*ordering.CartView]
	no(t, ordering.CartLineNotFound{LineId: "l1"})(b.Carts.RemoveLine(b.ctx, guest, "l1"))
	no(t, ordering.CartLineNotFound{LineId: "l1"})(b.Carts.UpdateLineCopies(b.ctx, guest, "l1", 2))
	no(t, ordering.CartLineNotFound{LineId: "l1"})(b.Carts.ReplaceLine(b.ctx, guest, cartLine("l1", shared.CZK, "1")))
	no(t, ordering.EmptyCart{})(b.Carts.ApplyPromo(b.ctx, guest, ordering.AppliedPromoSnapshot{}))
	if v := b.cart(b.Carts.RemovePromo(b.ctx, guest)); v != nil {
		t.Error("removing a promo made a cart")
	}
	absent()

	b.cart(b.Carts.AddLine(b.ctx, guest, cartLine("l1", shared.CZK, "1")))
	b.cart(b.Carts.AddLine(b.ctx, guest, cartLine("l2", shared.CZK, "1")))
	no(t, ordering.CartLineNotFound{LineId: "l3"})(b.Carts.RemoveLine(b.ctx, guest, "l3"))
	equal(t, []ordering.OrderLineId{"l2"}, lineIds(b.cart(b.Carts.RemoveLine(b.ctx, guest, "l1")).Lines))
	if v := b.cart(b.Carts.RemoveLine(b.ctx, guest, "l2")); v != nil {
		t.Error("an empty cart is left")
	}
	absent()
	b.cart(b.Carts.AddLine(b.ctx, guest, cartLine("l1", shared.EUR, "1")))
	if err := b.Carts.ClearCart(b.ctx, guest); err != nil {
		t.Fatal(err)
	}
	absent()
}

func TestTransferCartMovesOrMerges(t *testing.T) {
	b := newBench(t)
	transfer := func(want ...ordering.OrderLineId) {
		t.Helper()
		equal(t, want, lineIds(ok[[]ordering.CartLine](t)(b.Carts.TransferCart(b.ctx, guest, customer))))
	}
	add := func(id ordering.OrderLineId, currency shared.Currency) {
		b.cart(b.Carts.AddLine(b.ctx, guest, cartLine(id, currency, "100")))
	}
	transfer()
	add("g1", shared.CZK)
	b.cart(b.Carts.ApplyPromo(b.ctx, guest, ordering.AppliedPromoSnapshot{CodeId: "p", Code: "P"}))
	transfer()
	moved := b.cart(b.Carts.GetCart(b.ctx, customer))
	equal(t, customer, moved.Owner)
	equal(t, []ordering.OrderLineId{"g1"}, lineIds(moved.Lines))
	if moved.AppliedPromo == nil {
		t.Error("the promo was lost")
	}
	if b.cart(b.Carts.GetCart(b.ctx, guest)) != nil {
		t.Error("the guest still has the cart")
	}

	add("g2", shared.CZK)
	add("g3", shared.CZK)
	transfer()
	merged := []ordering.OrderLineId{"g1", "g2", "g3"}
	equal(t, merged, lineIds(b.cart(b.Carts.GetCart(b.ctx, customer)).Lines))
	add("e1", shared.EUR)
	transfer("e1")
	equal(t, merged, lineIds(b.cart(b.Carts.GetCart(b.ctx, customer)).Lines))
	if b.cart(b.Carts.GetCart(b.ctx, guest)) != nil {
		t.Error("the guest still has a cart")
	}
}

func TestConcurrentAdditionsAllReachTheCart(t *testing.T) {
	b := newBench(t)
	var wg sync.WaitGroup
	for i := range 20 {
		wg.Go(func() {
			if _, err := b.Carts.AddLine(b.ctx, guest, cartLine(ordering.OrderLineId(fmt.Sprint(i)), shared.CZK, "1")); err != nil {
				t.Error(err)
			}
		})
	}
	wg.Wait()
	equal(t, 20, len(b.cart(b.Carts.GetCart(b.ctx, guest)).Lines))
}
