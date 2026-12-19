package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.{KitLabels, Locale}
import mpbuilder.ui.kit.theme.KitTheme.*

/** Responsive form layout primitives (Vaadin `FormLayout`-inspired): multi-column grids that collapse to one column on
  * mobile (`<= 640px`), titled form sections, action bars, and validation error summary boxes.
  */
object FormLayout:

  /** Responsive flex row for side-by-side fields (wraps automatically). */
  def row(children: Mod[HtmlElement]*): Node =
    div(cls := "mp-field-row", children)

  /** Responsive CSS grid (`1`, `2`, `3`, or `4` columns on desktop; collapses to `1` column on `<= 640px`). */
  def grid(columns: Int = 2)(children: Mod[HtmlElement]*): Node =
    val gridCls = columns match
      case 1 => "mp-form-grid mp-form-grid-1"
      case 3 => "mp-form-grid mp-form-grid-3"
      case 4 => "mp-form-grid mp-form-grid-4"
      case _ => "mp-form-grid"
    div(cls := gridCls, children)

  /** Spans 2 columns inside [[grid]] (collapses to 1 on mobile). */
  def span2(node: Node): Node =
    div(cls := "mp-form-span-2", node)

  /** Spans all columns inside [[grid]]. */
  def spanFull(node: Node): Node =
    div(cls := "mp-form-span-full", node)

  /** Visual section grouping related fields with an uppercase legend and optional description. */
  def section(title: Node, description: Option[Node] = None, first: Boolean = false)(
      children: Mod[HtmlElement]*
  ): Node =
    div(
      cls := (if first then "mp-form-section mp-form-section-first" else "mp-form-section"),
      div(
        stackXs,
        span(cls := "mp-form-section-title", title),
        description.map(d => span(smallText, d)).getOrElse(emptyNode)
      ),
      children
    )

  /** Action button bar aligned at the bottom of a form. */
  def actions(children: Mod[HtmlElement]*): Node =
    div(cls := "mp-form-actions", children)

  /** Reactive rose summary box listing active validation errors (renders nothing when empty). */
  def errorSummary(
      errors: Signal[List[String]],
      locale: Signal[Locale] = Val(Locale("en")),
      title: Option[Signal[String]] = None
  ): Node =
    val titleSig: Signal[String] = title.getOrElse(locale.map(l => KitLabels.of(l).fixErrorsTitle))
    div(
      display.contents,
      child <-- errors.combineWithFn(titleSig) { (errs, heading) =>
        errorSummaryStatic(errs, heading)
      }
    )

  /** Static rose summary box listing validation errors (renders nothing when empty). */
  def errorSummaryStatic(errors: Iterable[String], heading: String): Node =
    val list = errors.toList.distinct
    if list.isEmpty then emptyNode
    else
      div(
        cls  := "mp-error-summary",
        role := "alert",
        div(
          rowXs,
          Icons(Icon.AlertTriangle, 15),
          span(fontWeight := "700", heading)
        ),
        ul(cls := "mp-error-summary-list", list.map(e => li(e)))
      )
end FormLayout
