package mpbuilder.notifications

import mpbuilder.shared.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import java.time.Instant

// ── Identity ─────────────────────────────────────────────────────────────────

/** Identifies one notification. Producers derive it from the event and channel that caused it (e.g.
  * `order/ord-1/status/Accepted/1733130000000/email`), so handling the same event twice enqueues it once while
  * fanning out one event across multiple channels stays distinct.
  */
opaque type NotificationId = String
object NotificationId:
  def apply(raw: String): Validation[String, NotificationId] =
    if raw.trim.nonEmpty then Validation.succeed(raw.trim)
    else Validation.fail("NotificationId must not be empty")
  def unsafe(raw: String): NotificationId          = raw
  extension (id: NotificationId) def value: String = id

// ── Channels & addressing ────────────────────────────────────────────────────

/** Delivery channels supported by the notifications context. Adding a provider for a channel requires only a
  * [[NotificationRenderer]] and [[NotificationSender]] adapter — the core outbox is channel-agnostic.
  */
enum NotificationChannel:
  case Email
  case Sms
  case WhatsApp

/** Channel-specific destination address. */
enum RecipientAddress:
  case Email(address: EmailAddress)
  case Sms(phone: NonEmptyString)
  case WhatsApp(phone: NonEmptyString)

  def channel: NotificationChannel = this match
    case _: Email    => NotificationChannel.Email
    case _: Sms      => NotificationChannel.Sms
    case _: WhatsApp => NotificationChannel.WhatsApp

  def raw: String = this match
    case Email(a)    => a.value
    case Sms(p)      => p.value
    case WhatsApp(p) => p.value

object RecipientAddress:
  def parse(channel: NotificationChannel, raw: String): Validation[String, RecipientAddress] =
    channel match
      case NotificationChannel.Email    => EmailAddress(raw).map(Email(_))
      case NotificationChannel.Sms      => NonEmptyString(raw).map(Sms(_))
      case NotificationChannel.WhatsApp => NonEmptyString(raw).map(WhatsApp(_))

/** Who receives a notification, in which language, and on which channel. */
final case class Recipient(name: String, language: Language, address: RecipientAddress):
  def channel: NotificationChannel = address.channel

// ── What happened (channel-agnostic domain facts) ────────────────────────────

/** Where the customer follows an order: under *My account* once signed in, or — a guest order — on the order's own
  * page, opened by the secret key of its link.
  */
enum OrderPage:
  case Account
  case Guest(accessKey: String)

/** Order as referenced from a notification. */
final case class OrderRef(number: String, page: OrderPage)

/** One ordered product: what it is and how many (prices are left to the order total, which includes shipping and
  * discounts).
  */
final case class OrderLineSummary(description: String, quantity: Int, copies: Int)

final case class PickupPlace(name: String, address: String, openingHours: Option[String] = None)

enum DeliveryInfo:
  case Pickup(place: PickupPlace)
  case Courier(service: String, address: String)

enum PaymentInfo:
  /** Unpaid bank transfer: what the customer needs to pay. */
  case BankTransfer(iban: String, bic: Option[String], accountHolder: String, variableSymbol: String)
  case Card
  case OnAccount(dueDays: Option[Int])

/** What one notification is about. Each case carries only the (already localised) domain facts a channel renderer
  * needs, so the notifications context knows nothing about the contexts that trigger them.
  */
enum NotificationContent:
  case OrderReceived(
      order: OrderRef,
      lines: List[OrderLineSummary],
      totalGross: Money,
      currency: Currency,
      delivery: DeliveryInfo,
      payment: PaymentInfo
  )
  case PaymentReceived(order: OrderRef, amount: Money, currency: Currency)
  case OrderAccepted(order: OrderRef)
  case OrderOnHold(order: OrderRef, reason: String)
  case OrderResumed(order: OrderRef)
  case ReadyForPickup(order: OrderRef, place: Option[PickupPlace])
  case OrderDispatched(order: OrderRef, service: Option[String])
  case OrderCancelled(order: OrderRef, reason: String)
  case ArtworkChangesRequested(order: OrderRef, item: String, notes: String)
  case ArtworkRejected(order: OrderRef, item: String, reason: String)

  /** Passwordless sign-in one-time code. Delivered directly (never stored in the persistent outbox). */
  case LoginOtp(code: String, expiresInMinutes: Int)

  def kind: NotificationKind = this match
    case _: OrderReceived           => NotificationKind.OrderReceived
    case _: PaymentReceived         => NotificationKind.PaymentReceived
    case _: OrderAccepted           => NotificationKind.OrderAccepted
    case _: OrderOnHold             => NotificationKind.OrderOnHold
    case _: OrderResumed            => NotificationKind.OrderResumed
    case _: ReadyForPickup          => NotificationKind.ReadyForPickup
    case _: OrderDispatched         => NotificationKind.OrderDispatched
    case _: OrderCancelled          => NotificationKind.OrderCancelled
    case _: ArtworkChangesRequested => NotificationKind.ArtworkChangesRequested
    case _: ArtworkRejected         => NotificationKind.ArtworkRejected
    case _: LoginOtp                => NotificationKind.LoginOtp

enum NotificationKind:
  case OrderReceived, PaymentReceived, OrderAccepted, OrderOnHold, OrderResumed, ReadyForPickup, OrderDispatched,
    OrderCancelled, ArtworkChangesRequested, ArtworkRejected, LoginOtp

// ── Rendered channel payload ─────────────────────────────────────────────────

