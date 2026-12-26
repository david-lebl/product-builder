package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import kyo.mpkit.*
import mpbuilder.ui.kit.dom.KitDom
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.AppI18n

/** A yes/no value: a tick box, or as [[Switch]] an on/off switch. Use the switch for settings that apply at once and the
  * tick box in forms.
  *
  * {{{
  * Checkbox(session.sameAddress, t("same-address")).ui
  * Checkbox(session.terms, t("terms")).required.ui          // with Rule.accepted
  * Checkbox(lamination, "Lamination").card(sideSelector)    // a card that opens when ticked
  * }}}
  */
final case class Checkbox private[components] (port: FieldPort[Boolean], options: FieldOptions, isSwitch: Boolean)
    extends FieldBuilder[Checkbox]:

  protected def withOptions(change: FieldOptions => FieldOptions): Checkbox = copy(options = change(options))

  def ui(using AppI18n[?]): UI =
    div.cssClass("mp-field")(row, FieldChrome.foot(port, options, reserveLine = options.required && !options.compact))

  /** A card that is highlighted and shows `details` while the box is ticked. The help text stands under the label. */
  def card(details: => UI)(using AppI18n[?]): UI =
    div.cssClass("mp-check-card")(
      row,
      FieldChrome.foot(port, options, reserveLine = false),
      UI.when(port.raw)(div.cssClass("mp-check-card-body")(details))
    )

  private def row(using AppI18n[?]): UI =
    val small = if options.size == FieldSize.Sm then " mp-check-sm" else ""
    div.cssClass("mp-check-row")(
      label
        .forId(port.id)
        .cssClass(s"mp-check$small")(
          FieldChrome.control(port, options) { s =>
            // The property too: a rendered attribute does not change a box the user has clicked.
            val box = checkbox
              .checked(s.value)
              .domProp("checked", if s.value then "true" else "")
              .disabled(s.disabled || s.readOnly)
              .onChange(on => KitDom.whileChecking(port.id)(port.edit(on))(port.raw.current.map(Seq(_))))
              .onBlur(port.blur)
            val wired =
              FieldChrome.wire(box, port, options, s).cssClass(if isSwitch then "mp-switch" else "mp-check-box")
            if isSwitch then wired.role("switch") else wired
          },
          if options.labelHidden then UI.empty else span.cssClass("mp-check-label")(FieldChrome.labelText(options))
        ),
      FieldChrome.hint(port, options),
      UI.fragment(options.trailing*)
    )
end Checkbox

object Checkbox:
  def apply(port: FieldPort[Boolean], label: Prop[String]): Checkbox =
    new Checkbox(port, FieldOptions(label), isSwitch = false)

/** An on/off [[Checkbox]] that looks like a switch. */
object Switch:
  def apply(port: FieldPort[Boolean], label: Prop[String]): Checkbox =
    new Checkbox(port, FieldOptions(label), isSwitch = true)
