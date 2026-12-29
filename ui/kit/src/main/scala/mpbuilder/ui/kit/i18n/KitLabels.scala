package mpbuilder.ui.kit.i18n

import java.time.LocalDate

import mpbuilder.ui.kit.components.StepState
import mpbuilder.ui.kit.form.{Dates, FieldIssue}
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
    clearField: String => String,
    noItems: String,
    pagination: String,
    page: Int => String,
    openCalendar: String => String,
    calendar: String => String,
    previousMonth: String,
    nextMonth: String,
    today: String,
    dateFormat: String,
    from: String,
    to: String,
    dropFiles: String,
    dropFile: String,
    chooseFiles: String,
    fileTypes: String => String,
    refusedFiles: String => String,
    oneFileOnly: String,
    breadcrumbs: String,
    stepState: StepState => String,
    help: String,
    showPassword: String,
    hidePassword: String,
    increase: String => String,
    decrease: String => String,
    choose: String,
    shownOf: (Int, Int) => String,
    comboHint: String,
    errorSummary: String,
    issue: FieldIssue => String,
    percent: Int => String,
    copy: String,
    copied: String,
    copyFailed: String,
    retry: String,
    editField: String => String,
    notSet: String,
    colorCode: String => String,
    openColorPicker: String => String,
    swatches: String,
    recentColors: String
):
  def themeLabel(mode: ThemeMode): String = mode match
    case ThemeMode.System => themeSystemLong
    case ThemeMode.Light  => themeLightLong
    case ThemeMode.Dark   => themeDarkLong

