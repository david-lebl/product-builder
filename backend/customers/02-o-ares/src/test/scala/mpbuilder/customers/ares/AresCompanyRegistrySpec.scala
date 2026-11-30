package mpbuilder.customers.ares

import kyo.*
import kyo.test.*
import mpbuilder.customers.*
import mpbuilder.shared.*

class AresCompanyRegistrySpec extends Test[Any]:

  /** Real ARES response shape (including extra fields that must be ignored cleanly). */
  private val alzaJson =
    """{
      |  "ico": "27082440",
      |  "obchodniJmeno": "Alza.cz a.s.",
      |  "dic": "CZ27082440",
      |  "pravniForma": "121",
      |  "datumVzniku": "2003-08-26",
      |  "sidlo": {
      |    "kodStatu": "CZ",
      |    "nazevStatu": "Česká republika",
      |    "nazevObce": "Praha",
      |    "nazevMestskeCastiObvodu": "Praha 7",
      |    "nazevCastiObce": "Holešovice",
      |    "nazevUlice": "Jankovcova",
      |    "cisloDomovni": 1522,
      |    "cisloOrientacni": 53,
      |    "typCisloDomovni": 1,
      |    "psc": 17000,
      |    "textovaAdresa": "Jankovcova 1522/53, Holešovice, 17000 Praha 7"
      |  },
      |  "czNace": ["47911"]
      |}""".stripMargin

  /** Small Czech village without a street name and without VAT registration (`dic` omitted). */
  private val villageNoVatJson =
    """{
      |  "ico": "00123456",
      |  "obchodniJmeno": "Truhlářství Lhota s.r.o.",
      |  "sidlo": {
      |    "kodStatu": "CZ",
      |    "nazevObce": "Dolní Lhota",
      |    "nazevCastiObce": "Horní Lhota",
      |    "cisloDomovni": 42,
      |    "typCisloDomovni": 1,
      |    "psc": 25166
      |  }
      |}""".stripMargin

  /** Evidence house number (`typCisloDomovni = 2`) with orientation letter (`cisloOrientacniPismeno`). */
  private val evidenceNoJson =
    """{
      |  "ico": "45274649",
      |  "obchodniJmeno": "Rekreační s.r.o.",
      |  "dic": "CZ45274649",
      |  "sidlo": {
      |    "kodStatu": "CZ",
      |    "nazevObce": "Brno",
      |    "nazevUlice": "Křenová",
      |    "cisloDomovni": 18,
      |    "typCisloDomovni": 2,
      |    "cisloOrientacni": 4,
      |    "cisloOrientacniPismeno": "a",
      |    "psc": 60200
      |  }
      |}""".stripMargin

  "AresCompanyRegistry" - {
    "decodes a full ARES subject payload and ignores extra fields" in {
      val res = AresCompanyRegistry.decodeResponse(alzaJson, "27082440")
      assert(
        res == Right(
          CompanyRegistryEntry(
            legalName = NonEmptyString.unsafe("Alza.cz a.s."),
            registrationNumber = NonEmptyString.unsafe("27082440"),
            vatId = Some(NonEmptyString.unsafe("CZ27082440")),
            billingAddress = Address(
              street = NonEmptyString.unsafe("Jankovcova 1522/53"),
              city = NonEmptyString.unsafe("Praha"),
              postalCode = NonEmptyString.unsafe("170 00"),
              countryCode = NonEmptyString.unsafe("CZ"),
            ),
          )
        )
      )
    }

    "falls back to nazevCastiObce when nazevUlice is absent and handles non-VAT payers" in {
      val res = AresCompanyRegistry.decodeResponse(villageNoVatJson, "00123456")
      assert(
        res == Right(
          CompanyRegistryEntry(
            legalName = NonEmptyString.unsafe("Truhlářství Lhota s.r.o."),
            registrationNumber = NonEmptyString.unsafe("00123456"),
            vatId = None,
            billingAddress = Address(
              street = NonEmptyString.unsafe("Horní Lhota 42"),
              city = NonEmptyString.unsafe("Dolní Lhota"),
              postalCode = NonEmptyString.unsafe("251 66"),
              countryCode = NonEmptyString.unsafe("CZ"),
            ),
          )
        )
      )
    }

    "formats č.ev. and orientation letters cleanly" in {
      val res = AresCompanyRegistry.decodeResponse(evidenceNoJson, "45274649")
      assert(res.exists(_.billingAddress.street.value == "Křenová č.ev. 18/4a"))
      assert(res.exists(_.billingAddress.postalCode.value == "602 00"))
    }

    "resolves by IČO or DIČ, maps HTTP errors cleanly, and rejects birth-number DIČ without calling ARES" in {
      var requestedUrls = List.empty[String]
      val reg = AresCompanyRegistry.make { url =>
        requestedUrls = requestedUrls :+ url
        if url.endsWith("/27082440") then (200, alzaJson)
        else if url.endsWith("/99999999") then (404, """{"kod":"NENALEZENO"}""")
        else if url.endsWith("/11111111") then (400, """{"kod":"CHYBA_VSTUPU"}""")
        else if url.endsWith("/22222222") then (503, "Service Unavailable")
        else Abort.fail("Connection refused")
      }

      for
        byIco    <- reg.lookup("270 82 440")
        byDic    <- reg.lookup("cz27082440")
        notFound <- reg.lookup("99999999").either
        badReq   <- reg.lookup("11111111").either
        srvErr   <- reg.lookup("22222222").either
        netErr   <- reg.lookup("33333333").either
        birthDic <- reg.lookup("CZ8001011234").either
      yield
        assert(byIco.legalName.value == "Alza.cz a.s.")
        assert(byDic == byIco)
        assert(notFound == Left(CompanyRegistryError.NotFound("99999999")))
        assert(badReq.left.exists(_.isInstanceOf[CompanyRegistryError.InvalidIdentifier]))
        assert(srvErr.left.exists(_.isInstanceOf[CompanyRegistryError.Unavailable]))
        assert(netErr == Left(CompanyRegistryError.Unavailable("Connection refused")))
        assert(birthDic == Left(CompanyRegistryError.BirthNumberVatIdUnsupported("CZ8001011234")))
        // Birth-number DIČ must fail locally before making any HTTP call
        assert(requestedUrls.forall(!_.contains("8001011234")))
    }
  }
