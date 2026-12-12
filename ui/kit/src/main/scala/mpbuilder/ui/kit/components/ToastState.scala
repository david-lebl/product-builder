package mpbuilder.ui.kit.components

import cats.effect.IO
import scala.concurrent.duration.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import scala.scalajs.js.timers

/** Transient notification bar state that automatically dismisses after a timeout.
  *
  * Showing a new message replaces the current one and resets the timeout so an earlier timer can never dismiss a newer
  * notification.
  */
final class ToastState private (val signal: Ref[Option[String]], defaultTimeout: FiniteDuration):

  private var pending: Option[timers.SetTimeoutHandle] = None

  def get: IO[Option[String]] = signal.get

  def show(message: String, timeout: FiniteDuration = defaultTimeout): IO[Unit] =
    IO {
      pending.foreach(timers.clearTimeout)
      signal.setNow(Some(message))
      pending = Some(timers.setTimeout(timeout.toMillis.toDouble) {
        pending = None
        signal.setNow(None)
      })
    }

  def render(f: Option[String] => UI): UI = signal.render(f)

  def dismiss: IO[Unit] =
    IO {
      pending.foreach(timers.clearTimeout)
      pending = None
      signal.setNow(None)
    }

object ToastState:
  val DefaultTimeout: FiniteDuration = 4.seconds

  def init(timeout: FiniteDuration = DefaultTimeout): IO[ToastState] =
    Ref.init(Option.empty[String]).map(new ToastState(_, timeout))
