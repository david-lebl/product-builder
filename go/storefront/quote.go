package storefront

import (
	"context"
	"errors"
	"fmt"
	"slices"

	"mpbuilder/modules/catalog"
	"mpbuilder/modules/customers"
	"mpbuilder/modules/identity"
	"mpbuilder/modules/manufacturing"
	"mpbuilder/modules/pricing"
	"mpbuilder/shared"
)

// ConfigureAndQuote also works without a session (an empty token), at walk-in prices.
func (f *Facade) ConfigureAndQuote(ctx context.Context, token identity.SessionToken, r ConfigureAndQuoteRequest) (*ProductBuilderQuoteResult, error) {
	customer, err := f.optionalCustomer(ctx, token)
	if err != nil {
		return nil, err
	}
	return f.quote(ctx, customer, r)
}

// PricePreset quotes a preset of a category, optionally with other specs. The token may be empty.
func (f *Facade) PricePreset(ctx context.Context, token identity.SessionToken, r PricePresetRequest) (*ProductBuilderQuoteResult, error) {
	category, err := f.deps.Catalog.GetCategory(ctx, r.CategoryId)
	if err != nil {
		return nil, wrapError(err)
	}
	i := slices.IndexFunc(category.Presets, func(p catalog.CategoryPreset) bool { return p.Id == r.PresetId })
	if i < 0 {
		return nil, PresetNotFound{r.CategoryId, r.PresetId}
	}
	configurationId, err := nextId[catalog.ConfigurationId](ctx, f, "cfg-"+string(r.PresetId))
	if err != nil {
		return nil, err
	}
	return f.ConfigureAndQuote(ctx, token, ConfigureAndQuoteRequest{
		Cmd:      presetSelection(configurationId, r.CategoryId, &category.Presets[i], r.SpecsOverride),
		Currency: r.Currency, Speed: r.Speed, Lang: r.Lang,
	})
}

func presetSelection(id catalog.ConfigurationId, category shared.CategoryId, preset *catalog.CategoryPreset, specs *catalog.ProductSpecs) catalog.ConfigureProductCmd {
	cmd := catalog.ConfigureProductCmd{
		ConfigurationId: id, CategoryId: category, Specs: preset.DefaultSpecs,
		Components: make([]catalog.ComponentSelection, len(preset.Components)),
	}
	if specs != nil {
		cmd.Specs = *specs
	}
	for i, c := range preset.Components {
		cmd.Components[i] = catalog.ComponentSelection(c)
	}
	return cmd
}

// quote configures and prices a product, for a customer also at the walk-in price.
func (f *Facade) quote(ctx context.Context, customer *customers.View, r ConfigureAndQuoteRequest) (*ProductBuilderQuoteResult, error) {
	products, err := f.GetCatalog(ctx)
	if err != nil {
		return nil, err
	}
	configured, err := f.deps.Catalog.Configure(ctx, r.Cmd)
	if err != nil {
		return nil, wrapError(err)
	}
	cmd := pricing.PriceQuoteCmd{
		Subject: pricingSubject(&configured.Product, r.Speed), Currency: pricedIn(r.Currency), PromoCode: r.PromoCode,
	}
	effective, err := f.nextQuote(ctx, personalised(cmd, customer))
	if err != nil {
		return nil, err
	}
	var walkIn *pricing.PriceQuote
	if customer != nil {
		if walkIn, err = f.nextQuote(ctx, cmd); err != nil {
			return nil, err
		}
	}
	speeds, err := f.speedOptions(ctx, &configured.Product, cmd.Currency)
	if err != nil {
		return nil, err
	}
	return convertQuote(&ProductBuilderQuoteResult{
		Configuration:      configured,
		Pricing:            dualPrice(effective, walkIn),
		SpeedOptions:       speeds,
		LocalizedBreakdown: localizedCharges(effective, products, r.Lang),
	}, r.Currency)
}

func (f *Facade) nextQuote(ctx context.Context, cmd pricing.PriceQuoteCmd) (_ *pricing.PriceQuote, err error) {
	if cmd.QuoteId, err = nextId[shared.QuoteId](ctx, f, "q"); err != nil {
		return nil, err
	}
	return wrap(f.deps.Pricing.Quote(ctx, cmd))
}

func personalised(cmd pricing.PriceQuoteCmd, customer *customers.View) pricing.PriceQuoteCmd {
	if customer != nil {
		cmd.CustomerId, cmd.CustomerTier, cmd.CustomerSegment = &customer.Id, &customer.Tier, &customer.Segment
	}
	return cmd
}

func dualPrice(effective, walkIn *pricing.PriceQuote) DualPriceQuote {
	dual := DualPriceQuote{EffectiveQuote: effective, WalkInBaseQuote: walkIn}
	if walkIn != nil && walkIn.NetTotal.Greater(effective.NetTotal) {
		savings := walkIn.NetTotal.Sub(effective.NetTotal).Rounded()
		percent := shared.Dec(0)
		if walkIn.NetTotal.IsPositive() {
			percent = savings.Value().Div(walkIn.NetTotal.Value()).Mul(shared.Hundred).Round(1)
		}
		dual.SavingsNet, dual.SavingsPercent = &savings, &percent
	}
	return dual
}

