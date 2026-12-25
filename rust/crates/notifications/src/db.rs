//! PostgreSQL outbox (Scala `02-o-db` `PostgresNotificationRepository` / `NotificationsDb`): one relational table
//! (`notifications.notifications`) with the frozen [`RenderedMessage`] as a JSONB `payload`; `due` and `search`
//! evaluate the [`queries`](crate::core::queries) semantics in SQL.

use std::sync::Arc;

use async_trait::async_trait;
use mp_platform_db::sqlx::types::Json;
use mp_platform_db::{Database, Frag, MigrationSet, SqlWhere, columns, sqlx};
use mp_shared::{Instant, Language, OrderId};

use crate::core::{self, NotificationRepository, RetryPolicy};
use crate::model::*;
use crate::ports::*;

/// The `notifications` schema migrations (`V1__notifications.sql`, identical to Scala's).
pub fn migrations() -> MigrationSet {
    mp_platform_db::migration_set!("notifications", ["V1__notifications.sql"])
}

/// `NotificationService` with its outbox in PostgreSQL, [`RetryPolicy::default`] and batch size 50 (Scala
/// `NotificationsDb.service(db, renderer, sender)`).
pub fn service(
    db: Database,
    renderer: Arc<dyn NotificationRenderer>,
    sender: Arc<dyn NotificationSender>,
) -> Arc<dyn NotificationService> {
    service_with(
        db,
        renderer,
        sender,
        RetryPolicy::default(),
        core::DEFAULT_BATCH_SIZE,
    )
}

/// [`service`] with an explicit retry policy and batch size.
pub fn service_with(
    db: Database,
    renderer: Arc<dyn NotificationRenderer>,
    sender: Arc<dyn NotificationSender>,
    policy: RetryPolicy,
    batch_size: i32,
) -> Arc<dyn NotificationService> {
    core::make(repository(db), renderer, sender, policy, batch_size)
}

pub(crate) fn repository(db: Database) -> Arc<PostgresNotificationRepository> {
    Arc::new(PostgresNotificationRepository { db })
}

const SELECT: &str = "SELECT id, kind, channel, recipient_address, recipient_name, recipient_language, order_id, \
     payload, status, attempts, last_error, created_at, next_attempt_at, sent_at \
     FROM notifications.notifications";

#[derive(sqlx::FromRow)]
struct NotificationRow {
    id: String,
    kind: String,
    channel: String,
    recipient_address: String,
    recipient_name: String,
    recipient_language: String,
    order_id: Option<String>,
    payload: Json<RenderedMessage>,
    status: String,
    attempts: i32,
    last_error: Option<String>,
    created_at: Instant,
    next_attempt_at: Option<Instant>,
    sent_at: Option<Instant>,
}

impl NotificationRow {
    fn into_notification(self) -> Notification {
        let id = columns::decoded("NotificationId", &self.id, NotificationId::new(&self.id));
        let channel = columns::enum_name(
            "NotificationChannel",
            &self.channel,
            NotificationChannel::ALL,
            |c| c.name(),
        );
        let address =
            RecipientAddress::parse(channel, &self.recipient_address).unwrap_or_else(|errs| {
                panic!(
                    "Invalid {channel} address for notification {}: {errs}",
                    id.value()
                )
            });
        Notification {
            kind: columns::enum_name("NotificationKind", &self.kind, NotificationKind::ALL, |k| {
                k.name()
            }),
            channel,
            recipient: Recipient {
                name: self.recipient_name,
                language: columns::enum_name(
                    "Language",
                    &self.recipient_language,
                    Language::ALL,
                    |l| l.name(),
                ),
                address,
            },
            order_id: self
                .order_id
                .map(|raw| columns::decoded("OrderId", &raw, OrderId::new(&raw))),
            message: self.payload.0,
            status: columns::enum_name("DeliveryStatus", &self.status, DeliveryStatus::ALL, |s| {
                s.name()
            }),
            attempts: self.attempts,
            last_error: self.last_error,
            created_at: self.created_at,
            next_attempt_at: self.next_attempt_at,
            sent_at: self.sent_at,
            id,
        }
    }
}

pub(crate) struct PostgresNotificationRepository {
    db: Database,
}

#[async_trait]
impl NotificationRepository for PostgresNotificationRepository {
    async fn insert_if_absent(&self, n: &Notification) -> bool {
        let n = n.clone();
        let inserted = self
            .db
            .tx(async move |c| {
                sqlx::query(
                    "INSERT INTO notifications.notifications \
                       (id, kind, channel, recipient_address, recipient_name, recipient_language, order_id, payload, \
                        status, attempts, last_error, created_at, next_attempt_at, sent_at) \
                     VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13, $14) \
                     ON CONFLICT (id) DO NOTHING",
                )
                .bind(n.id.value())
                .bind(n.kind.name())
                .bind(n.channel.name())
                .bind(n.recipient.address.raw())
                .bind(&n.recipient.name)
                .bind(n.recipient.language.name())
                .bind(n.order_id.as_ref().map(|id| id.value()))
                .bind(Json(&n.message))
                .bind(n.status.name())
                .bind(n.attempts)
                .bind(&n.last_error)
                .bind(n.created_at)
                .bind(n.next_attempt_at)
                .bind(n.sent_at)
                .execute(&mut *c)
                .await
            })
            .await;
        inserted.rows_affected() > 0
    }

    /// Only the delivery state changes after a notification is enqueued.
    async fn update(&self, n: &Notification) {
        let n = n.clone();
        self.db
            .tx(async move |c| {
                sqlx::query(
                    "UPDATE notifications.notifications \
                     SET status = $1, attempts = $2, last_error = $3, next_attempt_at = $4, sent_at = $5 \
                     WHERE id = $6",
                )
                .bind(n.status.name())
                .bind(n.attempts)
                .bind(&n.last_error)
                .bind(n.next_attempt_at)
                .bind(n.sent_at)
                .bind(n.id.value())
                .execute(&mut *c)
                .await
            })
            .await;
    }

    async fn due(&self, now: Instant, limit: i32) -> Vec<Notification> {
        let rows: Vec<NotificationRow> = self
            .db
            .run(async move |c| {
                sqlx::query_as::<_, NotificationRow>(&format!(
                    "{SELECT} WHERE status = 'Pending' AND next_attempt_at <= $1 \
                     ORDER BY next_attempt_at, created_at, id LIMIT $2"
                ))
                .bind(now)
                .bind(i64::from(limit))
                .fetch_all(&mut *c)
                .await
            })
            .await;
        rows.into_iter()
            .map(NotificationRow::into_notification)
            .collect()
    }

    async fn search(&self, filter: &NotificationFilter) -> Vec<Notification> {
        let mut conditions = Vec::new();
        if let Some(id) = &filter.order_id {
            conditions.push(Frag::lit("order_id = ") + Frag::bind(id.value().to_string()));
        }
        if let Some(ch) = filter.channel {
            conditions.push(Frag::lit("channel = ") + Frag::bind(ch.name()));
        }
        let query = Frag::lit(SELECT)
            + SqlWhere::all(conditions)
            + Frag::lit(" ORDER BY created_at DESC, id DESC LIMIT ")
            + Frag::bind(i64::from(filter.limit));
        let rows: Vec<NotificationRow> = self
            .db
            .run(async move |c| {
                let mut qb = query.into_builder();
                qb.build_query_as::<NotificationRow>()
                    .fetch_all(&mut *c)
                    .await
            })
            .await;
        rows.into_iter()
            .map(NotificationRow::into_notification)
            .collect()
    }
}
