package mpbuilder.shared

import kyo.*
import java.time.Instant

/** Marker trait for all cross-context domain events published over the in-process EventBus. */
trait DomainEvent:
  def occurredAt: Instant

/** A named consumer of the domain events of type `E`.
  *
  * `E` is what the handler declares it can handle: one event class, a common parent, or a union of the events it
  * reacts to (`OrderPlaced | OrderStatusChanged`). The bus asks [[isApplicable]] before running it, so `handle` only ever
  * receives an `E` — no catch-all `case _` and no casts in handlers.
  */
final class EventHandler[E <: DomainEvent] private (val name: String, tag: ConcreteTag[E], run: E => Unit < Async):

  /** Whether `event` is one of the events this handler declared. */
  def isApplicable(event: DomainEvent): Boolean = tag.accepts(event)

  def handle(event: E)(using Frame): Unit < Async = run(event)

  /** Runs the handler when it declared `event`'s type; otherwise does nothing. */
  def offer(event: DomainEvent)(using Frame): Unit < Async =
    // The one checked cast: `accepts` verified the runtime type (including every member of a union).
    if isApplicable(event) then run(event.asInstanceOf[E]) else ()

  override def toString: String = s"EventHandler($name: ${tag.showType})"

object EventHandler:

  /** `EventHandler[OrderPlaced | OrderStatusChanged]("customer-notifications")(handle)` */
  def apply[E <: DomainEvent: ConcreteTag](name: String)(run: E => Unit < Async): EventHandler[E] =
    new EventHandler(name, summon[ConcreteTag[E]], run)

/** Minimal in-process domain event bus usable by every bounded context core.
  *
  * Inbound event adapters (`02-i-events`) register handlers for events from other contexts without introducing
  * compile-time dependencies between `01-c-core` modules.
  *
  * Cross-platform (JVM + Scala.js). Delivery is synchronous and ordered: `publish` runs every handler that is
  * [[EventHandler.isApplicable]] to the event, in registration order, before it returns. A handler that fails (or
  * panics) is logged and skipped — it can never fail the publisher, so a broken consumer cannot roll back the business
  * operation that published the event. Handlers should therefore be quick (e.g. enqueue work) rather than call slow
  * external systems.
  */
trait EventBus:
  def publish(event: DomainEvent)(using Frame): Unit < Async

  /** Registers `handler` for the lifetime of the bus (composition-root wiring). Handler names identify handlers in
    * logs, so they are unique: registering a second handler under a taken name fails and leaves the bus unchanged.
    */
  def register[E <: DomainEvent](handler: EventHandler[E])(using
      Frame
  ): Unit < (Sync & Abort[EventBus.HandlerAlreadyRegistered])

  /** Test support: buffers every event published while the enclosing `Scope` is open. */
  private[mpbuilder] def subscribe(using Frame): EventBus.Subscription < (Sync & Scope)

object EventBus:

  /** `register` was called with a name another registered handler already uses. */
  final case class HandlerAlreadyRegistered(name: String)

  /** A live subscription buffering every event published after it was opened. */
  final class Subscription private[EventBus] (buffer: AtomicRef[Chunk[DomainEvent]]):
    private[EventBus] def offer(event: DomainEvent)(using Frame): Unit < Sync = buffer.update(_.append(event))

    /** Returns (and removes) every event received so far, oldest first. */
    def drain(using Frame): Chunk[DomainEvent] < Sync = buffer.getAndSet(Chunk.empty)

  def init(using Frame): EventBus < Sync =
    AtomicRef.init(Chunk.empty[EventHandler[?]]).map(new InMemoryEventBus(_))

  private final class InMemoryEventBus(handlers: AtomicRef[Chunk[EventHandler[?]]]) extends EventBus:

    override def publish(event: DomainEvent)(using Frame): Unit < Async =
      handlers.get.map(hs => Kyo.foreachDiscard(hs.filter(_.isApplicable(event)))(h => isolated(h, event)))

    private def isolated(h: EventHandler[?], event: DomainEvent)(using Frame): Unit < Async =
      Abort.run[Throwable](h.offer(event)).map {
        case Result.Success(_) => ()
        case failure => Log.error(s"Event handler '${h.name}' failed on ${event.getClass.getSimpleName}: $failure")
      }

    override def register[E <: DomainEvent](handler: EventHandler[E])(using
        Frame
    ): Unit < (Sync & Abort[HandlerAlreadyRegistered]) =
      def taken(hs: Chunk[EventHandler[?]]) = hs.exists(_.name == handler.name)
      handlers.getAndUpdate(hs => if taken(hs) then hs else hs.append(handler)).map { before =>
        if taken(before) then Abort.fail(HandlerAlreadyRegistered(handler.name)) else ()
      }

    // Subscriptions bypass the name check: several may be open at once and they never appear in logs as failures.
    override private[mpbuilder] def subscribe(using Frame): Subscription < (Sync & Scope) =
      for
        buffer <- AtomicRef.init(Chunk.empty[DomainEvent])
        sub     = new Subscription(buffer)
        handler = EventHandler[DomainEvent]("subscription")(sub.offer(_))
        _ <- handlers.update(_.append(handler))
        _ <- Scope.ensure(handlers.update(_.filterNot(_ eq handler)))
      yield sub
