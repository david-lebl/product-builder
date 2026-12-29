package core

import (
	"testing"

	"mpbuilder/modules/catalog"
	"mpbuilder/shared"
	"mpbuilder/testkit"
)

func nonNegative(n int64) shared.NonNegativeMm { return shared.UncheckedNonNegativeMm(shared.Dec(n)) }

func sheet(id shared.StockFormatId, size shared.Dimension2D) catalog.MediaFormat {
	return catalog.MediaFormat{V: catalog.SheetStock{
		FormatId: id, SheetSize: size, DefaultBleed: nonNegative(3), DefaultGutter: nonNegative(2),
	}}
}

func roll(id shared.StockFormatId, printable int64) catalog.MediaFormat {
	return catalog.MediaFormat{V: catalog.RollStock{
		FormatId: id, RollWidth: shared.Mm(printable + 20), PrintableWidth: shared.Mm(printable),
	}}
}

func imposed(t *testing.T, flat shared.Dimension2D, units int, bleed *shared.NonNegativeMm, formats ...catalog.MediaFormat) catalog.ImpositionResultCase {
	t.Helper()
	result, ok := impose(formats, flat, flat.AreaSqM(), units, bleed)
	if !ok {
		t.Fatalf("%v does not fit", flat)
	}
	return result
}

func TestSheetImposition(t *testing.T) {
	sra3 := sheet("sra3", shared.SizeSRA3)
	card := imposed(t, shared.Dim(85, 55), 500, nil, sra3).(catalog.SheetImposition)
	if card.PiecesPerSheet != 21 || card.SheetsNeeded != 24 || card.GuillotineCutsPerSheet != 20 || card.WasteRatio.String() != "0.3182" {
		t.Errorf("%+v", card)
	}
	if n := imposed(t, shared.Dim(85, 55), 500, shared.Ptr(nonNegative(0)), sra3).(catalog.SheetImposition).PiecesPerSheet; n != 25 {
		t.Errorf("%d pieces without bleed", n)
	}
	// Fewest sheets win, then the least waste, then the first format.
	best := imposed(t, shared.SizeA4, 100, nil, sra3, sheet("b2", shared.SizeB2), sheet("b2-again", shared.SizeB2)).(catalog.SheetImposition)
	if best.StockFormatId != "b2" {
		t.Error(best.StockFormatId)
	}
	best = imposed(t, shared.SizeA4, 1, nil, sheet("b2", shared.SizeB2), sra3).(catalog.SheetImposition)
	if best.StockFormatId != "sra3" {
		t.Error(best.StockFormatId)
	}
	if _, ok := impose([]catalog.MediaFormat{sra3, roll("roll", 1350)}, shared.Dim(500, 700), shared.SquareMeters{}, 1, nil); ok {
		t.Error("a material with sheets is not cut from its roll")
	}
}

func TestRollImposition(t *testing.T) {
	banner := imposed(t, shared.Dim(850, 2000), 2, nil, roll("roll", 1350)).(catalog.RollImposition)
	testkit.Equal(t, catalog.RollImposition{
		StockFormatId: "roll", RollWidth: shared.Mm(1370), PiecesAcrossRoll: 1, LinearMetersUsed: shared.Dec(4),
		TotalAreaSqM: shared.UncheckedSquareMeters(shared.MustDec("3.4")),
	}, banner)
	if banner.LinearMetersUsed.String() != "4.000" {
		t.Error(banner.LinearMetersUsed)
	}
	// 4 across along the 300 mm side need 25 rows of 500 mm; 2 across along the other need 50 rows of 300 mm.
	rotated := imposed(t, shared.Dim(500, 300), 100, nil, roll("roll", 1350)).(catalog.RollImposition)
	if rotated.PiecesAcrossRoll != 4 || rotated.LinearMetersUsed.String() != "12.500" {
		t.Errorf("%+v", rotated)
	}
	if _, ok := impose([]catalog.MediaFormat{roll("roll", 1350)}, shared.Dim(1400, 1400), shared.SquareMeters{}, 1, nil); ok {
		t.Error("wider than the roll")
	}
}

