package mpbuilder.customers.sample

import mpbuilder.customers.*
import mpbuilder.shared.*

/** Deterministic in-memory ARES mock registry for offline tests and static-demo fallback.
  *
  * Includes real Czech reference subjects (Alza.cz, Seznam.cz, Ministerstvo financí, Rohlik.cz),
  * an example non-VAT payer, Atelier Nova (used in UI placeholders), plus every seeded sample B2B customer.
  */
object SampleCompanyRegistry:

  val alza: CompanyRegistryEntry = CompanyRegistryEntry(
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

  val seznam: CompanyRegistryEntry = CompanyRegistryEntry(
    legalName = NonEmptyString.unsafe("Seznam.cz, a.s."),
    registrationNumber = NonEmptyString.unsafe("26168685"),
    vatId = Some(NonEmptyString.unsafe("CZ26168685")),
    billingAddress = Address(
      street = NonEmptyString.unsafe("Radlická 3294/10"),
      city = NonEmptyString.unsafe("Praha"),
      postalCode = NonEmptyString.unsafe("150 00"),
      countryCode = NonEmptyString.unsafe("CZ"),
    ),
  )

  val mfcr: CompanyRegistryEntry = CompanyRegistryEntry(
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

  val atelierNova: CompanyRegistryEntry = CompanyRegistryEntry(
    legalName = NonEmptyString.unsafe("Atelier Nova s.r.o."),
    registrationNumber = NonEmptyString.unsafe("28991122"),
    vatId = Some(NonEmptyString.unsafe("CZ28991122")),
    billingAddress = Address(
      street = NonEmptyString.unsafe("Vinohradská 12"),
      city = NonEmptyString.unsafe("Praha"),
      postalCode = NonEmptyString.unsafe("120 00"),
      countryCode = NonEmptyString.unsafe("CZ"),
    ),
  )

  val nonVatStudio: CompanyRegistryEntry = CompanyRegistryEntry(
    legalName = NonEmptyString.unsafe("Studio Šumava s.r.o."),
    registrationNumber = NonEmptyString.unsafe("01234567"),
    vatId = None,
    billingAddress = Address(
      street = NonEmptyString.unsafe("Náměstí Míru 14"),
      city = NonEmptyString.unsafe("Sušice"),
      postalCode = NonEmptyString.unsafe("342 01"),
      countryCode = NonEmptyString.unsafe("CZ"),
    ),
  )

  private val fromSampleCustomers: List[CompanyRegistryEntry] =
    SampleCustomers.allViews.flatMap { c =>
      c.company.map { comp =>
        CompanyRegistryEntry(
          legalName = comp.legalName,
          registrationNumber = comp.registrationNumber,
          vatId = comp.vatId,
          billingAddress = c.billingAddress,
        )
      }
    }

  val entries: List[CompanyRegistryEntry] =
    List(alza, seznam, mfcr, atelierNova, nonVatStudio) ++ fromSampleCustomers

  val mock: CompanyRegistry = CompanyRegistry.inMemory(entries)
