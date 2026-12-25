package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.kit.reactive.*
import org.scalajs.dom
import zio.*

/** Width of a dialog or a side drawer (height of a bottom one). */
enum OverlaySize derives CanEqual:
  case Sm, Md, Lg, Full

/** What dialogs and drawers have in common, set through [[ModalBuilder]]. */
final case class ModalSettings(
    id: String,
    title: Signal[String],
    open: Signal[Boolean],
    close: () => UIO[Unit],
    subtitle: Option[Signal[String]] = None,
    header: Option[() => Mod[HtmlElement]] = None,
    body: () => Mod[HtmlElement] = () => emptyMod,
    footer: Option[() => Mod[HtmlElement]] = None,
    submit: Option[() => UIO[Unit]] = None,
    size: OverlaySize = OverlaySize.Md,
    dismissible: Signal[Boolean] = Val(true),
    extraClass: String = ""
)

/** The fluent setters shared by [[Dialog]] and [[Drawer]].
  *
  * Slots are evaluated once per opening, so state created inside one starts fresh every time, and nothing but `open`
  * mounts or unmounts them.
  */
trait ModalBuilder[Self]:

  protected def settings: ModalSettings
  protected def withSettings(settings: ModalSettings): Self

  /** A line under the title, read as the description. */
  def subtitle(text: Text): Self = withSettings(settings.copy(subtitle = Some(Live.signal(text))))

  /** Replaces the visible title (which stays the accessible name) next to the close button. */
  def header(content: => Mod[HtmlElement]): Self = withSettings(settings.copy(header = Some(() => content)))

  /** The scrolling part. */
  def body(content: => Mod[HtmlElement]): Self = withSettings(settings.copy(body = () => content))

  /** The row of buttons, always in view. */
  def footer(content: => Mod[HtmlElement]): Self = withSettings(settings.copy(footer = Some(() => content)))

  /** Makes body and footer one `<form>`: Enter in a field and a [[Button.submit]] in the footer run `program`. */
  def onSubmit(program: => UIO[Unit]): Self = withSettings(settings.copy(submit = Some(() => program)))

  def size(size: OverlaySize): Self = withSettings(settings.copy(size = size))
  def small: Self                   = size(OverlaySize.Sm)
  def large: Self                   = size(OverlaySize.Lg)
  def full: Self                    = size(OverlaySize.Full)

  /** Whether the user can close it with Escape, the backdrop and the close button (not while a payment runs). */
  def dismissible(condition: Live[Boolean]): Self =
    withSettings(settings.copy(dismissible = Live.signal(condition)))

  /** An additional class on the panel. */
  def extraClass(name: String): Self = withSettings(settings.copy(extraClass = name))

/** Modal window in the middle of the page.
  *
  * {{{
  * Dialog("edit-address", i18n.t("address-edit"), state.editing.signal, state.stopEditing)
  *   .body(addressForm(state))
  *   .footer(Seq(Button(i18n.t("cancel"), state.stopEditing).ui, Button.submit(i18n.t("save")).primary.ui))
  *   .onSubmit(state.saveAddress)
  *   .ui
  * }}}
  *
  * It closes only when `open` turns false: `onClose` is the user's request to do so. `autoFocus := true` on a control
  * gives it the initial focus instead of the first one.
  */
final case class Dialog private (protected val settings: ModalSettings) extends ModalBuilder[Dialog]:

  protected def withSettings(settings: ModalSettings): Dialog = copy(settings = settings)

  def ui(using AppI18n[?]): HtmlElement =
    ModalFrame.render(settings, "mp-overlay-center", s"mp-dialog mp-dialog-${settings.size.toString.toLowerCase}")

object Dialog:
  def apply(id: String, title: Text, open: Signal[Boolean], onClose: => UIO[Unit]): Dialog =
    new Dialog(ModalSettings(id, Live.signal(title), open, () => onClose))

