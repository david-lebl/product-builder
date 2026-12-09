package mpbuilder.notifications
package events

import mpbuilder.artwork.*
import mpbuilder.ordering.*
import mpbuilder.shared.*
import kyo.*

/** When enqueued notifications are sent. */
enum DispatchMode:
  /** Right after enqueueing, inside the publisher's call (in-memory runtimes, tests, the static demo). */
  case Inline

  /** By a separate background dispatcher (the API server). */
  case Background

/** Inbound event adapter (ACL) turning ordering & artwork domain events into customer notifications.
  *
  * The only component that knows both sides: it decides *whether* an event is worth notifying the customer about
  * ([[CustomerNotificationPolicy]]), reads what the notification needs from the publishing contexts' public APIs (the
  * order, its pickup point or courier, bank details) and hands a localised [[NotificationContent]] to the outbox.
  */
final class CustomerNotificationHandler(
    notifications: NotificationService,
    orders: OrderService,
    checkout: CheckoutOptionsService,
    dispatch: DispatchMode
):

  def handle(event: CustomerNotificationHandler.Consumed)(using Frame): Unit < Async =
    event match
      case e: OrderPlaced =>
        withOrder(e.orderId)(order =>
          orderReceived(order).map(notify(order, s"placed/${e.occurredAt.toEpochMilli}", _))
        )
      case e: OrderStatusChanged =>
        withOrder(e.orderId) { order =>
          CustomerNotificationPolicy.forStatusChange(e.from, e.to) match
            case Some(build) =>
              build(order, ref(order), lookupsFor(order)).map {
                case Some(content) =>
                  notify(order, s"status/${e.from.kind}-${e.to.kind}/${e.occurredAt.toEpochMilli}", content)
                case None => ()
              }
            case None => ()
        }
      case e: OrderPaymentStatusChanged =>
        Effects.when(e.to == PaymentStatus.Confirmed) {
          withOrder(e.orderId) { order =>
            val content =
              NotificationContent.PaymentReceived(ref(order), order.totals.grandTotalGross, order.totals.currency)
            notify(order, s"payment/${e.from}-${e.to}/${e.occurredAt.toEpochMilli}", content)
          }
        }
      case e: ArtworkChangesRequested =>
        onOrderLine(e.owner) { (order, line) =>
          val content = NotificationContent.ArtworkChangesRequested(
            ref(order),
            itemName(order, line, e.componentKey),
            e.notes.value
          )
          notify(order, s"artwork/${e.artworkId.value}/changes/${e.occurredAt.toEpochMilli}", content)
        }
      case e: ArtworkRejected =>
        onOrderLine(e.owner) { (order, line) =>
          val content =
            NotificationContent.ArtworkRejected(ref(order), itemName(order, line, e.componentKey), e.reason.value)
          notify(order, s"artwork/${e.artworkId.value}/rejected/${e.occurredAt.toEpochMilli}", content)
        }

  // ── Enqueue ────────────────────────────────────────────────────────────────

  /** `key` identifies the triggering event within the order (kind of change + time), so the same event is enqueued
    * once while two different changes in the same millisecond (accept, then resume) stay distinct.
    */
  private def notify(order: OrderView, key: String, content: NotificationContent)(using Frame): Unit < Async =
    val c   = order.customer
    val cmd = NotifyCmd(
      id = NotificationId.unsafe(s"order/${order.id.value}/$key/email"),
      recipient = Recipient(c.fullName.value, c.language, RecipientAddress.Email(c.email)),
      orderId = Some(order.id),
      content = content
    )
    Abort.run[NotificationError](notifications.enqueue(cmd)).map {
      case Result.Success(true) if dispatch == DispatchMode.Inline => notifications.dispatchDue.unit
      case Result.Success(_)                                       => ()
      case other                                                   =>
        Log.warn(s"Customer notification ${cmd.id.value} failed to enqueue: $other")
    }

  private def withOrder(orderId: OrderId)(f: OrderView => Unit < Async)(using Frame): Unit < Async =
    Abort.run[OrderError.OrderNotFound](orders.getOrder(orderId)).map {
      case Result.Success(order) => f(order)
      case other => Log.warn(s"Customer notification skipped, order ${orderId.value} unavailable: $other")
    }

  /** Artwork events only concern customers once the artwork belongs to an order (drafts have no recipient yet). */
  private def onOrderLine(owner: ArtworkOwner)(f: (OrderView, OrderLine) => Unit < Async)(using Frame): Unit < Async =
    owner match
      case ArtworkOwner.OrderLineRef(orderId, lineIndex) =>
        withOrder(orderId) { order =>
          order.lines.toList.lift(lineIndex) match
            case Some(line) => f(order, line)
            case None       => Log.warn(s"Customer notification skipped, order ${orderId.value} has no line $lineIndex")
        }
      case ArtworkOwner.Draft(_) => ()

  // ── Content ────────────────────────────────────────────────────────────────

  private def ref(order: OrderView): OrderRef =
    OrderRef(order.orderNumber.value, order.accessKey.fold(OrderPage.Account)(k => OrderPage.Guest(k.value)))

  private def lang(order: OrderView): Language = order.customer.language

  private def itemName(order: OrderView, line: OrderLine, key: ComponentKey): String =
    val product = line.product.categoryName(lang(order))
    if line.product.components.size > 1 then s"$product – ${CustomerNotificationPolicy.componentName(key, lang(order))}"
    else product

  private def orderReceived(order: OrderView)(using Frame): NotificationContent < Async =
    val l = lang(order)
    for
      delivery <- deliveryInfo(order)
      payment  <- paymentInfo(order)
    yield NotificationContent.OrderReceived(
      order = ref(order),
      lines = order.lines.toList.map(line =>
        OrderLineSummary(line.product.categoryName(l), line.runQuantity.value, line.copies.value)
      ),
      totalGross = order.totals.grandTotalGross,
      currency = order.totals.currency,
      delivery = delivery,
      payment = payment
    )

  private def paymentInfo(order: OrderView)(using Frame): PaymentInfo < Async =
    order.payment.method match
      case PaymentMethod.Card             => PaymentInfo.Card
      case PaymentMethod.InvoiceOnAccount => PaymentInfo.OnAccount(None)
      case PaymentMethod.BankTransferQR   =>
        checkout
          .generatePaymentInstructions(
            order.orderNumber,
            order.payment.method,
            order.totals.grandTotalGross,
            order.totals.currency
          )
          .map {
            case PaymentInstructions.BankTransferQR(iban, bic, holder, vs, _, _, _) =>
              PaymentInfo.BankTransfer(iban.value, bic.map(_.value), holder.value, vs.value)
            case _ => PaymentInfo.Card
          }

  private def lookupsFor(order: OrderView)(using Frame): Lookups = new Lookups:
    def pickupPlace: Option[PickupPlace] < Async = CustomerNotificationHandler.this.pickupPlace(order)
    def courierName: Option[String] < Async      = CustomerNotificationHandler.this.courierName(order)

  private def deliveryInfo(order: OrderView)(using Frame): DeliveryInfo < Async =
    order.delivery match
      case DeliverySelection.ShopPickup(locationId) =>
        pickupPlace(order).map(p => DeliveryInfo.Pickup(p.getOrElse(PickupPlace(locationId.value, ""))))
      case DeliverySelection.Courier(serviceId, address, _, _) =>
        courierName(order).map(name =>
          DeliveryInfo.Courier(
            name.getOrElse(serviceId.value),
            s"${address.street.value}, ${address.postalCode.value} ${address.city.value}"
          )
        )

  private def pickupPlace(order: OrderView)(using Frame): Option[PickupPlace] < Async =
    order.delivery match
      case DeliverySelection.ShopPickup(locationId) =>
        val l = lang(order)
        checkout.listAllPickupLocations.map(
          _.find(_.id.value == locationId.value).map(p =>
            PickupPlace(p.name(l), p.address(l), p.openingHours.map(_(l)))
          )
        )
      case _: DeliverySelection.Courier => None

  private def courierName(order: OrderView)(using Frame): Option[String] < Async =
    order.delivery match
      case DeliverySelection.Courier(serviceId, _, _, _) =>
        checkout.listAllCourierOptions.map(
          _.find(o => o.id.value == serviceId.value && o.currency == order.totals.currency).map(_.name(lang(order)))
        )
      case _: DeliverySelection.ShopPickup => None

