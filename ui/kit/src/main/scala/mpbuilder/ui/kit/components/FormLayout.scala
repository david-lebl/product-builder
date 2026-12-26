package mpbuilder.ui.kit.components

import cats.effect.IO
import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{form as _, *, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.task.Run

/** The structure of a form around its fields. */
object FormLayout:

  /** A `<form>`: Enter in a field and its submit button run `submit`. The browser's own validation messages are off,
    * because the fields show theirs.
    */
  def form(submit: => IO[Any])(content: UI*): HtmlElement =
    L.form(
      cls        := "mp-form",
      noValidate := true,
      onSubmit.preventDefault --> (_ => Run.handle(submit.void)),
      content
    )

  /** Fields side by side, below each other where they do not fit. Use [[cell]] for fields of different width. */
  def row(fields: UI*): HtmlElement = div(cls := "mp-form-row", fields)

  /** A field in a [[row]] that takes `weight` times the space of the others. */
  def cell(weight: Int)(field: UI): HtmlElement =
    div(cls := "mp-form-cell", flexGrow := weight, flexBasis := s"${weight * 110}px", field)

  /** A part of a long form with a title. */
  def section(title: Live[String], note: Live[String] = "")(fields: UI*): HtmlElement =
    val text = note.signal
    sectionTag(
      cls := "mp-form-section",
      h3(cls := "mp-form-section-title", child.text <-- title.signal),
      child.maybe <-- text
        .map(_.nonEmpty)
        .distinct
        .map(Option.when(_)(p(cls := "mp-form-section-note", child.text <-- text))),
      fields
    )

  /** The buttons at the end of a form, the main one first. */
  def actions(buttons: UI*): HtmlElement = div(cls := "mp-form-actions", buttons)
end FormLayout
