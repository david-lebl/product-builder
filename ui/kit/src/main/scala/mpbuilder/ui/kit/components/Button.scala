package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import com.raquo.laminar.codecs.Codec
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*

/** What a button is for. A page or dialog has at most one `Primary` button. */
enum ButtonTone derives CanEqual:
  case Primary, Secondary, Ghost, Success, Warning, Danger

/** `Md` for forms and dialogs, `Sm` for toolbars and tables, `Xs` inside table headers and pagers, `Lg` for the main
  * action of a page.
  */
enum ButtonSize derives CanEqual:
  case Xs, Sm, Md, Lg

/** The values of the options [[Button]] and [[IconButton]] share; [[ButtonOptions]] sets them. */
final case class ButtonConfig(
    size: ButtonSize = ButtonSize.Md,
    isSubmit: Boolean = false,
    disabled: Option[Signal[Boolean]] = None,
    busy: Option[Signal[Boolean]] = None,
    count: Option[Signal[Int]] = None,
    pressed: Option[Signal[Boolean]] = None,
    expanded: Option[Signal[Boolean]] = None,
    current: Option[Signal[Boolean]] = None
)

/** The options all buttons share, written `_.option` in the component's argument list. What a click does is a plain
  * Laminar modifier: `onClick.run(save)`.
  */
trait ButtonOptions[Self]:
  protected def withButton(change: ButtonConfig => ButtonConfig): Self

  def disabled: LiveSetting[Boolean, Self] = LiveSetting(v => withButton(_.copy(disabled = Some(v))))

  /** Shows a spinner in place of the icon and ignores clicks. The button keeps the keyboard focus, which a disabled one
    * would lose.
    */
  def busy: LiveSetting[Boolean, Self] = LiveSetting(v => withButton(_.copy(busy = Some(v))))

  /** A number next to the label, e.g. of items in the cart. Zero shows nothing. */
  def count: LiveSetting[Int, Self] = LiveSetting(v => withButton(_.copy(count = Some(v))))

  /** Makes it an on/off button that looks switched on while the value is true. */
  def pressed: LiveSetting[Boolean, Self] = LiveSetting(v => withButton(_.copy(pressed = Some(v))))

  /** For a button that opens something: tells screen readers whether it is open. */
  def expanded: LiveSetting[Boolean, Self] = LiveSetting(v => withButton(_.copy(expanded = Some(v))))

  /** For navigation: marks the button of the page that is shown now. */
  def current: LiveSetting[Boolean, Self] = LiveSetting(v => withButton(_.copy(current = Some(v))))

  /** Submits the form around it. The form's action belongs to `FormLayout.form`, not to `onClick`. */
  def submit: Self = withButton(_.copy(isSubmit = true))

  def size: Setting[ButtonSize, Self] = Setting(v => withButton(_.copy(size = v)))
  def extraSmall: Self                = size := ButtonSize.Xs
  def small: Self                     = size := ButtonSize.Sm
end ButtonOptions

/** A button with a text label.
  *
  * {{{
  * Button(t("save"))(_.primary, _.submit, _.busy <-- form.busy)        // submits the form around it
  * Button(t("add"))(_.small, _.icon := Icon.Plus, onClick.run(openForm))
  * Button(t("orders"))(_.ghost, _.href := "#/orders")                  // a link that looks like a button
  * }}}
  *
  * Only a `_.submit` button submits the form around it. The look belongs to the kit: use `cls` for the button's PLACE
  * only (margin, order, visibility).
  */
