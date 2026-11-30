package mpbuilder.customers

import kyo.*
import kyo.test.*
import mpbuilder.shared.*

class CompanyRegistrySpec extends Test[Any]:

  private val alza = CompanyRegistryEntry(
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

  private val mfcr = CompanyRegistryEntry(
    legalName = NonEmptyString.unsafe("Ministerstvo financí"),
    registrationNumber = NonEmptyString.unsafe("00006947"),
    vatId = Some(NonEmptyString.unsafe("CZ00006947")),
    billingAddress = Address(
      street = NonEmptyString.unsafe("Letenská 525/15"),
      city = NonEmptyString.unsafe("Praha"),
      postalCode = NonEmptyString.unsafe("118 00"),
      countryCode = NonEmptyString.unsafe("CZ"),
    ),
  )

  "CompanyRegistry.parseIdentifier" - {
    "normalizes 8-digit IČO and strips spaces / hyphens" in {
      assert(CompanyRegistry.parseIdentifier("27082440") == Right(CompanyRegistry.ParsedIdentifier.Ico("27082440")))
      assert(CompanyRegistry.parseIdentifier(" 270 82 440 ") == Right(CompanyRegistry.ParsedIdentifier.Ico("27082440")))
      assert(CompanyRegistry.parseIdentifier("270-82-440") == Right(CompanyRegistry.ParsedIdentifier.Ico("27082440")))
    }

    "left-pads short Czech IČOs with leading zeros" in {
      assert(CompanyRegistry.parseIdentifier("6947") == Right(CompanyRegistry.ParsedIdentifier.Ico("00006947")))
      assert(CompanyRegistry.parseIdentifier("00006947") == Right(CompanyRegistry.ParsedIdentifier.Ico("00006947")))
    }

    "parses Czech legal-entity DIČ (CZ + 8 digits) case-insensitively and extracts the IČO" in {
      assert(CompanyRegistry.parseIdentifier("CZ27082440") == Right(CompanyRegistry.ParsedIdentifier.Dic("CZ27082440", "27082440")))
      assert(CompanyRegistry.parseIdentifier("cz 270 82 440") == Right(CompanyRegistry.ParsedIdentifier.Dic("CZ27082440", "27082440")))
    }

    "rejects 9–10 digit CZ DIČ (birth number / VAT group) with a dedicated error" in {
      val r9  = CompanyRegistry.parseIdentifier("CZ800101123")
      val r10 = CompanyRegistry.parseIdentifier("CZ8001011234")
      assert(r9 == Left(CompanyRegistryError.BirthNumberVatIdUnsupported("CZ800101123")))
      assert(r10 == Left(CompanyRegistryError.BirthNumberVatIdUnsupported("CZ8001011234")))
    }

    "rejects empty, foreign VAT IDs and malformed inputs" in {
      assert(CompanyRegistry.parseIdentifier("   ").left.exists(_.isInstanceOf[CompanyRegistryError.InvalidIdentifier]))
      assert(CompanyRegistry.parseIdentifier("SK2020123456").left.exists(_.isInstanceOf[CompanyRegistryError.InvalidIdentifier]))
      assert(CompanyRegistry.parseIdentifier("123456789").left.exists(_.isInstanceOf[CompanyRegistryError.InvalidIdentifier]))
      assert(CompanyRegistry.parseIdentifier("CZ1234").left.exists(_.isInstanceOf[CompanyRegistryError.InvalidIdentifier]))
    }
  }

  "CompanyRegistry.inMemory & withFallback" - {
    "resolves entries by IČO, unpadded IČO, and DIČ" in {
      val reg = CompanyRegistry.inMemory(List(alza, mfcr))
      for
        byIco <- reg.lookup("270 82 440")
        byDic <- reg.lookup("cz27082440")
        byPad <- reg.lookup("6947")
        miss  <- reg.lookup("99999999").either
      yield
        assert(byIco == alza)
        assert(byDic == alza)
        assert(byPad == mfcr)
        assert(miss == Left(CompanyRegistryError.NotFound("99999999")))
    }

    "falls back on NotFound / Unavailable while preserving primary error when fallback also misses" in {
      val failingPrimary: CompanyRegistry = new CompanyRegistry:
        override def lookup(identifier: String): CompanyRegistryEntry < (Async & Abort[CompanyRegistryError]) =
          Abort.fail(CompanyRegistryError.Unavailable("offline"))

      val combined = CompanyRegistry.withFallback(failingPrimary, CompanyRegistry.inMemory(List(alza)))
      for
        hit  <- combined.lookup("27082440")
        miss <- combined.lookup("99999999").either
      yield
        assert(hit == alza)
        assert(miss == Left(CompanyRegistryError.Unavailable("offline")))
    }
  }
