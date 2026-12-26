package mpbuilder.ui.kit.components

import zio.*
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.{ThemeController, ThemeMode}

/** The language and theme switches of an app. The `id`s are unique on the page. */
object Controls:

  /** `options` pairs each language with its short label. */
  def languageSwitch[L](id: String, i18n: AppI18n[L], options: Seq[(L, String)])(onSelect: L => UIO[Any])(using
      CanEqual[L, L]
  ): HtmlElement =
    given AppI18n[?] = i18n
    RadioGroup(FieldPort.of(id, i18n.language)(onSelect), label(i18n)(_.language))(options.map(_._1), options.toMap)(
      _.segmented,
      _.small,
      _.hideLabel,
      _.compact
    )

  private def themeIcon(mode: ThemeMode): Icon = mode match
    case ThemeMode.System => Icon.Monitor
    case ThemeMode.Light  => Icon.Sun
    case ThemeMode.Dark   => Icon.Moon

  private def nextMode(mode: ThemeMode): ThemeMode = mode match
    case ThemeMode.System => ThemeMode.Light
    case ThemeMode.Light  => ThemeMode.Dark
    case ThemeMode.Dark   => ThemeMode.System

  /** Icon button cycling System → Light → Dark; the glyph shows the active preference. */
  def themeToggle(theme: ThemeController, i18n: AppI18n[?], outlined: Boolean = false): HtmlElement =
    IconButton(
      theme.mode.map(themeIcon),
      theme.mode.combineLatest(i18n.locale).map((mode, locale) => KitLabels.of(locale).themeLabel(mode))
    )(
      _.tooltip,
      if outlined then _.outlined else identity,
      onClick.run(theme.mode.get.flatMap(mode => theme.set(nextMode(mode))))
    )

  /** The theme as three choices, for menus of phones. */
  def themeSwitch(id: String, theme: ThemeController)(using i18n: AppI18n[?]): HtmlElement =
    RadioGroup(FieldPort.of(id, theme.mode.signal)(theme.set), label(i18n)(_.theme))(
      Seq(ThemeMode.System, ThemeMode.Light, ThemeMode.Dark),
      {
        case ThemeMode.System => label(i18n)(_.themeSystem)
        case ThemeMode.Light  => label(i18n)(_.themeLight)
        case ThemeMode.Dark   => label(i18n)(_.themeDark)
      }
    )(_.segmented, _.hideLabel, _.compact, _.leading(mode => Icons(themeIcon(mode), 14)))

  private def label(i18n: AppI18n[?])(text: KitLabels => String): Signal[String] =
    i18n.locale.map(l => text(KitLabels.of(l)))
end Controls
