package mpbuilder.customers.sample

import mpbuilder.customers.*
import mpbuilder.shared.*

/** Offline stand-in for ARES: the demo B2B accounts plus a few registry-only companies (not yet customers), so
  * autofill can be tried without network access and tests never call the real registry.
  *
  * Every IČO here has a valid check digit but is not registered in the real ARES.
  */
object SampleCompanyRegistry:

  private def company(
      ico: String,
      name: String,
      vat: Boolean,
      street: String,
      city: String,
      postal: String,
      active: Boolean = true
  ) =
    RegisteredCompany(
      registrationNumber = NonEmptyString.unsafe(ico),
      legalName = NonEmptyString.unsafe(name),
      vatId = Option.when(vat)(NonEmptyString.unsafe(s"CZ$ico")),
      address = Some(
        Address(
          NonEmptyString.unsafe(street),
          NonEmptyString.unsafe(city),
          NonEmptyString.unsafe(postal),
          NonEmptyString.unsafe("CZ")
        )
      ),
      active = active
    )

  /** Companies that are in the registry but not (yet) customers of the shop. */
  val prospects: List[RegisteredCompany] = List(
    company("28991125", "Atelier Nova s.r.o.", vat = true, "Korunní 2569/108", "Praha 10", "10100"),
    company("12345628", "Tiskárna U Mostu s.r.o.", vat = true, "Mostecká 21", "Brno", "60200"),
    company("12345610", "Kavárna Pod Lípou", vat = false, "Lipová 3", "Olomouc", "77900"),
    company("11009918", "Zaniklá Reklama s.r.o.", vat = true, "Krátká 1", "Plzeň", "30100", active = false)
  )

  val companies: List[RegisteredCompany] =
    SampleCustomers.allViews.flatMap { c =>
      c.company.map { p =>
        RegisteredCompany(p.registrationNumber, p.legalName, p.vatId, Some(c.billingAddress), active = true)
      }
    } ++ prospects

  val registry: CompanyRegistry = CompanyRegistry.inMemory(companies)
