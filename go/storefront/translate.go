package storefront

import (
	"fmt"

	"mpbuilder/modules/catalog"
	"mpbuilder/modules/manufacturing"
	"mpbuilder/modules/ordering"
	"mpbuilder/modules/pricing"
	"mpbuilder/shared"
	"mpbuilder/wire"
)

// The contexts do not know each other's models. This file translates a configured product into what pricing bills, what
// manufacturing checks and what a cart line freezes, and a frozen product back into a configuration. The enums of
// catalog and ordering have the same names, so they convert directly.

func mapped[A, B any](items []A, f func(A) B) []B {
	out := make([]B, len(items))
	for i, item := range items {
		out[i] = f(item)
	}
	return out
}

// convertOptional maps an optional value.
func convertOptional[A, B any](a *A, f func(A) B) *B {
	if a == nil {
		return nil
	}
	return shared.Ptr(f(*a))
}

func pricingSubject(p *catalog.ConfiguredProduct, speed shared.ManufacturingSpeed) pricing.Subject {
	subject := pricing.Subject{
		CategoryId: p.CategoryId, Quantity: p.Specs.Quantity, VersionCount: p.Specs.VersionCount, Speed: speed,
		Components: make([]pricing.Component, len(p.Components)),
	}
	if fold, ok := catalog.FoldOf(p.Specs.Dimensions); ok {
		subject.FoldKey = shared.Ptr(string(fold))
	}
	if b := p.Specs.Binding; b != nil {
		subject.BindingKey = shared.Ptr(string(b.Method))
	}
	for i := range p.Components {
		subject.Components[i] = pricingComponent(&p.Components[i])
	}
	return subject
}

func pricingComponent(c *catalog.ConfiguredComponent) pricing.Component {
	out := pricing.Component{
		Key:               c.Key,
		MaterialId:        c.Material.Id,
		UnitsPerProduct:   c.Geometry.UnitsPerProduct,
		TotalFlatUnits:    c.Geometry.TotalFlatUnits,
		AreaPerUnitSqM:    c.Geometry.AreaPerUnitSqM,
		PerimeterPerUnitM: c.Geometry.PerimeterPerUnitM,
		Finishes:          mapped(c.Finishes, pricingFinish),
	}
	switch i := c.Geometry.Imposition.V.(type) {
	case catalog.SheetImposition:
		out.StockFormatId, out.SheetsUsed, out.GuillotineCutsPerSheet = &i.StockFormatId, i.SheetsNeeded, i.GuillotineCutsPerSheet
	case catalog.RollImposition:
		out.StockFormatId = &i.StockFormatId
	}
	if p := c.Print; p != nil {
		out.PrintingMethodId = &p.PrintingMethod.Id
		out.PrintingProcessKey = shared.Ptr(string(p.PrintingMethod.ProcessType))
		out.InkKey = &pricing.InkBillingKey{FrontNotation: p.Ink.Front.Notation(), BackNotation: p.Ink.Back.Notation()}
	}
	return out
}

func pricingFinish(s catalog.SelectedFinish) pricing.Finish {
	out := pricing.Finish{
		FinishId: s.Finish.Id, FinishTypeKey: string(s.Finish.FinishType), SideMultiplier: s.SideMultiplier(),
	}
	if s.Params == nil {
		return out
	}
	switch p := s.Params.V.(type) {
	case catalog.Scoring:
		out.DiscreteParam = &p.CreaseCount
	case catalog.Grommets:
		out.DiscreteParam = &p.SpacingMm
	case catalog.Perforation:
		out.DiscreteParam = &p.PitchMm
	case catalog.RoundCorners:
		out.DiscreteParam = &p.CornerCount
	case catalog.LinearLength:
		out.LinearMeters = &p.LengthMeters
	}
	return out
}

// speedRequest leaves the speed to be filled in.
func speedRequest(p *catalog.ConfiguredProduct) manufacturing.SpeedRequest {
	r := manufacturing.SpeedRequest{
		CategoryId: p.CategoryId, Quantity: p.Specs.Quantity, ComponentCount: len(p.Components),
	}
	for i := range p.Components {
		r.MaterialIds = append(r.MaterialIds, p.Components[i].Material.Id)
		for _, s := range p.Components[i].Finishes {
			if op, ok := finishingOperation(s.Finish.FinishType); ok {
				r.FinishingOperations = append(r.FinishingOperations, op)
			}
		}
	}
	return r
}

