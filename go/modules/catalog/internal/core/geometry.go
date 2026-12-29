package core

import (
	"math"
	"mpbuilder/modules/catalog"
	"mpbuilder/shared"
)

// Geometry, imposition and weight are computed once here; pricing and manufacturing use the results.

func resolveGeometry(key shared.ComponentKey, material *catalog.Material, printable bool, specs *catalog.ProductSpecs) (catalog.ComponentGeometry, catalog.Error) {
	flat := flatSize(key, printable, specs)
	units := 1
	if printable && key == shared.ComponentBody && specs.Binding != nil {
		units = sheetsPerBody(*specs.Binding)
	}
	total := units * int(specs.Quantity)
	area := flat.AreaSqM()
	imposition, ok := impose(material.StockFormats, flat, area, total, specs.Bleed)
	if !ok {
		return catalog.ComponentGeometry{}, catalog.FlatSizeExceedsAllStockFormats{Key: key, MaterialId: material.Id, FlatSize: flat}
	}
	return catalog.ComponentGeometry{
		FinishedSize:      specs.Dimensions.V.FinishedBoundingBox(),
		FlatSize:          flat,
		UnitsPerProduct:   units,
		TotalFlatUnits:    total,
		AreaPerUnitSqM:    area,
		PerimeterPerUnitM: flat.PerimeterMeters(),
		Imposition:        catalog.ImpositionResult{V: imposition},
	}, nil
}

// flatSize unfolds a component to the size it is printed at: folded products along their panels, saddle-stitched cover
// and body sheets to a two-page spread. Unprinted hardware keeps its size.
func flatSize(key shared.ComponentKey, printable bool, specs *catalog.ProductSpecs) shared.Dimension2D {
	finished := specs.Dimensions.V.FinishedBoundingBox()
	if !printable {
		return finished
	}
	if fold, ok := catalog.FoldOf(specs.Dimensions); ok {
		columns, rows := fold.PanelLayout()
		return shared.Dimension2D{Width: finished.Width.TimesInt(columns), Height: finished.Height.TimesInt(rows)}
	}
	stitched := specs.Binding != nil && specs.Binding.Method == catalog.SaddleStitch
	if stitched && (key == shared.ComponentCover || key == shared.ComponentBody) {
		return shared.Dimension2D{Width: finished.Width.TimesInt(2), Height: finished.Height}
	}
	return finished
}

// sheetsPerBody is the number of body sheets in one bound product. A separate cover takes its pages out of the total.
func sheetsPerBody(binding catalog.BindingSpec) int {
	coverPages, pagesPerSheet := 4, 2
	switch binding.Method {
	case catalog.SaddleStitch:
		pagesPerSheet = 4
	case catalog.SpiralBinding, catalog.WireOBinding:
		coverPages = 2
	}
	if binding.SelfCover {
		coverPages = 0
	}
	return max(1, ceilDiv(max(0, binding.TotalPages-coverPages), pagesPerSheet))
}

func ceilDiv(a, b int) int { return (a + b - 1) / b }

// impose chooses the best stock: sheets if the material has any, else rolls, else discrete blanks. It reports false
// when the flat size fits none of them.
func impose(formats []catalog.MediaFormat, flat shared.Dimension2D, area shared.SquareMeters, units int, bleed *shared.NonNegativeMm) (catalog.ImpositionResultCase, bool) {
	var (
		hasSheets, hasRolls bool
		bestSheet           *catalog.SheetImposition
		bestRoll            *catalog.RollImposition
	)
	for _, format := range formats {
		switch f := format.V.(type) {
		case catalog.SheetStock:
			hasSheets = true
			s, ok := imposeOnSheet(f, flat, area, units, bleed)
			if ok && (bestSheet == nil || betterSheet(s, *bestSheet)) {
				bestSheet = &s
			}
		case catalog.RollStock:
			hasRolls = true
			r, ok := imposeOnRoll(f, flat, area, units)
			if ok && (bestRoll == nil || r.LinearMetersUsed.Less(bestRoll.LinearMetersUsed)) {
				bestRoll = &r
			}
		}
	}
	switch {
	case bestSheet != nil:
		return *bestSheet, true
	case hasSheets:
		return nil, false
	case bestRoll != nil:
		return *bestRoll, true
	case hasRolls:
		return nil, false
	default:
		return catalog.DiscreteUnit{TotalUnits: units}, true
	}
}

