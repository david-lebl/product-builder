package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import kyo.mpkit.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.SignalOps.prompt

/** What a button is for. A page or dialog has at most one `Primary` button. */
enum ButtonTone derives CanEqual:
  case Primary, Secondary, Ghost, Success, Warning, Danger

/** `Md` for forms and dialogs, `Sm` for toolbars and tables, `Xs` inside table headers and pagers, `Lg` for the main
  * action of a page.
  */
enum ButtonSize derives CanEqual:
  case Xs, Sm, Md, Lg

/** The options [[Button]] and [[IconButton]] share. Set them through [[ButtonBuilder]]. */
final case class ButtonOptions(
    label: Prop[String],
    action: Option[Any < Async] = None,
    size: ButtonSize = ButtonSize.Md,
    disabled: Prop[Boolean] = false,
    count: Prop[Int] = 0,
    pressed: Option[Prop[Boolean]] = None,
    expanded: Option[Prop[Boolean]] = None,
    opensMenu: Boolean = false,
    current: Prop[Boolean] = false,
    id: Option[String] = None,
    layoutClass: String = "",
    data: Seq[(String, String)] = Seq.empty
)

/** Chained setters of the options all buttons share. Every setter returns a changed copy. */
trait ButtonBuilder[Self]:
  protected def withOptions(change: ButtonOptions => ButtonOptions): Self

  /** Runs on click, Enter and Space. It must not wait for the network: start such work with `Loaders`. */
  def onClick(action: => Any < Async): Self = withOptions(_.copy(action = Some(Sync.defer(action))))

  def disabled(value: Prop[Boolean]): Self = withOptions(_.copy(disabled = value))

  /** A number next to the label, e.g. of items in the cart. Zero shows nothing. */
  def count(value: Prop[Int]): Self = withOptions(_.copy(count = value))

  /** Makes it an on/off button that looks switched on while `value` is true. */
  def pressed(value: Prop[Boolean]): Self = withOptions(_.copy(pressed = Some(value)))

  /** For a button that opens something: tells screen readers whether it is open. */
  def expanded(value: Prop[Boolean]): Self = withOptions(_.copy(expanded = Some(value)))

  /** For a button that opens a menu: the arrow keys open it too. */
  private[components] def opensMenu: Self = withOptions(_.copy(opensMenu = true))

  /** For navigation: marks the button of the page that is shown now. */
  def current(value: Prop[Boolean]): Self = withOptions(_.copy(current = value))

  def size(value: ButtonSize): Self = withOptions(_.copy(size = value))
  def extraSmall: Self              = size(ButtonSize.Xs)
  def small: Self                   = size(ButtonSize.Sm)

  def id(value: String): Self = withOptions(_.copy(id = Some(value)))

  /** A class of the page for the button's PLACE only (margin, order, visibility). Its look belongs to the kit. */
  def layout(cssClass: String): Self = withOptions(_.copy(layoutClass = cssClass))

  /** A `data-` attribute. */
  def data(name: String, value: String): Self = withOptions(o => o.copy(data = o.data :+ (name -> value)))
end ButtonBuilder

/** A button with a text label.
  *
  * {{{
  * Button(t("save")).primary.submit.busy(form.busy).ui           // submits the form around it
  * Button(t("add")).icon(Icon.Plus).small.onClick(openForm).ui
  * Button(t("delete")).danger.onClick(dialog.open(..)).ui
  * }}}
  *
  * Only a `submit` button submits the form around it.
  */
