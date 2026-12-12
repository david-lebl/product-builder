package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

/** Transient notification bar state that automatically dismisses after a timeout.
  *
  * Showing a new message replaces the current one and resets the timeout so an earlier timer
  * can never dismiss a newer notification.
  */
final class ToastState private (
    val signal: VarRef[Option[String]],
    ticket: Ref[Long],
    pendingFiber: Ref[Option[Fiber[Nothing, Unit]]],
    defaultTimeout: Duration
):
  def get: UIO[Option[String]] =
    signal.get

  def show(message: String, timeout: Duration = defaultTimeout): UIO[Unit] =
    for
      prev <- pendingFiber.getAndSet(None)
      _    <- prev.fold(ZIO.unit)(_.interrupt.unit)
      t    <- ticket.updateAndGet(_ + 1L)
      _    <- signal.set(Some(message))
      fib  <- (ZIO.sleep(timeout) *> dismissIfTicket(t)).forkDaemon
      _    <- pendingFiber.set(Some(fib))
    yield ()

  def dismiss: UIO[Unit] =
    for
      prev <- pendingFiber.getAndSet(None)
      _    <- prev.fold(ZIO.unit)(_.interrupt.unit)
      _    <- ticket.updateAndGet(_ + 1L)
      _    <- signal.set(None)
    yield ()

  def render(f: Option[String] => Node): Node =
    div(display.contents, child <-- signal.map(f))

  private def dismissIfTicket(expected: Long): UIO[Unit] =
    ticket.get.flatMap { current =>
      if current == expected then pendingFiber.set(None) *> signal.set(None)
      else ZIO.unit
    }

object ToastState:
  val DefaultTimeout: Duration = 4.seconds

  def init(timeout: Duration = DefaultTimeout): UIO[ToastState] =
    for
      sig    <- VarRef.make[Option[String]](None)
      ticket <- Ref.make(0L)
      fiber  <- Ref.make[Option[Fiber[Nothing, Unit]]](None)
    yield new ToastState(sig, ticket, fiber, timeout)
