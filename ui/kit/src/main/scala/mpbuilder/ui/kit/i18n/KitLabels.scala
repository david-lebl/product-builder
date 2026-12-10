package mpbuilder.ui.kit.i18n

import kyo.Locale
import mpbuilder.ui.kit.theme.ThemeMode

/** Built-in copy of the kit components (data table chrome, language / theme switches), one pack per locale.
  *
  * Kit components render these strings inside attributes (`placeholder`, `aria-label`) of already reactive views, where
  * a Fluent `Signal` per string would not fit, so the kit ships plain label packs selected by [[Locale]] code instead
  * of Fluent keys. Hosts need no kit bundle; an unknown locale falls back to English.
  */
final case class KitLabels(
    language: String,
    theme: String,
    themeSystem: String,
    themeLight: String,
    themeDark: String,
    themeSystemLong: String,
    themeLightLong: String,
    themeDarkLong: String,
    filterGroup: String => String,
    filterAdd: String,
    noOptions: String,
    clear: String,
    done: String,
    clearFilters: String,
    showing: (Int, Int, Int) => String,
    perPage: String,
    prev: String,
    next: String,
    resizePanes: String,
    back: String,
    close: String,
    detail: String,
    fullView: String
):
  def themeLabel(mode: ThemeMode): String = mode match
    case ThemeMode.System => themeSystemLong
    case ThemeMode.Light  => themeLightLong
    case ThemeMode.Dark   => themeDarkLong

object KitLabels:

  val en: KitLabels = KitLabels(
    language = "Language",
    theme = "Theme",
    themeSystem = "System",
    themeLight = "Light",
    themeDark = "Dark",
    themeSystemLong = "Theme: match system",
    themeLightLong = "Theme: light",
    themeDarkLong = "Theme: dark",
    filterGroup = group => s"Filter ${group.toLowerCase}...",
    filterAdd = "Add...",
    noOptions = "No matching options",
    clear = "Clear",
    done = "Done",
    clearFilters = "Clear filters",
    showing = (from, to, total) => s"Showing $from–$to of $total",
    perPage = "Per page:",
    prev = "← Prev",
    next = "Next →",
    resizePanes = "Resize master and detail panes",
    back = "Back",
    close = "Close",
    detail = "Detail",
    fullView = "⤢ Full View"
  )

  val cs: KitLabels = KitLabels(
    language = "Jazyk",
    theme = "Motiv",
    themeSystem = "Systém",
    themeLight = "Světlý",
    themeDark = "Tmavý",
    themeSystemLong = "Motiv: podle systému",
    themeLightLong = "Motiv: světlý",
    themeDarkLong = "Motiv: tmavý",
    filterGroup = group => s"Filtrovat ${group.toLowerCase}...",
    filterAdd = "Přidat...",
    noOptions = "Žádné možnosti",
    clear = "Vymazat",
    done = "Hotovo",
    clearFilters = "Zrušit filtry",
    showing = (from, to, total) => s"Zobrazeno $from–$to z $total",
    perPage = "Na stránku:",
    prev = "← Předchozí",
    next = "Další →",
    resizePanes = "Změnit šířku panelů",
    back = "Zpět",
    close = "Zavřít",
    detail = "Detail",
    fullView = "⤢ Celá stránka"
  )

  def of(locale: Locale): KitLabels = if locale.code == "cs" then cs else en
