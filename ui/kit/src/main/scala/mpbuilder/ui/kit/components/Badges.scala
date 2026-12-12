package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.ui.kit.theme.KitTheme.Palette
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Tone-colored pill badges and alert banners. */
object Badges:

  enum BadgeTone:
    case Brand, Emerald, Amber, Rose, Neutral

  def badge(text: String, tone: BadgeTone = BadgeTone.Neutral): UI =
    val (bgColor, fgColor, bdColor) = tone match
      case BadgeTone.Brand   => (brandSoft, brand, brandBorder)
      case BadgeTone.Emerald => (emeraldSoft, emeraldInk, emeraldBorder)
      case BadgeTone.Amber   => (amberSoft, amberInk, amberBorder)
      case BadgeTone.Rose    => (roseSoft, roseInk, roseBorder)
      case BadgeTone.Neutral => (surfaceAlt, inkSecondary, Palette.borderDefault)
    span(
      display         := "inline-flex",
      alignItems      := "center",
      padding         := "3px 9px",
      borderRadius    := "999px",
      backgroundColor := bgColor,
      color           := fgColor,
      border          := s"1px solid ${bdColor}",
      fontSize        := "12px",
      fontWeight      := "600",
      lineHeight      := "1.2",
      text
    )

  def reactiveBadge(text: Signal[String], tone: BadgeTone = BadgeTone.Neutral): UI =
    val (bgColor, fgColor, bdColor) = tone match
      case BadgeTone.Brand   => (brandSoft, brand, brandBorder)
      case BadgeTone.Emerald => (emeraldSoft, emeraldInk, emeraldBorder)
      case BadgeTone.Amber   => (amberSoft, amberInk, amberBorder)
      case BadgeTone.Rose    => (roseSoft, roseInk, roseBorder)
      case BadgeTone.Neutral => (surfaceAlt, inkSecondary, Palette.borderDefault)
    span(
      display         := "inline-flex",
      alignItems      := "center",
      padding         := "3px 9px",
      borderRadius    := "999px",
      backgroundColor := bgColor,
      color           := fgColor,
      border          := s"1px solid ${bdColor}",
      fontSize        := "12px",
      fontWeight      := "600",
      lineHeight      := "1.2",
      text
    )

  def alertBanner(tone: BadgeTone, title: UI, lines: List[String]): UI =
    val (bgColor, fgColor, bdColor) = tone match
      case BadgeTone.Rose    => (roseSoft, roseInk, roseBorder)
      case BadgeTone.Amber   => (amberSoft, amberInk, amberBorder)
      case BadgeTone.Emerald => (emeraldSoft, emeraldInk, emeraldBorder)
      case _                 => (brandSoft, brandDark, brandBorder)
    div(
      flexDirection.column,
      gap             := "6px",
      padding         := "12px 14px",
      borderRadius    := "12px",
      backgroundColor := bgColor,
      color           := fgColor,
      border          := s"1px solid ${bdColor}",
      fontSize        := "13px",
      div(fontWeight := "700", title),
      UI.fragment(lines.map(msg => div(lineHeight := "1.4", s"• $msg"))*)
    )
