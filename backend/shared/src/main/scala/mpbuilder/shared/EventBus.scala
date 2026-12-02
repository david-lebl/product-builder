package mpbuilder.shared

import kyo.*
import java.time.Instant

/** Marker trait for all cross-context domain events published over the in-process EventBus. */
trait DomainEvent:
  def occurredAt: Instant

/** Minimal in-process domain event bus usable by every bounded context core.
  *
  * Inbound event adapters (`02-i-events`) register handlers for events from other contexts without introducing
  * compile-time dependencies between `01-c-core` modules.
  *
  * Cross-platform (JVM + Scala.js). Delivery is synchronous and ordered: `publish` runs every handler, in
  * registration order, before it returns. A handler that fails (or panics) is logged and skipped — it can never
  * fail the publisher, so a broken consumer cannot roll back the business operation that published the event.
  * Handlers should therefore be quick (e.g. enqueue work) rather than call slow external systems.
  */
trait EventBus:
  def publish(event: DomainEvent)(using Frame): Unit < Async

  /** Registers `handler` for the lifetime of the bus (composition-root wiring). */
  def register(name: String)(handler: DomainEvent => Unit < Async)(using Frame): Unit < Sync

  /** Buffers every event published while the enclosing `Scope` is open (mostly for tests). */
  def subscribe(using Frame): EventBus.Subscription < (Sync & Scope)

object EventBus:

  /** A live subscription buffering every event published after it was opened. */
  final class Subscription private[EventBus] (buffer: AtomicRef[Chunk[DomainEvent]]):
    private[EventBus] def offer(event: DomainEvent)(using Frame): Unit < Sync = buffer.update(_.append(event))

    /** Returns (and removes) every event received so far, oldest first. */
    def drain(using Frame): Chunk[DomainEvent] < Sync = buffer.getAndSet(Chunk.empty)

  def init(using Frame): EventBus < Sync =
    AtomicRef.init(Chunk.empty[Handler]).map(new InMemoryEventBus(_))

  private final class Handler(val name: String, val run: DomainEvent => Unit < Async)

  private final class InMemoryEventBus(handlers: AtomicRef[Chunk[Handler]]) extends EventBus:

    override def publish(event: DomainEvent)(using Frame): Unit < Async =
      handlers.get.map(hs => Kyo.foreachDiscard(hs)(h => isolated(h, event)))

    private def isolated(h: Handler, event: DomainEvent)(using Frame): Unit < Async =
      Abort.run[Throwable](h.run(event)).map {
        case Result.Success(_) => ()
        case failure           => Log.error(s"Event handler '${h.name}' failed on ${event.getClass.getSimpleName}: $failure")
      }

    override def register(name: String)(handler: DomainEvent => Unit < Async)(using Frame): Unit < Sync =
      handlers.update(_.append(new Handler(name, handler)))

    override def subscribe(using Frame): Subscription < (Sync & Scope) =
      for
        buffer <- AtomicRef.init(Chunk.empty[DomainEvent])
        sub     = new Subscription(buffer)
        handler = new Handler("subscription", sub.offer(_))
        _      <- handlers.update(_.append(handler))
        _      <- Scope.ensure(handlers.update(_.filterNot(_ eq handler)))
      yield sub
