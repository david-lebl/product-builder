package mpbuilder.admin.views.customers

import com.raquo.laminar.api.L.{Button as _, *}
import mpbuilder.customers.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.{FormLayout, TextField}
import mpbuilder.ui.kit.form.{Field, FieldIssue, Rule}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.shared.components.CompanyLookup
import mpbuilder.ui.shared.form.DomainRules
import zio.*

/** The company part of a customer record without its contact person, which the contacts form owns. */
private[views] final case class CompanyIdentity(
    legalName: NonEmptyString,
    registrationNumber: NonEmptyString,
    vatId: Option[NonEmptyString]
):
  def profile(contact: ContactPerson): CompanyProfile =
    CompanyProfile(legalName, registrationNumber, vatId, CustomerCommands.signatoryName(contact))

/** Emails that are already in use, by the display name of the customer using them. */
private[views] type EmailOwners = Map[String, String]

private[views] object EmailOwners:

  /** The emails of every customer but `except`. */
  def of(customers: List[CustomerView], except: Option[CustomerId]): EmailOwners =
    customers
      .filterNot(c => except.contains(c.id))
      .flatMap(c => (c.contact :: c.additionalContacts).map(_.email.value.toLowerCase -> CustomerUi.displayName(c)))
      .toMap

/** Inputs of one contact person; field ids are `<id>-first`, `<id>-email`, … `takenInForm` holds the emails of the
  * contacts listed before this one.
  */
private[views] final class ContactFields(
    id: String,
    initial: Option[ContactPerson],
    owners: Signal[EmailOwners],
    takenInForm: Signal[Set[String]] = Val(Set.empty)
):
  val firstName = Field(s"$id-first", initial.fold("")(_.firstName.value), DomainRules.nonEmpty)
  val lastName  = Field(s"$id-last", initial.fold("")(_.lastName.value), DomainRules.nonEmpty)
  val email     = Field.dynamic(
    s"$id-email",
    VarRef(initial.fold("")(_.email.value)),
    owners.combineWithFn(takenInForm)(ContactFields.uniqueEmail)
  )
  val phone     = Field(s"$id-phone", initial.flatMap(_.phone).fold("")(_.value), ContactFields.phoneAsTyped.optional)
  val roleTitle = Field(s"$id-role", initial.flatMap(_.roleTitle).fold("")(_.value), DomainRules.nonEmpty.optional)

  def fields: Seq[Field[?, ?]] = Seq(firstName, lastName, email, phone, roleTitle)

  def result: Either[FieldIssue, ContactPerson] =
    for
      first <- firstName.result
      last  <- lastName.result
      mail  <- email.result
      tel   <- phone.result
      role  <- roleTitle.result
    yield ContactPerson(first, last, mail, tel, role)

  def ui(withRole: Signal[Boolean] = Val(true))(using i18n: AppI18n[?]): HtmlElement =
    FormLayout.grid(2)(
      TextField(firstName).label(i18n.t("adm-cust-f-first")).required.placeholder("Tereza").ui,
      TextField(lastName).label(i18n.t("adm-cust-f-last")).required.placeholder("Králová").ui,
      TextField
        .email(email)
        .label(i18n.t("adm-cust-f-email"))
        .required
        .placeholder("tereza@ateliernova.cz")
        .autoComplete("off")
        .ui,
      TextField
        .phone(phone)
        .label(i18n.t("adm-cust-f-phone"))
        .placeholder("+420 601 234 567")
        .autoComplete("off")
        .ui,
      TextField(roleTitle)
        .label(i18n.t("adm-cust-f-role"))
        .placeholder(i18n.t("adm-cust-f-role-example"))
        .ui
        .amend(hidden <-- withRole.map(!_))
    )

private[views] object ContactFields:

  private def uniqueEmail(owners: EmailOwners, takenInForm: Set[String]): Rule[String, EmailAddress] =
    DomainRules.email.andThen(
      Rule(email =>
        if takenInForm.contains(email.value) then Left(FieldIssue.App("err-cust-email-duplicate"))
        else
          owners.get(email.value).toLeft(email).left.map { owner =>
            FieldIssue.App("err-cust-email-taken", Map("owner" -> owner))
          }
      )
    )

  /** Checked like any phone number, kept in the typed grouping. */
  private val phoneAsTyped: Rule[String, NonEmptyString] =
    Rule(raw => Rule.phone(raw).map(_ => NonEmptyString.unsafe(raw.trim)))