func (f *Facade) speedOptions(ctx context.Context, p *catalog.ConfiguredProduct, currency shared.Currency) ([]SpeedTierOption, error) {
	multipliers, err := f.deps.Pricing.SpeedMultipliers(ctx, currency)
	if err != nil {
		return nil, wrapError(err)
	}
	request := speedRequest(p)
	options := make([]SpeedTierOption, len(multipliers))
	for i, m := range multipliers {
		request.Speed = m.Speed
		unavailable, err := f.speedRefusal(ctx, request)
		if err != nil {
			return nil, err
		}
		options[i] = SpeedTierOption{
			Speed: m.Speed, Available: unavailable == nil, UnavailableReason: unavailable,
			BaseMultiplier: m.BaseMultiplier, EffectiveMultiplier: m.EffectiveMultiplier, SurchargePercent: m.SurchargePercent,
		}
	}
	return options, nil
}

// speedRefusal is why a speed is not available, or nil when it is.
func (f *Facade) speedRefusal(ctx context.Context, r manufacturing.SpeedRequest) (*string, error) {
	err := f.deps.Manufacturing.CheckSpeedAvailability(ctx, r)
	if refusal, ok := errors.AsType[manufacturing.SpeedTierUnavailable](err); ok {
		return &refusal.Reason, nil
	}
	return nil, wrapError(err)
}

// The order of the columns of a [PriceMatrix].
var matrixSpeeds = []shared.ManufacturingSpeed{shared.SpeedEconomy, shared.SpeedStandard, shared.SpeedExpress}

const maxMatrixRows = 12

// QuotePriceMatrix leaves out the quantities the product cannot be made in. The token may be empty.
func (f *Facade) QuotePriceMatrix(ctx context.Context, token identity.SessionToken, r PriceMatrixRequest) (*PriceMatrix, error) {
	customer, err := f.optionalCustomer(ctx, token)
	if err != nil {
		return nil, err
	}
	// The quotes of the cells are not kept, so they share one number of the sequence.
	matrixId, err := nextId[string](ctx, f, "q")
	if err != nil {
		return nil, err
	}
	cmd := personalised(pricing.PriceQuoteCmd{Currency: pricedIn(r.Currency), PromoCode: r.PromoCode}, customer)
	matrix := &PriceMatrix{Currency: cmd.Currency, Speeds: matrixSpeeds}
	var smallest shared.Decimal // the price of a piece in the first row
	for i, quantity := range matrixQuantities(r) {
		selection := r.Cmd
		selection.Specs.Quantity = quantity
		configured, err := f.deps.Catalog.Configure(ctx, selection)
		if _, refused := errors.AsType[catalog.Error](err); refused {
			continue
		}
		if err != nil {
			return nil, err
		}
		row, piece, err := f.matrixRow(ctx, &configured.Product, cmd, fmt.Sprintf("%s-%d", matrixId, i))
		if err != nil {
			return nil, err
		}
		if len(matrix.Rows) == 0 {
			smallest = piece
		} else if smallest.Sign() > 0 && piece.Less(smallest) {
			if percent := smallest.Sub(piece).Div(smallest).Mul(shared.Hundred).Round(0); percent.Sign() > 0 {
				row.SavingsVsSmallestPercent = &percent
			}
		}
		matrix.Rows = append(matrix.Rows, row)
	}
	return convertMatrix(matrix, r.Currency)
}

func matrixQuantities(r PriceMatrixRequest) []shared.Quantity {
	quantities := slices.Clone(r.Quantities)
	if len(quantities) == 0 {
		quantities = matrixTiers(r.Cmd.Specs.Quantity)
	}
	slices.Sort(quantities)
	quantities = slices.Compact(quantities)
	return quantities[:min(len(quantities), maxMatrixRows)]
}

// matrixRow prices a product at every speed. piece is the unrounded net price of one piece at standard speed.
func (f *Facade) matrixRow(ctx context.Context, p *catalog.ConfiguredProduct, cmd pricing.PriceQuoteCmd, rowId string) (row PriceMatrixRow, piece shared.Decimal, err error) {
	row = PriceMatrixRow{Quantity: p.Specs.Quantity, Cells: make([]PriceMatrixCell, len(matrixSpeeds))}
	request := speedRequest(p)
	pieces := shared.Dec(int64(p.Specs.Quantity))
	for i, speed := range matrixSpeeds {
		request.Speed = speed
		unavailable, err := f.speedRefusal(ctx, request)
		if err != nil {
			return row, piece, err
		}
		cmd.QuoteId = shared.QuoteId(fmt.Sprintf("%s.%d", rowId, i))
		cmd.Subject = pricingSubject(p, speed)
		quote, err := f.deps.Pricing.Quote(ctx, cmd)
		if err != nil {
			return row, piece, wrapError(err)
		}
		net := quote.NetTotal.Div(pieces)
		if speed == shared.SpeedStandard {
			row.VolumeMultiplier, piece = quote.VolumeMultiplier, net.Value()
		}
		row.Cells[i] = PriceMatrixCell{
			Speed: speed, Available: unavailable == nil, UnavailableReason: unavailable,
			NetTotal: quote.NetTotal, GrossTotal: quote.GrossTotal,
			UnitNet: net.Rounded(), UnitGross: quote.GrossTotal.Div(pieces).Rounded(),
		}
	}
	return row, piece, nil
}
