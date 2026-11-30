package mpbuilder.customers.ares

import kyo.*
import mpbuilder.customers.*
import mpbuilder.shared.*

/** Czech ARES REST API outbound adapter for [[CompanyRegistry]].
  *
  * Official public API: `https://ares.gov.cz/ekonomicke-subjekty-v-be/rest/ekonomicke-subjekty/{ico}`.
  * Requires no API key or token and sends `Access-Control-Allow-Origin: *`, so it works both from the
  * JVM backend and directly from the static browser demo.
  */
object AresCompanyRegistry:

  val DefaultBaseUrl: String = "https://ares.gov.cz/ekonomicke-subjekty-v-be/rest"

  /** Transport abstraction returning `(httpStatus, responseBody)` or aborting with a network error message. */
  type HttpGet = String => (Int, String) < (Async & Abort[String])

  final case class AresSidlo(
      kodStatu: Option[String] = None,
      nazevObce: Option[String] = None,
      nazevMestskeCastiObvodu: Option[String] = None,
      nazevCastiObce: Option[String] = None,
      nazevUlice: Option[String] = None,
      cisloDomovni: Option[Int] = None,
      typCisloDomovni: Option[Int] = None,
      cisloOrientacni: Option[Int] = None,
      cisloOrientacniPismeno: Option[String] = None,
      psc: Option[Int] = None,
      pscTxt: Option[String] = None,
      textovaAdresa: Option[String] = None,
  ) derives Schema

  final case class AresSubject(
      ico: Option[String] = None,
      obchodniJmeno: Option[String] = None,
      dic: Option[String] = None,
      sidlo: Option[AresSidlo] = None,
  ) derives Schema

  private def clean(opt: Option[String]): Option[String] =
    opt.map(_.trim).filter(_.nonEmpty)

  private[ares] def formatHouseNumber(sidlo: AresSidlo): String =
    val dom = sidlo.cisloDomovni.map { n =>
      if sidlo.typCisloDomovni.contains(2) then s"č.ev. $n" else n.toString
    }
    val ori = sidlo.cisloOrientacni.map { n =>
      val letter = clean(sidlo.cisloOrientacniPismeno).getOrElse("")
      s"$n$letter"
    }
    (dom, ori) match
      case (Some(d), Some(o)) => s"$d/$o"
      case (Some(d), None)    => d
      case (None, Some(o))    => o
      case (None, None)       => ""

  private[ares] def formatPostalCode(sidlo: AresSidlo): Option[String] =
    sidlo.psc
      .filter(_ > 0)
      .map { n =>
        val digits = f"$n%05d"
        if digits.length == 5 then s"${digits.take(3)} ${digits.drop(3)}" else digits
      }
      .orElse(clean(sidlo.pscTxt))

  private[ares] def toAddress(sidlo: AresSidlo): Either[String, Address] =
    val streetBase = clean(sidlo.nazevUlice)
      .orElse(clean(sidlo.nazevCastiObce))
      .orElse(clean(sidlo.nazevObce))
    val houseNo = formatHouseNumber(sidlo)
    val streetRaw =
      (streetBase, houseNo) match
        case (Some(s), h) if h.nonEmpty => s"$s $h"
        case (Some(s), _)               => s
        case (None, h) if h.nonEmpty    => h
        case (None, _) =>
          clean(sidlo.textovaAdresa).map(_.takeWhile(_ != ',').trim).getOrElse("")

    val cityRaw = clean(sidlo.nazevObce)
      .orElse(clean(sidlo.nazevMestskeCastiObvodu))
      .orElse(clean(sidlo.nazevCastiObce))
      .getOrElse("")
    val postalRaw  = formatPostalCode(sidlo).getOrElse("")
    val countryRaw = clean(sidlo.kodStatu).map(_.toUpperCase).getOrElse("CZ")

    for
      st <- NonEmptyString(streetRaw).toEither.left.map(_ => "ARES response is missing street address")
      ci <- NonEmptyString(cityRaw).toEither.left.map(_ => "ARES response is missing city")
      po <- NonEmptyString(postalRaw).toEither.left.map(_ => "ARES response is missing postal code")
      co <- NonEmptyString(countryRaw).toEither.left.map(_ => "ARES response is missing country code")
    yield Address(st, ci, po, co)

  /** Parses an ARES `GET /ekonomicke-subjekty/{ico}` JSON payload into a [[CompanyRegistryEntry]]. */
  def decodeResponse(body: String, fallbackIco: String)(using Frame): Either[CompanyRegistryError, CompanyRegistryEntry] =
    Json.decode[AresSubject](body).toEither.left
      .map(err => CompanyRegistryError.Unavailable(s"Invalid ARES JSON response: ${err.getMessage}"))
      .flatMap { subject =>
        val icoStr  = clean(subject.ico).getOrElse(fallbackIco)
        val nameStr = clean(subject.obchodniJmeno).getOrElse("")
        val vatOpt  = clean(subject.dic).flatMap(d => NonEmptyString(d.toUpperCase).toOption)
        val result =
          for
            ico   <- NonEmptyString(icoStr).toEither.left.map(_ => "ARES response is missing IČO")
            name  <- NonEmptyString(nameStr).toEither.left.map(_ => "ARES response is missing company name")
            sidlo <- subject.sidlo.toRight("ARES response is missing registered address (sidlo)")
            addr  <- toAddress(sidlo)
          yield CompanyRegistryEntry(
            legalName = name,
            registrationNumber = ico,
            vatId = vatOpt,
            billingAddress = addr,
          )
        result.left.map(CompanyRegistryError.Unavailable.apply)
      }

  /** Builds a [[CompanyRegistry]] over any HTTP GET transport. */
  def make(httpGet: HttpGet, baseUrl: String = DefaultBaseUrl)(using Frame): CompanyRegistry =
    val trimmedBase = baseUrl.stripSuffix("/")
    new CompanyRegistry:
      override def lookup(identifier: String): CompanyRegistryEntry < (Async & Abort[CompanyRegistryError]) =
        CompanyRegistry.parseIdentifier(identifier) match
          case Left(err) => Abort.fail(err)
          case Right(parsed) =>
            val url = s"$trimmedBase/ekonomicke-subjekty/${parsed.ico}"
            Abort.runPartial[String](httpGet(url)).flatMap {
              case Result.Failure(netErr) =>
                Abort.fail(CompanyRegistryError.Unavailable(netErr))
              case Result.Success((status, body)) =>
                status match
                  case 200 =>
                    decodeResponse(body, parsed.ico) match
                      case Right(entry) => entry
                      case Left(err)    => Abort.fail(err)
                  case 404 =>
                    Abort.fail(CompanyRegistryError.NotFound(parsed.canonical))
                  case 400 =>
                    Abort.fail(CompanyRegistryError.InvalidIdentifier(identifier, "ARES rejected the identifier"))
                  case code =>
                    Abort.fail(CompanyRegistryError.Unavailable(s"ARES returned HTTP $code"))
            }
