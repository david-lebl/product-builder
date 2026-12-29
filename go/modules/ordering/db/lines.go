package db

import (
	"github.com/jackc/pgx/v5"

	"mpbuilder/modules/ordering"
	"mpbuilder/shared"
)

// lineRow has the columns that cart lines and order lines share.
type lineRow struct {
	LineId           ordering.OrderLineId
	Position         int
	Product          ordering.ProductSnapshot
	RunQuantity      shared.Quantity
	VersionCount     shared.VersionCount
	Speed            shared.ManufacturingSpeed
	Copies           shared.Quantity
	WeightGrams      *shared.Decimal
	ProductionNote   *string
	QuoteId          shared.QuoteId
	PricelistId      shared.PricelistId
	PricelistVersion shared.Version
	PriceCurrency    shared.Currency
	UnitNet          shared.Money
	TaxRate          shared.TaxRate
	UnitTax          shared.Money
	UnitGross        shared.Money
}

func (r lineRow) price() ordering.LinePriceSnapshot {
	return ordering.LinePriceSnapshot{
		QuoteId:          r.QuoteId,
		PricelistId:      r.PricelistId,
		PricelistVersion: r.PricelistVersion,
		Currency:         r.PriceCurrency,
		NetAmount:        r.UnitNet,
		TaxRate:          r.TaxRate,
		TaxAmount:        r.UnitTax,
		GrossAmount:      r.UnitGross,
	}
}

// setPrice fills in the price columns.
func (r *lineRow) setPrice(p ordering.LinePriceSnapshot) {
	r.QuoteId, r.PricelistId, r.PricelistVersion, r.PriceCurrency = p.QuoteId, p.PricelistId, p.PricelistVersion, p.Currency
	r.UnitNet, r.TaxRate, r.UnitTax, r.UnitGross = p.NetAmount, p.TaxRate, p.TaxAmount, p.GrossAmount
}

type artworkIds = map[shared.ComponentKey]shared.ArtworkId

// artworksColumn selects the artwork links of line l as one JSON object. parent is the column of the owning cart or order.
func artworksColumn(table, parent string) string {
	return `(SELECT coalesce(jsonb_object_agg(a.component_key, a.artwork_id), '{}') FROM ` + table + ` a
	         WHERE a.` + parent + ` = l.` + parent + ` AND a.line_id = l.line_id) AS artwork_ids`
}

func queueArtworks(b *pgx.Batch, table, parent, parentId string, line ordering.OrderLineId, ids artworkIds) {
	for component, id := range ids {
		b.Queue("INSERT INTO "+table+" ("+parent+", line_id, component_key, artwork_id) VALUES ($1, $2, $3, $4)",
			parentId, line, component, id)
	}
}
