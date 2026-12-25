package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.{Field, LinkedField}
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.kit.reactive.*
import org.scalajs.dom
import zio.*

/** Single-line text input.
  *
  * {{{
  * TextField(email).label(i18n.t("checkout-email")).required.icon(Icon.Mail).clearable.autoComplete("email").ui
  * TextField.password(password).label(i18n.t("auth-password")).required.ui
  * TextField.of(state.promoCode, "promo-code").placeholder(i18n.t("promo-placeholder")).onEnter(state.applyPromo).ui
  * }}}
  */
final case class TextField private (
    private val binding: Binding[String],
    protected val settings: FieldSettings = FieldSettings(),
    private val inputType: String = "text",
    private val hint: Signal[String] = Val(""),
    private val leading: Option[Icon] = None,
    private val trailing: Option[Icon] = None,
    private val before: Option[Signal[String]] = None,
    private val after: Option[Signal[String]] = None,
    private val canClear: Boolean = false,
    private val filter: Option[InputFilter] = None,
    private val completion: Option[String] = None,
    private val maxChars: Option[Int] = None,
    private val counted: Option[Int] = None,
    private val enter: Option[() => UIO[Unit]] = None,
    private val extraMods: Seq[Mod[Input]] = Nil
) extends FieldBuilder[TextField]:

  protected def withSettings(settings: FieldSettings): TextField = copy(settings = settings)

  def placeholder(text: Text): TextField = copy(hint = Live.signal(text))

  def icon(icon: Icon): TextField    = copy(leading = Some(icon))
  def iconEnd(icon: Icon): TextField = copy(trailing = Some(icon))

  /** Text inside the box around the input (`https://`, `Kč`). */
  def prefix(text: Text): TextField = copy(before = Some(Live.signal(text)))
  def suffix(text: Text): TextField = copy(after = Some(Live.signal(text)))

  /** A button emptying the input while there is something in it. */
  def clearable: TextField = copy(canClear = true)

  def inputFilter(filter: InputFilter): TextField = copy(filter = Some(filter))

  /** The browser's autofill token (`email`, `new-password`, `off`). */
  def autoComplete(token: String): TextField = copy(completion = Some(token))

  /** Stops typing after `max` characters. */
  def maxLength(max: Int): TextField = copy(maxChars = Some(max))

  /** Shows `length / max` without enforcing it (that is the rule's job). */
  def counter(max: Int): TextField = copy(counted = Some(max))

  /** Runs on Enter instead of submitting the surrounding form. */
  def onEnter(program: => UIO[Unit]): TextField = copy(enter = Some(() => program))

  /** Anything else for the native `<input>`. */
  def mods(mods: Mod[Input]*): TextField = copy(extraMods = extraMods ++ mods)

  def ui(using i18n: AppI18n[?]): HtmlElement =
    val revealed           = VarRef(false)
    val isPassword         = inputType == "password"
    lazy val native: Input = input(
      cls := "mp-input-native",
      if isPassword then typ <-- revealed.map(if _ then "text" else "password") else typ := inputType,
      FieldChrome.control(binding.id, settings, binding.issue),
      L.placeholder <-- hint,
      L.readOnly <-- settings.readOnly,
      completion.map(L.autoComplete := _),
      maxChars.map(L.maxLength := _),
      filter.map(_.modifier),
      controlled(value <-- binding.value, onInput.mapToValue.runWith(binding.set)),
      onBlur.run(binding.blur),
      onKeyDown.filter(_.key == "Enter").run(binding.commit),
      enter.map(program => onKeyDown.filter(_.key == "Enter").preventDefault.run(program())),
      extraMods
    )
    FieldChrome.render(
      binding.id,
      settings,
      binding.issue,
      counted.map(max => binding.value.map(_.length -> max))
    )(
      leading.map(addon),
      before.map(text => span(cls := "mp-input-addon", child.text <-- text)),
      native,
      Option.when(canClear)(clearButton(native)),
      Option.when(isPassword)(revealButton(revealed)),
      after.map(text => span(cls := "mp-input-addon", child.text <-- text)),
      trailing.map(addon)
    )

  private def addon(icon: Icon): HtmlElement =
    span(cls := "mp-input-addon", Icons(icon, if settings.size == FieldSize.Sm then 14 else 16))

  private def clearButton(native: Input)(using i18n: AppI18n[?]): HtmlElement =
    button(
      typ := "button",
      cls := "mp-input-action mp-field-clear",
      aria.label <-- i18n.locale.map(KitLabels.of(_).clear),
      hidden <-- binding.value.combineWithFn(settings.disabled, settings.readOnly)(_.isEmpty || _ || _),
      onClick.run(binding.set("") *> ZIO.succeed(native.ref.focus())),
      Icons(Icon.Close, 13)
    )

  private def revealButton(revealed: VarRef[Boolean])(using i18n: AppI18n[?]): HtmlElement =
    button(
      typ := "button",
      cls := "mp-input-action",
      aria.label <-- i18n.locale.combineWithFn(revealed.signal) { (locale, shown) =>
        val labels = KitLabels.of(locale)
        if shown then labels.hidePassword else labels.showPassword
      },
      onClick.run(revealed.update(!_)),
      child <-- revealed.map(shown => Icons(if shown then Icon.EyeOff else Icon.Eye, 15))
    )

object TextField:

  def apply(field: Field[String, ?]): TextField      = new TextField(Binding.field(field))
  def linked(link: LinkedField[?]): TextField        = new TextField(Binding.linked(link)).mods(link.follow)
  def of(ref: VarRef[String], id: String): TextField = new TextField(Binding.ref(ref, id))
  def controlled(value: Signal[String], onEdit: String => UIO[Unit], id: String): TextField =
    new TextField(Binding(id, value, onEdit))

  def email(field: Field[String, ?]): TextField =
    apply(field).copy(inputType = "email", leading = Some(Icon.Mail), completion = Some("email"))

  /** With a button showing the password. Set `autoComplete("new-password")` where one is being chosen. */
  def password(field: Field[String, ?]): TextField =
    apply(field).copy(inputType = "password", leading = Some(Icon.Lock), completion = Some("current-password"))

  def phone(field: Field[String, ?]): TextField =
    apply(field).copy(
      inputType = "tel",
      leading = Some(Icon.Phone),
      completion = Some("tel"),
      filter = Some(InputFilter.Phone)
    )

  def search(ref: VarRef[String], id: String): TextField = searchBox(Binding.ref(ref, id))

  /** [[search]] over a value kept elsewhere. */
  def search(value: Signal[String], onEdit: String => UIO[Unit], id: String): TextField =
    searchBox(Binding(id, value, onEdit))

  private def searchBox(binding: Binding[String]): TextField =
    new TextField(binding, leading = Some(Icon.Search), canClear = true, completion = Some("off"))
      .mods(role := "searchbox")
