package mpbuilder.notifications
package db

import core.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import doobie.*
import doobie.implicits.*
import doobie.postgres.implicits.*
import doobie.generic.auto.*
import mpbuilder.json.NotificationCodecs.given
import mpbuilder.platform.db.*
import mpbuilder.platform.db.SharedColumns.given
import mpbuilder.shared.*

import java.time.Instant

private[notifications] object NotificationRows:

  given Meta[NotificationId]      = SqlColumns.text("NotificationId")(NotificationId(_))(_.value)
  given Meta[NotificationChannel] = SqlColumns.enumName("NotificationChannel", NotificationChannel.values)
  given Meta[NotificationKind]    = SqlColumns.enumName("NotificationKind", NotificationKind.values)
  given Meta[DeliveryStatus]      = SqlColumns.enumName("DeliveryStatus", DeliveryStatus.values)
  given Meta[RenderedMessage]     = SqlColumns.json[RenderedMessage]("RenderedMessage")

  final case class NotificationRow(
      id: NotificationId,
      kind: NotificationKind,
      channel: NotificationChannel,
      recipientAddress: String,
      recipientName: String,
      recipientLanguage: Language,
      orderId: Option[OrderId],
      payload: RenderedMessage,
      status: DeliveryStatus,
      attempts: Int,
      lastError: Option[String],
      createdAt: Instant,
      nextAttemptAt: Option[Instant],
      sentAt: Option[Instant]
  ):
    def toNotification: Notification =
      val address = RecipientAddress
        .parse(channel, recipientAddress)
        .fold(
          errs =>
            throw new IllegalStateException(
              s"Invalid $channel address for notification ${id.value}: ${errs.mkString(", ")}"
            ),
          identity
        )
      Notification(
        id = id,
        kind = kind,
        channel = channel,
        recipient = Recipient(recipientName, recipientLanguage, address),
        orderId = orderId,
        message = payload,
        status = status,
        attempts = attempts,
        lastError = lastError,
        createdAt = createdAt,
        nextAttemptAt = nextAttemptAt,
        sentAt = sentAt
      )

import NotificationRows.{given, *}

/** The outbox as one relational table with a frozen JSONB [[RenderedMessage]] payload; `due` and `search` evaluate
  * [[NotificationQueries]] semantics in SQL.
  */
private[notifications] final class PostgresNotificationRepository(db: Database) extends NotificationRepository:

  private def select =
    sql"""SELECT id, kind, channel, recipient_address, recipient_name, recipient_language, order_id, payload,
                 status, attempts, last_error, created_at, next_attempt_at, sent_at
          FROM notifications.notifications"""

  override def insertIfAbsent(n: Notification): IO[Boolean] =
    val r = n.recipient
    db.tx(
      sql"""INSERT INTO notifications.notifications
              (id, kind, channel, recipient_address, recipient_name, recipient_language, order_id, payload,
               status, attempts, last_error, created_at, next_attempt_at, sent_at)
            VALUES (${n.id}, ${n.kind}, ${n.channel}, ${r.address.raw}, ${r.name}, ${r.language}, ${n.orderId},
                    ${n.message}, ${n.status}, ${n.attempts}, ${n.lastError}, ${n.createdAt},
                    ${n.nextAttemptAt}, ${n.sentAt})
            ON CONFLICT (id) DO NOTHING""".update.run
    ).map(_ > 0)

  /** Only the delivery state changes after a notification is enqueued. */
  override def update(n: Notification): IO[Unit] =
    db.tx(
      sql"""UPDATE notifications.notifications
            SET status = ${n.status}, attempts = ${n.attempts}, last_error = ${n.lastError},
                next_attempt_at = ${n.nextAttemptAt}, sent_at = ${n.sentAt}
            WHERE id = ${n.id}""".update.run
    ).void

  override def due(now: Instant, limit: Int): IO[List[Notification]] =
    db.run(
      (select ++ sql""" WHERE status = 'Pending' AND next_attempt_at <= $now
                        ORDER BY next_attempt_at, created_at, id LIMIT $limit""").query[NotificationRow].to[List]
    ).map(_.toList.map(_.toNotification))

  override def search(filter: NotificationFilter): IO[List[Notification]] =
    val conditions = Seq(
      filter.orderId.map(id => sql"order_id = $id"),
      filter.channel.map(ch => sql"channel = $ch")
    ).flatten
    db.run(
      (select ++ SqlWhere(conditions) ++ sql" ORDER BY created_at DESC, id DESC LIMIT ${filter.limit}")
        .query[NotificationRow]
        .to[List]
    ).map(_.toList.map(_.toNotification))

object NotificationsDb:
  val migrations: MigrationSet = MigrationSet("notifications", "V1__notifications.sql")

  private[notifications] def repository(db: Database): NotificationRepository = new PostgresNotificationRepository(db)

  /** `NotificationService` with its outbox in PostgreSQL. */
  def service(
      db: Database,
      renderer: NotificationRenderer,
      sender: NotificationSender,
      policy: RetryPolicy = RetryPolicy.default,
      batchSize: Int = 50
  ): NotificationService =
    NotificationsCoreLayers.make(repository(db), renderer, sender, policy, batchSize)
