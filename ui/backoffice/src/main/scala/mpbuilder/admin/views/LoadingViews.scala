package mpbuilder.admin.views

import com.raquo.laminar.api.L.{HtmlElement, Signal}
import mpbuilder.ui.kit.components.{Card, Kpi, Skeleton}
import mpbuilder.ui.kit.dsl.UI

/** Placeholders in the shape of the backoffice pages while their data loads. `label` is what screen readers say. */
private[views] object LoadingViews:

  private def rows(count: Int, heightPx: Int): UI =
    UI.fragment(List.fill(count)(Skeleton.block("100%", heightPx))*)

  /** Rows of a table or of a list of settings. */
  def list(label: Signal[String]): HtmlElement =
    Card()(Skeleton(label)(Skeleton.block("35%", 20), rows(6, 40)))

  /** A few fields and a button. */
  def form(label: Signal[String]): HtmlElement =
    Card()(Skeleton(label)(Skeleton.block("35%", 20), rows(2, 44), Skeleton.block("140px", 36)))

  /** Title, figures and the list of orders. */
  def dashboard(label: Signal[String]): HtmlElement =
    Skeleton(label)(
      Skeleton.block("40%", 28),
      Skeleton.text(1),
      Kpi.row(UI.fragment(List.fill(9)(Skeleton.block("200px", 92))*)),
      rows(5, 60)
    )

  /** Number and badges, progress, and the lines. */
  def order(label: Signal[String]): HtmlElement =
    Card()(
      Skeleton(label)(
        Skeleton.block("45%", 28),
        Skeleton.block("60%", 20),
        Skeleton.block("100%", 52),
        rows(3, 88)
      )
    )
end LoadingViews