object Button:

  final case class Options private[Button] (
      private[Button] val base: ButtonConfig = ButtonConfig(),
      private[Button] val toneOf: Signal[ButtonTone] = Val(ButtonTone.Secondary),
      private[Button] val start: Option[Int => Signal[Node]] = None,
      private[Button] val end: Option[Int => UI] = None,
      private[Button] val isFullWidth: Boolean = false,
      private[Button] val isAlignedStart: Boolean = false,
      private[Button] val isOnColor: Boolean = false,
      private[Button] val labelClass: Option[String] = None,
      private[Button] val spokenLabel: Option[Signal[String]] = None,
      private[Button] val link: Option[Signal[String]] = None
  ) extends ButtonOptions[Options]:
    protected def withButton(change: ButtonConfig => ButtonConfig): Options = copy(base = change(base))

    def tone: LiveSetting[ButtonTone, Options] = LiveSetting(v => copy(toneOf = v))
    def primary: Options                       = tone := ButtonTone.Primary
    def secondary: Options                     = tone := ButtonTone.Secondary

    /** Without border and background, for actions of little weight. */
    def ghost: Options   = tone := ButtonTone.Ghost
    def success: Options = tone := ButtonTone.Success
    def warning: Options = tone := ButtonTone.Warning

    /** For actions that delete or cancel something. */
    def danger: Options = tone := ButtonTone.Danger

    def large: Options = size := ButtonSize.Lg

    /** An icon before the label. */
    def icon: LiveSetting[Icon, Options] = LiveSetting(v => copy(start = Some(px => v.map(Icons(_, px)))))

    /** An icon after the label. */
    def iconEnd: Setting[Icon, Options] = Setting(v => copy(end = Some(Icons(v, _))))

    /** Small content before the label in place of an icon, e.g. an avatar. */
    def leading(content: Node): Options = copy(start = Some(_ => Val(content)))

    /** Small content after the label in place of an icon, e.g. a badge. */
    def trailing(content: UI): Options = copy(end = Some(_ => content))

    def fullWidth: Options = copy(isFullWidth = true)

    /** Puts the content of a [[fullWidth]] button at its start, for items of a vertical menu. */
    def alignStart: Options = copy(isAlignedStart = true)

    /** For coloured backgrounds: a white `primary` button, a translucent one for the other tones. */
    def onColor: Options = copy(isOnColor = true)

    /** Hides the label on phones; the icon stays, and screen readers still say the label. */
    def iconOnPhone: Options = copy(labelClass = Some("mp-hide-sm"))

    /** [[iconOnPhone]] already on screens up to 1200 px, for the many buttons of a page header. */
    def iconOnCompact: Options = copy(labelClass = Some("mp-hide-lg"))

    /** What screen readers say when the label is not enough out of context, e.g. "Remove Business cards". */
    def spoken: LiveSetting[String, Options] = LiveSetting(v => copy(spokenLabel = Some(v)))

    /** Makes it a link that looks like a button. For going to a page; use `onClick` for actions. */
    def href: LiveSetting[String, Options] = LiveSetting(v => copy(link = Some(v)))
  end Options

  private val address = htmlAttr[Option[String]](
    "href",
    new Codec[Option[String], String]:
      def encode(to: Option[String]): String  = to.getOrElse(null) // null removes the attribute
      def decode(raw: String): Option[String] = Option(raw)
  )

  def apply(label: Live[String])(mods: KitMod[Options]*): HtmlElement =
    val (o, extra) = KitMod.resolve(Options(), mods)
    val c          = o.base
    val text       = label.signal
    val sizeClass  = c.size match
      case ButtonSize.Md => ""
      case size          => s"mp-btn-${size.toString.toLowerCase}"
    val iconSize = c.size match
      case ButtonSize.Xs => 13
      case ButtonSize.Sm => 14
      case ButtonSize.Md => 16
      case ButtonSize.Lg => 18
    val look = Signal.combineWithFn(o.toneOf, ButtonChrome.isOn(c)) { (tone, on) =>
      if on then "mp-btn-on"
      else if o.isOnColor then if tone == ButtonTone.Primary then "mp-btn-light" else "mp-btn-glass"
      else s"mp-btn-${tone.toString.toLowerCase}"
    }
    val start: Signal[Option[Node]] = o.start.fold(Val(None))(_(iconSize).map(Some(_)))
    val content                     = UI.fragment(
      cls := List(
        "mp-btn",
        sizeClass,
        if o.isFullWidth then "mp-btn-full" else "",
        if o.isAlignedStart then "mp-btn-start" else ""
      ).filter(_.nonEmpty),
      cls <-- look,
      ButtonChrome.wire(c),
      o.spokenLabel.orElse(o.labelClass.map(_ => text)).fold(UI.empty)(aria.label <-- _),
      child.maybe <-- (c.busy match
        case None       => start
        case Some(busy) =>
          busy.distinct.combineLatest(start).map((on, node) => if on then Some(ButtonChrome.spinner) else node)),
      span(cls := o.labelClass.getOrElse(""), child.text <-- text),
      c.count.fold(UI.empty)(ButtonChrome.count(_, "mp-count-pill")(_.toString)),
      o.end.fold(UI.empty)(_(iconSize)),
      extra
    )
    o.link match
      case Some(url) =>
        // An anchor cannot be disabled: without its address it takes neither focus nor clicks to a page.
        val off = c.disabled.getOrElse(Val(false))
        a(
          Button.address <-- url.combineLatest(off).map((to, isOff) => Option.when(!isOff)(to)),
          c.disabled.fold(UI.empty)(aria.disabled <-- _),
          content
        )
      case None => button(ButtonChrome.kind(c), content)
