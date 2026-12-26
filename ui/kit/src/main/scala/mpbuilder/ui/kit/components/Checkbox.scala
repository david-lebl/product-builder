package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*

/** A box to tick, with its label beside it. The help text and the error are under the label and tick it too.
  *
  * {{{
  * Checkbox(session.sameAddress, t("same-address"))(_.help <-- t("same-address-help"))
  * Checkbox(terms, t("terms-agree"))(_.required, _.action(a(href := "/terms", t("terms"))))   // Rule.ticked
  * }}}
  */
object Checkbox:

  final case class Options private[components] (
      private[components] val field: FieldConfig = FieldConfig(),
      private[components] val partly: Signal[Boolean] = Val(false)
  ) extends FieldOptions[Options]:
    protected def withField(change: FieldConfig => FieldConfig): Options = copy(field = change(field))

    /** Shows a dash instead of an empty box: some of what it stands for is chosen ("select all"). */
    def indeterminate: LiveSetting[Boolean, Options] = LiveSetting(v => copy(partly = v))

  def apply(port: FieldPort[Boolean], label: Live[String])(mods: KitMod[Options]*)(using AppI18n[?]): HtmlElement =
    build(port, label.signal, "mp-check-box", UI.empty, mods)

  private[components] def build(
      port: FieldPort[Boolean],
      label: Signal[String],
      looks: String,
      own: UI,
      mods: Seq[KitMod[Options]]
  )(using AppI18n[?]): HtmlElement =
    val (o, extra) = KitMod.resolve(Options(), mods)
    val c          = o.field
    div(
      cls := "mp-field mp-check-field",
      cls := (if c.size == FieldSize.Sm then "mp-choices-sm" else ""),
      div(
        cls := "mp-check-row",
        L.label(
          cls := "mp-check",
          ChoiceGroup.keepFocus,
          input(
            idAttr           := port.id,
            cls              := looks,
            aria.describedBy := FieldChrome.messageId(port.id),
            ariaAttr("invalid") <-- port.issue.map(_.isDefined.toString),
            if c.labelHidden then aria.label <-- label else ariaAttr("labelledby") := FieldChrome.labelId(port.id),
            if c.required then aria.required                                       := true else UI.empty,
            disabled <-- FieldChrome.editable(c).map(!_),
            own,
            ChoiceGroup.toggle("checkbox", port.raw, port.edit, o.partly),
            onBlur --> (_ => port.blur()),
            extra
          ),
          UI.fragment(c.leading*),
          div(
            cls := "mp-check-text",
            if c.labelHidden then UI.empty
            else
              span(
                cls := "mp-check-label",
                span(idAttr := FieldChrome.labelId(port.id), child.text <-- label),
                UI.fragment(c.trailing*),
                FieldChrome.star(c)
              )
            ,
            FieldChrome.messageArea(port, c)
          )
        ),
        FieldChrome.hint(port, c)
      )
    )
  end build
end Checkbox

/** An on/off switch for a setting that applies at once. In a form with a save button, use [[Checkbox]].
  *
  * {{{ Switch(FieldPort.of("catalog-active", item.map(_.active))(admin.setActive), t("active"))() }}}
  */
object Switch:

  def apply(port: FieldPort[Boolean], label: Live[String])(mods: KitMod[Checkbox.Options]*)(using
      AppI18n[?]
  ): HtmlElement = Checkbox.build(port, label.signal, "mp-switch", role := "switch", mods)
