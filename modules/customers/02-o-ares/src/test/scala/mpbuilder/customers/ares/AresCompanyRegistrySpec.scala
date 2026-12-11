package mpbuilder.customers.ares

import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import mpbuilder.testkit.*
import mpbuilder.customers.*
import mpbuilder.shared.*

class AresCompanyRegistrySpec extends CESpec:

  // Trimmed real ARES answer (GET /ekonomicke-subjekty/27074358), unknown fields kept on purpose.
  private val assecoJson =
    """{"ico":"27074358","obchodniJmeno":"Asseco Central Europe, a.s.","sidlo":{"kodStatu":"CZ","nazevStatu":"Česká republika",
      |"kodKraje":19,"nazevKraje":"Hlavní město Praha","nazevObce":"Praha","nazevMestskehoObvodu":"Praha 4",
      |"nazevMestskeCastiObvodu":"Praha 4","nazevUlice":"Budějovická","cisloDomovni":778,"nazevCastiObce":"Michle",
      |"cisloOrientacni":3,"cisloOrientacniPismeno":"a","psc":14000,"textovaAdresa":"Budějovická 778/3a, Michle, 14000 Praha 4",
      |"standardizaceAdresy":true,"typCisloDomovni":1},"pravniForma":"121","financniUrad":"004","datumVzniku":"2003-08-06",
      |"dic":"CZ27074358","icoId":"27074358","czNace":["62"],"seznamRegistraci":{"stavZdrojeDph":"AKTIVNI"}}""".stripMargin

  // A village seat without streets, a dissolved company and no VAT registration.
  private val villageJson =
    """{"ico":"11009900","obchodniJmeno":"Statek   Dolní Lhota s.r.o.","datumZaniku":"2024-01-31",
      |"sidlo":{"kodStatu":"CZ","nazevObce":"Dolní Lhota","nazevCastiObce":"Horní Lhota","cisloDomovni":12,"psc":7901}}""".stripMargin

  private def fakeHttp(answers: Map[String, AresHttp.Response]): AresHttp = new AresHttp:
    def get(url: String): IO[AresHttp.Response] =
      IO.pure(
        answers.collectFirst { case (suffix, r) if url.endsWith(suffix) => r }.getOrElse(AresHttp.Response(404, "{}"))
      )

  private val failingHttp: AresHttp = new AresHttp:
    def get(url: String): IO[AresHttp.Response] =
      IO.raiseError(new RuntimeException("connection refused"))

  private def lookup(registry: CompanyRegistry, input: String): IO[Either[CompanyLookupError, RegisteredCompany]] =
    (CompanyRegistry.lookupQuery(registry, input)).value

  "AresMapping" - {
    "maps a Prague company with house / orientation numbers and VAT id" in {
      val company = AresMapping.decode(assecoJson).toOption.get
      assert(company.registrationNumber.value == "27074358")
      assert(company.legalName.value == "Asseco Central Europe, a.s.")
      assert(company.vatId.map(_.value).contains("CZ27074358"))
      assert(company.active)
      val addr = company.address.get
      assert(addr.street.value == "Budějovická 778/3a")
      assert(addr.city.value == "Praha 4")
      assert(addr.postalCode.value == "14000")
      assert(addr.countryCode.value == "CZ")
    }

    "maps a village seat (no street), pads the postal code and flags dissolution" in {
      val company = AresMapping.decode(villageJson).toOption.get
      assert(company.legalName.value == "Statek Dolní Lhota s.r.o.")
      assert(company.vatId.isEmpty)
      assert(!company.active)
      val addr = company.address.get
      assert(addr.street.value == "Horní Lhota 12")
      assert(addr.city.value == "Dolní Lhota")
      assert(addr.postalCode.value == "07901")
    }
  }

  "AresCompanyRegistry" - {
    val http = fakeHttp(
      Map(
        "/ekonomicke-subjekty/27074358" -> AresHttp.Response(200, assecoJson),
        "/ekonomicke-subjekty/12345601" -> AresHttp.Response(500, "oops")
      )
    )
    val registry = AresCompanyRegistry(http)

    "finds a company by IČO and by legal-entity DIČ" in {
      for
        byIco <- lookup(registry, " 270 74 358 ")
        byDic <- lookup(registry, "cz27074358")
      yield
        assert(byIco.map(_.legalName.value) == Right("Asseco Central Europe, a.s."))
        assert(byDic == byIco)
    }

    "reports not-found, invalid input, natural-person DIČs and outages" in {
      for
        missing  <- lookup(registry, "87654326")
        badSum   <- lookup(registry, "27074359")
        tooShort <- lookup(registry, "1234")
        person   <- lookup(registry, "CZ8001011234")
        outage   <- lookup(registry, "12345601")
        down     <- lookup(AresCompanyRegistry(failingHttp), "27074358")
      yield
        assert(missing == Left(CompanyLookupError.NotFound("87654326")))
        assert(badSum.left.exists(_.isInstanceOf[CompanyLookupError.InvalidIdentifier]))
        assert(tooShort.left.exists(_.isInstanceOf[CompanyLookupError.InvalidIdentifier]))
        assert(person == Left(CompanyLookupError.NotResolvable("CZ8001011234")))
        assert(outage.left.exists(_.isInstanceOf[CompanyLookupError.RegistryUnavailable]))
        assert(down.left.exists(_.isInstanceOf[CompanyLookupError.RegistryUnavailable]))
    }
  }

  "CompanyRegistry combinators" - {
    "cached answers repeat lookups without calling the registry again (outages are not cached)" in {
      for
        calls <- IO.ref[Int](0)
        counting = new CompanyRegistry:
          def lookup(ico: Ico): EitherT[IO, CompanyLookupError, RegisteredCompany] =
            calls.updateAndGet(_ + 1).liftE.flatMap(_ => Effects.fail(CompanyLookupError.NotFound(ico.value)))
        cached <- CompanyRegistry.cached(counting)
        _      <- lookup(cached, "87654326")
        _      <- lookup(cached, "87654326")
        n      <- calls.get
      yield assert(n == 1)
    }

    "orElse asks the secondary registry only for companies the primary does not know" in {
      val sample   = CompanyRegistry.inMemory(List(AresMapping.decode(villageJson).toOption.get))
      val registry = CompanyRegistry.orElse(sample, AresCompanyRegistry(failingHttp))
      for
        found  <- lookup(registry, "11009900")
        outage <- lookup(registry, "87654326")
      yield
        assert(found.isRight)
        assert(outage.left.exists(_.isInstanceOf[CompanyLookupError.RegistryUnavailable]))
    }
  }

  "Ico & CzechBusinessIds" - {
    "validate the IČO check digit and DIČ format" in {
      assert(Ico("27074358").isRight)
      assert(Ico("25596641").isRight)
      assert(Ico("27074359").isLeft)
      assert(Ico("2707435").isLeft)
      assert(CzechBusinessIds.validateDic("cz 27074358") == Right("CZ27074358"))
      assert(CzechBusinessIds.validateDic("SK2020123456").isLeft)
      assert(CzechBusinessIds.icoOfDic("CZ27074358").map(_.value).contains("27074358"))
      assert(CzechBusinessIds.icoOfDic("CZ8001011234").isEmpty)
    }
  }
