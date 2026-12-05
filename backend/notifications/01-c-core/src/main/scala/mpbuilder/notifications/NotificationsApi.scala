package mpbuilder.notifications

import mpbuilder.shared.*
import kyo.*
import java.time.Instant

// ── Identity ─────────────────────────────────────────────────────────────────

/** Identifies one notification. Producers derive it from the event that caused it (e.g.
  * `order/ord-1/status/Accepted/1733130000000`), so handling the same event twice enqueues it once.
  */
opaque type NotificationId = String
object NotificationId:
  def apply(raw: String): Validation[String, NotificationId] =
    if raw.trim.nonEmpty then Validation.succeed(raw.trim)
    else Validation.fail("NotificationId must not be empty")
  def unsafe(raw: String): NotificationId = raw
  extension (id: NotificationId) def value: String = id

// ── Who & what ───────────────────────────────────────────────────────────────

/** An e-mail address with an optional display name. */
final case class Mailbox(email: EmailAddress, name: Option[String] = None)

/** Who receives a notification and in which language it is written. */
final case class Recipient(email: EmailAddress, name: String, language: Language):
  def mailbox: Mailbox = Mailbox(email, Option(name.trim).filter(_.nonEmpty))

/** Order as referenced from a mail. `hasAccount` = the customer can follow it under *My account* (guests cannot). */
final case class OrderRef(number: String, hasAccount: Boolean)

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

/** What one e-mail is about. Each case carries exactly the (already localised) data its template needs, so the
  * notifications context knows nothing about the contexts that trigger them.
  */
enum NotificationContent:
  case OrderReceived(
      order: OrderRef,
      lines: List[OrderLineSummary],
      totalGross: Money,
      currency: Currency,
      delivery: DeliveryInfo,
      payment: PaymentInfo,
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

enum NotificationKind:
  case OrderReceived, PaymentReceived, OrderAccepted, OrderOnHold, OrderResumed, ReadyForPickup, OrderDispatched,
    OrderCancelled, ArtworkChangesRequested, ArtworkRejected

/** A mail as rendered by [[EmailTemplates]]: always both a plain-text and an HTML body. */
final case class RenderedEmail(subject: String, text: String, html: String)

/** What an [[EmailSender]] delivers. */
final case class EmailMessage(
    id: NotificationId,
    from: Mailbox,
    to: Mailbox,
    replyTo: Option[EmailAddress],
    subject: String,
    text: String,
    html: String,
)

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
    recipient: Recipient,
    orderId: Option[OrderId],
    email: RenderedEmail,
    status: DeliveryStatus,
    attempts: Int,
    lastError: Option[String],
    createdAt: Instant,
    nextAttemptAt: Option[Instant],
    sentAt: Option[Instant],
)

final case class NotifyCmd(
    id: NotificationId,
    recipient: Recipient,
    /** The order the mail is about, for the per-order delivery log. */
    orderId: Option[OrderId],
    content: NotificationContent,
)

final case class NotificationFilter(orderId: Option[OrderId] = None, limit: Int = 100)

final case class DispatchReport(sent: Int, retrying: Int, failed: Int):
  def attempted: Int = sent + retrying + failed

object DispatchReport:
  val empty: DispatchReport = DispatchReport(0, 0, 0)

// ── Configuration ────────────────────────────────────────────────────────────

final case class NotificationSettings(
    shopName: String = "PrintCraft Studio",
    from: Mailbox = Mailbox(EmailAddress.unsafe("orders@printcraft.demo"), Some("PrintCraft Studio")),
    replyTo: Option[EmailAddress] = None,
    /** The storefront's account page (e.g. `https://shop.example/#/account`): mails to registered customers link
      * there. `None` = no links.
      */
    accountUrl: Option[String] = None,
)

// ── Outbound port: e-mail delivery ───────────────────────────────────────────

/** Why a mail could not be delivered. `permanent` errors (bad address, rejected message) are not retried. */
final case class EmailDeliveryError(message: String, permanent: Boolean = false)

trait EmailSender:
  def send(message: EmailMessage): Unit < (Async & Abort[EmailDeliveryError])

/** Logs each mail instead of sending it — the default for local development and the static demo (browser console).
  * At WARN, like the dev OTP delivery, so it shows with the server's default log level.
  */
final class LoggingEmailSender extends EmailSender:
  override def send(message: EmailMessage): Unit < (Async & Abort[EmailDeliveryError]) =
    Log.warn(
      s"[DEV E-MAIL] to=${message.to.email.value} subject=\"${message.subject}\" id=${message.id.value}\n${message.text}"
    )

// ── Inbound port (Module API) ────────────────────────────────────────────────

trait NotificationService:
  /** Renders the mail and stores it as `Pending`. Returns `false` (and stores nothing) when a notification with the
    * same id already exists.
    */
  def enqueue(cmd: NotifyCmd): Boolean < Async

  /** Attempts every notification that is due: marks it `Sent`, schedules a retry, or gives up. */
  def dispatchDue: DispatchReport < Async

  /** The delivery log of one order, newest first. */
  def listForOrder(orderId: OrderId): List[Notification] < Async

  def listRecent(limit: Int = 50): List[Notification] < Async
