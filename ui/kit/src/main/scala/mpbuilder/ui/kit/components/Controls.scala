package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import kyo.Style.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.kit.theme.{ThemeController, ThemeMode}

/** Small, reusable interactive controls shared by Storefront, Backoffice and the Calculator:
  * language / theme switches, avatars and empty states. All styling lives in `KitTheme` (`mp-avatar*`, ...).
  */
object Controls:

  /** Language switch bound to the i18n language signal; `options` pairs each language with its short label. `id` must be
    * unique on the page: a header and a phone menu may each have a switch.
    */
  def languageSwitch[L](
      i18n: AppI18n[L],
      options: Seq[(L, String)],
      onSelect: L => Any < Async,
      id: String = "mp-language"
  )(using CanEqual[L, L]): UI =
    ChoiceGroup
      .of(FieldPort.of[L](id, i18n.language, l => onSelect(l).unit), i18n.locale.map(l => KitLabels.of(l).language))(
        options.map(ChoiceItem(_, _))
      )
      .segmented
      .small
      .hideLabel
      .ui(using i18n)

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
    def label(text: KitLabels => String) = i18n.locale.map(l => text(KitLabels.of(l)))
    ChoiceGroup
      .of(FieldPort.of[ThemeMode]("mp-theme", theme.mode, theme.set), label(_.theme))(
        Seq(
          ChoiceItem(ThemeMode.System, label(_.themeSystem)).icon(Icon.Monitor),
          ChoiceItem(ThemeMode.Light, label(_.themeLight)).icon(Icon.Sun),
          ChoiceItem(ThemeMode.Dark, label(_.themeDark)).icon(Icon.Moon)
        )
      )
      .segmented
      .fullWidth
      .hideLabel
      .ui(using i18n)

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

  // ── Empty State ────────────────────────────────────────────────────────────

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
