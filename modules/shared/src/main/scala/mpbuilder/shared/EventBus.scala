package mpbuilder.shared

import cats.data.EitherT
import cats.effect.{IO, Ref}
import cats.effect.std.Console
import cats.syntax.all.*

import java.time.Instant
import scala.reflect.TypeTest

/** Marker trait for all cross-context domain events published over the in-process EventBus. */
trait DomainEvent:
  def occurredAt: Instant

/** A named consumer of the domain events of type `E`.
  *
  * `E` is what the handler declares it can handle: one event class, a common parent, or a union of the events it
  * reacts to (`OrderPlaced | OrderStatusChanged`). The bus asks [[isApplicable]] before running it, so `handle` only ever
  * receives an `E` — no catch-all `case _` and no casts in handlers.
  */
final class EventHandler[E <: DomainEvent] private (
    val name: String,
    test: TypeTest[DomainEvent, E],
    run: E => IO[Unit]
):

  /** Whether `event` is one of the events this handler declared. */
  def isApplicable(event: DomainEvent): Boolean = test.unapply(event).isDefined

  def handle(event: E): IO[Unit] = run(event)

  /** Runs the handler when it declared `event`'s type; otherwise does nothing. */
  def offer(event: DomainEvent): IO[Unit] =
    test.unapply(event) match
      case Some(e) => run(e)
      case None    => IO.unit

  override def toString: String = s"EventHandler($name)"

object EventHandler:

  /** `EventHandler[OrderPlaced | OrderStatusChanged]("customer-notifications")(handle)` */
  def apply[E <: DomainEvent](name: String)(run: E => IO[Unit])(using test: TypeTest[DomainEvent, E]): EventHandler[E] =
    new EventHandler(name, test, run)

/** Minimal in-process domain event bus usable by every bounded context core.
  *
  * Inbound event adapters (`02-i-events`) register handlers for events from other contexts without introducing
  * compile-time dependencies between `01-c-core` modules.
  *
  * Cross-platform (JVM + Scala.js). Delivery is synchronous and ordered: `publish` runs every handler that is
  * [[EventHandler.isApplicable]] to the event, in registration order, before it returns. A handler that fails is
  * logged and skipped — it can never fail the publisher, so a broken consumer cannot roll back the business
  * operation that published the event. Handlers should therefore be quick (e.g. enqueue work) rather than call slow
  * external systems.
  */
trait EventBus:
  def publish(event: DomainEvent): IO[Unit]

  /** Registers `handler` for the lifetime of the bus (composition-root wiring). Handler names identify handlers in
    * logs, so they are unique: registering a second handler under a taken name fails and leaves the bus unchanged.
    */
  def register[E <: DomainEvent](handler: EventHandler[E]): EitherT[IO, EventBus.HandlerAlreadyRegistered, Unit]

  /** Test support: buffers every event published until the subscription is closed. */
  private[mpbuilder] def subscribe: IO[EventBus.Subscription]

object EventBus:

  /** `register` was called with a name another registered handler already uses. */
  final case class HandlerAlreadyRegistered(name: String)

  /** A live subscription buffering every event published after it was opened. */
  final class Subscription private[EventBus] (buffer: Ref[IO, Vector[DomainEvent]], unregister: IO[Unit]):
    private[EventBus] def offer(event: DomainEvent): IO[Unit] = buffer.update(_ :+ event)

    /** Returns (and removes) every event received so far, oldest first. */
    def drain: IO[Vector[DomainEvent]] = buffer.getAndSet(Vector.empty)

    /** Stops buffering. */
    def close: IO[Unit] = unregister

  def init: IO[EventBus] =
    IO.ref(Vector.empty[EventHandler[?]]).map(new InMemoryEventBus(_))

  private final class InMemoryEventBus(handlers: Ref[IO, Vector[EventHandler[?]]]) extends EventBus:

    override def publish(event: DomainEvent): IO[Unit] =
      handlers.get.flatMap(hs => hs.filter(_.isApplicable(event)).traverse_(h => isolated(h, event)))

    private def isolated(h: EventHandler[?], event: DomainEvent): IO[Unit] =
      h.offer(event).handleErrorWith { failure =>
        Console[IO].errorln(s"Event handler '${h.name}' failed on ${event.getClass.getSimpleName}: $failure")
      }

    override def register[E <: DomainEvent](handler: EventHandler[E]): EitherT[IO, HandlerAlreadyRegistered, Unit] =
      def taken(hs: Vector[EventHandler[?]]) = hs.exists(_.name == handler.name)
      EitherT(handlers.getAndUpdate(hs => if taken(hs) then hs else hs :+ handler).map { before =>
        if taken(before) then Left(HandlerAlreadyRegistered(handler.name)) else Right(())
      })

    // Subscriptions bypass the name check: several may be open at once and they never appear in logs as failures.
    override private[mpbuilder] def subscribe: IO[Subscription] =
      for
        buffer <- IO.ref(Vector.empty[DomainEvent])
        holder <- IO.ref(Option.empty[EventHandler[DomainEvent]])
        sub     = new Subscription(buffer, holder.get.flatMap(_.traverse_(h => handlers.update(_.filterNot(_ eq h)))))
        handler = EventHandler[DomainEvent]("subscription")(sub.offer(_))
        _ <- holder.set(Some(handler))
        _ <- handlers.update(_ :+ handler)
      yield sub
