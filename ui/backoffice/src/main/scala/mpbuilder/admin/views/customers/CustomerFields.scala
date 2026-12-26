package mpbuilder.admin.views.customers

import kyo.*
import mpbuilder.admin.form.AdminRules
import mpbuilder.customers.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.{FormLayout, Prop, TextField}
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.task.Loaders
import mpbuilder.ui.shared.components.CompanyLookup
import mpbuilder.ui.shared.form.DomainRules

/** Field groups the customer registration and the profile editor share. Each parses to the domain type it edits. */
private[views] object CustomerFields:

  type Submit[A] = A < (Sync & Abort[FormInvalid])

  // ── Rules ──────────────────────────────────────────────────────────────────

  /** An e-mail no other customer has; `owners` are the names of those customers by e-mail. */
  def emailRule(owners: Map[String, String]): Rule[String, EmailAddress] =
    DomainRules.email.to { email =>
      owners.get(email.value) match
        case Some(owner) => Result.fail(FieldIssue.App("adm-cust-email-taken", Map("owner" -> owner)))
        case None        => Result.succeed(email)
    }

  /** The company number; a Czech one has a check digit, which the server verifies too. */
  def regNoRule(country: String): Rule[String, NonEmptyString] =
    if !CzechBusinessIds.isCzech(country) then DomainRules.nonEmpty
    else DomainRules.nonEmpty.to(v => if Ico(v.value).isLeft then Result.fail(InvalidRegNo) else Result.succeed(v))

  def vatIdRule(country: String): Rule[String, Option[NonEmptyString]] =
    if !CzechBusinessIds.isCzech(country) then AdminRules.optionalText
    else
      Rule.optional(
        DomainRules.nonEmpty.to(v =>
          if CzechBusinessIds.validateDic(v.value).isLeft then Result.fail(FieldIssue.App("adm-cust-vat-invalid"))
          else Result.succeed(v)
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

  final class Contact private[CustomerFields] (
      val firstName: FormField[String, NonEmptyString],
      val lastName: FormField[String, NonEmptyString],
      val email: FormField[String, EmailAddress],
      val phone: FormField[String, Option[NonEmptyString]],
      val role: FormField[String, Option[NonEmptyString]]
  ):
    val all: Seq[FormField[?, ?]] = Seq(firstName, lastName, email, phone, role)

    def valid: Submit[ContactPerson] =
      for
        first <- firstName.valid
        last  <- lastName.valid
        mail  <- email.valid
        tel   <- phone.valid
        title <- role.valid
      yield ContactPerson(first, last, mail, tel, title)

    def load(cp: ContactPerson): Unit < Sync =
      for
        _ <- firstName.load(cp.firstName.value)
        _ <- lastName.load(cp.lastName.value)
        _ <- email.load(cp.email.value)
        _ <- phone.load(cp.phone.fold("")(_.value))
        _ <- role.load(cp.roleTitle.fold("")(_.value))
      yield ()

    /** `withRole` is false for a private person, who has no role in a company. */
    def ui(withRole: Signal[Boolean])(using i18n: AppI18n[?]): UI =
      UI.fragment(
        FormLayout.row(
          TextField(firstName, i18n.t("adm-cust-f-first")).required.placeholder("Tereza").ui,
          TextField(lastName, i18n.t("adm-cust-f-last")).required.placeholder("Králová").ui
        ),
        FormLayout.row(
          TextField(email, i18n.t("adm-cust-f-email")).email.required.placeholder("tereza@ateliernova.cz").ui,
          TextField(phone, i18n.t("adm-cust-f-phone")).phone.placeholder("+420 601 234 567").ui,
          UI.when(withRole)(
            TextField(role, i18n.t("adm-cust-f-role")).placeholder(i18n.t("adm-cust-f-role-example")).ui
          )
        )
      )
  end Contact

  object Contact:
    def init(prefix: String, email: Signal[Rule[String, EmailAddress]]): Contact < Sync =
      for
        first <- FormField.text(s"$prefix-first-name", DomainRules.nonEmpty)
        last  <- FormField.text(s"$prefix-last-name", DomainRules.nonEmpty)
        mail  <- FormField.dynamic(s"$prefix-email", "", email)
        phone <- FormField.text(s"$prefix-phone", Rule.optional(Rule.phone.to(DomainRules.nonEmpty)))
        role  <- FormField.text(s"$prefix-role", AdminRules.optionalText)
      yield Contact(first, last, mail, phone, role)

  // ── Address ────────────────────────────────────────────────────────────────

  final class Location private[CustomerFields] (
      val street: FormField[String, NonEmptyString],
      val city: FormField[String, NonEmptyString],
      val postalCode: FormField[String, NonEmptyString],
      val country: FormField[String, NonEmptyString]
  ):
    val all: Seq[FormField[?, ?]] = Seq(street, city, postalCode, country)

    def valid: Submit[Address] =
      for
        s <- street.valid
        c <- city.valid
        p <- postalCode.valid
        k <- country.valid
      yield Address(s, c, p, k)

    def load(a: Address): Unit < Sync =
      for
        _ <- street.load(a.street.value)
        _ <- city.load(a.city.value)
        _ <- postalCode.load(a.postalCode.value)
        _ <- country.load(a.countryCode.value)
      yield ()

    def ui(using i18n: AppI18n[?]): UI =
      UI.fragment(
        FormLayout.row(
          TextField(street, i18n.t("adm-cust-f-street")).required.placeholder("Vinohradská 12").ui,
          TextField(city, i18n.t("adm-cust-f-city")).required.placeholder("Praha").ui
        ),
        FormLayout.row(
          TextField(postalCode, i18n.t("adm-cust-f-postal")).required.placeholder("120 00").ui,
          TextField(country, i18n.t("adm-cust-f-country")).required.placeholder("CZ").ui
        )
      )
  end Location

  object Location:
    def init(prefix: String): Location < Sync =
      val country: Rule[String, NonEmptyString] = Rule.required.to(v => DomainRules.nonEmpty(v.toUpperCase))
      for
        street <- FormField.text(s"$prefix-street", DomainRules.nonEmpty)
        city   <- FormField.text(s"$prefix-city", DomainRules.nonEmpty)
        postal <- FormField.text(s"$prefix-postal-code", DomainRules.nonEmpty)
        code   <- FormField.text(s"$prefix-country", country, "CZ")
      yield Location(street, city, postal, code)

  // ── Company ────────────────────────────────────────────────────────────────

  final class Company private[CustomerFields] (
      val regNo: FormField[String, NonEmptyString],
      val name: FormField[String, NonEmptyString],
      val vatId: FormField[String, Option[NonEmptyString]],
      /** Autofill from the company registry over `regNo`. */
      val lookup: CompanyLookup.Controller
  ):
    val all: Seq[FormField[?, ?]] = Seq(regNo, name, vatId)

    /** The profile still needs the name of its contact person. */
    def valid: Submit[NonEmptyString => CompanyProfile] =
      for
        reg   <- regNo.valid
        legal <- name.valid
        vat   <- vatId.valid
      yield CompanyProfile(legal, reg, vat, _)

    def load(company: Option[CompanyProfile]): Unit < Sync =
      val reg = company.fold("")(_.registrationNumber.value)
      for
        _ <- lookup.reset
        _ <- regNo.load(reg)
        _ <- name.load(company.fold("")(_.legalName.value))
        _ <- vatId.load(company.flatMap(_.vatId).fold("")(_.value))
      yield ()

    /** The IČO comes first: a registry hit fills the rest, which stays editable. */
    def ui(using i18n: AppI18n[Language]): UI =
      UI.fragment(
        CompanyLookup.field(
          i18n,
          lookup,
          i18n.t("adm-cust-f-regno"),
          placeholder = "28991125",
          required = true
        ),
        FormLayout.row(
          TextField(name, i18n.t("adm-cust-f-company")).required.placeholder("Atelier Nova s.r.o.").ui,
          TextField(vatId, i18n.t("adm-cust-f-vat")).placeholder("CZ28991125").ui
        )
      )
  end Company

  object Company:
    /** @param country
      *   the billing country, which decides the format of the company ids
      * @param onFound
      *   what a registry hit fills besides the company itself
      */
    def init(
        prefix: String,
        country: Signal[String],
        active: Signal[Boolean],
        find: CompanyLookup.Lookup,
        loaders: Loaders
    )(
        onFound: RegisteredCompany => Unit < Async
    ): Company < Sync =
      for
        regNo  <- FormField.dynamic(s"$prefix-reg-no", "", country.map(regNoRule), active)
        name   <- FormField.text(s"$prefix-company-name", DomainRules.nonEmpty, active = active)
        vatId  <- FormField.dynamic(s"$prefix-vat-id", "", country.map(vatIdRule), active)
        lookup <- CompanyLookup.Controller.over(regNo, loaders)(
          find,
          found =>
            regNo
              .load(found.registrationNumber.value)
              .andThen(name.load(found.legalName.value))
              .andThen(vatId.load(found.vatId.fold("")(_.value)))
              .andThen(onFound(found))
        )
      yield Company(regNo, name, vatId, lookup)

end CustomerFields
