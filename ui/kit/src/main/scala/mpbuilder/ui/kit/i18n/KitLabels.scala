package mpbuilder.ui.kit.i18n

import mpbuilder.ui.kit.form.FieldIssue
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
    required: String,
    invalidEmail: String,
    invalidPhone: String,
    notANumber: String,
    notAnInteger: String,
    tooShort: Int => String,
    tooLong: Int => String,
    outOfRange: (Option[BigDecimal], Option[BigDecimal]) => String,
    invalidFormat: String,
    help: String,
    showPassword: String,
    hidePassword: String,
    increase: String,
    decrease: String,
    choose: String,
    search: String,
    clearSearch: String,
    remove: String => String
):
  /** The text of a built-in issue; the host's own issues are translated by its bundles (see `FieldIssue.text`). */
  def issue(issue: FieldIssue): String = issue match
    case FieldIssue.Required             => required
    case FieldIssue.InvalidEmail         => invalidEmail
    case FieldIssue.InvalidPhone         => invalidPhone
    case FieldIssue.NotANumber           => notANumber
    case FieldIssue.NotAnInteger         => notAnInteger
    case FieldIssue.TooShort(min)        => tooShort(min)
    case FieldIssue.TooLong(max)         => tooLong(max)
    case FieldIssue.OutOfRange(min, max) => outOfRange(min, max)
    case FieldIssue.InvalidFormat        => invalidFormat
    case FieldIssue.App(key, _)          => s"${AppI18n.MissOpen}$key${AppI18n.MissClose}"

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
    required = "This field is required",
    invalidEmail = "Enter a valid email address",
    invalidPhone = "Enter a valid phone number",
    notANumber = "Enter a number",
    notAnInteger = "Enter a whole number",
    tooShort = min => s"Enter at least $min ${if min == 1 then "character" else "characters"}",
    tooLong = max => s"Enter at most $max ${if max == 1 then "character" else "characters"}",
    outOfRange = {
      case (Some(min), Some(max)) => s"Enter a value from ${plain(min)} to ${plain(max)}"
      case (Some(min), None)      => s"Enter ${plain(min)} or more"
      case (None, Some(max))      => s"Enter ${plain(max)} or less"
      case (None, None)           => "The value is out of range"
    },
    invalidFormat = "The format is not valid",
    help = "Help",
    showPassword = "Show password",
    hidePassword = "Hide password",
    increase = "Increase",
    decrease = "Decrease",
    choose = "Choose…",
    search = "Search…",
    clearSearch = "Clear search",
    remove = name => s"Remove $name"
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
    required = "Toto pole je povinné",
    invalidEmail = "Zadejte platný e-mail",
    invalidPhone = "Zadejte platné telefonní číslo",
    notANumber = "Zadejte číslo",
    notAnInteger = "Zadejte celé číslo",
    tooShort = min => s"Zadejte alespoň $min ${czechCharacters(min)}",
    tooLong = max => s"Zadejte nejvýše $max ${czechCharacters(max)}",
    outOfRange = {
      case (Some(min), Some(max)) => s"Zadejte hodnotu od ${czech(min)} do ${czech(max)}"
      case (Some(min), None)      => s"Zadejte ${czech(min)} nebo více"
      case (None, Some(max))      => s"Zadejte ${czech(max)} nebo méně"
      case (None, None)           => "Hodnota je mimo povolený rozsah"
    },
    invalidFormat = "Neplatný formát",
    help = "Nápověda",
    showPassword = "Zobrazit heslo",
    hidePassword = "Skrýt heslo",
    increase = "Zvýšit",
    decrease = "Snížit",
    choose = "Vyberte…",
    search = "Hledat…",
    clearSearch = "Vymazat hledání",
    remove = name => s"Odebrat: $name"
  )

  def of(locale: Locale): KitLabels = if locale.code == "cs" then cs else en

  private def plain(n: BigDecimal): String = n.bigDecimal.stripTrailingZeros.toPlainString

  private def czech(n: BigDecimal): String = plain(n).replace('.', ',')

  private def czechCharacters(n: Int): String =
    if n == 1 then "znak" else if n >= 2 && n <= 4 then "znaky" else "znaků"
