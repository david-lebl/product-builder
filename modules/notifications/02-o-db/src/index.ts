import { join } from 'node:path'
import {
  createNotificationService,
  type DeliveryOptions,
  DeliveryStatus,
  type Notification,
  NotificationChannel,
  NotificationFilter,
  NotificationId,
  NotificationKind,
  type NotificationRenderer,
  type NotificationSender,
  type NotificationService,
  RecipientAddress,
  RenderedMessage,
} from '@mpb/notifications-core'
import type { NotificationRepository } from '@mpb/notifications-core/ports'
import { type Database, migrationSet, type Sql } from '@mpb/platform-db'
import { Instant, Language, OrderId, Result } from '@mpb/shared'

export const notificationsMigrations = migrationSet(
  'notifications',
  join(import.meta.dirname, '../migrations'),
  'V1__notifications.sql',
)

type NotificationRow = {
  id: string
  kind: string
  channel: string
  recipient_address: string
  recipient_name: string
  recipient_language: string
  order_id: string | null
  payload: unknown
  status: string
  attempts: number
  last_error: string | null
  created_at: Date
  next_attempt_at: Date | null
  sent_at: Date | null
}

const instant = (d: Date | null): Instant | undefined => (d ? Instant.fromDate(d) : undefined)

function toNotification(row: NotificationRow): Notification {
  const channel = NotificationChannel.parse(row.channel)
  return {
    id: NotificationId.unsafe(row.id),
    kind: NotificationKind.parse(row.kind),
    channel,
    recipient: {
      name: row.recipient_name,
      language: Language.parse(row.recipient_language),
      address: Result.orThrow(RecipientAddress.parse(channel, row.recipient_address)),
    },
    orderId: row.order_id === null ? undefined : OrderId.unsafe(row.order_id),
    message: RenderedMessage.parse(row.payload),
    status: DeliveryStatus.parse(row.status),
    attempts: row.attempts,
    lastError: row.last_error ?? undefined,
    createdAt: Instant.fromDate(row.created_at),
    nextAttemptAt: instant(row.next_attempt_at),
    sentAt: instant(row.sent_at),
  }
}

/** The outbox as one table with a frozen JSONB [[RenderedMessage]]; `due` and `search` evaluate the semantics of
 * `NotificationQueries` in SQL.
 */
export function createPostgresNotificationRepository(db: Database): NotificationRepository {
  const select = (sql: Sql) => sql`
    SELECT id, kind, channel, recipient_address, recipient_name, recipient_language, order_id, payload,
           status, attempts, last_error, created_at, next_attempt_at, sent_at
    FROM notifications.notifications`

  return {
    async insertIfAbsent(n) {
      const r = n.recipient
      const inserted = await db.run(
        sql => sql`
          INSERT INTO notifications.notifications
            (id, kind, channel, recipient_address, recipient_name, recipient_language, order_id, payload,
             status, attempts, last_error, created_at, next_attempt_at, sent_at)
          VALUES (${n.id}, ${n.kind}, ${n.channel}, ${RecipientAddress.raw(r.address)}, ${r.name}, ${r.language},
                  ${n.orderId ?? null}, ${sql.json(n.message)}, ${n.status}, ${n.attempts}, ${n.lastError ?? null},
                  ${n.createdAt}, ${n.nextAttemptAt ?? null}, ${n.sentAt ?? null})
          ON CONFLICT (id) DO NOTHING`,
      )
      return inserted.count > 0
    },
    async update(n) {
      await db.run(
        sql => sql`
          UPDATE notifications.notifications
          SET status = ${n.status}, attempts = ${n.attempts}, last_error = ${n.lastError ?? null},
              next_attempt_at = ${n.nextAttemptAt ?? null}, sent_at = ${n.sentAt ?? null}
          WHERE id = ${n.id}`,
      )
    },
    async due(now, limit) {
      const rows = await db.run(
        sql => sql<NotificationRow[]>`
          ${select(sql)} WHERE status = 'Pending' AND next_attempt_at <= ${now}
          ORDER BY next_attempt_at, created_at, id LIMIT ${limit}`,
      )
      return rows.map(toNotification)
    },
    async search({ orderId, channel, limit = NotificationFilter.defaultLimit }) {
      const rows = await db.run(
        sql => sql<NotificationRow[]>`
          ${select(sql)}
          WHERE ${orderId === undefined ? sql`TRUE` : sql`order_id = ${orderId}`}
            AND ${channel === undefined ? sql`TRUE` : sql`channel = ${channel}`}
          ORDER BY created_at DESC, id DESC LIMIT ${limit}`,
      )
      return rows.map(toNotification)
    },
  }
}

/** `NotificationService` with its outbox in PostgreSQL. */
export const createPostgresNotificationService = (
  db: Database,
  renderer: NotificationRenderer,
  sender: NotificationSender,
  options: DeliveryOptions = {},
): NotificationService =>
  createNotificationService({ repo: createPostgresNotificationRepository(db), renderer, sender, ...options })
