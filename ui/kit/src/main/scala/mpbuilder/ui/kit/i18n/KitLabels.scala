package mpbuilder.ui.kit.i18n

import java.time.LocalDate
import kyo.Locale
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
    pages: String,
    breadcrumbs: String,
    back: String,
    close: String,
    detail: String,
    fullView: String,
    clearField: String => String,
    help: String,
    showPassword: String,
    hidePassword: String,
    increase: String => String,
    decrease: String => String,
    choose: String,
    clearSearch: String,
    comboSearch: String,
    comboNoResults: String,
    comboKeys: String,
    comboCount: (Int, Int) => String,
    errorSummary: String,
    issue: FieldIssue => String
):
  def themeLabel(mode: ThemeMode): String = mode match
    case ThemeMode.System => themeSystemLong
    case ThemeMode.Light  => themeLightLong
    case ThemeMode.Dark   => themeDarkLong

object KitLabels:

  /** Czech numbers use a decimal comma. */
  private def czech(n: BigDecimal): String = n.toString.replace('.', ',')

  private val months = "Jan Feb Mar Apr May Jun Jul Aug Sep Oct Nov Dec".split(' ')

  /** "31 Dec 2026", clear in both British and American English. */
  private def englishDate(d: LocalDate): String = s"${d.getDayOfMonth} ${months(d.getMonthValue - 1)} ${d.getYear}"
  private def czechDate(d: LocalDate): String   = s"${d.getDayOfMonth}. ${d.getMonthValue}. ${d.getYear}"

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
    resizePanes = "Resize the list and the detail",
    pages = "Pages",
    breadcrumbs = "You are here",
    back = "Back",
    close = "Close",
    detail = "Detail",
    fullView = "Full View",
    clearField = label => s"Clear: $label",
    help = "Help",
    showPassword = "Show password",
    hidePassword = "Hide password",
    increase = label => s"Increase: $label",
    decrease = label => s"Decrease: $label",
    choose = "Choose…",
    clearSearch = "Clear search",
    comboSearch = "Search…",
    comboNoResults = "Nothing matches your search.",
    comboKeys = "↑↓ navigate · Enter select · Esc close",
    comboCount = (shown, total) => s"$shown of $total",
    errorSummary = "Please correct these fields",
    issue = {
      case FieldIssue.Required                         => "This field is required"
      case FieldIssue.InvalidEmail                     => "Enter an e-mail address, e.g. jan@example.com"
      case FieldIssue.InvalidPhone                     => "Enter a phone number, e.g. +420 601 234 567"
      case FieldIssue.NotANumber                       => "Enter a number"
      case FieldIssue.NotAWholeNumber                  => "Enter a whole number"
      case FieldIssue.InvalidDate                      => "Enter a date"
      case FieldIssue.TooEarly(min)                    => s"Choose ${englishDate(min)} or later"
      case FieldIssue.TooLate(max)                     => s"Choose ${englishDate(max)} or earlier"
      case FieldIssue.TooShort(min)                    => s"Enter at least $min characters"
      case FieldIssue.TooLong(max)                     => s"Enter at most $max characters"
      case FieldIssue.OutOfRange(Some(min), Some(max)) => s"Enter a number from $min to $max"
      case FieldIssue.OutOfRange(Some(min), None)      => s"Enter $min or more"
      case FieldIssue.OutOfRange(None, Some(max))      => s"Enter $max or less"
      case FieldIssue.OutOfRange(None, None)           => "Enter a different number"
      case FieldIssue.App(key, _)                      => key
      case FieldIssue.Message(text)                    => text
    }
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
    pages = "Stránky",
    breadcrumbs = "Zde se nacházíte",
    back = "Zpět",
    close = "Zavřít",
    detail = "Detail",
    fullView = "Celá stránka",
    clearField = label => s"Vymazat: $label",
    help = "Nápověda",
    showPassword = "Zobrazit heslo",
    hidePassword = "Skrýt heslo",
    increase = label => s"Zvýšit: $label",
    decrease = label => s"Snížit: $label",
    choose = "Vyberte…",
    clearSearch = "Vymazat hledání",
    comboSearch = "Hledat…",
    comboNoResults = "Hledání nic neodpovídá.",
    comboKeys = "↑↓ pohyb · Enter výběr · Esc zavřít",
    comboCount = (shown, total) => s"$shown z $total",
    errorSummary = "Opravte prosím tato pole",
    issue = {
      case FieldIssue.Required                         => "Toto pole je povinné"
      case FieldIssue.InvalidEmail                     => "Zadejte e-mailovou adresu, např. jan@example.com"
      case FieldIssue.InvalidPhone                     => "Zadejte telefonní číslo, např. +420 601 234 567"
      case FieldIssue.NotANumber                       => "Zadejte číslo"
      case FieldIssue.NotAWholeNumber                  => "Zadejte celé číslo"
      case FieldIssue.InvalidDate                      => "Zadejte datum"
      case FieldIssue.TooEarly(min)                    => s"Zvolte ${czechDate(min)} nebo později"
      case FieldIssue.TooLate(max)                     => s"Zvolte ${czechDate(max)} nebo dříve"
      case FieldIssue.TooShort(min)                    => s"Minimální počet znaků: $min"
      case FieldIssue.TooLong(max)                     => s"Maximální počet znaků: $max"
      case FieldIssue.OutOfRange(Some(min), Some(max)) => s"Zadejte číslo od ${czech(min)} do ${czech(max)}"
      case FieldIssue.OutOfRange(Some(min), None)      => s"Zadejte číslo ${czech(min)} nebo vyšší"
      case FieldIssue.OutOfRange(None, Some(max))      => s"Zadejte číslo ${czech(max)} nebo nižší"
      case FieldIssue.OutOfRange(None, None)           => "Zadejte jiné číslo"
      case FieldIssue.App(key, _)                      => key
      case FieldIssue.Message(text)                    => text
    }
  )

  def of(locale: Locale): KitLabels = if locale.code == "cs" then cs else en