final case class Button private (
    options: ButtonOptions,
    tone: ButtonTone,
    start: Option[Icon],
    end: Option[Icon],
    isSubmit: Boolean,
    isFullWidth: Boolean,
    isAlignedStart: Boolean,
    isOnColor: Boolean,
    labelClass: Option[String],
    isBusy: Prop[Boolean],
    spokenLabel: Option[Prop[String]],
    link: Option[String]
) extends ButtonBuilder[Button]:

  protected def withOptions(change: ButtonOptions => ButtonOptions): Button = copy(options = change(options))

  def tone(value: ButtonTone): Button = copy(tone = value)
  def primary: Button                 = tone(ButtonTone.Primary)
  def secondary: Button               = tone(ButtonTone.Secondary)

  /** Without border and background, for actions of little weight. */
  def ghost: Button   = tone(ButtonTone.Ghost)
  def success: Button = tone(ButtonTone.Success)
  def warning: Button = tone(ButtonTone.Warning)

  /** For actions that delete or cancel something. */
  def danger: Button = tone(ButtonTone.Danger)

  def large: Button = size(ButtonSize.Lg)

  /** An icon before the label. */
  def icon(value: Icon): Button = copy(start = Some(value))

  /** An icon after the label. */
  def iconEnd(value: Icon): Button = copy(end = Some(value))

  /** Submits the form around it. The form's action belongs to `FormLayout.form`, not to `onClick`. */
  def submit: Button = copy(isSubmit = true)

  def fullWidth: Button = copy(isFullWidth = true)

  /** Puts the content of a [[fullWidth]] button at its start, for items of a vertical menu. */
  def alignStart: Button = copy(isAlignedStart = true)

  /** For coloured backgrounds: a white `primary` button, a translucent one for the other tones. */
  def onColor: Button = copy(isOnColor = true)

  /** Hides the label on phones; the icon stays, and screen readers still say the label. */
  def iconOnPhone: Button = copy(labelClass = Some("mp-hide-sm"))

  /** [[iconOnPhone]] already on screens up to 1200 px, for the many buttons of a page header. */
  def iconOnCompact: Button = copy(labelClass = Some("mp-hide-lg"))

  /** Shows a spinner and ignores clicks while `value` is true. The button keeps the keyboard focus, which a disabled one
    * would lose.
    */
  def busy(value: Prop[Boolean]): Button = copy(isBusy = value)

  /** What screen readers say when the label is not enough out of context, e.g. "Remove Business cards". */
  def spoken(label: Prop[String]): Button = copy(spokenLabel = Some(label))

  /** Makes it a link that looks like a button. For going to a page; use [[onClick]] for actions. */
  def href(url: String): Button = copy(link = Some(url))

  def ui: UI =
    ButtonChrome.region(options, isBusy, spokenLabel.getOrElse(if labelClass.isDefined then options.label else "")) {
      s =>
        val classes =
          List(
            "mp-btn",
            if s.pressed.contains(true) || s.current then "mp-btn-on"
            else if isOnColor then if tone == ButtonTone.Primary then "mp-btn-light" else "mp-btn-glass"
            else s"mp-btn-${tone.toString.toLowerCase}",
            options.size match
              case ButtonSize.Md => ""
              case size          => s"mp-btn-${size.toString.toLowerCase}"
            ,
            if isFullWidth then "mp-btn-full" else "",
            if isAlignedStart then "mp-btn-start" else "",
            options.layoutClass
          ).filter(_.nonEmpty).mkString(" ")
        val iconSize = options.size match
          case ButtonSize.Xs => 13
          case ButtonSize.Sm => 14
          case ButtonSize.Md => 16
          case ButtonSize.Lg => 18
        val content = UI.fragment(
          if s.busy then span.cssClass("mp-spinner").aria("hidden", "true")
          else start.fold(UI.empty)(Icons(_, iconSize)),
          labelClass.fold(span(s.label))(span(s.label).cssClass(_)),
          if s.count > 0 then span(s.count.toString).cssClass("mp-count-pill") else UI.empty,
          end.fold(UI.empty)(Icons(_, iconSize))
        )
        link match
          case Some(url) if !s.blocked =>
            ButtonChrome.wire(a.href(UI.Href.Path(url)), options, s).cssClass(classes)(content)
          case _ =>
            val plain = if isSubmit && !s.blocked then button else button.notSubmit
            ButtonChrome.wire(plain.disabled(s.disabled), options, s).cssClass(classes)(content)
    }
end Button

object Button:
  def apply(label: Prop[String]): Button =
    new Button(
      ButtonOptions(label),
      ButtonTone.Secondary,
      start = None,
      end = None,
      isSubmit = false,
      isFullWidth = false,
      isAlignedStart = false,
      isOnColor = false,
      labelClass = None,
      isBusy = false,
      spokenLabel = None,
      link = None
    )

/** A square button with an icon only. The label is not visible, so it is required: screen readers say it, and
  * [[tooltip]] shows it.
  *
  * {{{
  * IconButton(Icon.Close, t("close")).small.onClick(close).ui
  * IconButton.avatar(user.name, user.name).tooltip.onClick(openAccount).ui
  * }}}
  */
