package mpbuilder.ui.kit.components

import zio.*
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.kit.reactive.*

/** Width of a dialog or a side drawer (height of a bottom one). `Full` takes the whole window. */
enum OverlaySize derives CanEqual:
  case Sm, Md, Lg, Full

/** The values of the options [[Dialog]] and [[Drawer]] share; [[ModalOptions]] sets them. */
final case class ModalConfig(
    icon: Option[Icon] = None,
    subtitle: Option[Signal[String]] = None,
    actions: () => UI = () => UI.empty,
    body: () => UI = () => UI.empty,
    footer: Option[() => UI] = None,
    submit: Option[() => UIO[Any]] = None,
    size: OverlaySize = OverlaySize.Md,
    dismissible: Signal[Boolean] = Val(true),
    isAlert: Boolean = false
)

/** The options [[Dialog]] and [[Drawer]] share, written `_.option` in the component's argument list.
  *
  * Contents are built when it opens and dropped when it closes. Keep form fields outside, where the state of the form
  * lives.
  */
trait ModalOptions[Self]:
  protected def withModal(change: ModalConfig => ModalConfig): Self

  protected def withBody(content: () => UI): Self    = withModal(_.copy(body = content))
  protected def withFooter(content: () => UI): Self  = withModal(_.copy(footer = Some(content)))
  protected def withActions(content: () => UI): Self = withModal(_.copy(actions = content))

  // Inline, because Scala has no by-name varargs: the contents are built at each opening.

  /** The part that scrolls. */
  inline def body(inline content: UI*): Self = withBody(() => UI.fragment(content*))

  /** The row of buttons under the body, always in view; the main one last. */
  inline def footer(inline content: UI*): Self = withFooter(() => UI.fragment(content*))

  /** Small controls in the header, before the close button. */
  inline def actions(inline content: UI*): Self = withActions(() => UI.fragment(content*))

  /** An icon before the title. */
  def icon: Setting[Icon, Self] = Setting(v => withModal(_.copy(icon = Some(v))))

  /** A line under the title, which screen readers read as the description. */
  def subtitle: LiveSetting[String, Self] = LiveSetting(v => withModal(_.copy(subtitle = Some(v))))

  /** Makes body and footer one form: Enter in a field and a `_.submit` button run `action`. */
  def onSubmit(action: => UIO[Any]): Self = withModal(_.copy(submit = Some(() => action)))

  def size: Setting[OverlaySize, Self] = Setting(v => withModal(_.copy(size = v)))
  def small: Self                      = size := OverlaySize.Sm
  def large: Self                      = size := OverlaySize.Lg
  def full: Self                       = size := OverlaySize.Full

  /** For a short question that interrupts: screen readers read its text at once. See [[ConfirmDialog]]. */
  private[components] def alert: Self = withModal(_.copy(isAlert = true))

  /** While false, neither Escape nor the backdrop closes it, and the close button is hidden (e.g. while saving). */
  def dismissible: LiveSetting[Boolean, Self] = LiveSetting(v => withModal(_.copy(dismissible = v)))
end ModalOptions

/** A modal window in the middle of the page.
  *
  * {{{
  * Dialog("order-edit", t("order-edit-title"), open)(
  *   _.body(TextField(name, t("name"))(_.required)),
  *   _.footer(Button(t("cancel"))(onClick.run(open.set(false))), Button(t("save"))(_.primary, _.submit)),
  *   _.onSubmit(save),
  *   _.dismissible <-- form.busy.map(!_)
  * )
  * Dialog("order-edit", t("order-edit-title"), state.edited.map(_.isDefined), state.stopEditing)(…)
  * }}}
  *
  * Put it once into the page, next to what opens it; it takes no space there. `autoFocus := true` on a control gives it
  * the first focus. Not for a place inside an element with a CSS `transform`, `filter` or `z-index`: it would be shown
  * only in there.
  */
object Dialog:

  final case class Options private[Dialog] (private[Dialog] val modal: ModalConfig = ModalConfig())
      extends ModalOptions[Options]:
    protected def withModal(change: ModalConfig => ModalConfig): Options = copy(modal = change(modal))

  def apply(id: String, title: Live[String], open: VarRef[Boolean])(mods: KitMod[Options]*)(using
      AppI18n[?]
  ): HtmlElement = build(id, title, open.signal, () => open.set(false), mods)

  /** For an open state that is derived from something else: `onClose` is the user's wish to close it. */
  def apply(id: String, title: Live[String], open: Signal[Boolean], onClose: => UIO[Unit])(mods: KitMod[Options]*)(using
      AppI18n[?]
  ): HtmlElement = build(id, title, open, () => onClose, mods)

  private def build(
      id: String,
      title: Live[String],
      open: Signal[Boolean],
      close: () => UIO[Unit],
      mods: Seq[KitMod[Options]]
  )(using AppI18n[?]): HtmlElement =
    val (o, extra) = KitMod.resolve(Options(), mods)
    val look       = s"mp-dialog mp-dialog-${o.modal.size.toString.toLowerCase}"
    ModalFrame(id, title.signal, open, close, o.modal, "", UI.fragment(cls := look, extra))