object CustomerNotificationHandler:

  /** The events this handler declares to the bus; every other event never reaches it. */
  type Consumed =
    OrderPlaced | OrderStatusChanged | OrderPaymentStatusChanged | ArtworkChangesRequested | ArtworkRejected

  /** Name of the handler on the bus; one per bus. */
  val name = "customer-notifications"

  /** Subscribes a handler to `bus` for the bus's lifetime; fails if `bus` already has one. */
  def register(
      bus: EventBus,
      notifications: NotificationService,
      orders: OrderService,
      checkout: CheckoutOptionsService,
      dispatch: DispatchMode
  )(using Frame): Unit < (Sync & Abort[EventBus.HandlerAlreadyRegistered]) =
    val handler = new CustomerNotificationHandler(notifications, orders, checkout, dispatch)
    bus.register(EventHandler[Consumed](name)(handler.handle))

/** Order details a status notification may need, read only when that notification is actually sent. */
trait Lookups:
  def pickupPlace: Option[PickupPlace] < Async
  def courierName: Option[String] < Async

/** Which order status changes the customer hears about (see `docs/analysis/customer-notifications.md`). */
object CustomerNotificationPolicy:

  /** Builds the notification for a status change; `None` when, given the order, it turns out not to need one. */
  type Build = (OrderView, OrderRef, Lookups) => Option[NotificationContent] < Async

  def forStatusChange(from: OrderStatus, to: OrderStatus): Option[Build] =
    def always(f: OrderRef => NotificationContent): Option[Build] = Some((_, ref, _) => Some(f(ref)))
    (from, to) match
      case (_, OrderStatus.Cancelled(reason)) => always(NotificationContent.OrderCancelled(_, reason.value))
      case (_, OrderStatus.OnHold(reason))    => always(NotificationContent.OrderOnHold(_, reason.value))
      case (_: OrderStatus.OnHold, _)         => always(NotificationContent.OrderResumed(_))
      case (_, OrderStatus.Accepted)          => always(NotificationContent.OrderAccepted(_))
      case (_, OrderStatus.ReadyForDispatch)  =>
        // Courier orders hear "dispatched" next; only pickups need to know they can come.
        Some((order, ref, lookups) =>
          order.delivery match
            case _: DeliverySelection.ShopPickup =>
              lookups.pickupPlace.map(p => Some(NotificationContent.ReadyForPickup(ref, p)))
            case _: DeliverySelection.Courier => None
        )
      case (_, OrderStatus.Dispatched) =>
        Some((_, ref, lookups) => lookups.courierName.map(c => Some(NotificationContent.OrderDispatched(ref, c))))
      // InProduction (the accepted notification announced it), Completed (after pickup/delivery it is noise), Confirmed
      // (the payment notification covers it) and the initial statuses are silent.
      case _ => None

  def componentName(key: ComponentKey, lang: Language): String =
    val cs = lang == Language.Cs
    key match
      case ComponentKey.Cover      => if cs then "obálka" else "cover"
      case ComponentKey.Body       => if cs then "vnitřní blok" else "inner pages"
      case ComponentKey.Stand      => if cs then "stojan" else "stand"
      case ComponentKey.Insert     => if cs then "vložka" else "insert"
      case ComponentKey.BoxBase    => if cs then "spodní díl krabičky" else "box base"
      case ComponentKey.BoxLid     => if cs then "víko krabičky" else "box lid"
      case ComponentKey.FrontPrint => if cs then "přední strana" else "front"
      case ComponentKey.BackPrint  => if cs then "zadní strana" else "back"
      case other                   => other.value
