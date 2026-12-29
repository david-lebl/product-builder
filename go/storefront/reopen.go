package storefront

import (
	"fmt"

	"mpbuilder/modules/catalog"
	"mpbuilder/modules/ordering"
	"mpbuilder/wire"
)

// selectionOf is the configuration that reproduces the frozen product of a cart line. It asks explicitly for the
// effective bleed.
func selectionOf(id catalog.ConfigurationId, line *ordering.CartLine) catalog.ConfigureProductCmd {
	return catalog.ConfigureProductCmd{
		ConfigurationId: id,
		CategoryId:      line.Product.CategoryId,
		Components:      mapped(line.Product.Components, componentSelection),
		Specs:           specsOf(line),
	}
}

func componentSelection(c ordering.ComponentSnapshot) catalog.ComponentSelection {
	return catalog.ComponentSelection{
		Key:              c.Key,
		MaterialId:       c.MaterialId,
		PrintingMethodId: c.PrintingMethodId,
		InkConfiguration: convertOptional(c.Ink, func(i ordering.InkSnapshot) catalog.InkConfiguration {
			return catalog.InkConfiguration{Front: sideInk(i.Front), Back: sideInk(i.Back)}
		}),
		Finishes: mapped(c.Finishes, finishSelection),
	}
}

func sideInk(s ordering.SideInkSnapshot) catalog.SideInk {
	var process catalog.ProcessInkCase
	switch p := s.Process.V.(type) {
	case ordering.InkNone:
		process = catalog.InkNone(p)
	case ordering.InkGrayscale:
		process = catalog.InkGrayscale(p)
	case ordering.InkCMYK:
		process = catalog.InkCMYK(p)
	case ordering.InkExtendedGamut:
		process = catalog.InkExtendedGamut(p)
	default:
		panic(fmt.Sprintf("unknown ink %T", p))
	}
	return catalog.SideInk{
		Process: wire.Of(process), SpotColors: s.SpotColors,
		SpecialInks: mapped(s.SpecialInks, func(i ordering.SpecialInk) catalog.SpecialInk { return catalog.SpecialInk(i) }),
	}
}

// finishSelection asks for the side that was applied, which gives the same finish again.
func finishSelection(f ordering.FinishSnapshot) catalog.FinishSelection {
	return catalog.FinishSelection{
		FinishId:      f.FinishId,
		RequestedSide: convertOptional(f.Side, func(v ordering.FinishSide) catalog.FinishSide { return catalog.FinishSide(v) }),
		Params: convertOptional(f.Params, func(v ordering.FinishParams) catalog.FinishParams {
			switch p := v.V.(type) {
			case ordering.RoundCorners:
				return catalog.FinishParams{V: catalog.RoundCorners(p)}
			case ordering.FoilStamping:
				return catalog.FinishParams{V: catalog.FoilStamping{Color: catalog.FoilColor(p.Color)}}
			case ordering.Grommets:
				return catalog.FinishParams{V: catalog.Grommets(p)}
			case ordering.Perforation:
				return catalog.FinishParams{V: catalog.Perforation(p)}
			case ordering.LinearLength:
				return catalog.FinishParams{V: catalog.LinearLength(p)}
			case ordering.Scoring:
				return catalog.FinishParams{V: catalog.Scoring(p)}
			default:
				panic(fmt.Sprintf("unknown finish parameters %T", p))
			}
		}),
	}
}

func specsOf(line *ordering.CartLine) catalog.ProductSpecs {
	specs := &line.Product.Specs
	out := catalog.ProductSpecs{
		Quantity:     line.RunQuantity,
		VersionCount: line.VersionCount,
		Orientation:  convertOptional(specs.Orientation, func(v ordering.Orientation) catalog.Orientation { return catalog.Orientation(v) }),
		Bleed:        &specs.Bleed,
		Binding: convertOptional(specs.Binding, func(b ordering.Binding) catalog.BindingSpec {
			return catalog.BindingSpec{Method: catalog.BindingMethod(b.Method), TotalPages: b.TotalPages, SelfCover: b.SelfCover}
		}),
	}
	switch d := specs.Dimensions.V.(type) {
	case ordering.Flat2D:
		out.Dimensions.V = catalog.Flat2D(d)
	case ordering.Folded2D:
		out.Dimensions.V = catalog.Folded2D{FinishedSize: d.FinishedSize, FoldType: catalog.FoldType(d.FoldType)}
	case ordering.Box3D:
		out.Dimensions.V = catalog.Box3D(d)
	case ordering.Circular:
		out.Dimensions.V = catalog.Circular(d)
	case ordering.PrintArea:
		out.Dimensions.V = catalog.PrintArea(d)
	default:
		panic(fmt.Sprintf("unknown dimensions %T", d))
	}
	switch d := specs.DeliveryFormat.V.(type) {
	case ordering.CutSingles:
		out.DeliveryFormat.V = catalog.CutSingles(d)
	case ordering.KissCutSheets:
		out.DeliveryFormat.V = catalog.KissCutSheets(d)
	case ordering.RollLabels:
		out.DeliveryFormat.V = catalog.RollLabels(d)
	case ordering.PackedUnits:
		out.DeliveryFormat.V = catalog.PackedUnits(d)
	default:
		panic(fmt.Sprintf("unknown delivery format %T", d))
	}
	return out
}
