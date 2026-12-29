// Package db stores the outbox in PostgreSQL, one row per notification with its message as JSONB.
package db

import (
	"context"
	"embed"
	"fmt"

	"mpbuilder/modules/notifications"
	"mpbuilder/modules/notifications/internal/core"
	"mpbuilder/platform/db"
	"mpbuilder/shared"
)

//go:embed migrations/*.sql
var files embed.FS

var Migrations = db.Migrations("notifications", files, "migrations")

// New is a notifications service with its outbox in d.
func New(d *db.Database, renderer notifications.Renderer, sender notifications.Sender) notifications.Service {
	return core.NewService(outbox{d}, renderer, sender, core.DefaultRetryPolicy)
}

type row struct {
	Id                notifications.Id
	Kind              notifications.Kind
	Channel           notifications.Channel
	RecipientAddress  string
	RecipientName     string
	RecipientLanguage shared.Language
	OrderId           *shared.OrderId
	Payload           notifications.RenderedMessage
	Status            notifications.DeliveryStatus
	Attempts          int
	LastError         *string
	CreatedAt         shared.Instant
	NextAttemptAt     *shared.Instant
	SentAt            *shared.Instant
}

const selectNotifications = `
	SELECT id, kind, channel, recipient_address, recipient_name, recipient_language, order_id, payload,
	       status, attempts, last_error, created_at, next_attempt_at, sent_at
	FROM notifications.notifications`

func (r row) toDomain() (notifications.Notification, error) {
	address, err := notifications.ParseRecipientAddress(r.Channel, r.RecipientAddress)
	if err != nil {
		return notifications.Notification{}, fmt.Errorf("notification %s: %w", r.Id, err)
	}
	return notifications.Notification{
		Id:            r.Id,
		Kind:          r.Kind,
		Channel:       r.Channel,
		Recipient:     notifications.Recipient{Name: r.RecipientName, Language: r.RecipientLanguage, Address: address},
		OrderId:       r.OrderId,
		Message:       r.Payload,
		Status:        r.Status,
		Attempts:      r.Attempts,
		LastError:     r.LastError,
		CreatedAt:     r.CreatedAt,
		NextAttemptAt: r.NextAttemptAt,
		SentAt:        r.SentAt,
	}, nil
}

type outbox struct{ db *db.Database }

func (o outbox) InsertIfAbsent(ctx context.Context, n notifications.Notification) (bool, error) {
	tag, err := o.db.Exec(ctx, `
		INSERT INTO notifications.notifications
		  (id, kind, channel, recipient_address, recipient_name, recipient_language, order_id, payload,
		   status, attempts, last_error, created_at, next_attempt_at, sent_at)
		VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13, $14)
		ON CONFLICT (id) DO NOTHING`,
		n.Id, n.Kind, n.Channel, n.Recipient.Address.V.Raw(), n.Recipient.Name, n.Recipient.Language, n.OrderId,
		n.Message, n.Status, n.Attempts, n.LastError, n.CreatedAt, n.NextAttemptAt, n.SentAt)
	return tag.RowsAffected() > 0, err
}

func (o outbox) Update(ctx context.Context, n notifications.Notification) error {
	_, err := o.db.Exec(ctx, `
		UPDATE notifications.notifications
		SET status = $2, attempts = $3, last_error = $4, next_attempt_at = $5, sent_at = $6
		WHERE id = $1`,
		n.Id, n.Status, n.Attempts, n.LastError, n.NextAttemptAt, n.SentAt)
	return err
}

func (o outbox) Due(ctx context.Context, now shared.Instant, limit int) ([]notifications.Notification, error) {
	return o.list(ctx, selectNotifications+`
		WHERE status = 'Pending' AND next_attempt_at <= $1
		ORDER BY next_attempt_at, created_at, id LIMIT $2`, now, limit)
}

func (o outbox) Search(ctx context.Context, f core.Filter) ([]notifications.Notification, error) {
	var w db.Where
	if f.OrderId != nil {
		w.And("order_id = ?", *f.OrderId)
	}
	if f.Channel != nil {
		w.And("channel = ?", *f.Channel)
	}
	args := append(w.Args, f.Limit)
	return o.list(ctx, fmt.Sprintf("%s%s ORDER BY created_at DESC, id DESC LIMIT $%d", selectNotifications, w.Sql(), len(args)), args...)
}

func (o outbox) list(ctx context.Context, sql string, args ...any) ([]notifications.Notification, error) {
	rows, err := db.Rows[row](ctx, o.db, sql, args...)
	if err != nil {
		return nil, err
	}
	found := make([]notifications.Notification, len(rows))
	for i, r := range rows {
		if found[i], err = r.toDomain(); err != nil {
			return nil, err
		}
	}
	return found, nil
}