final case class IconButton private (
    content: Int => UI,
    options: ButtonOptions,
    isPrimary: Boolean,
    isOutlined: Boolean,
    isDanger: Boolean,
    isSubmit: Boolean,
    hasTooltip: Boolean
) extends ButtonBuilder[IconButton]:

  protected def withOptions(change: ButtonOptions => ButtonOptions): IconButton = copy(options = change(options))

  /** For the main action of a compact form, e.g. sending a message. */
  def primary: IconButton = copy(isPrimary = true)

  def outlined: IconButton = copy(isOutlined = true)

  /** For an action that deletes something. */
  def danger: IconButton = copy(isDanger = true)

  /** Submits the form around it, see [[Button.submit]]. */
  def submit: IconButton = copy(isSubmit = true)

  /** Shows the label on hover and keyboard focus. */
  def tooltip: IconButton = copy(hasTooltip = true)

  def ui: UI =
    ButtonChrome.region(options, busy = false, spoken = options.label) { s =>
      val small   = options.size == ButtonSize.Sm || options.size == ButtonSize.Xs
      val classes = List(
        "mp-icon-btn",
        if isPrimary then "mp-icon-btn-primary" else "",
        if isOutlined then "mp-icon-btn-outline" else "",
        if isDanger then "mp-icon-btn-danger" else "",
        if small then "mp-icon-btn-sm" else "",
        if s.pressed.contains(true) || s.current then "mp-icon-btn-on" else "",
        options.layoutClass
      ).filter(_.nonEmpty).mkString(" ")
      val plain = if isSubmit then button else button.notSubmit
      val base  = ButtonChrome.wire(plain.disabled(s.disabled), options, s).cssClass(classes)
      (if hasTooltip then base.data("tooltip", s.label) else base) (
        content(if small then 15 else 18),
        if s.count > 0 then span(if s.count > 99 then "99+" else s.count.toString).cssClass("mp-count-badge")
        else UI.empty
      )
    }
end IconButton

object IconButton:
  def apply(icon: Icon, label: Prop[String]): IconButton = of(Icons(icon, _), label)

  /** Shows the initials of `name` in place of an icon, e.g. for the account of the signed-in person. */
  def avatar(name: String, label: Prop[String]): IconButton = of(_ => Avatar(name, AvatarSize.Sm), label)

  private def of(content: Int => UI, label: Prop[String]): IconButton =
    new IconButton(
      content,
      ButtonOptions(label),
      isPrimary = false,
      isOutlined = false,
      isDanger = false,
      isSubmit = false,
      hasTooltip = false
    )

/** Buttons joined into one bar. `label` says what they have in common, for screen readers. */
object ButtonGroup:
  def apply(label: Prop[String])(buttons: UI*): UI =
    label.asSignal.render(l => div.cssClass("mp-btn-group").role("group").aria("label", l)(UI.fragment(buttons*)))

/** What [[Button]] and [[IconButton]] have in common. */
private[components] object ButtonChrome:

  /** Everything a button's look and attributes depend on, as plain values. */
  final case class State(
      label: String,
      spoken: String,
      disabled: Boolean,
      busy: Boolean,
      count: Int,
      pressed: Option[Boolean],
      expanded: Option[Boolean],
      current: Boolean
  ):
    def blocked: Boolean = disabled || busy
  object State:
    given CanEqual[State, State] = CanEqual.derived

  /** The button in one region: kyo-ui has no reactive attributes. */
  def region(o: ButtonOptions, busy: Prop[Boolean], spoken: Prop[String])(build: State => UI): UI =
    def optional(p: Option[Prop[Boolean]]): Signal[Option[Boolean]] =
      p.fold(Signal.initConst(Option.empty[Boolean]))(_.asSignal.map(Some(_)))
    o.label.asSignal
      .combineLatest(spoken.asSignal)
      .combineLatest(o.disabled.asSignal)
      .combineLatest(busy.asSignal)
      .combineLatest(o.count.asSignal)
      .combineLatest(optional(o.pressed))
      .combineLatest(optional(o.expanded))
      .combineLatest(o.current.asSignal)
      .map { case (((((((label, spoken), disabled), busy), count), pressed), expanded), current) =>
        State(label, spoken, disabled, busy, count, pressed, expanded, current)
      }
      .prompt
      .render(build)

  /** Attributes and the click handler. */
  def wire[E <: Ast.Interactive { type Self = E }](element: E, o: ButtonOptions, s: State): E =
    val steps: Seq[Option[E => E]] = Seq(
      o.id.map(v => _.id(v)),
      Option.when(s.spoken.nonEmpty)(_.aria("label", s.spoken)),
      Option.when(s.busy)(_.aria("busy", "true").aria("disabled", "true")),
      s.pressed.map(v => _.aria("pressed", v.toString)),
      Option.when(o.opensMenu)(_.aria("haspopup", "menu")),
      s.expanded.map(v => _.aria("expanded", v.toString)),
      Option.when(s.current)(_.aria("current", "page")),
      o.action.filter(_ => !s.blocked).map(run => _.onClick(run))
    )
    val wired = steps.flatten.foldLeft(element)((e, step) => step(e))
    o.data.foldLeft(wired) { case (e, (name, value)) => e.data(name, value) }
end ButtonChrome