func betterSheet(a, b catalog.SheetImposition) bool {
	if a.SheetsNeeded != b.SheetsNeeded {
		return a.SheetsNeeded < b.SheetsNeeded
	}
	return a.WasteRatio.Less(b.WasteRatio)
}

func imposeOnSheet(stock catalog.SheetStock, flat shared.Dimension2D, area shared.SquareMeters, units int, bleed *shared.NonNegativeMm) (catalog.SheetImposition, bool) {
	if bleed == nil {
		bleed = &stock.DefaultBleed
	}
	pieces := piecesPerSheet(stock.SheetSize, flat, *bleed, stock.DefaultGutter)
	if pieces == 0 {
		return catalog.SheetImposition{}, false
	}
	used := area.TimesInt(pieces).Value().Div(stock.SheetSize.AreaSqM().Value())
	return catalog.SheetImposition{
		StockFormatId:          stock.FormatId,
		SheetSize:              stock.SheetSize,
		PiecesPerSheet:         pieces,
		SheetsNeeded:           ceilDiv(units, pieces),
		GuillotineCutsPerSheet: pieces - 1,
		WasteRatio:             shared.One.Sub(used).Max(shared.Zero).Round(4),
	}, true
}

// piecesPerSheet nests the item with its bleed in a grid, in whichever orientation fits more.
func piecesPerSheet(sheet, item shared.Dimension2D, bleed, gutter shared.NonNegativeMm) int {
	g := gutter.Value()
	margin := bleed.TimesInt(2).Value().Add(g)
	sheetWidth, sheetHeight := sheet.Width.Value().Add(g), sheet.Height.Value().Add(g)
	itemWidth, itemHeight := item.Width.Value().Add(margin), item.Height.Value().Add(margin)
	return max(
		fit(sheetWidth, itemWidth)*fit(sheetHeight, itemHeight),
		fit(sheetWidth, itemHeight)*fit(sheetHeight, itemWidth),
	)
}

// fit is how many times part fits into whole.
func fit(whole, part shared.Decimal) int { return int(min(whole.Div(part).Int(), math.MaxInt32)) }

func imposeOnRoll(stock catalog.RollStock, flat shared.Dimension2D, area shared.SquareMeters, units int) (catalog.RollImposition, bool) {
	printable, width, height := stock.PrintableWidth.Value(), flat.Width.Value(), flat.Height.Value()
	across, step := fit(printable, width), height
	if rotated := fit(printable, height); rotated > across {
		across, step = rotated, width
	}
	if across == 0 {
		return catalog.RollImposition{}, false
	}
	rows := ceilDiv(units, across)
	return catalog.RollImposition{
		StockFormatId:    stock.FormatId,
		RollWidth:        stock.RollWidth,
		PiecesAcrossRoll: across,
		LinearMetersUsed: step.MulInt(rows).Div(shared.Dec(1000)).Round(3),
		TotalAreaSqM:     area.TimesInt(units),
	}, true
}

// weigh returns nil when the weight of any component is unknown.
func weigh(components []catalog.ConfiguredComponent, quantity shared.Quantity) *catalog.WeightSummary {
	summary := &catalog.WeightSummary{}
	for i := range components {
		c := &components[i]
		var unit shared.Decimal
		if blank, ok := c.Material.Weight.V.(catalog.UnitWeight); ok {
			unit = blank.Grams.Value()
		} else if gsm, ok := c.Material.Weight.V.GrammageGsm(); ok {
			unit = c.Geometry.AreaPerUnitSqM.Value().MulInt(int(gsm))
		} else {
			return nil
		}
		perProduct := shared.UncheckedGrams(unit.MulInt(c.Geometry.UnitsPerProduct).Round(2))
		summary.Components = append(summary.Components, catalog.ComponentWeight{
			Key:              c.Key,
			WeightPerProduct: perProduct,
			TotalWeight:      perProduct.TimesInt(int(quantity)),
		})
		summary.WeightPerProduct = summary.WeightPerProduct.Add(perProduct)
	}
	summary.TotalWeight = summary.WeightPerProduct.TimesInt(int(quantity))
	return summary
}
