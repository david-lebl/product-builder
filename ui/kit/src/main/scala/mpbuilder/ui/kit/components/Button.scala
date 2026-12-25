package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Button as _, *}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.kit.reactive.*
import zio.*

/** Push button.
  *
  * {{{
  * Button(i18n.t("cart-checkout"), state.checkout).primary.icon(Icon.ArrowRight).loading(state.busy).ui
  * Button.submit(i18n.t("auth-sign-in")).primary.loading(form.busy).fullWidth.ui   // inside FormLayout.form
  * Button.icon(Icon.Trash, i18n.t("remove"), state.remove(id)).small.ui
  * }}}
  */
final case class Button private (
    private val text: Option[Signal[String]],
    private val click: Option[() => UIO[Unit]],
    private val variant: Button.Variant = Button.Variant.Secondary,
    private val scale: FieldSize = FieldSize.Md,
    private val leading: Option[Icon] = None,
    private val trailing: Option[Icon] = None,
    private val name: Option[Signal[String]] = None,
    private val busy: Signal[Boolean] = Val(false),
    private val off: Signal[Boolean] = Val(false),
    private val number: Signal[Int] = Val(0),
    private val tip: Option[Signal[String]] = None,
    private val stretched: Boolean = false,
    private val extraMods: Seq[Mod[HtmlElement]] = Nil
):
  import Button.Variant

  def variant(variant: Variant): Button = copy(variant = variant)
  def primary: Button                   = variant(Variant.Primary)
  def secondary: Button                 = variant(Variant.Secondary)
  def ghost: Button                     = variant(Variant.Ghost)
  def danger: Button                    = variant(Variant.Danger)
  def success: Button                   = variant(Variant.Success)

  def size(size: FieldSize): Button = copy(scale = size)
  def small: Button                 = size(FieldSize.Sm)
  def large: Button                 = size(FieldSize.Lg)
  def fullWidth: Button             = copy(stretched = true)

  def icon(icon: Icon): Button    = copy(leading = Some(icon))
  def iconEnd(icon: Icon): Button = copy(trailing = Some(icon))

  /** Shows a spinner and ignores clicks. */
  def loading(condition: Live[Boolean]): Button = copy(busy = Live.signal(condition))

  def disabled(condition: Live[Boolean] = true): Button = copy(off = Live.signal(condition))

  /** A count bubble (cart items, pending approvals); nothing at 0. */
  def count(count: Live[Int]): Button = copy(number = Live.signal(count))

  /** Shown on hover and focus and read as the button's description; nothing while blank. */
  def tooltip(text: Text): Button = copy(tip = Some(Live.signal(text)))

  /** The accessible name where it has to say more than the visible text. */
  def ariaLabel(text: Text): Button = copy(name = Some(Live.signal(text)))

  /** Anything else for the native `<button>`. */
  def mods(mods: Mod[HtmlElement]*): Button = copy(extraMods = extraMods ++ mods)

  def ui: HtmlElement =
    val iconSize = if scale == FieldSize.Sm then 14 else if text.isEmpty then 18 else 16
    button(
      typ := (if click.isDefined then "button" else "submit"),
      cls := classes,
      name.map(aria.label <-- _),
      L.disabled <-- busy.combineWithFn(off)(_ || _),
      attr("aria-busy") <-- busy.map(_.toString),
      tip.map(content => Seq[Mod[HtmlElement]](dataAttr("tooltip") <-- content, attr("aria-description") <-- content)),
      click.map(program => onClick.run(program())),
      child.maybe <-- busy.distinct.map(
        if _ then Some(span(cls := "mp-btn-spinner", aria.hidden := true)) else leading.map(Icons(_, iconSize))
      ),
      text.map(content => span(child.text <-- content)),
      trailing.map(Icons(_, iconSize)),
      child.maybe <-- number.distinct.map(n =>
        Option.when(n > 0)(span(cls := (if text.isEmpty then "mp-count-badge" else "mp-count-pill"), countText(n)))
      ),
      extraMods
    )

  private def countText(n: Int): String = if n > 99 then "99+" else n.toString

  private def classes: String =
    val look =
      if text.isEmpty then
        List("mp-icon-btn") ++
          (variant match
            case Variant.Ghost     => None
            case Variant.Secondary => Some("mp-icon-btn-outline")
            case other             => Some(s"mp-icon-btn-${other.toString.toLowerCase}")) ++
          Option.when(scale == FieldSize.Sm)("mp-icon-btn-sm")
      else List("mp-btn", s"mp-btn-${variant.toString.toLowerCase}", s"mp-btn${scale.cssSuffix}")
    (look ++ Option.when(stretched)("mp-btn-full")).distinct.mkString(" ")

object Button:

  enum Variant derives CanEqual:
    case Primary, Secondary, Ghost, Danger, Success

  def apply(text: Text, onClick: => UIO[Unit]): Button = new Button(Some(Live.signal(text)), Some(() => onClick))

  /** Submits the surrounding form ([[FormLayout.form]]). */
  def submit(text: Text): Button = new Button(Some(Live.signal(text)), None)

  /** A square button showing only an icon, named `ariaLabel`. Borderless unless a variant is set. */
  def icon(icon: Icon, ariaLabel: Text, onClick: => UIO[Unit]): Button =
    new Button(None, Some(() => onClick), Variant.Ghost, leading = Some(icon), name = Some(Live.signal(ariaLabel)))

  /** The × of a dialog, drawer or panel, named "Close" in the current language. */
  def close(onClick: => UIO[Unit])(using i18n: AppI18n[?]): Button =
    icon(Icon.Close, i18n.locale.map(KitLabels.of(_).close), onClick)

/** Buttons joined into one strip. */
object ButtonGroup:

  def apply(ariaLabel: Text)(buttons: Button*): HtmlElement =
    div(cls := "mp-btn-group", role := "group", aria.label <-- Live.signal(ariaLabel), buttons.map(_.ui))
