package mpbuilder.shared

import zio.*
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
    tag: TypeTest[DomainEvent, E],
    run: E => UIO[Unit]
):

  /** Whether `event` is one of the events this handler declared. */
  def isApplicable(event: DomainEvent): Boolean = tag.unapply(event).isDefined

  def handle(event: E): UIO[Unit] = run(event)

  /** Runs the handler when it declared `event`'s type; otherwise does nothing. */
  def offer(event: DomainEvent): UIO[Unit] =
    tag.unapply(event) match
      case Some(e) => run(e)
      case None    => ZIO.unit

  override def toString: String = s"EventHandler($name)"

object EventHandler:

  /** `EventHandler[OrderPlaced | OrderStatusChanged]("customer-notifications")(handle)` */
  def apply[E <: DomainEvent](name: String)(run: E => UIO[Unit])(using tag: TypeTest[DomainEvent, E]): EventHandler[E] =
    new EventHandler(name, tag, run)

/** Minimal in-process domain event bus usable by every bounded context core.
  *
  * Inbound event adapters (`02-i-events`) register handlers for events from other contexts without introducing
  * compile-time dependencies between `01-c-core` modules.
  *
  * Cross-platform (JVM + Scala.js). Delivery is synchronous and ordered: `publish` runs every handler that is
  * [[EventHandler.isApplicable]] to the event, in registration order, before it returns. A handler that fails (or
  * dies) is logged and skipped — it can never fail the publisher, so a broken consumer cannot roll back the business
  * operation that published the event. Handlers should therefore be quick (e.g. enqueue work) rather than call slow
  * external systems.
  */
trait EventBus:
  def publish(event: DomainEvent): UIO[Unit]

  /** Registers `handler` for the lifetime of the bus (composition-root wiring). Handler names identify handlers in
    * logs, so they are unique: registering a second handler under a taken name fails and leaves the bus unchanged.
    */
  def register[E <: DomainEvent](handler: EventHandler[E]): IO[EventBus.HandlerAlreadyRegistered, Unit]

  /** Test support: buffers every event published while the enclosing `Scope` is open. */
  private[mpbuilder] def subscribe: URIO[Scope, EventBus.Subscription]

object EventBus:

  /** `register` was called with a name another registered handler already uses. */
  final case class HandlerAlreadyRegistered(name: String)

  /** A live subscription buffering every event published after it was opened. */
  final class Subscription private[EventBus] (buffer: Ref[Chunk[DomainEvent]]):
    private[EventBus] def offer(event: DomainEvent): UIO[Unit] = buffer.update(_ :+ event)

    /** Returns (and removes) every event received so far, oldest first. */
    def drain: UIO[Chunk[DomainEvent]] = buffer.getAndSet(Chunk.empty)

  def init: UIO[EventBus] =
    Ref.make(Chunk.empty[EventHandler[?]]).map(new InMemoryEventBus(_))

  private final class InMemoryEventBus(handlers: Ref[Chunk[EventHandler[?]]]) extends EventBus:

    override def publish(event: DomainEvent): UIO[Unit] =
      handlers.get.flatMap(hs => ZIO.foreachDiscard(hs.filter(_.isApplicable(event)))(h => isolated(h, event)))

    private def isolated(h: EventHandler[?], event: DomainEvent): UIO[Unit] =
      h.offer(event).catchAllCause { cause =>
        ZIO.logErrorCause(s"Event handler '${h.name}' failed on ${event.getClass.getSimpleName}", cause)
      }

    override def register[E <: DomainEvent](handler: EventHandler[E]): IO[HandlerAlreadyRegistered, Unit] =
      def taken(hs: Chunk[EventHandler[?]]) = hs.exists(_.name == handler.name)
      handlers.getAndUpdate(hs => if taken(hs) then hs else hs :+ handler).flatMap { before =>
        ZIO.fail(HandlerAlreadyRegistered(handler.name)).when(taken(before)).unit
      }

    // Subscriptions bypass the name check: several may be open at once and they never appear in logs as failures.
    override private[mpbuilder] def subscribe: URIO[Scope, Subscription] =
      for
        buffer <- Ref.make(Chunk.empty[DomainEvent])
        sub     = new Subscription(buffer)
        handler = EventHandler[DomainEvent]("subscription")(sub.offer(_))
        _ <- handlers.update(_ :+ handler)
        _ <- ZIO.addFinalizer(handlers.update(_.filterNot(_ eq handler)))
      yield sub
