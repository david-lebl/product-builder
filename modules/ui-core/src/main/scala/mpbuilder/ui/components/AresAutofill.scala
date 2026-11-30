package mpbuilder.ui.components

import kyo.*
import kyo.UI.*
import mpbuilder.customers.{CompanyRegistryEntry, CompanyRegistryError}
import mpbuilder.shared.{Address, Language}
import mpbuilder.ui.components.Icons.Icon

/** Shared ARES autofill state, identifier selection, localized messages and inline status indicator
  * used across both the Storefront Checkout and Backoffice Customer forms.
  */
object AresAutofill:

  enum AresStatus:
    case Idle
    case Loading
    case Found(summary: String)
    case Error(message: String)

  /** Picks whichever of IČO / DIČ should be sent to ARES, favouring the most recently edited non-empty field. */
  def pickIdentifier(ico: String, dic: String, preferIco: Boolean): Option[String] =
    val cleanIco = Option(ico.trim).filter(_.nonEmpty)
    val cleanDic = Option(dic.trim).filter(_.nonEmpty)
    if preferIco then cleanIco.orElse(cleanDic) else cleanDic.orElse(cleanIco)

  def formatAddress(a: Address): String =
    s"${a.street.value}, ${a.postalCode.value} ${a.city.value}"

  def foundSummary(entry: CompanyRegistryEntry, lang: Language, noteAddressSync: Boolean = false): String =
    val base = s"${entry.legalName.value} · ${formatAddress(entry.billingAddress)}"
    if lang == Language.Cs then
      val suffix = if noteAddressSync then " (vč. fakturační adresy)" else ""
      s"Doplněno z ARES: $base$suffix"
    else
      val suffix = if noteAddressSync then " (incl. billing address)" else ""
      s"Filled from ARES: $base$suffix"

  def emptyIdentifierMessage(lang: Language): String =
    if lang == Language.Cs then "Pro doplnění z ARES nejprve zadejte IČO nebo DIČ."
    else "Enter an IČO or DIČ first to autofill from ARES."

  def errorMessage(err: CompanyRegistryError, lang: Language): String =
    val isCs = lang == Language.Cs
    err match
      case _: CompanyRegistryError.InvalidIdentifier =>
        if isCs then "Zadejte platné české IČO (8 číslic) nebo DIČ (CZ + 8 číslic)."
        else "Enter a valid Czech IČO (8 digits) or DIČ (CZ + 8 digits)."
      case _: CompanyRegistryError.BirthNumberVatIdUnsupported =>
        if isCs then "DIČ s rodným číslem nelze v ARES vyhledat — zadejte prosím 8místné IČO."
        else "ARES cannot look up a DIČ based on a personal birth number — please enter the 8-digit IČO instead."
      case CompanyRegistryError.NotFound(id) =>
        if isCs then s"V registru ARES nebyl nalezen žádný subjekt pro „$id“."
        else s"No company found in ARES for “$id”."
      case _: CompanyRegistryError.Unavailable =>
        if isCs then "Registr ARES je dočasně nedostupný. Údaje můžete vyplnit ručně."
        else "ARES is temporarily unavailable. You can fill in the company details manually."

  def statusView(status: AresStatus, lang: Language): UI =
    status match
      case AresStatus.Idle => UI.empty
      case AresStatus.Loading =>
        div.cssClass("mp-ares-status mp-ares-status-loading")(
          Icons(Icon.Search, 13),
          span(if lang == Language.Cs then "Vyhledávám v ARES…" else "Looking up in ARES…"),
        )
      case AresStatus.Found(summary) =>
        div.cssClass("mp-ares-status mp-ares-status-ok")(
          Icons(Icon.CheckCircle, 14),
          span(summary),
        )
      case AresStatus.Error(msg) =>
        div.cssClass("mp-ares-status mp-ares-status-err").role("alert")(
          Icons(Icon.AlertTriangle, 14),
          span(msg),
        )
