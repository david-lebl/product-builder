package db

import (
	"context"
	"fmt"

	"mpbuilder/modules/pricing"
	"mpbuilder/platform/db"
	"mpbuilder/shared"
)

type docRow[D any] struct{ Doc *D }

func document[D any](ctx context.Context, d *db.Database, sql string, args ...any) (*D, error) {
	row, err := db.Row[docRow[D]](ctx, d, sql, args...)
	if row == nil || err != nil {
		return nil, err
	}
	return row.Doc, nil
}

func documents[D any](ctx context.Context, d *db.Database, sql string) ([]*D, error) {
	rows, err := db.Rows[docRow[D]](ctx, d, sql)
	if err != nil {
		return nil, err
	}
	docs := make([]*D, len(rows))
	for i, r := range rows {
		docs[i] = r.Doc
	}
	return docs, nil
}

type pricelists struct{ db *db.Database }

func (r pricelists) FindActive(ctx context.Context, currency shared.Currency) (*pricing.Pricelist, error) {
	return document[pricing.Pricelist](ctx, r.db, "SELECT doc FROM pricing.pricelists WHERE currency = $1", currency)
}

func (r pricelists) ListAll(ctx context.Context) ([]*pricing.Pricelist, error) {
	return documents[pricing.Pricelist](ctx, r.db, "SELECT doc FROM pricing.pricelists ORDER BY currency")
}

func (r pricelists) Save(ctx context.Context, p *pricing.Pricelist) error {
	_, err := r.db.Exec(ctx, `
		INSERT INTO pricing.pricelists (currency, id, version, doc) VALUES ($1, $2, $3, $4)
		ON CONFLICT (currency) DO UPDATE SET
		  id = EXCLUDED.id, version = EXCLUDED.version, doc = EXCLUDED.doc, updated_at = now()`,
		p.Currency, p.Id, p.Version, p)
	return err
}

type agreements struct{ db *db.Database }

// targetColumns are target_kind and target_ref.
func targetColumns(target pricing.AgreementTarget) (kind, ref string) {
	switch t := target.V.(type) {
	case pricing.SpecificCustomer:
		return target.CaseName(), string(t.CustomerId)
	case pricing.TierDefault:
		return target.CaseName(), string(t.Tier)
	default:
		panic(fmt.Sprintf("unknown agreement target %T", t))
	}
}

func (r agreements) Find(ctx context.Context, target pricing.AgreementTarget, currency shared.Currency) (*pricing.CustomerPriceAgreement, error) {
	kind, ref := targetColumns(target)
	return document[pricing.CustomerPriceAgreement](ctx, r.db, `
		SELECT doc FROM pricing.customer_agreements
		WHERE target_kind = $1 AND target_ref = $2 AND currency = $3`, kind, ref, currency)
}

func (r agreements) ListAll(ctx context.Context) ([]*pricing.CustomerPriceAgreement, error) {
	return documents[pricing.CustomerPriceAgreement](ctx, r.db, "SELECT doc FROM pricing.customer_agreements ORDER BY position")
}

func (r agreements) Save(ctx context.Context, a *pricing.CustomerPriceAgreement) error {
	kind, ref := targetColumns(a.Target)
	_, err := r.db.Exec(ctx, `
		INSERT INTO pricing.customer_agreements (target_kind, target_ref, currency, doc) VALUES ($1, $2, $3, $4)
		ON CONFLICT (target_kind, target_ref, currency) DO UPDATE SET doc = EXCLUDED.doc, updated_at = now()`,
		kind, ref, a.Currency, a)
	return err
}

func (r agreements) Delete(ctx context.Context, target pricing.AgreementTarget, currency shared.Currency) error {
	kind, ref := targetColumns(target)
	_, err := r.db.Exec(ctx, `
		DELETE FROM pricing.customer_agreements
		WHERE target_kind = $1 AND target_ref = $2 AND currency = $3`, kind, ref, currency)
	return err
}

type costSheets struct{ db *db.Database }

func (r costSheets) FindActive(ctx context.Context, currency shared.Currency) (*pricing.ProductionCostSheet, error) {
	return document[pricing.ProductionCostSheet](ctx, r.db, "SELECT doc FROM pricing.cost_sheets WHERE currency = $1", currency)
}

func (r costSheets) ListAll(ctx context.Context) ([]*pricing.ProductionCostSheet, error) {
	return documents[pricing.ProductionCostSheet](ctx, r.db, "SELECT doc FROM pricing.cost_sheets ORDER BY currency")
}

func (r costSheets) Save(ctx context.Context, s *pricing.ProductionCostSheet) error {
	_, err := r.db.Exec(ctx, `
		INSERT INTO pricing.cost_sheets (currency, doc) VALUES ($1, $2)
		ON CONFLICT (currency) DO UPDATE SET doc = EXCLUDED.doc, updated_at = now()`, s.Currency, s)
	return err
}
