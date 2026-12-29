package mpbuilder.ui.shared.i18n

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import zio.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*
import mpbuilder.shared.Language
import mpbuilder.ui.kit.i18n.{AppI18n, I18nBundles, Locale}

/** Maps the domain [[Language]] onto the kit's Fluent locales and builds the app runtimes: every app's `AppI18n` is the
  * shared bundle ([[SharedTranslations]]) plus the bundles of the UI libraries it renders.
  */
object Languages:

  val enLocale: Locale = Locale("en")
  val csLocale: Locale = Locale("cs")

  def toLocale(lang: Language): Locale = lang match
    case Language.En => enLocale
    case Language.Cs => csLocale

  /** Options of the kit's language switch (`Controls.languageSwitch`). */
  val switchOptions: Seq[(Language, String)] = Seq(Language.En -> "EN", Language.Cs -> "CS")

  /** `AppI18n` over the shared bundle followed by `bundles` (configurator, storefront, backoffice, …). */
  def init(initial: Language, bundles: Map[Locale, String]*): UIO[AppI18n[Language]] =
    AppI18n.make(I18nBundles.compose((SharedTranslations.bundles +: bundles)*), initial, toLocale)

/** EN & CS Fluent keys of the domain widgets shared by several apps (`ui/shared`): brand, network activity,
  * artwork upload, company lookup, production notes, price matrix, order labels, …
  */
