package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dom.KitDom
import mpbuilder.ui.kit.dsl.*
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

  def apply(form: Form)(labels: (FormField[?, ?], Live[String])*)(using i18n: AppI18n[?]): UI =
    val names = labels.map((field, label) => field.id -> label.signal).toMap
    val shown = form.refused.combineLatest(form.issues).map((refused, all) => if refused then all else Nil).distinct
    child.maybe <-- shown
      .map(_.nonEmpty)
      .distinct
      .map(Option.when(_) {
        div(
          cls  := "mp-error-summary",
          role := "alert",
          div(
            cls := "mp-error-summary-title",
            Icons(Icon.AlertTriangle, 16),
            span(child.text <-- i18n.locale.map(KitLabels.of(_).errorSummary))
          ),
          ul(
            cls := "mp-error-summary-list",
            children <-- shown.map(_.map((id, issue) => item(id, names.get(id), issue)))
          )
        )
      })

  private def item(id: String, name: Option[Signal[String]], issue: FieldIssue)(using AppI18n[?]): HtmlElement =
    li(
      button(
        typ := "button",
        cls := "mp-error-summary-link",
        onClick --> (_ => KitDom.focusNow(id)),
        name.map(n => span(cls := "mp-error-summary-name", child.text <-- n)),
        span(child.text <-- FieldIssue.text(issue))
      )
    )
end ErrorSummary
