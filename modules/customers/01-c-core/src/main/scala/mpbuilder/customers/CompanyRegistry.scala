package mpbuilder.customers

import mpbuilder.shared.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import java.time.Instant

// ── Czech business identifiers ───────────────────────────────────────────────

/** A Czech company registration number (IČO): exactly 8 digits whose last digit is the mod-11 check digit
  * of the first seven (weights 8…2). Whitespace is ignored on input.
  */
opaque type Ico = String

object Ico:
  private val Digits8 = "[0-9]{8}".r

  def apply(raw: String): Either[String, Ico] =
    val s = CzechBusinessIds.compact(raw)
    if !Digits8.matches(s) then Left(s"IČO must have exactly 8 digits, got '$raw'")
    else if checkDigit(s.take(7)) != s.last.asDigit then Left(s"IČO '$s' has an invalid check digit")
    else Right(s)

  def unsafe(raw: String): Ico = CzechBusinessIds.compact(raw)

  /** The mod-11 check digit of the first 7 IČO digits. */
  def checkDigit(first7: String): Int =
    val sum = first7.zip(8 to 2 by -1).map((c, w) => c.asDigit * w).sum
    (11 - sum % 11) % 10 // remainder 0 → 1, remainder 1 → 0, otherwise 11 - remainder

  extension (ico: Ico) def value: String = ico

/** Normalisation & validation of Czech company identifiers (IČO, DIČ), shared by the backend write paths
  * (registration, profile edits, checkout) and the UI's instant form feedback.
  *
  * Rules only apply to Czech companies (billing country `CZ`): foreign registration and VAT numbers are kept
  * as typed (just trimmed of whitespace).
  */
object CzechBusinessIds:
  private val CzDic = "CZ[0-9]{8,10}".r

  /** Strips all whitespace and upper-cases (`"cz 2707 4358"` → `"CZ27074358"`). */
  def compact(raw: String): String = raw.replaceAll("\\s+", "").toUpperCase

  def isCzech(countryCode: String): Boolean = countryCode.trim.equalsIgnoreCase("CZ")

  /** A Czech VAT id (DIČ): `CZ` + 8 digits (legal entities; equals `CZ` + IČO) or 9–10 digits (natural persons). */
  def validateDic(raw: String): Either[String, String] =
    val s = compact(raw)
    if CzDic.matches(s) then Right(s) else Left(s"DIČ must be 'CZ' followed by 8–10 digits, got '$raw'")

  /** The IČO a DIČ resolves to: only legal-entity DIČs (`CZ` + a valid IČO) — a natural person's DIČ carries a
    * birth number instead and cannot be looked up in the registry.
    */
  def icoOfDic(dic: String): Option[Ico] =
    val s = compact(dic)
    if s.length == 10 && s.startsWith("CZ") then Ico(s.drop(2)).toOption else None

  /** Normalises a company profile's identifiers for its billing country; Czech ones must be valid. */
  def normalizeProfile(company: CompanyProfile, countryCode: String): Either[CustomerError, CompanyProfile] =
    if !isCzech(countryCode) then
      Right(
        company.copy(
          registrationNumber = NonEmptyString.unsafe(compact(company.registrationNumber.value)),
          vatId = company.vatId.map(v => NonEmptyString.unsafe(compact(v.value)))
        )
      )
    else
      for
        ico <- Ico(company.registrationNumber.value).left.map(CustomerError.InvalidCompanyIdentifier.apply)
        dic <- company.vatId match
          case None    => Right(None)
          case Some(v) => validateDic(v.value).map(Some(_)).left.map(CustomerError.InvalidCompanyIdentifier.apply)
      yield company.copy(registrationNumber = NonEmptyString.unsafe(ico.value), vatId = dic.map(NonEmptyString.unsafe))

// ── Public company registry (ARES) ───────────────────────────────────────────

/** A company as recorded in a public business registry (in the Czech Republic: ARES). Used to pre-fill
  * company details in forms — advisory data, never a gate for registration or checkout.
  */
final case class RegisteredCompany(
    registrationNumber: NonEmptyString,
    legalName: NonEmptyString,
    /** Present only when the company is a registered VAT payer. */
    vatId: Option[NonEmptyString],
    /** The registered seat; `None` when the registry holds no structured address. */
    address: Option[Address],
    /** `false` when the company has been dissolved (it is still returned so the form can warn). */
    active: Boolean
)

