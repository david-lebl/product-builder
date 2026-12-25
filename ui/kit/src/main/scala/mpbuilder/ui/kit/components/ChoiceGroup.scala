package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.Field
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import zio.*

/** How the options of a radio or checkbox group look, set through [[ChoiceBuilder]]. */
final case class OptionLook[A](
    text: A => Text,
    description: Option[A => Text] = None,
    leading: Option[A => HtmlElement] = None,
    trailing: Option[A => Text] = None,
    disabled: A => Live[Boolean] = (_: A) => false,
    classes: String = "mp-choices"
)

/** The setters [[RadioGroup]] and [[CheckboxGroup]] share, on top of those of every form control. */
trait ChoiceBuilder[A, Self] extends FieldBuilder[Self]:

  protected def look: OptionLook[A]
  protected def withLook(look: OptionLook[A]): Self

  /** Smaller text under the option's label; nothing while blank. */
  def describe(text: A => Text): Self = withLook(look.copy(description = Some(text)))

  /** Before the label: an icon, or anything else (a logo, a colour). */
  def icon(icon: A => Icon): Self           = leading(a => Icons(icon(a), 20))
  def leading(node: A => HtmlElement): Self = withLook(look.copy(leading = Some(node)))

  /** At the end of the option (a price); nothing while blank. */
  def trailing(text: A => Text): Self = withLook(look.copy(trailing = Some(text)))

  /** Options that show but cannot be picked now. */
  def disableOption(condition: A => Live[Boolean]): Self = withLook(look.copy(disabled = condition))

  /** One option per row, in a wrapping row, or as bordered cards in `columns` (one on phones). */
  def vertical: Self            = withLook(look.copy(classes = "mp-choices"))
  def horizontal: Self          = withLook(look.copy(classes = "mp-choices mp-choices-row"))
  def cards: Self               = cards(1)
  def cards(columns: Int): Self =
    withLook(look.copy(classes = s"mp-choices mp-choices-cards mp-form-grid mp-form-grid-${columns.max(1).min(4)}"))

private[components] object ChoiceGroup:

  /** The options as labelled native inputs. An option keeps its element as long as it is offered. */
  def options[A](
      options: Signal[Seq[A]],
      look: OptionLook[A],
      settings: FieldSettings,
      inputType: String,
      name: String,
      isOn: A => Signal[Boolean],
      set: (A, Boolean) => UIO[Unit]
  ): Mod[HtmlElement] =
    val locked = settings.disabled.combineWithFn(settings.readOnly)(_ || _)
    // Shared: picking one radio changes the others, too.
    val edits = VarRef(0)
    Seq[Mod[HtmlElement]](
      cls := look.classes,
      cls := (if settings.size == FieldSize.Sm then "mp-choices-sm" else ""),
      children <-- options.map(_.distinct).split(identity) { (option, _, _) =>
        val on  = isOn(option)
        val off = locked.combineWithFn(Live.signal(look.disabled(option)))(_ || _)
        L.label(
          cls := "mp-check mp-choice",
          cls("mp-choice-on") <-- on,
          cls("mp-check-disabled") <-- off,
          input(
            Toggle(
              if inputType == "radio" then "mp-radio" else "mp-check-box",
              inputType,
              on,
              set(option, _),
              edits = edits
            ),
            nameAttr := name,
            L.disabled <-- off
          ),
          look.leading.map(node => span(cls := "mp-choice-leading", node(option))),
          div(
            cls := "mp-choice-text",
            span(cls := "mp-check-label", child.text <-- Live.signal(look.text(option))),
            look.description.map(text => line("mp-choice-description", text(option)))
          ),
          look.trailing.map(text => line("mp-choice-trailing", text(option)))
        )
      }
    )

  private def line(classes: String, text: Text): HtmlElement =
    val content = Live.signal(text)
    span(cls := classes, hidden <-- content.map(_.isBlank), child.text <-- content)

/** One choice out of a few that are all in view.
  *
  * {{{
  * RadioGroup(delivery, methods)(m => m.name).label(i18n.t("delivery")).required
  *   .cards(2).icon(iconOf).describe(_.eta).trailing(m => price(m)).ui
  * }}}
  *
  * Native radios: one tab stop, the arrow keys move the choice.
  */
