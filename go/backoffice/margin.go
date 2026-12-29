package backoffice

import (
	"context"
	"fmt"
	"slices"

	"mpbuilder/modules/catalog"
	"mpbuilder/modules/identity"
	"mpbuilder/modules/pricing"
	"mpbuilder/shared"
)

// SimulateMargin compares the price of a catalog preset with its production cost.
func (f *Facade) SimulateMargin(ctx context.Context, token identity.SessionToken, cmd MarginSimulationCmd) (*MarginSimulationResult, error) {
	if _, err := f.authorize(ctx, token, anyStaff); err != nil {
		return nil, err
	}
	category, err := f.deps.Catalog.GetCategory(ctx, cmd.CategoryId)
	if err != nil {
		return nil, wrapError(err)
	}
	i := slices.IndexFunc(category.Presets, func(p catalog.CategoryPreset) bool { return p.Id == cmd.PresetId })
	if i < 0 {
		return nil, PresetNotFound{cmd.CategoryId, cmd.PresetId}
	}
	configured, err := f.deps.Catalog.Configure(ctx, configurePreset(category.Presets[i], cmd))
	if err != nil {
		return nil, wrapError(err)
	}
	quoteCmd := pricing.PriceQuoteCmd{
		QuoteId:      shared.QuoteId(fmt.Sprintf("sim-q-%s", cmd.PresetId)),
		Subject:      pricingSubject(&configured.Product, cmd.Speed),
		Currency:     cmd.Currency,
		CustomerId:   cmd.CustomerId,
		CustomerTier: cmd.CustomerTier,
		PromoCode:    cmd.PromoCode,
	}
	quote, err := f.deps.Pricing.Quote(ctx, quoteCmd)
	if err != nil {
		return nil, wrapError(err)
	}
	margin, err := f.deps.Pricing.AnalyzeMargin(ctx, quoteCmd, pricing.DefaultLowMarginThreshold)
	if err != nil {
		return nil, wrapError(err)
	}
	sheets := 0
	for _, c := range quoteCmd.Subject.Components {
		sheets += c.SheetsUsed
	}
	return &MarginSimulationResult{quote, margin, sheets}, nil
}

func configurePreset(preset catalog.CategoryPreset, cmd MarginSimulationCmd) catalog.ConfigureProductCmd {
	specs := preset.DefaultSpecs
	specs.Quantity = cmd.Quantity
	var components []catalog.ComponentSelection
	for _, c := range preset.Components {
		components = append(components, catalog.ComponentSelection(c))
	}
	return catalog.ConfigureProductCmd{
		ConfigurationId: catalog.ConfigurationId(fmt.Sprintf("sim-%s-%d", cmd.PresetId, cmd.Quantity)),
		CategoryId:      cmd.CategoryId,
		Components:      components,
		Specs:           specs,
	}
}

// pricingSubject translates a configured product from the catalog's terms into those of pricing.
func pricingSubject(product *catalog.ConfiguredProduct, speed shared.ManufacturingSpeed) pricing.Subject {
	subject := pricing.Subject{
		CategoryId:   product.CategoryId,
		Quantity:     product.Specs.Quantity,
		VersionCount: product.Specs.VersionCount,
		Speed:        speed,
	}
	if fold, ok := catalog.FoldOf(product.Specs.Dimensions); ok {
		subject.FoldKey = shared.Ptr(string(fold))
	}
	if binding := product.Specs.Binding; binding != nil {
		subject.BindingKey = shared.Ptr(string(binding.Method))
	}
	for _, c := range product.Components {
		subject.Components = append(subject.Components, pricingComponent(c))
	}
	return subject
}

func pricingComponent(c catalog.ConfiguredComponent) pricing.Component {
	out := pricing.Component{
		Key:               c.Key,
		MaterialId:        c.Material.Id,
		UnitsPerProduct:   c.Geometry.UnitsPerProduct,
		TotalFlatUnits:    c.Geometry.TotalFlatUnits,
		AreaPerUnitSqM:    c.Geometry.AreaPerUnitSqM,
		PerimeterPerUnitM: c.Geometry.PerimeterPerUnitM,
	}
	switch layout := c.Geometry.Imposition.V.(type) {
	case catalog.SheetImposition:
		out.StockFormatId = &layout.StockFormatId
		out.SheetsUsed = layout.SheetsNeeded
		out.GuillotineCutsPerSheet = layout.GuillotineCutsPerSheet
	case catalog.RollImposition:
		out.StockFormatId = &layout.StockFormatId
	case catalog.DiscreteUnit:
	default:
		panic(fmt.Sprintf("unknown imposition %T", layout))
	}
	if p := c.Print; p != nil {
		out.PrintingMethodId = &p.PrintingMethod.Id
		out.PrintingProcessKey = shared.Ptr(string(p.PrintingMethod.ProcessType))
		out.InkKey = &pricing.InkBillingKey{FrontNotation: p.Ink.Front.Notation(), BackNotation: p.Ink.Back.Notation()}
	}
	for _, f := range c.Finishes {
		out.Finishes = append(out.Finishes, pricingFinish(f))
	}
	return out
}

func pricingFinish(f catalog.SelectedFinish) pricing.Finish {
	out := pricing.Finish{
		FinishId:       f.Finish.Id,
		FinishTypeKey:  string(f.Finish.FinishType),
		SideMultiplier: f.SideMultiplier(),
	}
	if f.Params == nil {
		return out
	}
	switch p := f.Params.V.(type) {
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
	case catalog.FoilStamping: // priced by the finish alone
	default:
		panic(fmt.Sprintf("unknown finish parameters %T", p))
	}
	return out
}
