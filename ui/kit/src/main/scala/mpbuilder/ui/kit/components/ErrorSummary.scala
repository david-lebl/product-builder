package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import kyo.mpkit.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.SignalOps.{mapDistinct, prompt}
import mpbuilder.ui.kit.dom.KitDom
import mpbuilder.ui.kit.form.{FieldIssue, Form, FormField}
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}

/** What to correct in a long form, where the invalid field may be out of sight. Shows after a refused submit and lists
  * the fields until all are correct; a click moves to the field.
  *
  * {{{
  * ErrorSummary(form)(name -> t("name"), email -> t("email"))
  * }}}
  */
object ErrorSummary:

  def apply(form: Form)(labels: (FormField[?, ?], Prop[String])*)(using i18n: AppI18n[?]): UI =
    val names = labels.map((field, label) => field.id -> label.asSignal).toMap
    form.refused
      .combineLatest(form.issues)
      .mapDistinct((refused, issues) => if refused then issues else Seq.empty)
      .prompt
      .render { issues =>
        if issues.isEmpty then UI.empty
        else
          div
            .cssClass("mp-error-summary")
            .role("alert")(
              div.cssClass("mp-error-summary-title")(
                Icons(Icon.AlertTriangle, 16),
                span(i18n.locale.map(l => KitLabels.of(l).errorSummary))
              ),
              ul.cssClass("mp-error-summary-list")(UI.fragment(issues.map(item(names))*))
            )
      }

  private def item(names: Map[String, Signal[String]])(id: String, issue: FieldIssue)(using AppI18n[?]): UI =
    li(
      button.notSubmit
        .cssClass("mp-error-summary-link")
        .onClick(KitDom.focus(id))(
          names.get(id).fold(UI.empty)(name => span(name).cssClass("mp-error-summary-name")),
          span(FieldIssue.text(issue))
        )
    )
end ErrorSummary
