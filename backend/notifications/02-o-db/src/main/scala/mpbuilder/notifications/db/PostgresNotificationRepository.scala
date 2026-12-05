package mpbuilder.notifications
package db

import core.*
import kyo.*
import mpbuilder.platform.db.{Database, MigrationSet, SqlColumns}
import mpbuilder.platform.db.SharedColumns.given
import mpbuilder.shared.*

import java.time.Instant

private[notifications] object NotificationRows:
  given SqlNaming = SqlNaming.SnakeCase

  given SqlSchema.Column[NotificationId]   = SqlColumns.text("NotificationId")(NotificationId(_))(_.value)
  given SqlSchema.Column[NotificationKind] = SqlColumns.enumName("NotificationKind", NotificationKind.values)
  given SqlSchema.Column[DeliveryStatus]   = SqlColumns.enumName("DeliveryStatus", DeliveryStatus.values)

  final case class NotificationRow(
      id: NotificationId,
      kind: NotificationKind,
      recipientEmail: EmailAddress,
      recipientName: String,
      recipientLanguage: Language,
      orderId: Option[OrderId],
      subject: String,
      bodyText: String,
      bodyHtml: String,
      status: DeliveryStatus,
      attempts: Int,
      lastError: Option[String],
      createdAt: Instant,
      nextAttemptAt: Option[Instant],
      sentAt: Option[Instant],
  ):
    def toNotification: Notification =
      Notification(
        id, kind, Recipient(recipientEmail, recipientName, recipientLanguage), orderId,
        RenderedEmail(subject, bodyText, bodyHtml), status, attempts, lastError, createdAt, nextAttemptAt, sentAt,
      )

import NotificationRows.{given, *}

/** The outbox as one relational table; `due` and `search` evaluate [[NotificationQueries]] semantics in SQL. */
private[notifications] final class PostgresNotificationRepository(db: Database) extends NotificationRepository:

  private def select(using Frame) =
    sql"""SELECT id, kind, recipient_email, recipient_name, recipient_language, order_id, subject, body_text, body_html,
                 status, attempts, last_error, created_at, next_attempt_at, sent_at
          FROM notifications.notifications"""

  override def insertIfAbsent(n: Notification): Boolean < Async =
    val r = n.recipient
    db.tx(
      sql"""INSERT INTO notifications.notifications
              (id, kind, recipient_email, recipient_name, recipient_language, order_id, subject, body_text, body_html,
               status, attempts, last_error, created_at, next_attempt_at, sent_at)
            VALUES (${n.id}, ${n.kind}, ${r.email}, ${r.name}, ${r.language}, ${n.orderId}, ${n.email.subject},
                    ${n.email.text}, ${n.email.html}, ${n.status}, ${n.attempts}, ${n.lastError}, ${n.createdAt},
                    ${n.nextAttemptAt}, ${n.sentAt})
            ON CONFLICT (id) DO NOTHING""".execute
    ).map(_ > 0)

  /** Only the delivery state changes after a notification is enqueued. */
  override def update(n: Notification): Unit < Async =
    db.tx(
      sql"""UPDATE notifications.notifications
            SET status = ${n.status}, attempts = ${n.attempts}, last_error = ${n.lastError},
                next_attempt_at = ${n.nextAttemptAt}, sent_at = ${n.sentAt}
            WHERE id = ${n.id}""".execute
    ).unit

  override def due(now: Instant, limit: Int): List[Notification] < Async =
    db.run(
      (select ++ sql""" WHERE status = 'Pending' AND next_attempt_at <= $now
                        ORDER BY next_attempt_at, created_at, id LIMIT $limit""").as[NotificationRow].run
    ).map(_.toList.map(_.toNotification))

  override def search(filter: NotificationFilter): List[Notification] < Async =
    val where = filter.orderId.fold(sql"")(id => sql" WHERE order_id = $id")
    db.run(
      (select ++ where ++ sql" ORDER BY created_at DESC, id DESC LIMIT ${filter.limit}").as[NotificationRow].run
    ).map(_.toList.map(_.toNotification))

object NotificationsDb:
  val migrations: MigrationSet = MigrationSet("notifications", "V1__notifications.sql")

  private[notifications] def repository(db: Database): NotificationRepository = new PostgresNotificationRepository(db)

  /** `NotificationService` with its outbox in PostgreSQL. */
  def service(db: Database, sender: EmailSender, settings: NotificationSettings): NotificationService =
    NotificationsCoreLayers.make(repository(db), sender, settings)
