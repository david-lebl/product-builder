package mpbuilder.notifications
package db

import core.*
import cats.effect.*
import mpbuilder.json.NotificationCodecs.given
import mpbuilder.platform.db.*
import mpbuilder.shared.*
import skunk.*
import skunk.codec.all.*
import skunk.data.Completion
import skunk.implicits.*

import java.time.Instant

private[notifications] object NotificationRows:

  val notificationId: Codec[NotificationId]           = SqlColumns.text("NotificationId")(NotificationId(_))(_.value)
  val notificationChannel: Codec[NotificationChannel] =
    SqlColumns.enumName("NotificationChannel", NotificationChannel.values)
  val notificationKind: Codec[NotificationKind]       = SqlColumns.enumName("NotificationKind", NotificationKind.values)
  val deliveryStatus: Codec[DeliveryStatus]           = SqlColumns.enumName("DeliveryStatus", DeliveryStatus.values)
  val renderedMessage: Codec[RenderedMessage]         = SqlColumns.json[RenderedMessage]("RenderedMessage")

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

  val rowCodec: Codec[NotificationRow] =
    (notificationId *: notificationKind *: notificationChannel *: text *: text *: SharedColumns.language *:
      SharedColumns.orderId.opt *: renderedMessage *: deliveryStatus *: int4 *: text.opt *:
      SharedColumns.instant *: SharedColumns.instant.opt *: SharedColumns.instant.opt).to[NotificationRow]

  def toRow(n: Notification): NotificationRow =
    val r = n.recipient
    NotificationRow(
      id = n.id,
      kind = n.kind,
      channel = n.channel,
      recipientAddress = r.address.raw,
      recipientName = r.name,
      recipientLanguage = r.language,
      orderId = n.orderId,
      payload = n.message,
      status = n.status,
      attempts = n.attempts,
      lastError = n.lastError,
      createdAt = n.createdAt,
      nextAttemptAt = n.nextAttemptAt,
      sentAt = n.sentAt
    )

import NotificationRows.*

/** The outbox as one relational table with a frozen JSONB [[RenderedMessage]] payload; `due` and `search` evaluate
  * [[NotificationQueries]] semantics in SQL.
  */
private[notifications] final class PostgresNotificationRepository(db: Database) extends NotificationRepository:

  private val selectBase: AppliedFragment =
    sql"""SELECT id, kind, channel, recipient_address, recipient_name, recipient_language, order_id, payload,
                 status, attempts, last_error, created_at, next_attempt_at, sent_at
          FROM notifications.notifications"""(Void)

  private val insertCmd: Command[NotificationRow] =
    sql"""INSERT INTO notifications.notifications
            (id, kind, channel, recipient_address, recipient_name, recipient_language, order_id, payload,
             status, attempts, last_error, created_at, next_attempt_at, sent_at)
          VALUES ($rowCodec)
          ON CONFLICT (id) DO NOTHING""".command

  private val updateCmd =
    sql"""UPDATE notifications.notifications
          SET status = $deliveryStatus, attempts = $int4, last_error = ${text.opt},
              next_attempt_at = ${SharedColumns.instant.opt}, sent_at = ${SharedColumns.instant.opt}
          WHERE id = $notificationId""".command

  private val dueQuery =
    sql"""SELECT id, kind, channel, recipient_address, recipient_name, recipient_language, order_id, payload,
                 status, attempts, last_error, created_at, next_attempt_at, sent_at
          FROM notifications.notifications
          WHERE status = 'Pending' AND next_attempt_at <= ${SharedColumns.instant}
          ORDER BY next_attempt_at, created_at, id LIMIT $int4""".query(rowCodec)

  override def insertIfAbsent(n: Notification): IO[Boolean] =
    db.tx(_.execute(insertCmd)(toRow(n))).map {
      case Completion.Insert(count) => count > 0
      case Completion.Update(count) => count > 0
      case Completion.Delete(count) => count > 0
      case _                        => false
    }

  /** Only the delivery state changes after a notification is enqueued. */
  override def update(n: Notification): IO[Unit] =
    db.tx(_.execute(updateCmd)((n.status, n.attempts, n.lastError, n.nextAttemptAt, n.sentAt, n.id))).void

  override def due(now: Instant, limit: Int): IO[List[Notification]] =
    db.run(_.execute(dueQuery)((now, limit))).map(_.map(_.toNotification))

  override def search(filter: NotificationFilter): IO[List[Notification]] =
    val conditions = Seq(
      filter.orderId.map(id => sql"order_id = ${SharedColumns.orderId}"(id)),
      filter.channel.map(ch => sql"channel = $notificationChannel"(ch))
    ).flatten
    val af: AppliedFragment =
      selectBase |+| SqlWhere(conditions) |+| sql" ORDER BY created_at DESC, id DESC LIMIT $int4"(filter.limit)
    db.run(s => s.execute(af.fragment.query(rowCodec))(af.argument)).map(_.map(_.toNotification))

object NotificationsDb:
  val migrations: MigrationSet =
    MigrationSet.fromEmbedded("notifications", EmbeddedMigrations.scripts, "V1__notifications.sql")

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