// finishingOperation is false for finishes that occupy no station of their own.
func finishingOperation(t catalog.FinishType) (manufacturing.FinishingOperation, bool) {
	switch t {
	case catalog.FinishLamination, catalog.FinishOverlamination, catalog.FinishSoftTouchCoating:
		return manufacturing.Lamination, true
	case catalog.FinishUVCoating, catalog.FinishAqueousCoating, catalog.FinishVarnish:
		return manufacturing.UVOrAqueousCoating, true
	case catalog.FinishEmbossing, catalog.FinishDebossing, catalog.FinishFoilStamping, catalog.FinishThermography:
		return manufacturing.EmbossingOrFoil, true
	case catalog.FinishEmbroidery:
		return manufacturing.EmbroideryStitching, true
	case catalog.FinishDieCut, catalog.FinishContourCut, catalog.FinishKissCut, catalog.FinishRoundCorners:
		return manufacturing.DieOrContourCut, true
	case catalog.FinishScoring, catalog.FinishPerforation:
		return manufacturing.ScoringOrPerforation, true
	case catalog.FinishGrommets, catalog.FinishHem, catalog.FinishPolePocket, catalog.FinishRopeAccessory:
		return manufacturing.LargeFormatHardware, true
	case catalog.FinishHardwareAttachment, catalog.FinishHeatTransfer, catalog.FinishMounting, catalog.FinishDrilling:
		return manufacturing.HardwareAssembly, true
	}
	return "", false
}

func cartLine(id ordering.OrderLineId, quoted *ProductBuilderQuoteResult, item QuickOrderItem) ordering.CartLine {
	product, quote := &quoted.Configuration.Product, quoted.Pricing.EffectiveQuote
	line := ordering.CartLine{
		LineId:       id,
		Product:      productSnapshot(product),
		RunQuantity:  product.Specs.Quantity,
		VersionCount: product.Specs.VersionCount,
		Speed:        item.Speed,
		Price: ordering.LinePriceSnapshot{
			QuoteId:          quote.QuoteId,
			PricelistId:      quote.PricelistId,
			PricelistVersion: quote.PricelistVersion,
			Currency:         quote.Currency,
			NetAmount:        quote.NetTotal,
			TaxRate:          quote.Tax.Rate,
			TaxAmount:        quote.Tax.TaxAmount,
			GrossAmount:      quote.GrossTotal,
		},
		ArtworkIds:     item.ArtworkIds,
		Copies:         item.Copies,
		ProductionNote: ordering.NormalizeProductionNote(item.ProductionNote),
	}
	if product.Weight != nil {
		line.WeightGrams = shared.Ptr(product.Weight.TotalWeight.Value())
	}
	return line
}

func productSnapshot(p *catalog.ConfiguredProduct) ordering.ProductSnapshot {
	return ordering.ProductSnapshot{
		CategoryId:     p.CategoryId,
		CategoryName:   p.CategoryName,
		CatalogVersion: p.CatalogVersion,
		Components:     mapped(p.Components, componentSnapshot),
		Specs:          specSnapshot(p),
	}
}

func componentSnapshot(c catalog.ConfiguredComponent) ordering.ComponentSnapshot {
	out := ordering.ComponentSnapshot{
		Key:          c.Key,
		MaterialId:   c.Material.Id,
		MaterialName: c.Material.Name,
		Finishes:     mapped(c.Finishes, finishSnapshot),
		FlatSize:     c.Geometry.FlatSize,
		FinishedSize: c.Geometry.FinishedSize,
	}
	if sheets, ok := c.Geometry.Imposition.V.(catalog.SheetImposition); ok {
		out.SheetsUsed = sheets.SheetsNeeded
	}
	if c.Print != nil {
		out.PrintingMethodId = &c.Print.PrintingMethod.Id
		out.Ink = &ordering.InkSnapshot{Front: sideSnapshot(c.Print.Ink.Front), Back: sideSnapshot(c.Print.Ink.Back)}
	}
	return out
}

