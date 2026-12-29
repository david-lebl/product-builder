package backoffice

import (
	"context"

	"mpbuilder/modules/identity"
	"mpbuilder/modules/pricing"
	"mpbuilder/shared"
)

func (f *Facade) ListPricelists(ctx context.Context, token identity.SessionToken) ([]*pricing.Pricelist, error) {
	if _, err := f.authorize(ctx, token, anyStaff); err != nil {
		return nil, err
	}
	return f.deps.Pricing.ListPricelists(ctx)
}

func (f *Facade) SavePricelist(ctx context.Context, token identity.SessionToken, pricelist *pricing.Pricelist) (*pricing.Pricelist, error) {
	if _, err := f.authorize(ctx, token, managers); err != nil {
		return nil, err
	}
	return wrap(f.deps.Pricing.SavePricelist(ctx, pricelist))
}

func (f *Facade) ListAgreements(ctx context.Context, token identity.SessionToken) ([]*pricing.CustomerPriceAgreement, error) {
	if _, err := f.authorize(ctx, token, anyStaff); err != nil {
		return nil, err
	}
	return f.deps.Pricing.ListAgreements(ctx)
}

func (f *Facade) SaveAgreement(ctx context.Context, token identity.SessionToken, agreement *pricing.CustomerPriceAgreement) (*pricing.CustomerPriceAgreement, error) {
	if _, err := f.authorize(ctx, token, managers); err != nil {
		return nil, err
	}
	return wrap(f.deps.Pricing.SaveAgreement(ctx, agreement))
}

func (f *Facade) DeleteAgreement(ctx context.Context, token identity.SessionToken, cmd DeleteAgreementRequest) error {
	if _, err := f.authorize(ctx, token, managers); err != nil {
		return err
	}
	return f.deps.Pricing.DeleteAgreement(ctx, cmd.Target, cmd.Currency)
}

// ListPromoCodes sorts the newest first.
func (f *Facade) ListPromoCodes(ctx context.Context, token identity.SessionToken) ([]pricing.PromoCode, error) {
	if _, err := f.authorize(ctx, token, anyStaff); err != nil {
		return nil, err
	}
	return f.deps.Pricing.ListPromoCodes(ctx)
}

func (f *Facade) SavePromoCode(ctx context.Context, token identity.SessionToken, promo pricing.PromoCode) (pricing.PromoCode, error) {
	if _, err := f.authorize(ctx, token, managers); err != nil {
		return pricing.PromoCode{}, err
	}
	return wrap(f.deps.Pricing.SavePromoCode(ctx, promo))
}

func (f *Facade) SetPromoCodeActive(ctx context.Context, token identity.SessionToken, id shared.DiscountCodeId, active bool) (pricing.PromoCode, error) {
	if _, err := f.authorize(ctx, token, managers); err != nil {
		return pricing.PromoCode{}, err
	}
	return wrap(f.deps.Pricing.SetPromoCodeActive(ctx, id, active))
}

func (f *Facade) DeletePromoCode(ctx context.Context, token identity.SessionToken, id shared.DiscountCodeId) error {
	if _, err := f.authorize(ctx, token, managers); err != nil {
		return err
	}
	return f.deps.Pricing.DeletePromoCode(ctx, id)
}

func (f *Facade) ListCostSheets(ctx context.Context, token identity.SessionToken) ([]*pricing.ProductionCostSheet, error) {
	if _, err := f.authorize(ctx, token, anyStaff); err != nil {
		return nil, err
	}
	return f.deps.Pricing.ListCostSheets(ctx)
}

func (f *Facade) SaveCostSheet(ctx context.Context, token identity.SessionToken, sheet *pricing.ProductionCostSheet) (*pricing.ProductionCostSheet, error) {
	if _, err := f.authorize(ctx, token, managers); err != nil {
		return nil, err
	}
	return wrap(f.deps.Pricing.SaveCostSheet(ctx, sheet))
}