object KitLabels:

  /** Czech numbers use a decimal comma. */
  private def czech(n: BigDecimal): String = n.toString.replace('.', ',')

  private def dateRange(min: Option[LocalDate], max: Option[LocalDate], locale: Locale): String =
    val (from, to) = (min.map(Dates.format(_, locale)), max.map(Dates.format(_, locale)))
    val isCzech    = locale.code == "cs"
    (from, to) match
      case (Some(a), Some(b)) => if isCzech then s"Zadejte datum od $a do $b" else s"Enter a date from $a to $b"
      case (Some(a), None)    => if isCzech then s"Zadejte datum $a nebo pozdější" else s"Enter $a or a later date"
      case (None, Some(b))    => if isCzech then s"Zadejte datum $b nebo dřívější" else s"Enter $b or an earlier date"
      case (None, None)       => if isCzech then "Zadejte jiné datum" else "Enter a different date"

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
    clearField = label => s"Clear: $label",
    noItems = "Nothing to show",
    pagination = "Pages",
    page = number => s"Page $number",
    openCalendar = label => s"Open calendar: $label",
    calendar = label => s"Calendar: $label",
    previousMonth = "Previous month",
    nextMonth = "Next month",
    today = "Today",
    dateFormat = "DD/MM/YYYY",
    from = "From",
    to = "To",
    dropFiles = "Drop files here",
    dropFile = "Drop a file here",
    chooseFiles = "or click to browse",
    fileTypes = types => s"Accepted: $types",
    refusedFiles = names => s"This type of file is not accepted: $names",
    oneFileOnly = "Only one file can be added here",
    breadcrumbs = "Breadcrumbs",
    stepState = {
      case StepState.Done     => "done"
      case StepState.Current  => "current step"
      case StepState.Upcoming => "not started"
      case StepState.Waiting  => "on hold"
      case StepState.Failed   => "failed"
    },
    help = "Help",
    showPassword = "Show password",
    hidePassword = "Hide password",
    increase = label => s"Increase: $label",
    decrease = label => s"Decrease: $label",
    choose = "Choose…",
    shownOf = (shown, total) => s"$shown of $total",
    comboHint = "↑ ↓ move · Enter choose · Esc close",
    errorSummary = "Please correct these fields",
    issue = {
      case FieldIssue.Required                         => "This field is required"
      case FieldIssue.InvalidEmail                     => "Enter an e-mail address, e.g. jan@example.com"
      case FieldIssue.InvalidPhone                     => "Enter a phone number, e.g. +420 601 234 567"
      case FieldIssue.NotANumber                       => "Enter a number"
      case FieldIssue.NotAWholeNumber                  => "Enter a whole number"
      case FieldIssue.TooShort(min)                    => s"Enter at least $min characters"
      case FieldIssue.TooLong(max)                     => s"Enter at most $max characters"
      case FieldIssue.OutOfRange(Some(min), Some(max)) => s"Enter a number from $min to $max"
      case FieldIssue.OutOfRange(Some(min), None)      => s"Enter $min or more"
      case FieldIssue.OutOfRange(None, Some(max))      => s"Enter $max or less"
      case FieldIssue.OutOfRange(None, None)           => "Enter a different number"
      case FieldIssue.InvalidDate                      => "Enter a date, e.g. 24/12/2026"
      case FieldIssue.DateOutOfRange(min, max)         => dateRange(min, max, Locale("en"))
      case FieldIssue.DateNotAvailable                 => "This day is not available"
      case FieldIssue.EndBeforeStart                   => "The end must not be before the start"
      case FieldIssue.InvalidColor                     => "Enter a colour code, e.g. #1A2B3C"
      case FieldIssue.App(key, _)                      => key
      case FieldIssue.Message(text)                    => text
    },
    percent = n => s"$n%",
    copy = "Copy",
    copied = "Copied",
    copyFailed = "Could not copy",
    retry = "Try again",
    editField = label => s"Edit: $label",
    notSet = "Not set",
    colorCode = label => s"Colour code: $label",
    openColorPicker = label => s"Choose a colour: $label",
    swatches = "Colours",
    recentColors = "Recent"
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
    clearField = label => s"Vymazat: $label",
    noItems = "Není co zobrazit",
    pagination = "Stránky",
    page = number => s"Stránka $number",
    openCalendar = label => s"Otevřít kalendář: $label",
    calendar = label => s"Kalendář: $label",
    previousMonth = "Předchozí měsíc",
    nextMonth = "Další měsíc",
    today = "Dnes",
    dateFormat = "DD. MM. RRRR",
    from = "Od",
    to = "Do",
    dropFiles = "Přetáhněte soubory sem",
    dropFile = "Přetáhněte soubor sem",
    chooseFiles = "nebo klikněte a vyberte",
    fileTypes = types => s"Povolené typy: $types",
    refusedFiles = names => s"Tento typ souboru nelze přidat: $names",
    oneFileOnly = "Sem lze přidat jen jeden soubor",
    breadcrumbs = "Drobečková navigace",
    stepState = {
      case StepState.Done     => "hotovo"
      case StepState.Current  => "aktuální krok"
      case StepState.Upcoming => "ještě nezačalo"
      case StepState.Waiting  => "pozastaveno"
      case StepState.Failed   => "selhalo"
    },
    help = "Nápověda",
    showPassword = "Zobrazit heslo",
    hidePassword = "Skrýt heslo",
    increase = label => s"Zvýšit: $label",
    decrease = label => s"Snížit: $label",
    choose = "Vyberte…",
    shownOf = (shown, total) => s"$shown z $total",
    comboHint = "↑ ↓ pohyb · Enter vybrat · Esc zavřít",
    errorSummary = "Opravte prosím tato pole",
    issue = {
      case FieldIssue.Required                         => "Toto pole je povinné"
      case FieldIssue.InvalidEmail                     => "Zadejte e-mailovou adresu, např. jan@example.com"
      case FieldIssue.InvalidPhone                     => "Zadejte telefonní číslo, např. +420 601 234 567"
      case FieldIssue.NotANumber                       => "Zadejte číslo"
      case FieldIssue.NotAWholeNumber                  => "Zadejte celé číslo"
      case FieldIssue.TooShort(min)                    => s"Minimální počet znaků: $min"
      case FieldIssue.TooLong(max)                     => s"Maximální počet znaků: $max"
      case FieldIssue.OutOfRange(Some(min), Some(max)) => s"Zadejte číslo od ${czech(min)} do ${czech(max)}"
      case FieldIssue.OutOfRange(Some(min), None)      => s"Zadejte číslo ${czech(min)} nebo vyšší"
      case FieldIssue.OutOfRange(None, Some(max))      => s"Zadejte číslo ${czech(max)} nebo nižší"
      case FieldIssue.OutOfRange(None, None)           => "Zadejte jiné číslo"
      case FieldIssue.InvalidDate                      => "Zadejte datum, např. 24. 12. 2026"
      case FieldIssue.DateOutOfRange(min, max)         => dateRange(min, max, Locale("cs"))
      case FieldIssue.DateNotAvailable                 => "Tento den není k dispozici"
      case FieldIssue.EndBeforeStart                   => "Konec nesmí být před začátkem"
      case FieldIssue.InvalidColor                     => "Zadejte kód barvy, např. #1A2B3C"
      case FieldIssue.App(key, _)                      => key
      case FieldIssue.Message(text)                    => text
    },
    percent = n => s"$n\u00a0%",
    copy = "Kopírovat",
    copied = "Zkopírováno",
    copyFailed = "Nepodařilo se zkopírovat",
    retry = "Zkusit znovu",
    editField = label => s"Upravit: $label",
    notSet = "Nevyplněno",
    colorCode = label => s"Kód barvy: $label",
    openColorPicker = label => s"Vybrat barvu: $label",
    swatches = "Barvy",
    recentColors = "Naposledy použité"
  )

  def of(locale: Locale): KitLabels = if locale.code == "cs" then cs else en
