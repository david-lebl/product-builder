package mpbuilder.ui.kit.components

import scala.concurrent.duration.{Duration, DurationInt, FiniteDuration}
import scala.scalajs.js.timers

import zio.*
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.kit.reactive.*
import org.scalajs.dom

/** A message that shows for a while at the top of the page. */
final case class Toast(id: Long, text: Live[String], tone: Tone, action: Option[Toast.Action], timeout: Duration)

object Toast:
  /** A button in the toast, e.g. "Undo". It also dismisses the toast. */
  final case class Action(label: Live[String], run: UIO[Unit])

/** The toasts that show now, oldest first; [[ToastStack]] is their view.
  *
  * {{{
  * toasts.show(t("saved"))
  * toasts.show(t("save-failed"), Tone.Danger)
  * toasts.show(t("removed"), action = Some(Toast.Action(t("undo"), restore)))
  * }}}
  */
final class ToastState private (defaultTimeout: FiniteDuration):

  val toasts: VarRef[List[Toast]] = VarRef(Nil)

  private var lastId   = 0L
  private var running  = Map.empty[Long, timers.SetTimeoutHandle]
  private var isPaused = false

  /** The texts that show now. */
  def messages: UIO[List[String]] = toasts.get.map(_.map(_.text.signal.peek()))

  /** Adds a toast; the oldest one beyond [[ToastState.MaxShown]] goes away. Without a `timeout`, it stays for the
    * default time, or twice as long when there is more to do than to read: a problem or an action. `Duration.Inf` keeps
    * it until it is dismissed.
    */
  def show(
      text: Live[String],
      tone: Tone = Tone.Success,
      action: Option[Toast.Action] = None,
      timeout: Option[Duration] = None
  ): UIO[Unit] = ZIO.succeed {
    lastId += 1
    val needsTime = tone == Tone.Danger || tone == Tone.Warning || action.isDefined
    val toast = Toast(lastId, text, tone, action, timeout.getOrElse(defaultTimeout * (if needsTime then 2L else 1L)))
    val (gone, shown) = (toasts.now() :+ toast).splitAt(toasts.now().size + 1 - ToastState.MaxShown)
    gone.foreach(old => stop(old.id))
    toasts.unsafeSet(shown)
    if !isPaused then start(toast)
  }

  def dismiss(id: Long): UIO[Unit] = ZIO.succeed(remove(id))

  def dismissAll: UIO[Unit] = ZIO.succeed(toasts.now().foreach(toast => remove(toast.id)))

  /** Keeps every toast until [[resume]]. */
  def pause: UIO[Unit] = ZIO.succeed {
    isPaused = true
    running.keys.foreach(stop)
  }

  /** Gives every toast its full time again. */
  def resume: UIO[Unit] = ZIO.succeed {
    if isPaused then
      isPaused = false
      toasts.now().foreach(start)
  }

  private def start(toast: Toast): Unit = toast.timeout match
    case time: FiniteDuration =>
      running += toast.id -> timers.setTimeout(time.toMillis.toDouble)(remove(toast.id))
    case _ => ()

  private def stop(id: Long): Unit =
    running.get(id).foreach(timers.clearTimeout)
    running -= id

  private def remove(id: Long): Unit =
    stop(id)
    toasts.updateNow(_.filterNot(_.id == id))
    // Nothing is left that the pointer could leave.
    if toasts.now().isEmpty then isPaused = false
end ToastState

object ToastState:
  val DefaultTimeout: FiniteDuration = 4.seconds
  val MaxShown: Int                  = 4

  def init(timeout: FiniteDuration = DefaultTimeout): UIO[ToastState] = ZIO.succeed(new ToastState(timeout))

/** The view of a [[ToastState]]: put it once at the end of the page, for good. Screen readers announce only what is added
  * to a region that is already there.
  *
  * It shows at the top centre, above dialogs: the main actions of drawers and phone pages are at the bottom. While the
  * pointer or the focus is on it, no toast goes away.
  */
object ToastStack:

  def apply(state: ToastState)(using AppI18n[?]): HtmlElement =
    var hovered                           = false
    var focused                           = false
    var cameFrom                          = Option.empty[dom.HTMLElement]
    val settle                            = ZIO.suspendSucceed(if hovered || focused then state.pause else state.resume)
    def isIn(ev: dom.FocusEvent): Boolean = ev.relatedTarget match
      case node: dom.Node => ev.currentTarget.asInstanceOf[dom.Node].contains(node)
      case _              => false

    lazy val stack: HtmlElement = div(
      cls                := "mp-toast-stack",
      aria.live          := "polite",
      ariaAttr("atomic") := "false",
      Overlay.aboveLayers,
      eventProp[dom.Event]("pointerenter").run(ZIO.succeed { hovered = true } *> settle),
      eventProp[dom.Event]("pointerleave").run(ZIO.succeed { hovered = false } *> settle),
      eventProp[dom.FocusEvent]("focusin").runWith { ev =>
        ZIO.succeed {
          focused = true
          if !isIn(ev) then
            cameFrom = ev.relatedTarget match
              case element: dom.HTMLElement => Some(element)
              case _                        => None
        } *> settle
      },
      eventProp[dom.FocusEvent]("focusout").runWith(ev => ZIO.succeed { focused = isIn(ev) } *> settle),
      children <-- state.toasts.signal.split(_.id)((id, toast, _) => view(toast, dismiss(id)))
    )

    // A button that is removed takes the focus with it, in some browsers without a `focusout`.
    def dismiss(id: Long): UIO[Unit] =
      ZIO.succeed(focused).flatMap { had =>
        state.dismiss(id) *> ZIO.succeed {
          focused = false
          if had then
            Option(stack.ref.querySelector("button"))
              .map(_.asInstanceOf[dom.HTMLElement])
              .orElse(cameFrom.filter(dom.document.contains(_)))
              .foreach(_.focus())
        } *> settle
      }

    stack
  end apply

  private def view(toast: Toast, dismiss: UIO[Unit])(using i18n: AppI18n[?]): HtmlElement =
    div(
      cls := s"mp-toast ${toast.tone.cssClass}",
      // Toasts are dark in both themes; so are the tone and the buttons in them.
      dataAttr("theme") := "dark",
      role              := (if toast.tone == Tone.Danger then "alert" else "status"),
      span(cls := "mp-toast-icon", Icons(toast.tone.icon, 18)),
      span(cls := "mp-toast-text", child.text <-- toast.text.signal),
      toast.action.fold(UI.empty)(action =>
        Button(action.label)(_.small, cls := "mp-toast-action", onClick.run(dismiss *> action.run))
      ),
      IconButton(Icon.Close, i18n.locale.map(KitLabels.of(_).close))(
        _.small,
        cls := "mp-toast-close",
        onClick.run(dismiss)
      )
    )
end ToastStack
