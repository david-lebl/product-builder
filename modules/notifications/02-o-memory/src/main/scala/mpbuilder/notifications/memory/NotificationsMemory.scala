package mpbuilder.notifications.memory

import mpbuilder.notifications.*
import mpbuilder.notifications.core.*
import mpbuilder.shared.*

import java.time.Instant
import java.util.concurrent.atomic.AtomicReference

/** In-memory outbox: the reference adapter for the PostgreSQL contract spec and the outbox of in-memory runtimes. */
final class InMemoryNotificationRepository(ref: AtomicReference[Map[NotificationId, Notification]])
    extends NotificationRepository:
  override def insertIfAbsent(n: Notification): Boolean =
    ref.modify(m => if m.contains(n.id) then (false, m) else (true, m + (n.id -> n)))
  override def update(n: Notification): Unit =
    ref.update(_ + (n.id -> n))
  override def due(now: Instant, limit: Int): List[Notification] =
    NotificationQueries.due(ref.get().values, now, limit)
  override def search(filter: NotificationFilter): List[Notification] =
    NotificationQueries.search(ref.get().values, filter)

/** In-memory notifications adapter: the outbox and the `NotificationService` over it (event subscription is wired
  * by the composition root, `AppAssembly`).
  */
object NotificationsMemory:

  def repository: InMemoryNotificationRepository =
    new InMemoryNotificationRepository(new AtomicReference(Map.empty[NotificationId, Notification]))

  def service(renderer: NotificationRenderer, sender: NotificationSender): NotificationService =
    NotificationsCoreLayers.make(repository, renderer, sender)
