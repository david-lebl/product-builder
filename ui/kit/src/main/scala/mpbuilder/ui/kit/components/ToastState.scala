package mpbuilder.ui.kit.components

import kyo.{<, Duration, Frame, Sync}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import scala.scalajs.js.timers

/** Transient notification bar state that automatically dismisses after a timeout.
  *
  * Showing a new message replaces the current one and resets the timeout so an earlier timer can never dismiss a newer
  * notification.
  */
final class ToastState private (val signal: Ref[Option[String]], defaultTimeout: Duration):

  private var pending: Option[timers.SetTimeoutHandle] = None

  def get(using Frame): Option[String] < Sync = signal.get

  def show(message: String, timeout: Duration = defaultTimeout)(using Frame): Unit < Sync =
    Sync.defer {
      pending.foreach(timers.clearTimeout)
      signal.setNow(Some(message))
      pending = Some(timers.setTimeout(timeout.toMillis.toDouble) {
        pending = None
        signal.setNow(None)
      })
    }

  def render(f: Option[String] => UI): UI = signal.render(f)

  def dismiss(using Frame): Unit < Sync =
    Sync.defer {
      pending.foreach(timers.clearTimeout)
      pending = None
      signal.setNow(None)
    }

object ToastState:
  val DefaultTimeout: Duration = Duration.fromUnits(4, Duration.Units.Seconds)

  def init(timeout: Duration = DefaultTimeout)(using Frame): ToastState < Sync =
    Ref.init(Option.empty[String]).map(new ToastState(_, timeout))
