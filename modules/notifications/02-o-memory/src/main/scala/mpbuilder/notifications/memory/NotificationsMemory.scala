package mpbuilder.notifications.memory

import mpbuilder.notifications.*
import mpbuilder.notifications.core.*
import mpbuilder.shared.*
import zio.*
import java.time.Instant

/** In-memory outbox: the reference adapter for the PostgreSQL contract spec and the outbox of in-memory runtimes. */
final class InMemoryNotificationRepository(ref: Ref[Map[NotificationId, Notification]]) extends NotificationRepository:
  override def insertIfAbsent(n: Notification): UIO[Boolean] =
    ref.modify(m => if m.contains(n.id) then (false, m) else (true, m + (n.id -> n)))
  override def update(n: Notification): UIO[Unit] =
    ref.update(_ + (n.id -> n))
  override def due(now: Instant, limit: Int): UIO[List[Notification]] =
    ref.get.map(m => NotificationQueries.due(m.values, now, limit))
  override def search(filter: NotificationFilter): UIO[List[Notification]] =
    ref.get.map(m => NotificationQueries.search(m.values, filter))

/** In-memory notifications adapter: the outbox and the `NotificationService` over it (event subscription is wired
  * by the composition root, `AppAssembly`).
  */
object NotificationsMemory:

  def repository: UIO[InMemoryNotificationRepository] =
    Ref.make(Map.empty[NotificationId, Notification]).map(new InMemoryNotificationRepository(_))

  def service(renderer: NotificationRenderer, sender: NotificationSender): UIO[NotificationService] =
    repository.map(NotificationsCoreLayers.make(_, renderer, sender))