/** Modal panel sliding in from an edge of the page, the right one unless told otherwise. */
final case class Drawer private (
    protected val settings: ModalSettings,
    private val side: Drawer.Side = Drawer.Side.Right
) extends ModalBuilder[Drawer]:

  protected def withSettings(settings: ModalSettings): Drawer = copy(settings = settings)

  def side(side: Drawer.Side): Drawer = copy(side = side)
  def left: Drawer                    = side(Drawer.Side.Left)
  def right: Drawer                   = side(Drawer.Side.Right)
  def bottom: Drawer                  = side(Drawer.Side.Bottom)

  def ui(using AppI18n[?]): HtmlElement =
    val edge = side.toString.toLowerCase
    ModalFrame.render(
      settings,
      s"mp-overlay-$edge",
      s"mp-sheet mp-sheet-$edge mp-sheet-${settings.size.toString.toLowerCase}"
    )

object Drawer:

  enum Side derives CanEqual:
    case Left, Right, Bottom

  def apply(id: String, title: Text, open: Signal[Boolean], onClose: => UIO[Unit]): Drawer =
    new Drawer(ModalSettings(id, Live.signal(title), open, () => onClose))

private[components] object ModalFrame:

  def render(settings: ModalSettings, backdropClass: String, panelClass: String)(using AppI18n[?]): HtmlElement =
    div(
      cls := "mp-overlay-host",
      child.maybe <-- settings.open.distinct.map(Option.when(_)(backdrop(settings, backdropClass, panelClass)))
    )

  private def backdrop(settings: ModalSettings, backdropClass: String, panelClass: String)(using
      AppI18n[?]
  ): HtmlElement =
    val dismiss: UIO[Unit] = settings.dismissible.current.flatMap(allowed => ZIO.when(allowed)(settings.close()).unit)
    // A text selection dragged out of the panel ends in a click on the backdrop.
    var pressedInside = false

    def onBackdrop(ev: dom.MouseEvent): Boolean = ev.target == ev.currentTarget

    div(
      cls    := s"mp-overlay $backdropClass",
      zIndex := 90 + Overlay.depth,
      onMouseDown --> (ev => pressedInside = !onBackdrop(ev)),
      onClick
        .filter { ev =>
          val outside = onBackdrop(ev) && !pressedInside
          pressedInside = false
          outside
        }
        .run(dismiss),
      panel(settings, panelClass, dismiss)
    )

  private def panel(settings: ModalSettings, panelClass: String, dismiss: UIO[Unit])(using AppI18n[?]): HtmlElement =
    val content = Seq[Mod[HtmlElement]](
      div(cls := "mp-dialog-body", settings.body()),
      settings.footer.map(slot => div(cls := "mp-dialog-foot", slot()))
    )
    div(
      idAttr                  := settings.id,
      cls                     := s"$panelClass ${settings.extraClass}",
      role                    := "dialog",
      attr("aria-labelledby") := s"${settings.id}-title",
      settings.subtitle.map(_ => attr("aria-describedby") := s"${settings.id}-subtitle"),
      head(settings, dismiss),
      settings.submit match
        case None          => content
        case Some(program) =>
          form(cls := "mp-dialog-form", noValidate := true, L.onSubmit.preventDefault.run(program()), content)
      ,
      Overlay.modal(dismiss)
    )

  private def head(settings: ModalSettings, dismiss: UIO[Unit])(using i18n: AppI18n[?]): HtmlElement =
    div(
      cls := "mp-dialog-head",
      div(
        cls := "mp-dialog-heading",
        h2(
          idAttr := s"${settings.id}-title",
          cls    := (if settings.header.isDefined then "mp-visually-hidden" else "mp-dialog-title"),
          child.text <-- settings.title
        ),
        settings.header.map(_()),
        settings.subtitle.map(text =>
          p(idAttr := s"${settings.id}-subtitle", cls := "mp-dialog-subtitle", child.text <-- text)
        )
      ),
      Button
        .icon(Icon.Close, i18n.locale.map(KitLabels.of(_).close), dismiss)
        .small
        .mods(cls := "mp-dialog-close", Overlay.focusLast, hidden <-- settings.dismissible.map(!_))
        .ui
    )
