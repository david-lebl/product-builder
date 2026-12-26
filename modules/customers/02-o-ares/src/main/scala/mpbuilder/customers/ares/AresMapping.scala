package mpbuilder.customers.ares

import com.github.plokhotnyuk.jsoniter_scala.core.{JsonReaderException, JsonValueCodec, readFromString}
import com.github.plokhotnyuk.jsoniter_scala.macros.JsonCodecMaker
import mpbuilder.customers.RegisteredCompany
import mpbuilder.shared.*

/** The subset of an ARES `EkonomickySubjekt` the storefront uses (unknown fields are ignored). */
private[ares] final case class AresSubject(
    ico: String,
    obchodniJmeno: String,
    dic: Option[String] = None,
    sidlo: Option[AresSeat] = None,
    datumZaniku: Option[String] = None
)

/** An ARES `AdresaEkonomickehoSubjektu` (registered seat). */
private[ares] final case class AresSeat(
    kodStatu: Option[String] = None,
    nazevObce: Option[String] = None,
    nazevMestskehoObvodu: Option[String] = None,
    nazevCastiObce: Option[String] = None,
    nazevUlice: Option[String] = None,
    cisloDomovni: Option[Int] = None,
    cisloOrientacni: Option[Int] = None,
    cisloOrientacniPismeno: Option[String] = None,
    psc: Option[Int] = None
)

/** Maps ARES JSON onto [[RegisteredCompany]]. */
object AresMapping:

  private given JsonValueCodec[AresSubject] = JsonCodecMaker.make

  def decode(json: String): Either[String, RegisteredCompany] =
    val parsed =
      try Right(readFromString[AresSubject](json))
      catch case e: JsonReaderException => Left(String.valueOf(e.getMessage))
    parsed.flatMap(toCompany)

  private[ares] def toCompany(s: AresSubject): Either[String, RegisteredCompany] =
    for
      ico  <- NonEmptyString(s.ico).toEither.left.map(_.mkString("; "))
      name <- NonEmptyString(s.obchodniJmeno.replaceAll("\\s+", " ")).toEither.left.map(_.mkString("; "))
    yield RegisteredCompany(
      registrationNumber = ico,
      legalName = name,
      vatId = s.dic.flatMap(d => NonEmptyString(d).toOption),
      address = s.sidlo.flatMap(toAddress),
      active = s.datumZaniku.forall(_.trim.isEmpty)
    )

  /** Street = street (or village part) + `č.p./č.o.`; Prague districts keep their number (`Praha 4`). */
  private[ares] def toAddress(seat: AresSeat): Option[Address] =
    def text(o: Option[String]) = o.map(_.trim).filter(_.nonEmpty)
    val number                  = seat.cisloDomovni.map { cp =>
      seat.cisloOrientacni.fold(cp.toString)(co => s"$cp/$co${text(seat.cisloOrientacniPismeno).getOrElse("")}")
    }
    val city = text(seat.nazevObce).map { obec =>
      text(seat.nazevMestskehoObvodu).filter(_.startsWith(obec + " ")).getOrElse(obec)
    }
    val streetBase = text(seat.nazevUlice).orElse(text(seat.nazevCastiObce)).orElse(city)
    for
      base   <- streetBase
      street <- NonEmptyString((base :: number.toList).mkString(" ")).toOption
      c      <- city.flatMap(NonEmptyString(_).toOption)
      psc    <- seat.psc.filter(p => p > 0 && p <= 99999)
      postal = NonEmptyString.unsafe(f"$psc%05d")
    yield Address(street, c, postal, NonEmptyString.unsafe(text(seat.kodStatu).getOrElse("CZ").toUpperCase))
