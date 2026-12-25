package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{Button as _, *}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.kit.reactive.*
import zio.*

/** A message that shows for a while in the corner of the page. */
final case class Toast(id: Long, text: Text, tone: Tone, action: Option[Toast.Action], timeout: Duration)

object Toast:
  /** A button in the toast (`Undo`), which also dismisses it. */
  final case class Action(label: Text, run: UIO[Unit])

/** The toasts now showing, oldest first. Each goes away after its timeout, unless the stack is [[pause]]d. */
final class ToastState private (
    val toasts: VarRef[List[Toast]],
    ids: Ref[Long],
    timers: Ref[Map[Long, Fiber[Nothing, Unit]]],
    paused: Ref[Boolean],
    defaultTimeout: Duration
):

  /** The texts now showing, in the current language. */
  def messages: UIO[List[String]] =
    toasts.get.flatMap(ZIO.foreach(_)(toast => Live.signal(toast.text).current))

  /** Adds a toast, dropping the oldest beyond [[ToastState.MaxShown]]. With `Duration.Infinity` it stays until it is
    * dismissed.
    */
  def show(
      text: Text,
      tone: Tone = Tone.Success,
      action: Option[Toast.Action] = None,
      timeout: Duration = defaultTimeout
  ): UIO[Unit] =
    for
      id      <- ids.updateAndGet(_ + 1L)
      showing <- toasts.get
      toast = Toast(id, text, tone, action, timeout)
      _ <- ZIO.foreachDiscard(showing.dropRight(ToastState.MaxShown - 1))(old => stopTimer(old.id))
      _ <- toasts.set(showing.takeRight(ToastState.MaxShown - 1) :+ toast)
      _ <- ZIO.unlessZIO(paused.get)(startTimer(toast))
    yield ()

  def dismiss(id: Long): UIO[Unit] = stopTimer(id) *> remove(id)

  def dismissAll: UIO[Unit] = toasts.get.flatMap(ZIO.foreachDiscard(_)(toast => dismiss(toast.id)))

  /** Keeps every toast until [[resume]] (while the pointer or the focus is on them). */
  def pause: UIO[Unit] =
    paused.set(true) *> timers.getAndSet(Map.empty).flatMap(all => ZIO.foreachDiscard(all.values)(_.interruptFork))

  /** Gives every toast its full time again. */
  def resume: UIO[Unit] =
    ZIO.whenZIO(paused.getAndSet(false))(toasts.get.flatMap(ZIO.foreachDiscard(_)(startTimer))).unit

  private def startTimer(toast: Toast): UIO[Unit] =
    ZIO
      .unless(toast.timeout == Duration.Infinity)(
        (ZIO.sleep(toast.timeout) *> timers.update(_ - toast.id) *> remove(toast.id)).forkDaemon
          .flatMap(fiber => timers.update(_ + (toast.id -> fiber)))
      )
      .unit

  private def stopTimer(id: Long): UIO[Unit] =
    timers.modify(all => all.get(id) -> (all - id)).flatMap(ZIO.foreachDiscard(_)(_.interruptFork))

  private def remove(id: Long): UIO[Unit] =
    toasts.update(_.filterNot(_.id == id)) *> ZIO.whenZIO(toasts.get.map(_.isEmpty))(paused.set(false)).unit

object ToastState:
  val DefaultTimeout: Duration = 4.seconds
  val MaxShown: Int            = 4

  def init(timeout: Duration = DefaultTimeout): UIO[ToastState] =
    for
      toasts <- VarRef.make(List.empty[Toast])
      ids    <- Ref.make(0L)
      timers <- Ref.make(Map.empty[Long, Fiber[Nothing, Unit]])
      paused <- Ref.make(false)
    yield new ToastState(toasts, ids, timers, paused, timeout)

/** The view of a [[ToastState]], mounted once and for good at the end of the page: screen readers announce only what is
  * added to a live region that is already there.
  */
object ToastStack:

  def apply(state: ToastState)(using AppI18n[?]): HtmlElement =
    var hovered = false
    div(
      cls                 := "mp-toast-stack",
      role                := "status",
      aria.live           := "polite",
      attr("aria-atomic") := "false",
      onMouseEnter.run(ZIO.succeed { hovered = true } *> state.pause),
      onMouseLeave.run(ZIO.succeed { hovered = false } *> state.resume),
      eventProp[org.scalajs.dom.FocusEvent]("focusin").run(state.pause),
      eventProp[org.scalajs.dom.FocusEvent]("focusout").run(ZIO.unless(hovered)(state.resume).unit),
      children <-- state.toasts.signal.split(_.id)((_, toast, _) =>
        // A removed button takes the focus with it, without a `focusout`.
        view(toast, state.dismiss(toast.id) *> ZIO.unless(hovered)(state.resume).unit)
      )
    )

  private def view(toast: Toast, dismiss: UIO[Unit])(using i18n: AppI18n[?]): HtmlElement =
    div(
      cls := s"mp-toast mp-toast-${toast.tone.cssSuffix}",
      Icons(toast.tone.icon, 18),
      span(cls := "mp-toast-text", child.text <-- Live.signal(toast.text)),
      toast.action.map(action =>
        button(
          typ := "button",
          cls := "mp-toast-action",
          onClick.run(dismiss *> action.run),
          child.text <-- Live.signal(action.label)
        )
      ),
      Button
        .icon(Icon.Close, i18n.locale.map(KitLabels.of(_).close), dismiss)
        .small
        .mods(cls := "mp-toast-close")
        .ui
    )
