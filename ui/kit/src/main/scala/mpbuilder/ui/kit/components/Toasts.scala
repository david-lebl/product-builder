package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}

/** One message. `id` tells apart two with the same text. */
final case class Toast(id: Long, text: String, tone: Tone, action: Option[Toast.Action])

object Toast:
  /** A button in the message, e.g. "Undo". It also closes the message. */
  final case class Action(label: String, run: () => Unit < Async)

  given CanEqual[Toast, Toast] = CanEqual.derived

/** Short messages in the corner that go away on their own, for the result of an action. What the user must read or
  * correct belongs into an [[Alert]] or a field.
  *
  * {{{
  * toasts <- Toasts.init()                      // one per app
  * toasts.render                                // once, at the end of the page
  * toasts.success("Saved")
  * toasts.show("Line removed", action = Some(Toast.Action("Undo", () => restore)))
  * }}}
  *
  * The newest is at the bottom; of more than [[Toasts.MaxShown]] the oldest go away. The same message again does not add
  * a second one, it stays longer.
  */
final class Toasts private (list: SignalRef[Chunk[Toast]], ids: AtomicLong, timeout: Duration):

  /** The messages shown now, the oldest first. */
  def shown: Signal[Chunk[Toast]] = list

  def success(text: String): Unit < Sync = show(text)

  /** Stays twice as long, and screen readers read it at once. */
  def error(text: String): Unit < Sync = show(text, Tone.Danger)

  def show(text: String, tone: Tone = Tone.Success, action: Option[Toast.Action] = None): Unit < Sync =
    val stays = if tone == Tone.Danger || action.isDefined then timeout * 2.0 else timeout
    for
      id <- ids.incrementAndGet
      toast = Toast(id, text, tone, action)
      _ <- list.updateAndGet(now =>
        (now.filterNot(t => t.text == text && t.tone == tone) :+ toast).takeRight(Toasts.MaxShown)
      )
      _ <- Fiber.initUnscoped(Async.sleep(stays).andThen(dismiss(id)))
    yield ()

  def dismiss(id: Long): Unit < Sync = list.updateAndGet(_.filterNot(_.id == id)).unit

  def clear: Unit < Sync = list.set(Chunk.empty)

  def render(using i18n: AppI18n[?]): UI =
    // Always in the page: screen readers only read changes of a region they know.
    div
      .cssClass("mp-toasts")
      .aria("live", "polite")(
        list.foreachKeyed(_.id.toString)(view)
      )

  private def view(toast: Toast)(using i18n: AppI18n[?]): UI =
    val box = div.cssClass(s"mp-toast mp-toast-${toast.tone.css}")
    (if toast.tone == Tone.Danger then box.role("alert") else box) (
      span.cssClass("mp-toast-icon")(Icons(toast.tone.icon, 18)),
      span(toast.text).cssClass("mp-toast-text"),
      toast.action.fold(UI.empty)(action =>
        Button(action.label).small.onColor
          .layout("mp-toast-action")
          .onClick(dismiss(toast.id).andThen(action.run()))
          .ui
      ),
      IconButton(Icon.Close, i18n.locale.map(KitLabels.of(_).close)).small
        .layout("mp-toast-close")
        .onClick(dismiss(toast.id))
        .ui
    )
end Toasts

object Toasts:
  val DefaultTimeout: Duration = 4.seconds
  val MaxShown: Int            = 3

  def init(timeout: Duration = DefaultTimeout): Toasts < Sync =
    for
      list <- Signal.initRef(Chunk.empty[Toast])
      ids  <- AtomicLong.init(0L)
    yield new Toasts(list, ids, timeout)
