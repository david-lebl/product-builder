package mpbuilder.notifications
package core

import mpbuilder.shared.*
import kyo.*
import java.time.{Duration as JDuration, Instant}

// ── Outbound port: outbox persistence ────────────────────────────────────────

private[notifications] trait NotificationRepository:
  /** Stores `n` unless a notification with its id exists; `true` when stored. */
  def insertIfAbsent(n: Notification): AppIO[Boolean]

  /** Replaces the stored notification with the same id. */
  def update(n: Notification): AppIO[Unit]

  /** `Pending` notifications whose next attempt is at or before `now`, oldest first. */
  def due(now: Instant, limit: Int): AppIO[List[Notification]]

  /** Newest first. */
  def search(filter: NotificationFilter): AppIO[List[Notification]]

// ── Retry policy ─────────────────────────────────────────────────────────────

/** How often and how soon a failed delivery is retried. Attempt `n` (1-based) that fails waits `backoff(n - 1)`
  * (the last value repeats) before the next one; after `maxAttempts` the notification is given up.
  */
final case class RetryPolicy(maxAttempts: Int, backoff: List[JDuration]):
  def delayAfter(attempt: Int): JDuration =
    backoff.lift(attempt - 1).orElse(backoff.lastOption).getOrElse(JDuration.ZERO)

object RetryPolicy:
  val default: RetryPolicy = RetryPolicy(
    maxAttempts = 6,
    backoff = List(
      JDuration.ofMinutes(1),
      JDuration.ofMinutes(5),
      JDuration.ofMinutes(15),
      JDuration.ofHours(1),
      JDuration.ofHours(4)
    )
  )

// ── Pure delivery state transitions ──────────────────────────────────────────

private[notifications] object Delivery:

  def create(cmd: NotifyCmd, message: RenderedMessage, now: Instant): Notification =
    Notification(
      id = cmd.id,
      kind = cmd.content.kind,
      channel = cmd.recipient.channel,
      recipient = cmd.recipient,
      orderId = cmd.orderId,
      message = message,
      status = DeliveryStatus.Pending,
      attempts = 0,
      lastError = None,
      createdAt = now,
      nextAttemptAt = Some(now),
      sentAt = None
    )

  def sent(n: Notification, now: Instant): Notification =
    n.copy(
      status = DeliveryStatus.Sent,
      attempts = n.attempts + 1,
      lastError = None,
      nextAttemptAt = None,
      sentAt = Some(now)
    )

  def failed(n: Notification, error: DeliveryError, policy: RetryPolicy, now: Instant): Notification =
    val attempts = n.attempts + 1
    if error.permanent || attempts >= policy.maxAttempts then
      n.copy(status = DeliveryStatus.Failed, attempts = attempts, lastError = Some(error.message), nextAttemptAt = None)
    else
      n.copy(
        attempts = attempts,
        lastError = Some(error.message),
        nextAttemptAt = Some(now.plus(policy.delayAfter(attempts)))
      )

  def outbound(n: Notification): OutboundNotification =
    OutboundNotification(n.id, n.kind, n.recipient, n.message)

// ── Live service ─────────────────────────────────────────────────────────────