object SharedTranslations:

  lazy val bundles: Map[Locale, String] = Map(Languages.enLocale -> enFtl, Languages.csLocale -> csFtl)

  val enFtl: String =
    """# Brand & Navigation
      |brand-name = PrintCraft Studio
      |net-loading = Loading…
      |
      |# Configurator
      |cfg-production-note-placeholder = e.g. which side is the front, colour to match, how to cut or pack…
      |note-production-label = Production instructions
      |note-production-add = Add production instructions
      |note-production-edit = Edit
      |note-production-save = Save
      |note-production-cancel = Cancel
      |note-production-save-failed = The instructions could not be saved. Please try again.
      |upload-progress = { $percent } % · { $sent } / { $total }
      |upload-verifying = Checking file…
      |upload-cancel = Cancel
      |upload-retry = Retry
      |upload-error-empty = The file is empty.
      |upload-error-format = This file type is not accepted. Please upload { $allowed }.
      |upload-error-size = The file is too large (maximum { $max }).
      |upload-error-unsafe = The file contains active content (scripts) and was rejected.
      |upload-error-expired = The upload took too long and expired. Please upload the file again.
      |upload-error-unreadable = The file could not be read. Please pick it again.
      |upload-error-transfer = This upload method is not supported here.
      |upload-error-gone = This upload is no longer available. Please pick the file again.
      |upload-error-interrupted = The upload was interrupted. Please pick the file again.
      |upload-error-purpose = This file cannot be used here.
      |upload-error-too-many = You have too many uploads in progress (at most { $max }). Please wait for them to finish.
      |upload-error-revisions = This artwork already has the maximum of { $max } revisions.
      |upload-error-locked = Files can no longer be changed here.
      |upload-error-sign-in = Please sign in again to upload files.
      |upload-error-not-allowed = You are not allowed to attach files here.
      |upload-error-refused = The file could not be attached.
      |upload-error-generic = The file could not be uploaded. Please try again in a few minutes.
      |matrix-title = Quantity & Speed Price Matrix
      |matrix-col-qty = Quantity
      |matrix-unit-note = Per piece excl. VAT · total incl. VAT
      |matrix-save-badge = -{ $pct }%
      |matrix-loading = Calculating volume tiers…
      |matrix-unavailable = Unavailable
      |cfg-errors-title = Configuration Issues
      |
      |# Checkout
      |company-lookup-button = Load from ARES
      |company-lookup-hint = Enter the IČO (or DIČ) and we fill in the company details from ARES.
      |company-lookup-searching = Looking the company up in ARES…
      |company-lookup-found = { $name } — filled in from ARES. Please check the details; you can still edit them.
      |company-lookup-found-inactive = { $name } is recorded in ARES as dissolved. Please check the IČO.
      |company-lookup-not-found = No company with IČO { $ico } is registered in ARES — please fill in the details yourself.
      |company-lookup-invalid = This is not a valid IČO — please check the digits.
      |company-lookup-person-dic = A sole trader's DIČ cannot be looked up — enter the IČO instead.
      |company-lookup-unavailable = ARES is not available right now — please fill in the details yourself.
      |action-close = Close
      |artwork-revisions = Revisions
      |order-progress = Order progress
      |order-step-placed = Placed
      |order-step-checked = Quality check
      |order-step-produced = In production
      |order-step-packed = Packaged
      |order-step-delivered = Delivery
      |order-on-hold = On hold: { $reason }
      |order-cancelled = Order cancelled
      |""".stripMargin

  val csFtl: String =
    """# Značka & Navigace
      |brand-name = PrintCraft Studio
      |net-loading = Načítání…
      |
      |# Konfigurátor
      |cfg-production-note-placeholder = např. která strana je přední, barva ke shodě, jak řezat nebo balit…
      |note-production-label = Pokyny pro výrobu
      |note-production-add = Přidat pokyny pro výrobu
      |note-production-edit = Upravit
      |note-production-save = Uložit
      |note-production-cancel = Zrušit
      |note-production-save-failed = Pokyny se nepodařilo uložit. Zkuste to prosím znovu.
      |upload-progress = { $percent } % · { $sent } / { $total }
      |upload-verifying = Kontrolujeme soubor…
      |upload-cancel = Zrušit
      |upload-retry = Zkusit znovu
      |upload-error-empty = Soubor je prázdný.
      |upload-error-format = Tento typ souboru nepřijímáme. Nahrajte prosím { $allowed }.
      |upload-error-size = Soubor je příliš velký (maximum { $max }).
      |upload-error-unsafe = Soubor obsahuje aktivní obsah (skripty) a byl odmítnut.
      |upload-error-expired = Nahrávání trvalo příliš dlouho a vypršelo. Nahrajte prosím soubor znovu.
      |upload-error-unreadable = Soubor se nepodařilo přečíst. Vyberte ho prosím znovu.
      |upload-error-transfer = Tento způsob nahrávání zde není podporován.
      |upload-error-gone = Toto nahrávání už není k dispozici. Vyberte prosím soubor znovu.
      |upload-error-interrupted = Nahrávání bylo přerušeno. Vyberte prosím soubor znovu.
      |upload-error-purpose = Tento soubor zde nelze použít.
      |upload-error-too-many = Právě nahráváte příliš mnoho souborů (nejvýše { $max }). Počkejte prosím na jejich dokončení.
      |upload-error-revisions = Tato grafika už má maximální počet revizí ({ $max }).
      |upload-error-locked = Soubory zde už nelze měnit.
      |upload-error-sign-in = Pro nahrávání souborů se prosím znovu přihlaste.
      |upload-error-not-allowed = Zde nemáte oprávnění připojovat soubory.
      |upload-error-refused = Soubor se nepodařilo připojit.
      |upload-error-generic = Soubor se nepodařilo nahrát. Zkuste to prosím znovu za několik minut.
      |matrix-title = Cenová matice nákladu a rychlosti
      |matrix-col-qty = Náklad
      |matrix-unit-note = Za kus bez DPH · celkem s DPH
      |matrix-save-badge = -{ $pct } %
      |matrix-loading = Počítám množstevní ceny…
      |matrix-unavailable = Nedostupné
      |cfg-errors-title = Problémy v konfiguraci
      |
      |# Pokladna
      |company-lookup-button = Načíst z ARES
      |company-lookup-hint = Zadejte IČO (nebo DIČ) a údaje o firmě doplníme z ARES.
      |company-lookup-searching = Hledám firmu v ARES…
      |company-lookup-found = { $name } — doplněno z ARES. Údaje prosím zkontrolujte, stále je můžete upravit.
      |company-lookup-found-inactive = { $name } je v ARES vedena jako zaniklá. Zkontrolujte prosím IČO.
      |company-lookup-not-found = Firmu s IČO { $ico } jsme v ARES nenašli — vyplňte prosím údaje ručně.
      |company-lookup-invalid = Toto není platné IČO — zkontrolujte prosím číslice.
      |company-lookup-person-dic = DIČ fyzické osoby nelze dohledat — zadejte prosím IČO.
      |company-lookup-unavailable = ARES je teď nedostupný — vyplňte prosím údaje ručně.
      |action-close = Zavřít
      |artwork-revisions = Revize
      |order-progress = Průběh objednávky
      |order-step-placed = Objednáno
      |order-step-checked = Kontrola dat
      |order-step-produced = Ve výrobě
      |order-step-packed = Zabaleno
      |order-step-delivered = Doručení
      |order-on-hold = Pozastaveno: { $reason }
      |order-cancelled = Objednávka zrušena
      |""".stripMargin
