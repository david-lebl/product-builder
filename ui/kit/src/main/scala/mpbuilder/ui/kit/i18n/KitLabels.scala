package mpbuilder.ui.kit.i18n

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
    fullView: String,
    clearField: String,
    showPassword: String,
    hidePassword: String,
    increase: String,
    decrease: String,
    required: String,
    invalidEmail: String,
    invalidNumber: String,
    minValue: String => String,
    maxValue: String => String,
    rangeValue: (String, String) => String,
    minLength: Int => String,
    maxLength: Int => String,
    fixErrorsTitle: String,
    helpInfo: String,
    selectPlaceholder: String,
    removeItem: String,
    loading: String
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
    fullView = "⤢ Full View",
    clearField = "Clear field",
    showPassword = "Show password",
    hidePassword = "Hide password",
    increase = "Increase",
    decrease = "Decrease",
    required = "This field is required",
    invalidEmail = "Enter a valid email address",
    invalidNumber = "Enter a valid number",
    minValue = v => s"Must be at least $v",
    maxValue = v => s"Must be at most $v",
    rangeValue = (a, b) => s"Must be between $a and $b",
    minLength = n => s"Must be at least $n characters",
    maxLength = n => s"Must be at most $n characters",
    fixErrorsTitle = "Please fix the highlighted fields:",
    helpInfo = "More information",
    selectPlaceholder = "Select...",
    removeItem = "Remove",
    loading = "Loading..."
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
    fullView = "⤢ Celá stránka",
    clearField = "Vymazat pole",
    showPassword = "Zobrazit heslo",
    hidePassword = "Skrýt heslo",
    increase = "Zvýšit",
    decrease = "Snížit",
    required = "Toto pole je povinné",
    invalidEmail = "Zadejte platnou e-mailovou adresu",
    invalidNumber = "Zadejte platné číslo",
    minValue = v => s"Hodnota musí být alespoň $v",
    maxValue = v => s"Hodnota smí být nejvýše $v",
    rangeValue = (a, b) => s"Hodnota musí být mezi $a a $b",
    minLength = n => s"Alespoň $n znaků",
    maxLength = n => s"Nejvýše $n znaků",
    fixErrorsTitle = "Opravte prosím zvýrazněná pole:",
    helpInfo = "Více informací",
    selectPlaceholder = "Vyberte...",
    removeItem = "Odebrat",
    loading = "Načítání..."
  )

  def of(locale: Locale): KitLabels = if locale.code == "cs" then cs else en
