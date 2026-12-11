package mpbuilder.notifications.memory

import mpbuilder.notifications.*
import mpbuilder.notifications.core.*
import mpbuilder.shared.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import java.time.Instant

/** In-memory outbox: the reference adapter for the PostgreSQL contract spec and the outbox of in-memory runtimes. */
final class InMemoryNotificationRepository(ref: Ref[IO, Map[NotificationId, Notification]])
    extends NotificationRepository:
  override def insertIfAbsent(n: Notification): IO[Boolean] =
    ref.modify(m => if m.contains(n.id) then (m, false) else (m + (n.id -> n), true))
  override def update(n: Notification): IO[Unit] =
    ref.update(_ + (n.id -> n))
  override def due(now: Instant, limit: Int): IO[List[Notification]] =
    ref.get.map(m => NotificationQueries.due(m.values, now, limit))
  override def search(filter: NotificationFilter): IO[List[Notification]] =
    ref.get.map(m => NotificationQueries.search(m.values, filter))

/** In-memory notifications adapter: the outbox and the `NotificationService` over it (event subscription is wired
  * by the composition root, `AppAssembly`).
  */
object NotificationsMemory:

  def repository: IO[InMemoryNotificationRepository] =
    IO.ref(Map.empty[NotificationId, Notification]).map(new InMemoryNotificationRepository(_))

  def service(renderer: NotificationRenderer, sender: NotificationSender): IO[NotificationService] =
    repository.map(NotificationsCoreLayers.make(_, renderer, sender))