end Button

/** A square button with an icon only. The label is not visible, so it is required: screen readers say it, and
  * `_.tooltip` shows it.
  *
  * {{{
  * IconButton(Icon.Close, t("close"))(_.small, onClick.run(close))
  * }}}
  */
object IconButton:

  final case class Options private[IconButton] (
      private[IconButton] val base: ButtonConfig = ButtonConfig(),
      private[IconButton] val classes: List[String] = List("mp-icon-btn"),
      private[IconButton] val hasTooltip: Boolean = false
  ) extends ButtonOptions[Options]:
    protected def withButton(change: ButtonConfig => ButtonConfig): Options = copy(base = change(base))
    private def look(cls: String): Options                                  = copy(classes = classes :+ cls)

    /** For the main action of a compact form, e.g. sending a message. */
    def primary: Options = look("mp-icon-btn-primary")

    def outlined: Options = look("mp-icon-btn-outline")

    /** For an action that deletes something. */
    def danger: Options = look("mp-icon-btn-danger")

    /** Shows the label on hover and keyboard focus. */
    def tooltip: Options = copy(hasTooltip = true)
  end Options

  def apply(icon: Live[Icon], label: Live[String])(mods: KitMod[Options]*): HtmlElement =
    val (o, extra) = KitMod.resolve(Options(), mods)
    val c          = o.base
    val small      = c.size == ButtonSize.Sm || c.size == ButtonSize.Xs
    val glyph      = icon.signal.map(Icons(_, if small then 15 else 18))
    button(
      ButtonChrome.kind(c),
      cls := o.classes,
      cls := (if small then "mp-icon-btn-sm" else ""),
      cls("mp-icon-btn-on") <-- ButtonChrome.isOn(c),
      ButtonChrome.wire(c),
      aria.label <-- label.signal,
      if o.hasTooltip then dataAttr("tooltip") <-- label.signal else UI.empty,
      child <-- (c.busy match
        case None       => glyph
        case Some(busy) => busy.distinct.combineLatest(glyph).map((on, g) => if on then ButtonChrome.spinner else g)),
      c.count.fold(UI.empty)(ButtonChrome.count(_, "mp-count-badge")(n => if n > 99 then "99+" else n.toString)),
      extra
    )
end IconButton

/** Buttons joined into one bar. `label` says what they have in common, for screen readers. */
object ButtonGroup:
  def apply(label: Live[String])(buttons: UI*): HtmlElement =
    div(cls := "mp-btn-group", role := "group", aria.label <-- label.signal, buttons)

/** What [[Button]] and [[IconButton]] have in common. */
private[components] object ButtonChrome:

  /** What only a `<button>` has. */
  def kind(c: ButtonConfig): UI = UI.fragment(
    typ := (if c.isSubmit then "submit" else "button"),
    c.disabled.fold(UI.empty)(disabled <-- _)
  )

  def spinner: HtmlElement = span(cls := "mp-spinner", aria.hidden := true)

  /** Pressed, or the button of the current page. */
  def isOn(c: ButtonConfig): Signal[Boolean] =
    Signal.combineWithFn(c.pressed.getOrElse(Val(false)), c.current.getOrElse(Val(false)))(_ || _)

  def count(value: Signal[Int], className: String)(text: Int => String): UI =
    child.maybe <-- value.map(n => Option.when(n > 0)(span(cls := className, text(n))))

  /** State attributes. A busy button stops a click before any other handler, and the submit it would cause. */
  def wire(c: ButtonConfig): UI = UI.fragment(
    c.pressed.fold(UI.empty)(on => aria.pressed <-- on.map(_.toString)),
    c.expanded.fold(UI.empty)(aria.expanded <-- _),
    c.current.fold(UI.empty)(on => aria.current <-- on.map(if _ then "page" else "false")),
    c.busy.fold(UI.empty) { busy =>
      UI.fragment(
        aria.busy <-- busy,
        aria.disabled <-- busy,
        onClick.useCapture.compose(_.withCurrentValueOf(busy).collect { case (e, true) => e }) --> { e =>
          e.preventDefault()
          e.stopImmediatePropagation()
        }
      )
    }
  )
end ButtonChrome