final case class RadioGroup[A] private (
    private val binding: Binding[Option[A]],
    private val options: Signal[Seq[A]],
    protected val look: OptionLook[A],
    protected val settings: FieldSettings = FieldSettings()
)(using CanEqual[A, A])
    extends ChoiceBuilder[A, RadioGroup[A]]:

  protected def withSettings(settings: FieldSettings): RadioGroup[A] = copy(settings = settings)
  protected def withLook(look: OptionLook[A]): RadioGroup[A]         = copy(look = look)

  def ui(using AppI18n[?]): HtmlElement =
    FieldChrome.group(binding.id, settings, binding.issue, "radiogroup", binding.blur)(
      ChoiceGroup.options(
        options,
        look,
        settings,
        "radio",
        binding.id,
        option => binding.value.map(_.contains(option)),
        (option, _) => binding.set(Some(option))
      )
    )

object RadioGroup:

  /** A choice that starts empty (`Rule.chosen` makes it required). */
  def apply[A](field: Field[Option[A], ?], options: Live[Seq[A]])(text: A => Text)(using
      CanEqual[A, A]
  ): RadioGroup[A] = new RadioGroup(Binding.field(field), Live.signal(options), OptionLook(text))

  /** A choice that always has a value. */
  def always[A](field: Field[A, ?], options: Live[Seq[A]])(text: A => Text)(using CanEqual[A, A]): RadioGroup[A] =
    new RadioGroup(Binding.total(Binding.field(field)), Live.signal(options), OptionLook(text))

  def of[A](ref: VarRef[A], id: String, options: Live[Seq[A]])(text: A => Text)(using
      CanEqual[A, A]
  ): RadioGroup[A] = new RadioGroup(Binding.total(Binding.ref(ref, id)), Live.signal(options), OptionLook(text))

  def controlled[A](value: Signal[Option[A]], onChange: A => UIO[Unit], id: String, options: Live[Seq[A]])(
      text: A => Text
  )(using CanEqual[A, A]): RadioGroup[A] =
    new RadioGroup(
      Binding(id, value, ZIO.foreachDiscard(_)(onChange)),
      Live.signal(options),
      OptionLook(text)
    )

/** Any number of choices out of a few that are all in view. */
final case class CheckboxGroup[A] private (
    private val binding: Binding[Set[A]],
    private val options: Signal[Seq[A]],
    protected val look: OptionLook[A],
    protected val settings: FieldSettings = FieldSettings()
) extends ChoiceBuilder[A, CheckboxGroup[A]]:

  protected def withSettings(settings: FieldSettings): CheckboxGroup[A] = copy(settings = settings)
  protected def withLook(look: OptionLook[A]): CheckboxGroup[A]         = copy(look = look)

  def ui(using AppI18n[?]): HtmlElement =
    FieldChrome.group(binding.id, settings, binding.issue, "group", binding.blur)(
      ChoiceGroup.options(
        options,
        look,
        settings,
        "checkbox",
        binding.id,
        option => binding.value.map(_.contains(option)),
        (option, on) => binding.value.current.flatMap(set => binding.set(if on then set + option else set - option))
      )
    )

object CheckboxGroup:

  def apply[A](field: Field[Set[A], ?], options: Live[Seq[A]])(text: A => Text): CheckboxGroup[A] =
    new CheckboxGroup(Binding.field(field), Live.signal(options), OptionLook(text))

  def of[A](ref: VarRef[Set[A]], id: String, options: Live[Seq[A]])(text: A => Text): CheckboxGroup[A] =
    new CheckboxGroup(Binding.ref(ref, id), Live.signal(options), OptionLook(text))

  def controlled[A](value: Signal[Set[A]], onChange: Set[A] => UIO[Unit], id: String, options: Live[Seq[A]])(
      text: A => Text
  ): CheckboxGroup[A] = new CheckboxGroup(Binding(id, value, onChange), Live.signal(options), OptionLook(text))
