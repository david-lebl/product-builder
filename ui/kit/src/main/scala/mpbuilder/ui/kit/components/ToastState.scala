package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*

/** Transient notification bar state that automatically dismisses after a timeout.
  *
  * Showing a new message replaces the current one and resets the timeout so an earlier timer
  * can never dismiss a newer notification.
  */
final class ToastState private (
    val signal: SignalRef[Option[String]],
    ticket: AtomicRef[Long],
    pendingFiber: AtomicRef[Option[Fiber[Unit, Any]]],
    defaultTimeout: Duration
):
  def get: Option[String] < Sync =
    signal.get

  def show(message: String, timeout: Duration = defaultTimeout): Unit < Sync =
    for
      prev <- pendingFiber.getAndSet(None)
      _    <- prev.fold(Kyo.unit)(_.interrupt.unit)
      t    <- ticket.updateAndGet(_ + 1L)
      _    <- signal.set(Some(message))
      fib  <- Fiber.initUnscoped(Async.sleep(timeout).andThen(dismissIfTicket(t)))
      _    <- pendingFiber.set(Some(fib))
    yield ()

  def dismiss: Unit < Sync =
    for
      prev <- pendingFiber.getAndSet(None)
      _    <- prev.fold(Kyo.unit)(_.interrupt.unit)
      _    <- ticket.updateAndGet(_ + 1L)
      _    <- signal.set(None)
    yield ()

  def render(f: Option[String] => UI): UI =
    signal.render(f)

  private def dismissIfTicket(expected: Long): Unit < Sync =
    ticket.get.flatMap { current =>
      if current == expected then pendingFiber.set(None).andThen(signal.set(None))
      else Kyo.unit
    }

object ToastState:
  val DefaultTimeout: Duration = 4.seconds

  def init(timeout: Duration = DefaultTimeout): ToastState < Sync =
    for
      sig    <- Signal.initRef[Option[String]](None)
      ticket <- AtomicRef.init(0L)
      fiber  <- AtomicRef.init[Option[Fiber[Unit, Any]]](None)
    yield new ToastState(sig, ticket, fiber, timeout)
