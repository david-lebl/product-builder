package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*

private[components] enum ChoiceLook derives CanEqual:
  case List, Row, Pills, Segmented
  case Cards(columns: Int)

/** The values of the options [[RadioGroup]] and [[CheckboxGroup]] share; [[ChoiceOptions]] sets them. */
final case class ChoiceConfig[A] private[components] (
    private[components] val look: ChoiceLook = ChoiceLook.List,
    private[components] val describe: Option[A => Live[String]] = None,
    private[components] val leading: A => UI = (_: A) => UI.empty,
    private[components] val trailing: A => UI = (_: A) => UI.empty,
    private[components] val isDisabled: A => Live[Boolean] = (_: A) => false,
    private[components] val hideText: Boolean = false
)

/** How a group of choices looks, and what each choice shows besides its name. */
trait ChoiceOptions[A, Self] extends FieldOptions[Self]:
  protected def withChoice(change: ChoiceConfig[A] => ChoiceConfig[A]): Self

  /** Beside each other in a row, wrapping. */
  def horizontal: Self = withChoice(_.copy(look = ChoiceLook.Row))

  /** Bordered cards, at most `columns` in a row and fewer where they do not fit. */
  def cards(columns: Int): Self = withChoice(_.copy(look = ChoiceLook.Cards(columns)))

  /** Rounded buttons: short names, many of them. */
  def pills: Self = withChoice(_.copy(look = ChoiceLook.Pills))

  /** A second line under the name; best with [[cards]] or the plain list. */
  def describe(text: A => Live[String]): Self = withChoice(_.copy(describe = Some(text)))

  /** Content before the name, e.g. an icon. */
  def leading(content: A => UI): Self = withChoice(_.copy(leading = content))

  /** Content at the end, e.g. a price. */
  def trailing(content: A => UI): Self = withChoice(_.copy(trailing = content))

  /** Choices that cannot be made now. */
  def optionDisabled(condition: A => Live[Boolean]): Self = withChoice(_.copy(isDisabled = condition))

  /** Shows only the [[leading]] icon; the name stays for screen readers. */
  def hideText: Self = withChoice(_.copy(hideText = true))
end ChoiceOptions

/** What the groups of native radios and checkboxes share. `None` is the choice "nothing". */
private[components] object ChoiceGroup:

  private var groups = 0

  def apply[A](
      port: FieldPort[?],
      label: Signal[String],
      c: FieldConfig,
      choice: ChoiceConfig[A],
      inputType: String
  )(
      values: Signal[Seq[Option[A]]],
      text: Option[A] => Live[String],
      isOn: Option[A] => Signal[Boolean],
      pick: (Option[A], Boolean) => Unit,
      extra: UI
  )(using AppI18n[?]): HtmlElement =
    groups += 1
    val isRadio   = inputType == "radio"
    val inputName = s"${port.id}-$groups" // the same field may be on the page twice, e.g. in a phone menu
    val locked    = FieldChrome.editable(c).map(!_)
    val edits     = VarRef(0)

    def item(value: Option[A]): HtmlElement =
      val off = locked.combineLatest(value.fold[Live[Boolean]](false)(choice.isDisabled).signal).map(_ || _).distinct
      L.label(
        cls := "mp-check mp-choice",
        cls("mp-check-off") <-- off,
        keepFocus,
        input(
          cls      := (if isRadio then "mp-radio" else "mp-check-box"),
          nameAttr := inputName,
          disabled <-- off,
          toggle(inputType, isOn(value), pick(value, _), edits = edits),
          extra
        ),
        value.fold(UI.empty)(choice.leading),
        div(
          cls := (if choice.hideText then "mp-visually-hidden" else "mp-check-text"),
          span(cls := "mp-check-label", child.text <-- text(value).signal),
          value.zip(choice.describe).fold(UI.empty) { (a, describe) =>
            span(cls := "mp-choice-note", child.text <-- describe(a).signal)
          }
        ),
        value.fold(UI.empty)(choice.trailing)
      )

    val look = choice.look match
      case ChoiceLook.List           => "mp-choices"
      case ChoiceLook.Row            => "mp-choices mp-choices-row"
      case ChoiceLook.Pills          => "mp-choices-pills"
      case ChoiceLook.Segmented      => "mp-choices-seg"
      case ChoiceLook.Cards(columns) => "mp-choices-cards"
    FieldChrome
      .groupShell(port, label, c, if isRadio then "radiogroup" else "group") {
        div(
          cls := look,
          cls := (if c.size == FieldSize.Sm then "mp-choices-sm" else ""),
          choice.look match
            case ChoiceLook.Cards(columns) => styleAttr := s"--columns:${columns.max(1)}"
            case _                         => UI.empty
          ,
          children <-- values.split(identity)((value, _, _) => item(value))
        )
      }
  end apply

  /** Pressing the mouse on a label would first take the focus from its input, which looks like leaving the field. */
  val keepFocus: UI = onMouseDown.preventDefault --> Observer.empty

  /** Binds a native radio or checkbox. The browser changes it (and the other radios of the group) before anyone is
    * asked, so after every edit it is set back to the actual value, which may have stayed as it was. Radios of a group
    * share `edits`.
    */
  def toggle(
      inputType: String,
      on: Signal[Boolean],
      change: Boolean => Unit,
      partly: Signal[Boolean] = Val(false),
      edits: VarRef[Int] = VarRef(0)
  ): UI = UI.fragment(
    typ := inputType,
    inContext { el =>
      val input = el.ref.asInstanceOf[org.scalajs.dom.HTMLInputElement]
      Signal.combineWithFn(on, partly, edits.signal)((on, some, _) => (on, some)) --> { (on, some) =>
        input.checked = on
        input.indeterminate = some && !on
      }
    },
    onChange.mapToChecked --> { on =>
      change(on)
      edits.updateNow(_ + 1)
    }
  )
end ChoiceGroup