/** Inputs of one postal address (`<id>-street`, `<id>-city`, …). */
private[views] final class AddressFields(id: String, initial: Option[Address]):
  val street      = Field(s"$id-street", initial.fold("")(_.street.value), DomainRules.nonEmpty)
  val city        = Field(s"$id-city", initial.fold("")(_.city.value), DomainRules.nonEmpty)
  val postalCode  = Field(s"$id-postal", initial.fold("")(_.postalCode.value), DomainRules.nonEmpty)
  val countryCode = Field(
    s"$id-country",
    initial.fold("CZ")(_.countryCode.value),
    DomainRules.nonEmpty.map(code => NonEmptyString.unsafe(code.value.toUpperCase))
  )

  def fields: Seq[Field[?, ?]] = Seq(street, city, postalCode, countryCode)

  /** Whether the Czech rules for company numbers apply. */
  val isCzech: Signal[Boolean] = countryCode.raw.mapDistinct(CzechBusinessIds.isCzech)

  def fill(address: Address): UIO[Unit] =
    street.set(address.street.value) *> city.set(address.city.value) *>
      postalCode.set(address.postalCode.value) *> countryCode.set(address.countryCode.value)

  def result: Either[FieldIssue, Address] =
    for
      s <- street.result
      c <- city.result
      p <- postalCode.result
      n <- countryCode.result
    yield Address(s, c, p, n)

  def ui(using i18n: AppI18n[?]): HtmlElement =
    FormLayout.grid(2)(
      TextField(street).label(i18n.t("adm-cust-f-street")).required.placeholder("Vinohradská 12").ui,
      TextField(city).label(i18n.t("adm-cust-f-city")).required.placeholder("Praha").ui,
      TextField(postalCode).label(i18n.t("adm-cust-f-postal")).required.placeholder("120 00").ui,
      TextField(countryCode).label(i18n.t("adm-cust-f-country")).required.placeholder("CZ").ui
    )

/** Inputs of the company identity with registry (ARES) autofill. For a Czech company IČO and DIČ follow the rules the
  * server enforces too.
  *
  * @param onFound
  *   receives a registry hit after the company fields took it over
  */
private[views] final class CompanyFields(
    id: String,
    initial: Option[CompanyProfile],
    isCzech: Signal[Boolean],
    lookup: CompanyLookup.Lookup,
    onFound: RegisteredCompany => UIO[Unit] = _ => ZIO.unit
):
  import CompanyFields.*

  val registrationNumber = Field.dynamic(
    s"$id-regno",
    VarRef(initial.fold("")(_.registrationNumber.value)),
    isCzech.map(if _ then CzechNumber else DomainRules.nonEmpty)
  )
  val legalName = Field(s"$id-name", initial.fold("")(_.legalName.value), DomainRules.nonEmpty)
  val vatId     = Field.dynamic(
    s"$id-vat",
    VarRef(initial.flatMap(_.vatId).fold("")(_.value)),
    isCzech.map(czech => (if czech then CzechVatId else DomainRules.nonEmpty).optional)
  )

  val registry: CompanyLookup.Controller = CompanyLookup.Controller.over(
    registrationNumber.raw,
    lookup,
    company =>
      registrationNumber.set(company.registrationNumber.value) *>
        legalName.set(company.legalName.value) *>
        vatId.set(company.vatId.fold("")(_.value)) *>
        onFound(company)
  )

  def fields: Seq[Field[?, ?]] = Seq(registrationNumber, legalName, vatId)

  def result: Either[FieldIssue, CompanyIdentity] =
    for
      number <- registrationNumber.result
      name   <- legalName.result
      vat    <- vatId.result
    yield CompanyIdentity(name, number, vat)

  /** The number comes first: a registry hit fills the rest, which stays editable. */
  def ui(using i18n: AppI18n[Language]): HtmlElement =
    FormLayout.grid(2)(
      CompanyLookup
        .field(
          i18n,
          registry,
          label = i18n.t("adm-cust-f-regno"),
          placeholder = "28991125",
          required = true,
          issue = registrationNumber.visibleIssue,
          id = registrationNumber.id,
          onBlur = registrationNumber.touch
        )
        .amend(FormLayout.fullRow),
      TextField(legalName).label(i18n.t("adm-cust-f-company")).required.placeholder("Atelier Nova s.r.o.").ui,
      TextField(vatId).label(i18n.t("adm-cust-f-vat")).placeholder("CZ28991125").ui
    )

private[views] object CompanyFields:
  private val CzechNumber: Rule[String, NonEmptyString] =
    DomainRules.ico.map(number => NonEmptyString.unsafe(number.value))
  private val CzechVatId: Rule[String, NonEmptyString] = DomainRules.dic.map(NonEmptyString.unsafe)
