package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import kyo.Style.*
import mpbuilder.ui.kit.theme.KitTheme.Palette
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

object QrCodeVisual:

  /** Crisp deterministic QR-style vector visual of `payload` (e.g. an SPD 1.0 bank transfer string), rendered with typed
    * `kyo.Svg`. Decorative: it is not a scannable QR code.
    */
  def apply(payload: String, sizePx: Int = 152): UI =
    val modules = 21
    val cell    = sizePx.toDouble / modules
    val bytes   = payload.getBytes("UTF-8")

    def isFinder(r: Int, c: Int): Boolean =
      def inBox(r0: Int, c0: Int): Boolean =
        val dr = r - r0
        val dc = c - c0
        dr >= 0 && dr < 7 && dc >= 0 && dc < 7
      inBox(0, 0) || inBox(0, modules - 7) || inBox(modules - 7, 0)

    def finderDark(r: Int, c: Int): Boolean =
      val lr = if r >= modules - 7 then r - (modules - 7) else r
      val lc = if c >= modules - 7 then c - (modules - 7) else c
      lr == 0 || lr == 6 || lc == 0 || lc == 6 || (lr >= 2 && lr <= 4 && lc >= 2 && lc <= 4)

    val rects = for
      r <- 0 until modules
      c <- 0 until modules
      dark =
        if isFinder(r, c) then finderDark(r, c)
        else if r == 7 || c == 7 then false
        else
          val idx = (r * modules + c)
          val b   = if bytes.nonEmpty then bytes(idx % bytes.length) & 0xff else 0
          val mix = ((b * 31 + r * 17 + c * 13) ^ (idx * 7)) & 0xff
          (mix % 3) != 0
      if dark
    yield Svg.rect
      .x(c * cell)
      .y(r * cell)
      .width(cell + 0.3)
      .height(cell + 0.3)
      .fill(Svg.Paint.Color(Color.hex("#0F172A").getOrElse(Color.black)))

    div.style(
      Style
        .padding(10.px)
        .bg(Color.white)
        .border(1.px, Palette.border)
        .rounded(12.px)
        .display(Display.inlineFlex)
    )(
      Svg.svg
        .width(sizePx)
        .height(sizePx)
        .viewBox(Svg.ViewBox(0, 0, sizePx, sizePx))(
          (Svg.rect.x(0).y(0).width(sizePx).height(sizePx).fill(Svg.Paint.Color(Color.white)) +: rects)*
        )
    )
