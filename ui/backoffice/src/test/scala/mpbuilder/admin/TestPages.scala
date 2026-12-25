package mpbuilder.admin

import mpbuilder.ui.kit.form.{Field, FieldIssue}
import mpbuilder.ui.testkit.Dom
import org.scalajs.dom

/** What the backoffice specs read off forms and mounted pages. */
object TestPages:

  extension (page: Dom.Page)
    /** The label of the option a drop-down shows. */
    def selectedText(selector: String): String =
      val select = page.get(selector).asInstanceOf[dom.HTMLSelectElement]
      select.options(select.selectedIndex).text

    def focusedId: String = Option(dom.document.activeElement).fold("")(_.id)

  /** The current issues by field id, shown or not. */
  def issues(fields: Seq[Field[?, ?]]): Map[String, FieldIssue] =
    fields.flatMap(field => field.result.left.toOption.map(field.id -> _)).toMap
