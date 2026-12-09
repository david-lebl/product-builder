package mpbuilder.ui.components

import kyo.*
import kyo.UI.*
import kyo.Style.*
import mpbuilder.shared.ManufacturingSpeed
import mpbuilder.ui.theme.AppTheme.*

/** Perceived-performance building blocks: the global network progress bar and skeleton placeholders shaped like the
  * content they stand in for (so the layout does not jump when the data arrives).
  *
  * Visuals live in `AppTheme` (`mp-net-bar*`, `mp-skel*`): the bar fades in only after ~150 ms (fast calls never
  * flash it), the shimmer / indeterminate sweep stop under `prefers-reduced-motion`, and the colors are theme tokens.
  */
object LoadingIndicators:

  /** Thin indeterminate bar pinned to the top of the viewport while `inFlight > 0`. */
  def networkBar(inFlight: Signal[Int], label: Signal[String]): UI =
    inFlight.map(_ > 0).combineLatest(label).render { case (busy, text) =>
      if busy then
        div
          .cssClass("mp-net-bar")
          .role("progressbar")
          .aria("busy" -> "true", "label" -> text, "valuetext" -> text)(
            div.cssClass("mp-net-bar-fill")
          )
      else UI.empty
    }

  /** One shimmering placeholder block. */
  def block(width: Length, height: Int, extraClass: String = ""): UI =
    val cls = if extraClass.isEmpty then "mp-skel" else s"mp-skel $extraClass"
    div.cssClass(cls).style(Style.width(width).height(height.px))

  /** Polite live region announcing `label` to assistive tech, with the visual skeleton hidden from it. */
  def region(label: Signal[String], extraClass: String = "")(skeleton: UI*): UI =
    div
      .cssClass(if extraClass.isEmpty then "mp-skel-region" else s"mp-skel-region $extraClass")
      .role("status")
      .aria("live" -> "polite", "busy" -> "true")(
        span(label).style(visuallyHidden),
        div.cssClass("mp-skel-stack").aria("hidden", "true")(UI.fragment(skeleton*))
      )

  /** Price headline + "excl. VAT · per piece" subline, matching the buy box / quote panel price block. */
  def priceBlock(label: Signal[String], compact: Boolean = false): UI =
    region(label, "mp-skel-price")(
      block(if compact then 45.pct else 55.pct, if compact then 22 else 34, "mp-skel-strong"),
      block(80.pct, 12),
      if compact then UI.empty else block(65.pct, 12)
    )

  /** Short inline price (preset option / comparison card) — keeps the line height of the final amount. */
  def inlinePrice(label: Signal[String], width: Int = 72, height: Int = 16): UI =
    span
      .cssClass("mp-skel-inline")
      .role("status")
      .aria("live" -> "polite", "busy" -> "true")(
        span(label).style(visuallyHidden),
        span.cssClass("mp-skel").aria("hidden", "true").style(Style.width(width.px).height(height.px))
      )

  /** Default matrix shape before the tiers are known: a typical quantity ladder × every production speed. */
  val DefaultMatrixRows: Int = 5
  def defaultMatrixCols: Int = ManufacturingSpeed.values.length

  /** Quantity × speed price matrix placeholder reusing the real grid classes, so the table keeps its footprint. */
  def matrix(label: Signal[String], rows: Int = DefaultMatrixRows, cols: Int = defaultMatrixCols): UI =
    val r = math.max(1, rows)
    val c = math.max(1, cols)
    region(label, "mp-skel-matrix")(
      div.cssClass("mp-matrix-scroll")(
        div.cssClass("mp-matrix-grid")(
          div.cssClass("mp-matrix-header")(
            div.cssClass("mp-matrix-qty-col")(block(56.px, 12)),
            UI.fragment((1 to c).map(_ => div.cssClass("mp-matrix-speed-col")(block(64.px, 12)))*)
          ),
          UI.fragment(
            (1 to r).map { _ =>
              div.cssClass("mp-matrix-row")(
                div.cssClass("mp-matrix-qty-col")(block(64.px, 14)),
                UI.fragment(
                  (1 to c).map(_ =>
                    div.cssClass("mp-matrix-speed-col")(
                      div.cssClass("mp-skel-cell")(block(70.pct, 12), block(50.pct, 10))
                    )
                  )*
                )
              )
            }*
          )
        )
      )
    )