private[notifications] final class NotificationServiceLive(
    repo: NotificationRepository,
    renderer: NotificationRenderer,
    sender: NotificationSender,
    policy: RetryPolicy,
    batchSize: Int
) extends NotificationService:

  override def enqueue(cmd: NotifyCmd): Boolean < (App & Abort[NotificationError]) =
    for
      rendered <- renderer.render(cmd.content, cmd.recipient)
      _        <- Effects.failWhen(rendered.channel != cmd.recipient.channel)(
        NotificationError.ChannelMismatch(cmd.recipient.channel, rendered.channel)
      )
      now    <- Effects.now
      stored <- repo.insertIfAbsent(Delivery.create(cmd, rendered, now))
    yield stored

  override def dispatchDue: AppIO[DispatchReport] =
    Effects.now.map(dispatchDueAt)

  def dispatchDueAt(now: Instant): AppIO[DispatchReport] =
    repo.due(now, batchSize).map { due =>
      Kyo.foldLeft(due)(DispatchReport.empty)((report, n) => attempt(n, now).map(add(report, _)))
    }

  private def attempt(n: Notification, now: Instant): AppIO[Notification] =
    for
      result <- Abort.run[DeliveryError](sender.send(Delivery.outbound(n)))
      next = result match
        case Result.Success(_)     => Delivery.sent(n, now)
        case Result.Failure(error) => Delivery.failed(n, error, policy, now)
        case Result.Panic(ex)      =>
          Delivery.failed(n, DeliveryError(s"${ex.getClass.getSimpleName}: ${ex.getMessage}"), policy, now)
      _ <- logFailure(next)
      _ <- repo.update(next)
    yield next

  private def logFailure(n: Notification): Unit < Sync =
    n.lastError match
      case None      => Kyo.unit
      case Some(err) =>
        val label =
          s"Notification ${n.id.value} (${n.channel} to ${n.recipient.address.raw}, attempt ${n.attempts}/${policy.maxAttempts})"
        n.nextAttemptAt match
          case Some(at) => Log.warn(s"$label failed, retrying at $at: $err")
          case None     => Log.error(s"$label failed permanently: $err")

  private def add(report: DispatchReport, n: Notification): DispatchReport = n.status match
    case DeliveryStatus.Sent    => report.copy(sent = report.sent + 1)
    case DeliveryStatus.Failed  => report.copy(failed = report.failed + 1)
    case DeliveryStatus.Pending => report.copy(retrying = report.retrying + 1)

  override def listForOrder(orderId: OrderId): AppIO[List[Notification]] =
    repo.search(NotificationFilter(orderId = Some(orderId)))

  override def listRecent(limit: Int): AppIO[List[Notification]] =
    repo.search(NotificationFilter(limit = limit))

/** Reference semantics of [[NotificationRepository]] queries, shared by the in-memory adapter and the contract spec. */
object NotificationQueries:
  def due(all: Iterable[Notification], now: Instant, limit: Int): List[Notification] =
    all.iterator
      .filter(n => n.status == DeliveryStatus.Pending && n.nextAttemptAt.exists(!_.isAfter(now)))
      .toList
      .sortBy(n => (n.nextAttemptAt.get, n.createdAt, n.id.value))
      .take(limit)

  def search(all: Iterable[Notification], filter: NotificationFilter): List[Notification] =
    all.iterator
      .filter(n =>
        filter.orderId.forall(id => n.orderId.contains(id)) &&
          filter.channel.forall(ch => n.channel == ch)
      )
      .toList
      .sortBy(n => (n.createdAt, n.id.value))
      .reverse
      .take(filter.limit)

private[notifications] object NotificationsCoreLayers:
  def make(
      repo: NotificationRepository,
      renderer: NotificationRenderer,
      sender: NotificationSender,
      policy: RetryPolicy = RetryPolicy.default,
      batchSize: Int = 50
  ): NotificationService =
    NotificationServiceLive(repo, renderer, sender, policy, batchSize)

/** Background delivery: attempts due notifications every `interval`, forever. A failed round is logged and the next
  * one runs as usual (each notification's own retry schedule lives in the outbox).
  */
object NotificationDispatcher:
  def loop(service: NotificationService, interval: Duration)(using Frame): Nothing < Async =
    Loop.forever {
      Abort
        .run[Throwable](CallContext.asSystem("notification-dispatcher")(service.dispatchDue))
        .map {
          case Result.Success(r) if r.retrying + r.failed > 0 =>
            Log.warn(s"Customer notifications: sent=${r.sent} retrying=${r.retrying} failed=${r.failed}")
          case Result.Success(_) => ()
          case other             => Log.error(s"Customer notification dispatch failed: $other")
        }
        .andThen(Async.sleep(interval))
    }
