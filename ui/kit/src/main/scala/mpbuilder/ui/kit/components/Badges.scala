package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import kyo.Style.*
import mpbuilder.ui.kit.theme.KitTheme.Palette
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Tone-colored pill badges. */
object Badges:

  enum BadgeTone:
    case Brand, Emerald, Amber, Rose, Neutral

  def badge(text: String, tone: BadgeTone = BadgeTone.Neutral): UI =
    val (bgColor, fgColor, bdColor) = tone match
      case BadgeTone.Brand   => (brandSoft, brand, brandBorder)
      case BadgeTone.Emerald => (emeraldSoft, emeraldInk, emeraldBorder)
      case BadgeTone.Amber   => (amberSoft, amberInk, amberBorder)
      case BadgeTone.Rose    => (roseSoft, roseInk, roseBorder)
      case BadgeTone.Neutral => (surfaceAlt, inkSecondary, Palette.border)
    span(text).style(
      Style
        .display(Display.inlineFlex)
        .align(Alignment.center)
        .padding(3.px, 9.px)
        .rounded(999.px)
        .bg(bgColor)
        .color(fgColor)
        .border(1.px, bdColor)
        .fontSize(12.px)
        .fontWeight(FontWeight.w600)
        .lineHeight(1.2)
    )

  def reactiveBadge(text: Signal[String], tone: BadgeTone = BadgeTone.Neutral): UI =
    val (bgColor, fgColor, bdColor) = tone match
      case BadgeTone.Brand   => (brandSoft, brand, brandBorder)
      case BadgeTone.Emerald => (emeraldSoft, emeraldInk, emeraldBorder)
      case BadgeTone.Amber   => (amberSoft, amberInk, amberBorder)
      case BadgeTone.Rose    => (roseSoft, roseInk, roseBorder)
      case BadgeTone.Neutral => (surfaceAlt, inkSecondary, Palette.border)
    span(text).style(
      Style
        .display(Display.inlineFlex)
        .align(Alignment.center)
        .padding(3.px, 9.px)
        .rounded(999.px)
        .bg(bgColor)
        .color(fgColor)
        .border(1.px, bdColor)
        .fontSize(12.px)
        .fontWeight(FontWeight.w600)
        .lineHeight(1.2)
    )
