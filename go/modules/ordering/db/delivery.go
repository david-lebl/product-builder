package db

import (
	"context"

	"mpbuilder/modules/ordering"
	"mpbuilder/platform/db"
	"mpbuilder/shared"
)

// The row structs of the delivery settings are the domain types: their field names match the columns.

type deliveryCatalog struct{ db *db.Database }

func (r deliveryCatalog) exec(ctx context.Context, sql string, args ...any) error {
	_, err := r.db.Exec(ctx, sql, args...)
	return err
}

func (r deliveryCatalog) PickupLocations(ctx context.Context) ([]ordering.ShopPickupLocation, error) {
	return db.Rows[ordering.ShopPickupLocation](ctx, r.db,
		"SELECT id, name, address, opening_hours, is_active FROM ordering.pickup_locations ORDER BY position")
}

func (r deliveryCatalog) SavePickupLocation(ctx context.Context, l ordering.ShopPickupLocation) error {
	return r.exec(ctx, upsert[ordering.ShopPickupLocation]("ordering.pickup_locations", "id"), values(l)...)
}

func (r deliveryCatalog) DeletePickupLocation(ctx context.Context, id ordering.DeliveryOptionId) error {
	return r.exec(ctx, "DELETE FROM ordering.pickup_locations WHERE id = $1", id)
}

const selectCouriers = `
	SELECT id, name, estimated_delivery, fee_net, currency, tax_rate, free_shipping_threshold_net, max_weight_grams, is_active
	FROM ordering.courier_options`

func (r deliveryCatalog) CourierOptions(ctx context.Context, currency shared.Currency) ([]ordering.CourierServiceOption, error) {
	return db.Rows[ordering.CourierServiceOption](ctx, r.db, selectCouriers+" WHERE currency = $1 ORDER BY position", currency)
}

func (r deliveryCatalog) AllCourierOptions(ctx context.Context) ([]ordering.CourierServiceOption, error) {
	return db.Rows[ordering.CourierServiceOption](ctx, r.db, selectCouriers+" ORDER BY currency, position")
}

func (r deliveryCatalog) SaveCourierOption(ctx context.Context, o ordering.CourierServiceOption) error {
	return r.exec(ctx, upsert[ordering.CourierServiceOption]("ordering.courier_options", "currency, id"), values(o)...)
}

func (r deliveryCatalog) DeleteCourierOption(ctx context.Context, id ordering.DeliveryOptionId, currency shared.Currency) error {
	return r.exec(ctx, "DELETE FROM ordering.courier_options WHERE currency = $1 AND id = $2", currency, id)
}

type bankAccountRow struct {
	Currency shared.Currency
	ordering.BankAccountConfig
}

const selectAccounts = "SELECT currency, iban, bic, account_holder FROM ordering.bank_accounts"

func (r deliveryCatalog) BankAccount(ctx context.Context, currency shared.Currency) (*ordering.BankAccountConfig, error) {
	row, err := db.Row[bankAccountRow](ctx, r.db, selectAccounts+" WHERE currency = $1", currency)
	if row == nil || err != nil {
		return nil, err
	}
	return &row.BankAccountConfig, nil
}

func (r deliveryCatalog) AllBankAccounts(ctx context.Context) (map[shared.Currency]ordering.BankAccountConfig, error) {
	rows, err := db.Rows[bankAccountRow](ctx, r.db, selectAccounts)
	if err != nil {
		return nil, err
	}
	accounts := map[shared.Currency]ordering.BankAccountConfig{}
	for _, row := range rows {
		accounts[row.Currency] = row.BankAccountConfig
	}
	return accounts, nil
}

func (r deliveryCatalog) SaveBankAccount(ctx context.Context, currency shared.Currency, account ordering.BankAccountConfig) error {
	return r.exec(ctx, upsert[bankAccountRow]("ordering.bank_accounts", "currency"), values(bankAccountRow{currency, account})...)
}
