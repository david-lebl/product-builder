package mpbuilder.notifications.sample

import mpbuilder.notifications.*
import mpbuilder.notifications.core.*
import mpbuilder.notifications.events.{CustomerNotificationHandler, DispatchMode}
import mpbuilder.ordering.{CheckoutOptionsService, OrderService}
import mpbuilder.shared.*
import kyo.*
import java.time.Instant

/** In-memory outbox: the reference adapter for the PostgreSQL contract spec and the outbox of in-memory runtimes. */
final class InMemoryNotificationRepository(ref: AtomicRef[Map[NotificationId, Notification]])
    extends NotificationRepository:
  override def insertIfAbsent(n: Notification): Boolean < Async =
    ref.modify(m => if m.contains(n.id) then (false, m) else (true, m + (n.id -> n)))
  override def update(n: Notification): Unit < Async =
    ref.update(_ + (n.id -> n))
  override def due(now: Instant, limit: Int): List[Notification] < Async =
    ref.get.map(m => NotificationQueries.due(m.values, now, limit))
  override def search(filter: NotificationFilter): List[Notification] < Async =
    ref.get.map(m => NotificationQueries.search(m.values, filter))

object NotificationsSampleWiring:

  def repository: NotificationRepository < Sync =
    AtomicRef.init(Map.empty[NotificationId, Notification]).map(new InMemoryNotificationRepository(_))

  /** In-memory notifications subscribed to `bus`, sending each notification through `sender` right after it is enqueued. */
  def service(
      bus: EventBus,
      orders: OrderService,
      checkout: CheckoutOptionsService,
      renderer: NotificationRenderer,
      sender: NotificationSender,
  ): NotificationService < Sync =
    repository.map { repo =>
      val svc = NotificationsCoreLayers.make(repo, renderer, sender)
      // A second handler on the same bus would be a wiring bug: fail loudly.
      CustomerNotificationHandler.register(bus, svc, orders, checkout, DispatchMode.Inline).orPanic.andThen(svc)
    }
