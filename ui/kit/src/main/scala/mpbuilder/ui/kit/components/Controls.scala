package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import kyo.Style.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.kit.theme.{ThemeController, ThemeMode}

/** Small, reusable interactive controls shared by Storefront, Backoffice and the Calculator:
  * segmented multi-buttons, language / theme switches, avatars,
  * toasts and empty states. All styling lives in `KitTheme` (`mp-seg*`, `mp-avatar*`, ...).
  */
object Controls:

  // ── Segmented Control ──────────────────────────────────────────────────────

  /** Single-select segmented control ("multi-button"): one pill per option, the active one raised. */
  def segmented[A](
      options: Seq[(A, UI)],
      current: A,
      onSelect: A => Any < Async,
      fullWidth: Boolean = false,
      ariaLabel: String = ""
  )(using CanEqual[A, A]): UI =
    div
      .cssClass(if fullWidth then "mp-seg mp-seg-full" else "mp-seg")
      .role("group")
      .aria("label", ariaLabel)(
        options.map { case (value, content) =>
          val active = value == current
          button
            .cssClass(if active then "mp-seg-btn mp-seg-btn-active" else "mp-seg-btn")
            .aria("pressed", active.toString)
            .onClick(onSelect(value))(content)
        }*
      )

  /** Language switch bound to the i18n language signal; `options` pairs each language with its short label. */
  def languageSwitch[L](i18n: AppI18n[L], options: Seq[(L, String)], onSelect: L => Any < Async)(using
      CanEqual[L, L]
  ): UI =
    i18n.language.combineLatest(i18n.locale).render { case (lang, locale) =>
      segmented[L](
        options.map((l, label) => l -> span(label)),
        lang,
        onSelect,
        ariaLabel = KitLabels.of(locale).language
      )
    }

  // ── Theme Toggle ───────────────────────────────────────────────────────────

  private def themeIcon(mode: ThemeMode): Icon = mode match
    case ThemeMode.System => Icon.Monitor
    case ThemeMode.Light  => Icon.Sun
    case ThemeMode.Dark   => Icon.Moon

  private def nextMode(mode: ThemeMode): ThemeMode = mode match
    case ThemeMode.System => ThemeMode.Light
    case ThemeMode.Light  => ThemeMode.Dark
    case ThemeMode.Dark   => ThemeMode.System

  /** Icon button cycling System → Light → Dark; the glyph shows the active preference. */
  def themeToggle(theme: ThemeController, i18n: AppI18n[?], outlined: Boolean = false): UI =
    theme.mode.combineLatest(i18n.locale).render { case (mode, locale) =>
      val label  = KitLabels.of(locale).themeLabel(mode)
      val toggle = IconButton(themeIcon(mode), label).tooltip.onClick(theme.set(nextMode(mode)))
      (if outlined then toggle.outlined else toggle).ui
    }

  /** Full-width three-way theme selector (used inside mobile menus). */
  def themeSegmented(theme: ThemeController, i18n: AppI18n[?]): UI =
    theme.mode.combineLatest(i18n.locale).render { case (mode, locale) =>
      val labels = KitLabels.of(locale)
      segmented[ThemeMode](
        Seq(
          ThemeMode.System -> UI.fragment(Icons(Icon.Monitor, 14), span(labels.themeSystem)),
          ThemeMode.Light  -> UI.fragment(Icons(Icon.Sun, 14), span(labels.themeLight)),
          ThemeMode.Dark   -> UI.fragment(Icons(Icon.Moon, 14), span(labels.themeDark))
        ),
        mode,
        m => theme.set(m),
        fullWidth = true,
        ariaLabel = labels.theme
      )
    }

  // ── Avatar ─────────────────────────────────────────────────────────

  /** Up-to-two-letter initials from a display name ("Jana Nováková" → "JN"). */
  def initials(name: String): String =
    val parts = name.trim.split("\\s+").toList.filter(_.nonEmpty)
    parts match
      case Nil           => "?"
      case single :: Nil => single.take(2).toUpperCase
      case first :: rest => s"${first.head}${rest.last.head}".toUpperCase

  def avatar(name: String, size: String = "md"): UI =
    val sizeCls = size match
      case "sm" => " mp-avatar-sm"
      case "lg" => " mp-avatar-lg"
      case _    => ""
    span(initials(name)).cssClass(s"mp-avatar$sizeCls").aria("hidden", "true")

  // ── Toast & Empty State ────────────────────────────────────────────────────

  /** Bottom-right toast with a success glyph and dismiss button. */
  def toast(message: String, onDismiss: => Any < Async, dismissLabel: String = "Dismiss"): UI =
    div
      .cssClass("mp-toast")
      .role("status")
      .aria("live", "polite")
      .style(Style.row.align(Alignment.center).gap(10.px))(
        span.style(Style.color(Color.hex("#34D399").getOrElse(Color.green)).row.align(Alignment.center))(
          Icons(Icon.CheckCircle, 18)
        ),
        span(message).style(Style.flexGrow(1.0).minWidth(0.px)),
        IconButton(Icon.Close, dismissLabel).small.layout("mp-toast-close").onClick(onDismiss).ui
      )

  /** Centered dashed empty state with a soft brand glyph. */
  def emptyState(icon: Icon, title: UI, description: UI, action: UI = UI.empty): UI =
    div.cssClass("mp-empty")(
      div.cssClass("mp-empty-icon")(Icons(icon, 24)),
      h3(title).style(Style.margin(4.px, 0.px, 0.px, 0.px).fontSize(17.px).fontWeight(FontWeight.w700)),
      p(description).style(
        Style
          .margin(0.px)
          .fontSize(14.px)
          .maxWidth(420.px)
          .lineHeight(1.55)
          .color(mpbuilder.ui.kit.theme.KitTheme.Palette.inkMuted)
      ),
      action
    )
