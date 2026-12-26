package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import kyo.Style.*
import mpbuilder.ui.kit.theme.KitTheme.*

/** Placeholders shaped like the content they stand in for, so that the layout does not jump when the data arrives.
  *
  * The shimmer stops under `prefers-reduced-motion`.
  */
object Skeleton:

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
  def price(label: Signal[String], compact: Boolean = false): UI =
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
