package mpbuilder.admin.views.customers

import zio.*
import com.raquo.airstream.core.Signal
import mpbuilder.admin.form.AdminRules
import mpbuilder.customers.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.{FormLayout, TextField}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.shared.components.CompanyLookup
import mpbuilder.ui.shared.form.DomainRules

/** Field groups the customer registration and the profile editor share. Each parses to the domain type it edits. */
private[views] object CustomerFields:

  type Submit[A] = IO[FormInvalid, A]

  // ── Rules ──────────────────────────────────────────────────────────────────

  /** An e-mail no other customer has; `owners` are the names of those customers by e-mail. */
  def emailRule(owners: Map[String, String]): Rule[String, EmailAddress] =
    DomainRules.email.to { email =>
      owners
        .get(email.value.toLowerCase)
        .map(owner => FieldIssue.App("adm-cust-email-taken", Map("owner" -> owner)))
        .toLeft(email)
    }

  /** The company number; a Czech one has a check digit, which the server verifies too. */
  def regNoRule(country: String): Rule[String, NonEmptyString] =
    if !CzechBusinessIds.isCzech(country) then DomainRules.nonEmpty
    else DomainRules.nonEmpty.to(v => Either.cond(Ico(v.value).isRight, v, InvalidRegNo))

  def vatIdRule(country: String): Rule[String, Option[NonEmptyString]] =
    if !CzechBusinessIds.isCzech(country) then AdminRules.optionalText
    else
      Rule.optional(
        DomainRules.nonEmpty.to(v =>
          Either.cond(CzechBusinessIds.validateDic(v.value).isRight, v, FieldIssue.App("adm-cust-vat-invalid"))
        )
      )

  val InvalidRegNo: FieldIssue   = FieldIssue.App("adm-cust-regno-invalid")
  val DuplicateEmail: FieldIssue = FieldIssue.App("adm-cust-email-duplicate")

  /** Every e-mail of the other customers' contacts with that customer's name. */
  def emailOwners(customers: List[CustomerView], except: Option[CustomerId]): Map[String, String] =
    customers
      .filterNot(c => except.contains(c.id))
      .flatMap(c => (c.contact :: c.additionalContacts).map(_.email.value.toLowerCase -> CustomerUi.displayName(c)))
      .toMap

  // ── Contact ────────────────────────────────────────────────────────────────

  final class Contact(prefix: String, emailRule: Signal[Rule[String, EmailAddress]]):
    val firstName = FormField.text(s"$prefix-first-name", DomainRules.nonEmpty)
    val lastName  = FormField.text(s"$prefix-last-name", DomainRules.nonEmpty)
    val email     = FormField.dynamic(s"$prefix-email", "", emailRule)
    val phone     = FormField.text(s"$prefix-phone", Rule.optional(Rule.phone.to(DomainRules.nonEmpty)))
    val role      = FormField.text(s"$prefix-role", AdminRules.optionalText)

    val all: Seq[FormField[?, ?]] = Seq(firstName, lastName, email, phone, role)

    def valid: Submit[ContactPerson] =
      for
        first <- firstName.valid
        last  <- lastName.valid
        mail  <- email.valid
        tel   <- phone.valid
        title <- role.valid
      yield ContactPerson(first, last, mail, tel, title)

    def load(cp: ContactPerson): UIO[Unit] =
      firstName.load(cp.firstName.value) *> lastName.load(cp.lastName.value) *> email.load(cp.email.value) *>
        phone.load(cp.phone.fold("")(_.value)) *> role.load(cp.roleTitle.fold("")(_.value))

    /** `withRole` is false for a private person, who has no role in a company. */
    def ui(withRole: Signal[Boolean])(using i18n: AppI18n[?]): UI =
      // Built once: a region builds its content again on every mount, which would replace the input
      val roleField = TextField(role, i18n.t("adm-cust-f-role"))(_.placeholder <-- i18n.t("adm-cust-f-role-example"))
      UI.fragment(
        FormLayout.row(
          TextField(firstName, i18n.t("adm-cust-f-first"))(_.required, _.placeholder := "Tereza"),
          TextField(lastName, i18n.t("adm-cust-f-last"))(_.required, _.placeholder := "Králová")
        ),
        FormLayout.row(
          TextField(email, i18n.t("adm-cust-f-email"))(
            _.email,
            _.required,
            _.placeholder := "tereza@ateliernova.cz"
          ),
          TextField(phone, i18n.t("adm-cust-f-phone"))(_.phone, _.placeholder := "+420 601 234 567"),
          UI.when(withRole)(roleField)
        )
      )
  end Contact

  // ── Address ────────────────────────────────────────────────────────────────

  final class Location(prefix: String):
    val street     = FormField.text(s"$prefix-street", DomainRules.nonEmpty)
    val city       = FormField.text(s"$prefix-city", DomainRules.nonEmpty)
    val postalCode = FormField.text(s"$prefix-postal-code", DomainRules.nonEmpty)
    val country    =
      FormField.text(s"$prefix-country", Rule.required.to(v => DomainRules.nonEmpty(v.toUpperCase)), "CZ")

    val all: Seq[FormField[?, ?]] = Seq(street, city, postalCode, country)

    def valid: Submit[Address] =
      for
        st <- street.valid
        ct <- city.valid
        pc <- postalCode.valid
        co <- country.valid
      yield Address(st, ct, pc, co)

    def load(a: Address): UIO[Unit] =
      street.load(a.street.value) *> city.load(a.city.value) *> postalCode.load(a.postalCode.value) *>
        country.load(a.countryCode.value)

    def ui(using i18n: AppI18n[?]): UI =
      UI.fragment(
        FormLayout.row(
          TextField(street, i18n.t("adm-cust-f-street"))(_.required, _.placeholder := "Vinohradská 12"),
          TextField(city, i18n.t("adm-cust-f-city"))(_.required, _.placeholder := "Praha")
        ),
        FormLayout.row(
          TextField(postalCode, i18n.t("adm-cust-f-postal"))(_.required, _.placeholder := "120 00"),
          TextField(country, i18n.t("adm-cust-f-country"))(_.required, _.placeholder := "CZ")
        )
      )
  end Location

  // ── Company ────────────────────────────────────────────────────────────────

  /** @param country
    *   the billing country, which decides the format of the company ids
    * @param onFound
    *   what a registry hit fills besides the company itself
    */
  final class Company(prefix: String, country: Signal[String], active: Signal[Boolean], find: CompanyLookup.Lookup)(
      onFound: RegisteredCompany => UIO[Unit]
  ):
    val regNo = FormField.dynamic(s"$prefix-reg-no", "", country.map(regNoRule), active)
    val name  = FormField.text(s"$prefix-company-name", DomainRules.nonEmpty, active = active)
    val vatId = FormField.dynamic(s"$prefix-vat-id", "", country.map(vatIdRule), active)

    /** Autofill from the company registry over `regNo`. */
    val lookup: CompanyLookup.Controller = CompanyLookup.Controller.over(regNo)(
      find,
      found =>
        regNo.load(found.registrationNumber.value) *> name.load(found.legalName.value) *>
          vatId.load(found.vatId.fold("")(_.value)) *> onFound(found)
    )

    val all: Seq[FormField[?, ?]] = Seq(regNo, name, vatId)

    /** The profile still needs the name of its contact person. */
    def valid: Submit[NonEmptyString => CompanyProfile] =
      for
        reg   <- regNo.valid
        legal <- name.valid
        vat   <- vatId.valid
      yield CompanyProfile(legal, reg, vat, _)

    def load(company: Option[CompanyProfile]): UIO[Unit] =
      lookup.reset *> regNo.load(company.fold("")(_.registrationNumber.value)) *>
        name.load(company.fold("")(_.legalName.value)) *>
        vatId.load(company.flatMap(_.vatId).fold("")(_.value))

    /** The IČO comes first: a registry hit fills the rest, which stays editable. */
    def ui(using i18n: AppI18n[Language]): UI =
      UI.fragment(
        CompanyLookup.field(lookup, i18n.t("adm-cust-f-regno"))(_.required, _.placeholder := "28991125"),
        FormLayout.row(
          TextField(name, i18n.t("adm-cust-f-company"))(_.required, _.placeholder := "Atelier Nova s.r.o."),
          TextField(vatId, i18n.t("adm-cust-f-vat"))(_.placeholder := "CZ28991125")
        )
      )
  end Company

end CustomerFields
