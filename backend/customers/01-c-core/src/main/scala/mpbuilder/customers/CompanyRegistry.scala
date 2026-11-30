package mpbuilder.customers

import kyo.*
import mpbuilder.shared.*

/** Company legal details and billing address resolved from a public business registry (e.g. Czech ARES). */
final case class CompanyRegistryEntry(
    legalName: NonEmptyString,
    registrationNumber: NonEmptyString,
    vatId: Option[NonEmptyString],
    billingAddress: Address,
)

enum CompanyRegistryError(val message: String):
  case InvalidIdentifier(raw: String, detail: String)
      extends CompanyRegistryError(s"Invalid IČO / DIČ '$raw': $detail")
  case BirthNumberVatIdUnsupported(vatId: String)
      extends CompanyRegistryError(
        s"DIČ '$vatId' appears to use a personal birth number and cannot be looked up in ARES; please enter the 8-digit IČO instead"
      )
  case NotFound(identifier: String)
      extends CompanyRegistryError(s"No company found in ARES for '$identifier'")
  case Unavailable(reason: String)
      extends CompanyRegistryError(s"Company registry lookup failed: $reason")

/** Outbound port for resolving Czech company details by IČO or DIČ (e.g. ARES). */
trait CompanyRegistry:
  def lookup(identifier: String): CompanyRegistryEntry < (Async & Abort[CompanyRegistryError])

object CompanyRegistry:

  /** Normalized identifier extracted from raw user input. */
  enum ParsedIdentifier:
    case Ico(ico: String)
    case Dic(dic: String, ico: String)

    def ico: String
    def canonical: String = this match
      case Ico(i)    => i
      case Dic(d, _) => d

  /** Normalizes raw IČO or DIČ input into an 8-digit IČO suitable for ARES lookup.
    *
    * Rules:
    *   - Strips whitespace and hyphens.
    *   - `CZ` + 8 digits → Czech legal-entity DIČ (extracts the 8-digit IČO).
    *   - `CZ` + 9 or 10 digits → Czech sole-trader (birth number) or VAT-group DIČ; ARES does not index these, so returns
    *     [[CompanyRegistryError.BirthNumberVatIdUnsupported]].
    *   - 1–8 digits → Czech IČO, left-padded with leading zeroes to 8 digits.
    */
  def parseIdentifier(raw: String): Either[CompanyRegistryError, ParsedIdentifier] =
    val cleaned = raw.trim.filterNot(c => c.isWhitespace || c == '-').toUpperCase
    if cleaned.isEmpty then
      Left(CompanyRegistryError.InvalidIdentifier(raw, "Identifier is empty"))
    else if cleaned.startsWith("CZ") then
      val digits = cleaned.drop(2)
      if digits.nonEmpty && digits.forall(c => c >= '0' && c <= '9') then
        digits.length match
          case 8 => Right(ParsedIdentifier.Dic(s"CZ$digits", digits))
          case 9 | 10 =>
            Left(CompanyRegistryError.BirthNumberVatIdUnsupported(s"CZ$digits"))
          case _ =>
            Left(CompanyRegistryError.InvalidIdentifier(raw, "Czech DIČ must be CZ followed by 8 digits"))
      else Left(CompanyRegistryError.InvalidIdentifier(raw, "Czech DIČ must be CZ followed by digits"))
    else if cleaned.length <= 8 && cleaned.forall(c => c >= '0' && c <= '9') then
      val padded = cleaned.reverse.padTo(8, '0').reverse
      Right(ParsedIdentifier.Ico(padded))
    else
      Left(CompanyRegistryError.InvalidIdentifier(raw, "Enter an 8-digit Czech IČO or DIČ (CZ + 8 digits)"))

  /** Deterministic in-memory registry indexed by both 8-digit IČO and DIČ (for tests & static fallback). */
  def inMemory(entries: List[CompanyRegistryEntry]): CompanyRegistry =
    val byIco: Map[String, CompanyRegistryEntry] =
      entries.flatMap { e =>
        parseIdentifier(e.registrationNumber.value).toOption.map(_.ico -> e)
      }.toMap
    val byDic: Map[String, CompanyRegistryEntry] =
      entries.flatMap { e =>
        e.vatId.flatMap(v => Some(v.value.trim.filterNot(c => c.isWhitespace || c == '-').toUpperCase -> e))
      }.toMap

    new CompanyRegistry:
      override def lookup(identifier: String): CompanyRegistryEntry < (Async & Abort[CompanyRegistryError]) =
        parseIdentifier(identifier) match
          case Left(err) => Abort.fail(err)
          case Right(parsed) =>
            val found = parsed match
              case ParsedIdentifier.Ico(ico)      => byIco.get(ico)
              case ParsedIdentifier.Dic(dic, ico) => byDic.get(dic).orElse(byIco.get(ico))
            found match
              case Some(entry) => entry
              case None        => Abort.fail(CompanyRegistryError.NotFound(parsed.canonical))

  /** Tries `primary`; if it fails with `NotFound` or `Unavailable`, falls back to `fallback`. */
  def withFallback(primary: CompanyRegistry, fallback: CompanyRegistry): CompanyRegistry =
    new CompanyRegistry:
      override def lookup(identifier: String): CompanyRegistryEntry < (Async & Abort[CompanyRegistryError]) =
        Abort.runPartial[CompanyRegistryError](primary.lookup(identifier)).map {
          case Result.Success(entry) => entry
          case Result.Failure(err @ (CompanyRegistryError.NotFound(_) | CompanyRegistryError.Unavailable(_))) =>
            Abort.runPartial[CompanyRegistryError](fallback.lookup(identifier)).map {
              case Result.Success(entry) => entry
              case Result.Failure(_)     => Abort.fail(err)
            }
          case Result.Failure(err) => Abort.fail(err)
        }

  val empty: CompanyRegistry = inMemory(Nil)
