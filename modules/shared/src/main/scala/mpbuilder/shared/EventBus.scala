package mpbuilder.shared

import java.time.Instant
import java.util.concurrent.atomic.AtomicReference
import scala.reflect.TypeTest
import scala.util.control.NonFatal

/** Marker trait for all cross-context domain events published over the in-process EventBus. */
trait DomainEvent:
  def occurredAt: Instant

/** A named consumer of the domain events of type `E`.
  *
  * `E` is what the handler declares it can handle: one event class, a common parent, or a union of the events it
  * reacts to (`OrderPlaced | OrderStatusChanged`).
  */
final class EventHandler[E <: DomainEvent] private (
    val name: String,
    tag: TypeTest[DomainEvent, E],
    run: E => Unit
):
  def isApplicable(event: DomainEvent): Boolean = tag.unapply(event).isDefined

  def handle(event: E): Unit = run(event)

  def offer(event: DomainEvent): Unit =
    tag.unapply(event).foreach(run)

  override def toString: String = s"EventHandler($name)"

object EventHandler:
  /** `EventHandler[OrderPlaced | OrderStatusChanged]("customer-notifications")(handle)` */
  def apply[E <: DomainEvent](name: String)(run: E => Unit)(using tag: TypeTest[DomainEvent, E]): EventHandler[E] =
    new EventHandler(name, tag, run)

/** Minimal in-process domain event bus usable by every bounded context core.
  *
  * Cross-platform (JVM + Scala.js). Delivery is synchronous and ordered: `publish` runs every applicable handler in
  * registration order before returning. A handler that throws is logged and skipped — it never fails the publisher.
  */
trait EventBus:
  def publish(event: DomainEvent): Unit

  /** Registers `handler` for the lifetime of the bus. Handler names are unique. */
  def register[E <: DomainEvent](handler: EventHandler[E]): Either[EventBus.HandlerAlreadyRegistered, Unit]

  /** Test support: buffers every event published until the returned subscription is closed. */
  private[mpbuilder] def subscribe(): EventBus.Subscription

object EventBus:

  final case class HandlerAlreadyRegistered(name: String)

  /** A live subscription buffering every event published after it was opened. */
  final class Subscription private[EventBus] (
      buffer: AtomicReference[Vector[DomainEvent]],
      unregister: () => Unit
  ) extends AutoCloseable:
    private[EventBus] def offer(event: DomainEvent): Unit = buffer.update(_ :+ event)

    /** Returns (and removes) every event received so far, oldest first. */
    def drain(): Vector[DomainEvent] = buffer.getAndSet(Vector.empty)

    override def close(): Unit = unregister()

  def init(): EventBus = new InMemoryEventBus(new AtomicReference(Vector.empty))

  private final class InMemoryEventBus(handlers: AtomicReference[Vector[EventHandler[?]]]) extends EventBus:

    override def publish(event: DomainEvent): Unit =
      handlers.get().foreach { h =>
        if h.isApplicable(event) then
          try h.offer(event)
          catch
            case NonFatal(e) =>
              PlatformLog.error(s"Event handler '${h.name}' failed on ${event.getClass.getSimpleName}", e)
      }

    override def register[E <: DomainEvent](handler: EventHandler[E]): Either[HandlerAlreadyRegistered, Unit] =
      def taken(hs: Vector[EventHandler[?]]) = hs.exists(_.name == handler.name)
      val before                             = handlers.getAndUpdate(hs => if taken(hs) then hs else hs :+ handler)
      if taken(before) then Left(HandlerAlreadyRegistered(handler.name)) else Right(())

    override private[mpbuilder] def subscribe(): Subscription =
      val buffer = new AtomicReference(Vector.empty[DomainEvent])
      lazy val handler: EventHandler[DomainEvent] = EventHandler[DomainEvent]("subscription")(e => buffer.update(_ :+ e))
      handlers.update(_ :+ handler)
      new Subscription(buffer, () => handlers.update(_.filterNot(_ eq handler)))