/** Channel-specific message produced by a [[NotificationRenderer]] adapter and frozen in the outbox. */
enum RenderedMessage:
  /** Plain-text + inline-styled HTML e-mail body. */
  case Email(subject: String, text: String, html: String)

  /** Short plain-text SMS body. */
  case Sms(text: String)

  /** Pre-approved WhatsApp Business template + positional parameters. */
  case WhatsApp(templateName: String, languageCode: String, parameters: List[String])

  def channel: NotificationChannel = this match
    case _: Email    => NotificationChannel.Email
    case _: Sms      => NotificationChannel.Sms
    case _: WhatsApp => NotificationChannel.WhatsApp

// ── Outbox record ────────────────────────────────────────────────────────────

enum DeliveryStatus:
  /** Waiting for its first or next attempt (see `Notification.nextAttemptAt`). */
  case Pending
  case Sent

  /** Given up: a permanent error or too many attempts. */
  case Failed

/** One customer notification in the outbox, rendered when it was enqueued; doubles as the delivery log. */
final case class Notification(
    id: NotificationId,
    kind: NotificationKind,
    channel: NotificationChannel,
    recipient: Recipient,
    orderId: Option[OrderId],
    message: RenderedMessage,
    status: DeliveryStatus,
    attempts: Int,
    lastError: Option[String],
    createdAt: Instant,
    nextAttemptAt: Option[Instant],
    sentAt: Option[Instant]
)

final case class NotifyCmd(
    id: NotificationId,
    recipient: Recipient,
    /** The order the notification is about, for the per-order delivery log. */
    orderId: Option[OrderId],
    content: NotificationContent
)

final case class NotificationFilter(
    orderId: Option[OrderId] = None,
    channel: Option[NotificationChannel] = None,
    limit: Int = 100
)

final case class DispatchReport(sent: Int, retrying: Int, failed: Int):
  def attempted: Int = sent + retrying + failed

object DispatchReport:
  val empty: DispatchReport = DispatchReport(0, 0, 0)

// ── Errors ───────────────────────────────────────────────────────────────────

/** Errors when rendering/enqueueing a notification (not delivery transport errors). */
enum NotificationError(val message: String):
  case UnsupportedChannel(channel: NotificationChannel)
      extends NotificationError(s"No notification renderer configured for channel $channel")
  case ChannelMismatch(expected: NotificationChannel, actual: NotificationChannel)
      extends NotificationError(s"Renderer returned $actual payload for $expected recipient")
  case RenderFailed(channel: NotificationChannel, reason: String)
      extends NotificationError(s"Failed to render $channel notification: $reason")

/** Why a notification could not be delivered. `permanent` errors (bad address, rejected message) are not retried. */
final case class DeliveryError(message: String, permanent: Boolean = false)

// ── Outbound port: message rendering ─────────────────────────────────────────

/** Renders typed [[NotificationContent]] into a channel-specific [[RenderedMessage]].
  *
  * Template copy, localisation and markup live in outbound adapters (e.g. `02-o-templates`), never in `01-c-core`.
  */
trait NotificationRenderer:
  def render(content: NotificationContent, recipient: Recipient): EitherT[IO, NotificationError, RenderedMessage]

object NotificationRenderer:
  /** Routes rendering to the adapter registered for the recipient's channel. */
  def byChannel(renderers: Map[NotificationChannel, NotificationRenderer]): NotificationRenderer =
    (content, recipient) =>
      renderers.get(recipient.channel) match
        case Some(renderer) => renderer.render(content, recipient)
        case None           => Effects.fail(NotificationError.UnsupportedChannel(recipient.channel))

// ── Outbound port: channel delivery ──────────────────────────────────────────

/** What a [[NotificationSender]] delivers. */
final case class OutboundNotification(
    id: NotificationId,
    kind: NotificationKind,
    recipient: Recipient,
    message: RenderedMessage
):
  def channel: NotificationChannel = message.channel

trait NotificationSender:
  def send(notification: OutboundNotification): EitherT[IO, DeliveryError, Unit]

object NotificationSender:
  /** Routes each outbound notification to the sender registered for its channel. */
  def byChannel(senders: Map[NotificationChannel, NotificationSender]): NotificationSender =
    notification =>
      senders.get(notification.channel) match
        case Some(sender) => sender.send(notification)
        case None         =>
          Effects.fail(DeliveryError(s"No sender configured for channel ${notification.channel}", permanent = true))

  /** Logs each notification instead of sending it — the default for local development and the static browser demo. */
  val logging: NotificationSender = new LoggingNotificationSender

/** Logs each notification at WARN (like dev OTP delivery) so it shows with the server's default log level. */
final class LoggingNotificationSender extends NotificationSender:
  override def send(notification: OutboundNotification): EitherT[IO, DeliveryError, Unit] =
    val header =
      s"[DEV ${notification.channel.toString.toUpperCase}] to=${notification.recipient.address.raw} id=${notification.id.value}"
    val detail = notification.message match
      case RenderedMessage.Email(subject, text, _)     => s"""subject="$subject"\n$text"""
      case RenderedMessage.Sms(text)                   => text
      case RenderedMessage.WhatsApp(tpl, lang, params) =>
        s"template=$tpl lang=$lang params=${params.mkString("[", ", ", "]")}"
    Log.warn(s"$header $detail").liftE

// ── Inbound port (Module API) ────────────────────────────────────────────────

trait NotificationService:
  /** Renders the notification and stores it as `Pending`. Returns `false` (and stores nothing) when a notification
    * with the same id already exists.
    */
  def enqueue(cmd: NotifyCmd): EitherT[IO, NotificationError, Boolean]

  /** Attempts every notification that is due: marks it `Sent`, schedules a retry, or gives up. */
  def dispatchDue: IO[DispatchReport]

  /** The delivery log of one order, newest first. */
  def listForOrder(orderId: OrderId): IO[List[Notification]]

  def listRecent(limit: Int = 50): IO[List[Notification]]
