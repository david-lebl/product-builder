package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.*
import mpbuilder.ui.kit.reactive.VarRef
import org.scalajs.dom

import scala.concurrent.duration.{DurationInt, FiniteDuration}

/** Transient notification bar state that automatically dismisses after a timeout.
  *
  * Showing a new message replaces the current one and resets the timeout so an earlier timer
  * can never dismiss a newer notification.
  */
final class ToastState private (
    val signal: VarRef[Option[String]],
    defaultTimeout: FiniteDuration
):
  private var ticket: Long              = 0L
  private var pendingTimer: Option[Int] = None

  def get: Option[String] = signal.get

  def show(message: String, timeout: FiniteDuration = defaultTimeout): Unit =
    clearTimer()
    ticket += 1L
    val expected = ticket
    signal.set(Some(message))
    val handle = dom.window.setTimeout(() => dismissIfTicket(expected), timeout.toMillis.toDouble)
    pendingTimer = Some(handle)

  def dismiss: Unit =
    clearTimer()
    ticket += 1L
    signal.set(None)

  def render(f: Option[String] => Node): Node =
    div(display.contents, child <-- signal.map(f))

  private def clearTimer(): Unit =
    pendingTimer.foreach(dom.window.clearTimeout)
    pendingTimer = None

  private def dismissIfTicket(expected: Long): Unit =
    if ticket == expected then
      pendingTimer = None
      signal.set(None)

object ToastState:
  val DefaultTimeout: FiniteDuration = 4.seconds

  def make(timeout: FiniteDuration = DefaultTimeout): ToastState =
    new ToastState(VarRef(None), timeout)

  def init(timeout: FiniteDuration = DefaultTimeout): ToastState =
    make(timeout)
