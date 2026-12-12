package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.ui.kit.theme.KitTheme.*

/** Perceived-performance building blocks: the global network progress bar and skeleton placeholders shaped like the
  * content they stand in for (so the layout does not jump when the data arrives).
  *
  * Visuals live in `KitTheme` (`mp-net-bar*`, `mp-skel*`): the bar fades in only after ~150 ms (fast calls never
  * flash it), the shimmer / indeterminate sweep stop under `prefers-reduced-motion`, and the colors are theme tokens.
  */
object LoadingIndicators:

  /** Thin indeterminate bar pinned to the top of the viewport while `inFlight > 0`. */
  def networkBar(inFlight: Signal[Int], label: Signal[String]): Node =
    div(
      display.contents,
      child <-- inFlight
        .map(_ > 0)
        .combineLatest(label)
        .map({ case (busy, text) =>
          if busy then
            div(
              cls            := "mp-net-bar",
              role           := "progressbar",
              aria.busy      := true,
              aria.label     := text,
              aria.valueText := text,
              div(cls := "mp-net-bar-fill")
            )
          else emptyNode
        })
    )

  /** One shimmering placeholder block, `widthCss` wide (`"55%"`, `"120px"`) and `heightPx` tall. */
  def block(widthCss: String, heightPx: Int, extraClass: String = ""): Node =
    div(
      cls    := (if extraClass.isEmpty then "mp-skel" else s"mp-skel $extraClass"),
      width  := widthCss,
      height := s"${heightPx}px"
    )

  /** Polite live region announcing `label` to assistive tech, with the visual skeleton hidden from it. */
  def region(label: Signal[String], extraClass: String = "")(skeleton: Mod[HtmlElement]*): Node =
    div(
      cls       := (if extraClass.isEmpty then "mp-skel-region" else s"mp-skel-region $extraClass"),
      role      := "status",
      aria.live := "polite",
      aria.busy := true,
      span(visuallyHidden, child.text <-- label),
      div(cls := "mp-skel-stack", aria.hidden := true, skeleton)
    )

  /** Price headline + "excl. VAT · per piece" subline, matching the buy box / quote panel price block. */
  def priceBlock(label: Signal[String], compact: Boolean = false): Node =
    region(label, "mp-skel-price")(
      block(if compact then "45%" else "55%", if compact then 22 else 34, "mp-skel-strong"),
      block("80%", 12),
      if compact then emptyNode else block("65%", 12)
    )

  /** Short inline price (preset option / comparison card) — keeps the line height of the final amount. */
  def inlinePrice(label: Signal[String], widthPx: Int = 72, heightPx: Int = 16): Node =
    span(
      cls       := "mp-skel-inline",
      role      := "status",
      aria.live := "polite",
      aria.busy := true,
      span(visuallyHidden, child.text <-- label),
      span(cls := "mp-skel", aria.hidden := true, width := s"${widthPx}px", height := s"${heightPx}px")
    )
