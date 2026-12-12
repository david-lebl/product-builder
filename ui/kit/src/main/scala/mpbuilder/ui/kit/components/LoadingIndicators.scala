package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.ui.kit.theme.KitTheme.*

/** Perceived-performance building blocks: the global network progress bar and skeleton placeholders shaped like the
  * content they stand in for (so the layout does not jump when the data arrives).
  *
  * Visuals live in `KitTheme` (`mp-net-bar*`, `mp-skel*`): the bar fades in only after ~150 ms (fast calls never
  * flash it), the shimmer / indeterminate sweep stop under `prefers-reduced-motion`, and the colors are theme tokens.
  */
object LoadingIndicators:

  /** Thin indeterminate bar pinned to the top of the viewport while `inFlight > 0`. */
  def networkBar(inFlight: Signal[Int], label: Signal[String]): UI =
    inFlight.map(_ > 0).combineLatest(label).render { case (busy, text) =>
      if busy then
        div(
          cls            := "mp-net-bar",
          role           := "progressbar",
          aria.busy      := true,
          aria.label     := text,
          aria.valueText := text,
          div(cls := "mp-net-bar-fill")
        )
      else UI.empty
    }

  /** One shimmering placeholder block. */
  def block(widthCss: String, heightPx: Int, extraClass: String = ""): UI =
    div(
      cls    := (if extraClass.isEmpty then "mp-skel" else s"mp-skel $extraClass"),
      width  := widthCss,
      height := s"${heightPx}px"
    )

  /** Polite live region announcing `label` to assistive tech, with the visual skeleton hidden from it. */
  def region(label: Signal[String], extraClass: String = "")(skeleton: UI*): UI =
    div(
      cls       := (if extraClass.isEmpty then "mp-skel-region" else s"mp-skel-region $extraClass"),
      role      := "status",
      aria.live := "polite",
      aria.busy := true,
      span(cls := "mp-visually-hidden", label),
      div(cls  := "mp-skel-stack", aria.hidden := true, UI.fragment(skeleton*))
    )

  /** Price headline + "excl. VAT · per piece" subline, matching the buy box / quote panel price block. */
  def priceBlock(label: Signal[String], compact: Boolean = false): UI =
    region(label, "mp-skel-price")(
      block(if compact then "45%" else "55%", if compact then 22 else 34, "mp-skel-strong"),
      block("80%", 12),
      if compact then UI.empty else block("65%", 12)
    )

  /** Short inline price (preset option / comparison card) — keeps the line height of the final amount. */
  def inlinePrice(label: Signal[String], width: Int = 72, height: Int = 16): UI =
    span(
      cls       := "mp-skel-inline",
      role      := "status",
      aria.live := "polite",
      aria.busy := true,
      span(cls := "mp-visually-hidden", label),
      span(cls := "mp-skel", aria.hidden := true, L.width := s"${width}px", L.height := s"${height}px")
    )