func sideSnapshot(s catalog.SideInk) ordering.SideInkSnapshot {
	var process ordering.InkProcessCase
	switch p := s.Process.V.(type) {
	case catalog.InkNone:
		process = ordering.InkNone(p)
	case catalog.InkGrayscale:
		process = ordering.InkGrayscale(p)
	case catalog.InkCMYK:
		process = ordering.InkCMYK(p)
	case catalog.InkExtendedGamut:
		process = ordering.InkExtendedGamut(p)
	default:
		panic(fmt.Sprintf("unknown ink %T", p))
	}
	return ordering.SideInkSnapshot{
		Process: wire.Of(process), SpotColors: s.SpotColors,
		SpecialInks: mapped(s.SpecialInks, func(i catalog.SpecialInk) ordering.SpecialInk { return ordering.SpecialInk(i) }),
	}
}

func finishSnapshot(s catalog.SelectedFinish) ordering.FinishSnapshot {
	return ordering.FinishSnapshot{
		FinishId:   s.Finish.Id,
		Name:       s.Finish.Name,
		FinishType: string(s.Finish.FinishType),
		Side:       convertOptional(s.AppliedSide, func(v catalog.FinishSide) ordering.FinishSide { return ordering.FinishSide(v) }),
		Params: convertOptional(s.Params, func(v catalog.FinishParams) ordering.FinishParams {
			switch p := v.V.(type) {
			case catalog.RoundCorners:
				return ordering.FinishParams{V: ordering.RoundCorners(p)}
			case catalog.FoilStamping:
				return ordering.FinishParams{V: ordering.FoilStamping{Color: ordering.FoilColor(p.Color)}}
			case catalog.Grommets:
				return ordering.FinishParams{V: ordering.Grommets(p)}
			case catalog.Perforation:
				return ordering.FinishParams{V: ordering.Perforation(p)}
			case catalog.LinearLength:
				return ordering.FinishParams{V: ordering.LinearLength(p)}
			case catalog.Scoring:
				return ordering.FinishParams{V: ordering.Scoring(p)}
			default:
				panic(fmt.Sprintf("unknown finish parameters %T", p))
			}
		}),
	}
}

// defaultBleed applies when the customer chose none.
func defaultBleed(p *catalog.ConfiguredProduct) shared.NonNegativeMm {
	for i := range p.Components {
		if print := p.Components[i].Print; print != nil {
			switch print.PrintingMethod.ProcessType {
			case catalog.ProcessUVCurableInkjet, catalog.ProcessLatexInkjet, catalog.ProcessSolventInkjet:
				return shared.UncheckedNonNegativeMm(shared.Dec(5))
			}
		}
	}
	return shared.UncheckedNonNegativeMm(shared.Dec(3))
}

func specSnapshot(p *catalog.ConfiguredProduct) ordering.ProductSpecSnapshot {
	specs := &p.Specs
	out := ordering.ProductSpecSnapshot{
		Orientation: convertOptional(specs.Orientation, func(v catalog.Orientation) ordering.Orientation { return ordering.Orientation(v) }),
		Binding: convertOptional(specs.Binding, func(b catalog.BindingSpec) ordering.Binding {
			return ordering.Binding{Method: ordering.BindingMethod(b.Method), TotalPages: b.TotalPages, SelfCover: b.SelfCover}
		}),
	}
	if specs.Bleed != nil {
		out.Bleed = *specs.Bleed
	} else {
		out.Bleed = defaultBleed(p)
	}
	switch d := specs.Dimensions.V.(type) {
	case catalog.Flat2D:
		out.Dimensions.V = ordering.Flat2D(d)
	case catalog.Folded2D:
		out.Dimensions.V = ordering.Folded2D{FinishedSize: d.FinishedSize, FoldType: ordering.FoldType(d.FoldType)}
	case catalog.Box3D:
		out.Dimensions.V = ordering.Box3D(d)
	case catalog.Circular:
		out.Dimensions.V = ordering.Circular(d)
	case catalog.PrintArea:
		out.Dimensions.V = ordering.PrintArea(d)
	default:
		panic(fmt.Sprintf("unknown dimensions %T", d))
	}
	switch d := specs.DeliveryFormat.V.(type) {
	case catalog.CutSingles:
		out.DeliveryFormat.V = ordering.CutSingles(d)
	case catalog.KissCutSheets:
		out.DeliveryFormat.V = ordering.KissCutSheets(d)
	case catalog.RollLabels:
		out.DeliveryFormat.V = ordering.RollLabels(d)
	case catalog.PackedUnits:
		out.DeliveryFormat.V = ordering.PackedUnits(d)
	default:
		panic(fmt.Sprintf("unknown delivery format %T", d))
	}
	return out
}
