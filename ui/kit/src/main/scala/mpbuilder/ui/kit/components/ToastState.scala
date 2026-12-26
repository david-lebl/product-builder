package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.reactive.*
import zio.*

/** Visual tone for a toast notification. */
enum ToastTone derives CanEqual:
  case Success, Info, Warning, Error

/** Single toast entry in a [[ToastState]] stack. */
final case class ToastItem(
    id: Long,
    message: String,
    tone: ToastTone = ToastTone.Success,
    actionLabel: Option[String] = None,
    onAction: Option[UIO[Unit]] = None
)

/** Transient notification state supporting both single-slot `show(message)` (backwards-compatible) and stacked
  * multi-tone `push(message, tone, actionLabel, onAction)` with independent auto-dismiss timers.
  */
final class ToastState private (
    val signal: VarRef[Option[String]],
    val items: VarRef[List[ToastItem]],
    ticket: Ref[Long],
    pendingFibers: Ref[Map[Long, Fiber[Nothing, Unit]]],
    defaultTimeout: Duration
):
  def get: UIO[Option[String]] =
    signal.get

  def getItems: UIO[List[ToastItem]] =
    items.get

  /** Single-slot convenience: replaces any existing toast and resets the auto-dismiss timer. */
  def show(
      message: String,
      timeout: Duration = defaultTimeout,
      tone: ToastTone = ToastTone.Success
  ): UIO[Unit] =
    for
      prev <- pendingFibers.getAndSet(Map.empty)
      _    <- ZIO.foreachDiscard(prev.values)(_.interrupt.unit)
      id   <- ticket.updateAndGet(_ + 1L)
      item  = ToastItem(id = id, message = message, tone = tone)
      _    <- items.set(List(item))
      _    <- signal.set(Some(message))
      fib  <- (ZIO.sleep(timeout) *> dismissById(id)).forkDaemon
      _    <- pendingFibers.update(_ + (id -> fib))
    yield ()

  /** Appends a new toast to the stack (up to 4 visible) with its own independent auto-dismiss timer. */
  def push(
      message: String,
      tone: ToastTone = ToastTone.Success,
      actionLabel: Option[String] = None,
      onAction: Option[UIO[Unit]] = None,
      timeout: Duration = defaultTimeout
  ): UIO[Long] =
    for
      id  <- ticket.updateAndGet(_ + 1L)
      item = ToastItem(id = id, message = message, tone = tone, actionLabel = actionLabel, onAction = onAction)
      _   <- items.update(cur => (cur :+ item).takeRight(4))
      _   <- signal.set(Some(message))
      fib <- (ZIO.sleep(timeout) *> dismissById(id)).forkDaemon
      _   <- pendingFibers.update(_ + (id -> fib))
    yield id

  def dismissById(id: Long): UIO[Unit] =
    for
      fibOpt <- pendingFibers.modify(m => (m.get(id), m - id))
      _      <- fibOpt.fold(ZIO.unit)(_.interrupt.unit)
      next   <- items.updateAndGet(_.filterNot(_.id == id))
      _      <- signal.set(next.lastOption.map(_.message))
    yield ()

  /** Dismisses all active toasts immediately. */
  def dismiss: UIO[Unit] =
    for
      prev <- pendingFibers.getAndSet(Map.empty)
      _    <- ZIO.foreachDiscard(prev.values)(_.interrupt.unit)
      _    <- ticket.updateAndGet(_ + 1L)
      _    <- items.set(Nil)
      _    <- signal.set(None)
    yield ()

  def render(f: Option[String] => Node): Node =
    div(display.contents, child <-- signal.map(f))

  def renderStack(f: List[ToastItem] => Node): Node =
    div(display.contents, child <-- items.map(f))

object ToastState:
  val DefaultTimeout: Duration = 4.seconds

  def init(timeout: Duration = DefaultTimeout): UIO[ToastState] =
    for
      sig    <- VarRef.make[Option[String]](None)
      items  <- VarRef.make[List[ToastItem]](Nil)
      ticket <- Ref.make(0L)
      fibers <- Ref.make[Map[Long, Fiber[Nothing, Unit]]](Map.empty)
    yield new ToastState(sig, items, ticket, fibers, timeout)
