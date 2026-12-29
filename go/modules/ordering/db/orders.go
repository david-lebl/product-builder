package db

import (
	"context"
	"fmt"

	"github.com/jackc/pgx/v5"

	"mpbuilder/modules/ordering"
	"mpbuilder/modules/ordering/internal/core"
	"mpbuilder/platform/db"
	"mpbuilder/shared"
)

type orders struct{ db *db.Database }

func (r orders) FindById(ctx context.Context, id shared.OrderId) (*core.Order, error) {
	return findOrder(ctx, r.db, " WHERE id = $1", id)
}

func (r orders) FindByAccessKey(ctx context.Context, key ordering.OrderAccessKey) (*core.Order, error) {
	return findOrder(ctx, r.db, " WHERE access_key = $1", key)
}

func (r orders) Search(ctx context.Context, f ordering.OrderFilter) ([]*core.Order, error) {
	var w db.Where
	if len(f.Statuses) > 0 {
		w.And("status = ANY(?)", f.Statuses)
	}
	if f.PaymentStatus != nil {
		w.And("payment_status = ?", *f.PaymentStatus)
	}
	if f.CustomerId != nil {
		w.And("customer_id = ?", *f.CustomerId)
	}
	if needle := core.Needle(f); needle != "" {
		w.AndContains(needle, "order_number", "customer_name", "customer_email", "company_name", "company_reg_no")
	}
	return loadOrders(ctx, r.db, w.Sql()+` ORDER BY placed_at DESC, id COLLATE "C" DESC`, w.Args...)
}

func (r orders) Save(ctx context.Context, order *core.Order) error {
	return r.db.Tx(ctx, func(tx pgx.Tx) error { return saveOrder(ctx, tx, order) })
}

func (r orders) Update(ctx context.Context, id shared.OrderId, change func(*core.Order) (*core.Order, error)) (updated *core.Order, err error) {
	err = r.db.Tx(ctx, func(tx pgx.Tx) error {
		order, err := findOrder(ctx, tx, " WHERE id = $1 FOR UPDATE", id)
		if order == nil || err != nil {
			return err
		}
		if updated, err = change(order); err != nil {
			return err
		}
		return saveOrder(ctx, tx, updated)
	})
	if err != nil {
		return nil, err
	}
	return updated, nil
}

func findOrder(ctx context.Context, q db.Querier, clauses string, arg any) (*core.Order, error) {
	found, err := loadOrders(ctx, q, clauses, arg)
	if len(found) == 0 || err != nil {
		return nil, err
	}
	return found[0], nil
}

// loadOrders reads the orders selected by the clauses after FROM, and their parts with one query per table.
func loadOrders(ctx context.Context, q db.Querier, clauses string, args ...any) ([]*core.Order, error) {
	rows, err := db.Rows[orderRow](ctx, q, "SELECT "+columns[orderRow]()+" FROM ordering.orders"+clauses, args...)
	if len(rows) == 0 || err != nil {
		return nil, err
	}
	ids := make([]shared.OrderId, len(rows))
	orders := make([]*core.Order, len(rows))
	byId := map[shared.OrderId]*core.Order{}
	for i, row := range rows {
		orders[i] = row.toDomain()
		ids[i] = row.Id
		byId[row.Id] = orders[i]
	}

	lines, err := db.Rows[loadedOrderLine](ctx, q, "SELECT "+columns[orderLineRow]()+", "+
		artworksColumn("ordering.order_line_artworks", "order_id")+
		" FROM ordering.order_lines l WHERE order_id = ANY($1) ORDER BY order_id, position", ids)
	if err != nil {
		return nil, err
	}
	for _, l := range lines {
		o := byId[l.OrderId]
		o.Lines = append(o.Lines, l.toDomain())
	}
	events, err := db.Rows[statusEventRow](ctx, q, "SELECT "+columns[statusEventRow]()+
		" FROM ordering.order_status_events WHERE order_id = ANY($1) ORDER BY order_id, seq", ids)
	if err != nil {
		return nil, err
	}
	for _, e := range events {
		o := byId[e.OrderId]
		o.StatusHistory = append(o.StatusHistory, e.toDomain())
	}
	notes, err := db.Rows[internalNoteRow](ctx, q, "SELECT "+columns[internalNoteRow]()+
		" FROM ordering.order_internal_notes WHERE order_id = ANY($1) ORDER BY order_id, position", ids)
	if err != nil {
		return nil, err
	}
	for _, n := range notes {
		o := byId[n.OrderId]
		o.InternalNotes = append(o.InternalNotes, ordering.OrderInternalNote{
			AuthorId: n.AuthorId, AuthorName: n.AuthorName, Text: n.Text, CreatedAt: n.CreatedAt,
		})
	}
	for _, o := range orders {
		if len(o.Lines) == 0 {
			return nil, fmt.Errorf("order '%s' has no lines", o.Id)
		}
	}
	return orders, nil
}

// saveOrder replaces the lines and the staff notes. Status events are only added: the audit trail is immutable.
func saveOrder(ctx context.Context, tx pgx.Tx, o *core.Order) error {
	var b pgx.Batch
	b.Queue(upsert[orderRow]("ordering.orders", "id"), values(toOrderRow(o))...)
	b.Queue("DELETE FROM ordering.order_lines WHERE order_id = $1", o.Id)
	for i, l := range o.Lines {
		b.Queue(insert[orderLineRow]("ordering.order_lines"), values(toOrderLineRow(o.Id, i, l))...)
		queueArtworks(&b, "ordering.order_line_artworks", "order_id", string(o.Id), l.LineId, l.ArtworkIds)
	}
	b.Queue("DELETE FROM ordering.order_internal_notes WHERE order_id = $1", o.Id)
	for i, n := range o.InternalNotes {
		b.Queue(insert[internalNoteRow]("ordering.order_internal_notes"),
			values(internalNoteRow{o.Id, i, n.AuthorId, n.AuthorName, n.Text, n.CreatedAt})...)
	}
	for i, e := range o.StatusHistory {
		b.Queue(insert[statusEventRow]("ordering.order_status_events")+" ON CONFLICT (order_id, seq) DO NOTHING",
			values(toStatusEventRow(o.Id, i, e))...)
	}
	return tx.SendBatch(ctx, &b).Close()
}
