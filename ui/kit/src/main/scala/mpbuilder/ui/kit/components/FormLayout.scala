package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.FieldIssue
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import zio.*

/** Arrangement of the fields of a form. */
object FormLayout:

  /** A `<form>` that runs `onSubmit` on Enter in a field and on a click on its [[Button.submit]]. */
  def form(onSubmit: => UIO[Unit])(content: Mod[HtmlElement]*): HtmlElement =
    L.form(cls := "mp-form", noValidate := true, L.onSubmit.preventDefault.run(onSubmit), content)

  /** `columns` (1–4) equal columns, a single one on phones. */
  def grid(columns: Int = 2)(content: Mod[HtmlElement]*): HtmlElement =
    div(cls := s"mp-form-grid mp-form-grid-${columns.max(1).min(4)}", content)

  /** Lets a cell of a [[grid]] take two columns, or the whole row. */
  val span2: Mod[HtmlElement]   = cls := "mp-form-span-2"
  val fullRow: Mod[HtmlElement] = cls := "mp-form-span-full"

  /** Related fields under a heading. */
  def section(title: Text, description: Option[Text] = None)(content: Mod[HtmlElement]*): HtmlElement =
    sectionTag(
      cls := "mp-form-section",
      h3(cls := "mp-form-section-title", child.text <-- Live.signal(title)),
      description.map(text => p(cls := "mp-form-section-text", child.text <-- Live.signal(text))),
      content
    )

  /** The row of buttons ending a form. */
  def actions(content: Mod[HtmlElement]*): HtmlElement = div(cls := "mp-form-actions", content)

  /** Banner with the issue of a form as a whole ([[mpbuilder.ui.kit.form.Form.issue]]); nothing without one. */
  def issue(issue: Signal[Option[FieldIssue]])(using AppI18n[?]): Mod[HtmlElement] =
    child.maybe <-- issue.distinct.map(
      _.map(current =>
        div(
          cls  := "mp-form-issue",
          role := "alert",
          Icons(Icon.AlertTriangle, 15),
          span(child.text <-- FieldIssue.text(current))
        )
      )
    )
