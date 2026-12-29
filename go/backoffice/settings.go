package backoffice

import (
	"context"

	"mpbuilder/modules/identity"
	"mpbuilder/modules/ordering"
	"mpbuilder/shared"
)

func (f *Facade) GetStoreDeliverySettings(ctx context.Context, token identity.SessionToken) (*StoreDeliverySettingsView, error) {
	if _, err := f.authorize(ctx, token, anyStaff); err != nil {
		return nil, err
	}
	locations, err := f.deps.CheckoutOptions.ListAllPickupLocations(ctx)
	if err != nil {
		return nil, err
	}
	couriers, err := f.deps.CheckoutOptions.ListAllCourierOptions(ctx)
	if err != nil {
		return nil, err
	}
	accounts, err := f.deps.CheckoutOptions.ListBankAccounts(ctx)
	if err != nil {
		return nil, err
	}
	byCurrency := map[shared.Currency][]ordering.CourierServiceOption{}
	for _, c := range couriers {
		byCurrency[c.Currency] = append(byCurrency[c.Currency], c)
	}
	return &StoreDeliverySettingsView{locations, byCurrency, accounts}, nil
}

// The methods below return the whole changed list.

func (f *Facade) UpsertPickupLocation(ctx context.Context, token identity.SessionToken, location ordering.ShopPickupLocation) ([]ordering.ShopPickupLocation, error) {
	if _, err := f.authorize(ctx, token, managers); err != nil {
		return nil, err
	}
	if _, err := f.deps.CheckoutOptions.UpsertPickupLocation(ctx, location); err != nil {
		return nil, err
	}
	return f.deps.CheckoutOptions.ListAllPickupLocations(ctx)
}

func (f *Facade) DeletePickupLocation(ctx context.Context, token identity.SessionToken, id ordering.DeliveryOptionId) ([]ordering.ShopPickupLocation, error) {
	if _, err := f.authorize(ctx, token, managers); err != nil {
		return nil, err
	}
	if err := f.deps.CheckoutOptions.DeletePickupLocation(ctx, id); err != nil {
		return nil, err
	}
	return f.deps.CheckoutOptions.ListAllPickupLocations(ctx)
}

// UpsertCourierOption returns the options of the same currency.
func (f *Facade) UpsertCourierOption(ctx context.Context, token identity.SessionToken, option ordering.CourierServiceOption) ([]ordering.CourierServiceOption, error) {
	if _, err := f.authorize(ctx, token, managers); err != nil {
		return nil, err
	}
	if _, err := f.deps.CheckoutOptions.UpsertCourierOption(ctx, option); err != nil {
		return nil, err
	}
	return f.couriersIn(ctx, option.Currency)
}

func (f *Facade) DeleteCourierOption(ctx context.Context, token identity.SessionToken, currency shared.Currency, id ordering.DeliveryOptionId) ([]ordering.CourierServiceOption, error) {
	if _, err := f.authorize(ctx, token, managers); err != nil {
		return nil, err
	}
	if err := f.deps.CheckoutOptions.DeleteCourierOption(ctx, id, currency); err != nil {
		return nil, err
	}
	return f.couriersIn(ctx, currency)
}

func (f *Facade) couriersIn(ctx context.Context, currency shared.Currency) ([]ordering.CourierServiceOption, error) {
	all, err := f.deps.CheckoutOptions.ListAllCourierOptions(ctx)
	if err != nil {
		return nil, err
	}
	var matching []ordering.CourierServiceOption
	for _, c := range all {
		if c.Currency == currency {
			matching = append(matching, c)
		}
	}
	return matching, nil
}

func (f *Facade) UpsertBankAccount(ctx context.Context, token identity.SessionToken, currency shared.Currency, account ordering.BankAccountConfig) (map[shared.Currency]ordering.BankAccountConfig, error) {
	if _, err := f.authorize(ctx, token, managers); err != nil {
		return nil, err
	}
	if _, err := f.deps.CheckoutOptions.UpsertBankAccount(ctx, currency, account); err != nil {
		return nil, err
	}
	return f.deps.CheckoutOptions.ListBankAccounts(ctx)
}