enum CompanyLookupError(val message: String):
  case InvalidIdentifier(input: String, reason: String)
      extends CompanyLookupError(s"'$input' is not a valid IČO or DIČ: $reason")

  /** A natural person's DIČ (birth-number based) — the registry can only be searched by IČO. */
  case NotResolvable(input: String)
      extends CompanyLookupError(s"DIČ '$input' belongs to a natural person; search by IČO instead")
  case NotFound(registrationNumber: String)
      extends CompanyLookupError(s"No company with IČO '$registrationNumber' is registered")
  case RegistryUnavailable(detail: String) extends CompanyLookupError(s"The company registry is unavailable: $detail")

/** Outbound port: a public business registry, looked up by IČO. */
trait CompanyRegistry:
  def lookup(ico: Ico): EitherT[IO, CompanyLookupError, RegisteredCompany]

object CompanyRegistry:

  /** Parses user input — an IČO (`27074358`) or a legal-entity DIČ (`CZ27074358`) — into the IČO to look up. */
  def parseQuery(input: String): Either[CompanyLookupError, Ico] =
    val s = CzechBusinessIds.compact(input)
    if s.startsWith("CZ") then
      CzechBusinessIds.validateDic(s) match
        case Left(reason) => Left(CompanyLookupError.InvalidIdentifier(input, reason))
        case Right(dic)   =>
          if dic.length > 10 then Left(CompanyLookupError.NotResolvable(dic))
          else Ico(dic.drop(2)).left.map(CompanyLookupError.InvalidIdentifier(input, _))
    else Ico(s).left.map(CompanyLookupError.InvalidIdentifier(input, _))

  /** Looks up a company by IČO or DIČ typed by a user. */
  def lookupQuery(registry: CompanyRegistry, input: String): EitherT[IO, CompanyLookupError, RegisteredCompany] =
    parseQuery(input) match
      case Left(err)  => Effects.fail(err)
      case Right(ico) => registry.lookup(ico)

  /** A fixed set of companies (tests, offline demo). */
  def inMemory(companies: List[RegisteredCompany]): CompanyRegistry =
    val byIco = companies.map(c => c.registrationNumber.value -> c).toMap
    new CompanyRegistry:
      def lookup(ico: Ico): EitherT[IO, CompanyLookupError, RegisteredCompany] =
        byIco.get(ico.value).orFail(CompanyLookupError.NotFound(ico.value))

  /** Answers from `primary`, asking `secondary` for the companies `primary` does not know (e.g. demo fixtures
    * in front of the real registry).
    */
  def orElse(primary: CompanyRegistry, secondary: CompanyRegistry): CompanyRegistry =
    new CompanyRegistry:
      def lookup(ico: Ico): EitherT[IO, CompanyLookupError, RegisteredCompany] =
        primary.lookup(ico).recoverWith { case _: CompanyLookupError.NotFound => secondary.lookup(ico) }

  /** Caches found / not-found answers for `ttl` (registry outages are never cached), keeping at most
    * `maxEntries` (the oldest entries are evicted first).
    */
  def cached(underlying: CompanyRegistry, ttl: FiniteDuration = 6.hours, maxEntries: Int = 1000): IO[CompanyRegistry] =
    IO.ref(Map.empty[String, (Instant, Either[CompanyLookupError, RegisteredCompany])]).map { cache =>
      new CompanyRegistry:
        private def store(now: Instant, ico: Ico, answer: Either[CompanyLookupError, RegisteredCompany]): IO[Unit] =
          cache.update { m =>
            val fresh = m.filter((_, e) => now.isBefore(e._1.plusMillis(ttl.toMillis)))
            val kept  =
              if fresh.size < maxEntries then fresh
              else fresh.toList.sortBy(_._2._1.toEpochMilli).drop(fresh.size - maxEntries + 1).toMap
            kept.updated(ico.value, (now, answer))
          }

        def lookup(ico: Ico): EitherT[IO, CompanyLookupError, RegisteredCompany] =
          val answer: IO[Either[CompanyLookupError, RegisteredCompany]] =
            for
              now <- Effects.now
              hit <- cache.get.map(
                _.get(ico.value).filter((at, _) => now.isBefore(at.plusMillis(ttl.toMillis))).map(_._2)
              )
              answer <- hit match
                case Some(cachedAnswer) => IO.pure(cachedAnswer)
                case None               =>
                  underlying.lookup(ico).value.flatTap {
                    case Left(_: CompanyLookupError.RegistryUnavailable) => IO.unit
                    case other                                           => store(now, ico, other)
                  }
            yield answer
          EitherT(answer)
    }
end CompanyRegistry