func TestRollChoiceUsesTheLeastMaterialLength(t *testing.T) {
	// 100 pieces of 500×300 mm: 2 across need 25 m, 4 across 12.5 m.
	narrow, wide, sameLength := roll("narrow", 700), roll("wide", 1350), roll("same", 1400)
	for _, c := range []struct {
		formats []catalog.MediaFormat
		want    shared.StockFormatId
	}{
		{[]catalog.MediaFormat{narrow, wide}, "wide"},
		{[]catalog.MediaFormat{wide, narrow}, "wide"},
		{[]catalog.MediaFormat{wide, sameLength}, "wide"}, // the first of equals
		{[]catalog.MediaFormat{sameLength, wide}, "same"},
		{[]catalog.MediaFormat{roll("too-narrow", 200), narrow}, "narrow"},
	} {
		got := imposed(t, shared.Dim(500, 300), 100, nil, c.formats...).(catalog.RollImposition)
		if got.StockFormatId != c.want {
			t.Errorf("want %s, got %+v", c.want, got)
		}
	}
}

func TestSheetsPerBody(t *testing.T) {
	for _, c := range []struct {
		binding catalog.BindingSpec
		want    int
	}{
		{catalog.BindingSpec{Method: catalog.SaddleStitch, TotalPages: 64}, 15},
		{catalog.BindingSpec{Method: catalog.SaddleStitch, TotalPages: 64, SelfCover: true}, 16},
		{catalog.BindingSpec{Method: catalog.PerfectBinding, TotalPages: 101}, 49},
		{catalog.BindingSpec{Method: catalog.WireOBinding, TotalPages: 100}, 49},
		{catalog.BindingSpec{Method: catalog.CaseBinding, TotalPages: 2}, 1},
	} {
		if got := sheetsPerBody(c.binding); got != c.want {
			t.Errorf("%+v: got %d, want %d", c.binding, got, c.want)
		}
	}
}

func TestWeightIsUnknownWithoutADensity(t *testing.T) {
	known := catalog.ConfiguredComponent{
		Key:      shared.ComponentStand,
		Material: catalog.Material{Weight: catalog.MaterialWeight{V: catalog.UnitWeight{Grams: shared.UncheckedGrams(shared.Dec(5))}}},
		Geometry: catalog.ComponentGeometry{UnitsPerProduct: 1},
	}
	unknown := known
	unknown.Material.Weight.V = catalog.Thickness{ThicknessMm: shared.Mm(3)}
	if w := weigh([]catalog.ConfiguredComponent{known}, 3); w == nil || w.TotalWeight.String() != "15.00" {
		t.Error(w)
	}
	if w := weigh([]catalog.ConfiguredComponent{known, unknown}, 3); w != nil {
		t.Error(w)
	}
}

func TestBumpVersion(t *testing.T) {
	for from, want := range map[shared.Version]shared.Version{
		"2026.1": "2026.2", "1.2.9": "1.2.10", "7": "8", "x": "x.1", "2026.beta": "2026.beta.1", "2026.": "2026..1",
	} {
		if got := bumpVersion(from); got != want {
			t.Errorf("%s: got %s, want %s", from, got, want)
		}
	}
}

// The keys of the seeded catalog's categories as Scala iterates them.
func TestHashOrder(t *testing.T) {
	want := []shared.CategoryId{
		"cat-tshirts", "cat-cups", "cat-stickers", "cat-roll-ups", "cat-brochures", "cat-free", "cat-pin-badges",
		"cat-calendars", "cat-banners", "cat-booklets", "cat-eco-bags", "cat-packaging", "cat-business-cards",
		"cat-postcards", "cat-flyers",
	}
	testkit.Equal(t, want, shared.HashOrder(append([]shared.CategoryId(nil), want...)))
}
