package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.*
import mpbuilder.ui.kit.form.Field
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import zio.*

/** A box to tick, with its label beside it.
  *
  * {{{
  * Checkbox(terms).richLabel(span(child.text <-- i18n.t("terms-agree")), termsLink).required.ui   // Rule.checked
  * Checkbox.of(state.express, "express").label(i18n.t("express")).description(i18n.t("express-hint")).ui
  * }}}
  */
final case class Checkbox private (
    private val binding: Binding[Boolean],
    private val isSwitch: Boolean,
    protected val settings: FieldSettings = FieldSettings(),
    private val partly: Signal[Boolean] = Val(false),
    private val rich: Seq[Mod[HtmlElement]] = Nil,
    private val extraMods: Seq[Mod[Input]] = Nil
) extends FieldBuilder[Checkbox]:

  protected def withSettings(settings: FieldSettings): Checkbox = copy(settings = settings)

  /** Smaller text under the label, always visible. */
  def description(text: Text): Checkbox = helper(text).keepHelperOnIssue

  /** Shows a dash instead of the tick: some of what the box stands for is chosen ("select all"). */
  def indeterminate(condition: Live[Boolean]): Checkbox = copy(partly = Live.signal(condition))

  /** A label with links or formatting in it. */
  def richLabel(content: Mod[HtmlElement]*): Checkbox = copy(rich = content)

  /** Anything else for the native `<input>`. */
  def mods(mods: Mod[Input]*): Checkbox = copy(extraMods = extraMods ++ mods)

  def ui(using AppI18n[?]): HtmlElement =
    val locked = settings.disabled.combineWithFn(settings.readOnly)(_ || _)
    div(
      cls := (if settings.size == FieldSize.Sm then "mp-field mp-check-field mp-check-field-sm"
              else "mp-field mp-check-field"),
      cls := settings.extraClass,
      div(
        cls := "mp-check-row",
        L.label(
          cls := "mp-check",
          cls("mp-check-disabled") <-- locked,
          input(
            FieldChrome.control(binding.id, settings.copy(disabled = locked), binding.issue),
            Toggle(if isSwitch then "mp-switch" else "mp-check-box", "checkbox", binding.value, binding.set, partly),
            Option.when(isSwitch)(role := "switch"),
            onBlur.run(binding.blur),
            extraMods
          ),
          Option.when(settings.label.isDefined || rich.nonEmpty)(
            div(
              cls := "mp-check-label",
              settings.label.map(text => span(child.text <-- text)),
              rich,
              FieldChrome.requiredMark(settings)
            )
          )
        ),
        settings.tooltip.map(Tooltip.help(s"${binding.id}-tooltip", _))
      ),
      FieldChrome.foot(binding.id, settings, FieldChrome.effectiveIssue(settings, binding.issue), None)
    )

object Checkbox:

  def apply(field: Field[Boolean, ?]): Checkbox      = new Checkbox(Binding.field(field), isSwitch = false)
  def of(ref: VarRef[Boolean], id: String): Checkbox = new Checkbox(Binding.ref(ref, id), isSwitch = false)
  def controlled(value: Signal[Boolean], onChange: Boolean => UIO[Unit], id: String): Checkbox =
    new Checkbox(Binding(id, value, onChange), isSwitch = false)

  private[components] def switch(binding: Binding[Boolean]): Checkbox = new Checkbox(binding, isSwitch = true)

/** A [[Checkbox]] that looks and is announced as an on/off switch, for settings that apply at once. */
object Switch:

  def apply(field: Field[Boolean, ?]): Checkbox      = Checkbox.switch(Binding.field(field))
  def of(ref: VarRef[Boolean], id: String): Checkbox = Checkbox.switch(Binding.ref(ref, id))
  def controlled(value: Signal[Boolean], onChange: Boolean => UIO[Unit], id: String): Checkbox =
    Checkbox.switch(Binding(id, value, onChange))

/** Binding of a native checkbox or radio. The browser changes it before anyone is asked, so after every edit it is set
  * back to the actual value (which may have stayed as it was).
  */
private[components] object Toggle:

  def apply(
      classes: String,
      inputType: String,
      value: Signal[Boolean],
      set: Boolean => UIO[Unit],
      partly: Signal[Boolean] = Val(false),
      edits: VarRef[Int] = VarRef(0)
  ): Mod[Input] =
    Seq[Mod[Input]](
      typ := inputType,
      cls := classes,
      inContext { element =>
        value.combineWithFn(partly, edits.signal)((on, some, _) => (on, some)) --> { (on, some) =>
          element.ref.checked = on
          element.ref.indeterminate = some && !on
        }
      },
      onChange.mapToChecked.runWith(on => set(on).ensuring(edits.update(_ + 1)))
    )