end Dialog

/** A modal panel at an edge of the window: the right one, unless told otherwise. Everything else is as in [[Dialog]].
  *
  * {{{
  * Drawer("cart", t("cart-title"), state.cartOpen)(_.icon := Icon.Cart, _.bottomOnPhone, _.body(lines), _.footer(total))
  * }}}
  */
object Drawer:

  enum Side derives CanEqual:
    case Left, Right, Bottom

  final case class Options private[Drawer] (
      private[Drawer] val modal: ModalConfig = ModalConfig(),
      private[Drawer] val edge: Side = Side.Right,
      private[Drawer] val isBottomOnPhone: Boolean = false
  ) extends ModalOptions[Options]:
    protected def withModal(change: ModalConfig => ModalConfig): Options = copy(modal = change(modal))

    def side: Setting[Side, Options] = Setting(v => copy(edge = v))
    def left: Options                = side := Side.Left
    def bottom: Options              = side := Side.Bottom

    /** On phones it comes from the bottom, as high as its content. */
    def bottomOnPhone: Options = copy(isBottomOnPhone = true)

  def apply(id: String, title: Live[String], open: VarRef[Boolean])(mods: KitMod[Options]*)(using
      AppI18n[?]
  ): HtmlElement = build(id, title, open.signal, () => open.set(false), mods)

  /** For an open state that is derived from something else: `onClose` is the user's wish to close it. */
  def apply(id: String, title: Live[String], open: Signal[Boolean], onClose: => UIO[Unit])(mods: KitMod[Options]*)(using
      AppI18n[?]
  ): HtmlElement = build(id, title, open, () => onClose, mods)

  private def build(
      id: String,
      title: Live[String],
      open: Signal[Boolean],
      close: () => UIO[Unit],
      mods: Seq[KitMod[Options]]
  )(using AppI18n[?]): HtmlElement =
    val (o, extra) = KitMod.resolve(Options(), mods)
    val edge       = o.edge.toString.toLowerCase
    val place      = s"mp-overlay-$edge" + (if o.isBottomOnPhone then " mp-overlay-bottom-sm" else "")
    val look       = s"mp-sheet mp-sheet-${o.modal.size.toString.toLowerCase}"
    ModalFrame(id, title.signal, open, close, o.modal, place, UI.fragment(cls := look, extra))
end Drawer

/** The backdrop and the panel with header, body and footer of a [[Dialog]] or a [[Drawer]]. */
private[components] object ModalFrame:

  /** `panel` is what goes on the panel besides: its look and the caller's modifiers. */
  def apply(
      id: String,
      title: Signal[String],
      open: Signal[Boolean],
      close: () => UIO[Unit],
      c: ModalConfig,
      place: String,
      panel: UI
  )(using AppI18n[?]): HtmlElement =
    val dismiss = c.dismissible.current.flatMap(ZIO.when(_)(close()).unit)

    def backdrop: HtmlElement =
      // A text selection dragged out of the panel ends with a click on the backdrop.
      var pressedInside = false
      div(
        cls    := s"mp-overlay $place",
        zIndex := 90 + Overlay.depth,
        onMouseDown --> (ev => pressedInside = ev.target != ev.currentTarget),
        onClickSelf.filter(_ => !pressedInside).run(dismiss),
        div(
          idAttr          := id,
          role            := (if c.isAlert then "alertdialog" else "dialog"),
          aria.labelledBy := s"$id-title",
          c.subtitle.fold(UI.empty)(_ => aria.describedBy := s"$id-subtitle"),
          panel,
          header(id, title, c, dismiss),
          content(c),
          Overlay.modal(dismiss)
        )
      )

    contents(UI.when(open)(backdrop))
  end apply

  private def content(c: ModalConfig): UI =
    val parts = UI.fragment(
      div(cls := "mp-dialog-body", c.body()),
      c.footer.fold(UI.empty)(build => div(cls := "mp-dialog-foot", build()))
    )
    c.submit.fold(parts)(action => FormLayout.form(action())(cls := "mp-dialog-form", parts))

  private def header(id: String, title: Signal[String], c: ModalConfig, dismiss: UIO[Unit])(using
      i18n: AppI18n[?]
  ): HtmlElement =
    div(
      cls := "mp-dialog-head",
      c.icon.fold(UI.empty)(icon => span(cls := "mp-dialog-icon", Icons(icon, 20))),
      div(
        cls := "mp-dialog-heading",
        h2(idAttr := s"$id-title", cls := "mp-dialog-title", child.text <-- title),
        c.subtitle.fold(UI.empty)(text =>
          p(idAttr := s"$id-subtitle", cls := "mp-dialog-subtitle", child.text <-- text)
        )
      ),
      c.actions(),
      IconButton(Icon.Close, i18n.locale.map(KitLabels.of(_).close))(
        _.small,
        cls := "mp-dialog-close",
        hidden <-- c.dismissible.map(!_),
        Overlay.focusLast,
        onClick.run(dismiss)
      )
    )
end ModalFrame
