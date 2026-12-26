package mpbuilder.admin.views

import zio.*
import com.raquo.laminar.api.L.{autoComplete, HtmlElement}
import mpbuilder.admin.form.AdminRules
import mpbuilder.admin.state.{BackofficeState, FieldErrors}
import mpbuilder.backoffice.BackofficeError
import mpbuilder.identity.{CreateStaffCmd, EmployeeRole, IdentityError}
import mpbuilder.ordering.{BankAccountConfig, CourierServiceOption, DeliveryOptionId, ShopPickupLocation}
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.{Button, FormLayout, NumberField, SelectField, TextField}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.shared.form.DomainRules

/** Adds a staff member. */
final private[views] class StaffForm(state: BackofficeState):
  val name     = FormField.text("adm-staff-name", DomainRules.nonEmpty)
  val email    = FormField.text("adm-staff-email", DomainRules.email)
  val password = FormField.text("adm-staff-password", DomainRules.nonEmpty, "staff1234")
  val role     = FormField("adm-staff-role", EmployeeRole.Operator, Rule.any[EmployeeRole])
  val form     = Form(name, email, password, role)

  def submit: UIO[Unit] =
    val cmd =
      for
        n <- name.valid
        e <- email.valid
        p <- password.valid
        r <- role.valid
      yield CreateStaffCmd(EmployeeId.unsafe(s"emp-${e.value.takeWhile(_ != '@').toLowerCase}"), n, e, Set(r), p)
    form.submit(cmd)(c => state.createStaffMember(c, fieldErrors).flatMap(form.reset.when(_).unit))

  private val fieldErrors: FieldErrors =
    case BackofficeError.IdentityFailure(IdentityError.CredentialAlreadyExists(_)) =>
      email.fail(FieldIssue.App("adm-set-f-email-used"))

  def ui: HtmlElement =
    given AppI18n[Language] = state.i18n
    val t                   = state.i18n.t(_: String)
    FormLayout.form(submit)(
      FormLayout.row(
        TextField(name, t("adm-set-f-name"))(_.required, _.placeholder := "Lukáš Novotný"),
        TextField(email, t("adm-set-f-email"))(
          _.email,
          _.required,
          _.placeholder := "lukas@printshop.cz",
          autoComplete := "off"
        ),
        TextField(password, t("adm-set-f-password"))(_.required, autoComplete := "off"),
        SelectField(role, t("adm-set-f-role"))(EmployeeRole.values.toSeq, _.toString)()
      ),
      FormLayout.actions(Button(t("adm-set-staff-add"))(_.primary, _.small, _.submit, _.busy <-- form.busy))
    )
end StaffForm

/** A name in both languages; without a Czech one the English one stands for both. */
final private[views] class NameFields(prefix: String):
  val en = FormField.text(s"$prefix-name-en", DomainRules.nonEmpty)
  val cs = FormField.text(s"$prefix-name-cs", AdminRules.optionalText)

  def valid: IO[FormInvalid, LocalizedString] =
    for name <- en.valid; own <- cs.valid yield LocalizedString(name.value, own.getOrElse(name).value)

private[views] object NameFields:
  val optionId: Rule[String, DeliveryOptionId] =
    DomainRules.nonEmpty.to(id => Right(DeliveryOptionId.unsafe(id.value)))

/** Adds a pickup location, or replaces the one with the same id. */
final private[views] class PickupForm(state: BackofficeState):
  val id      = FormField.text("adm-pickup-id", NameFields.optionId)
  val name    = NameFields("adm-pickup")
  val address = FormField.text("adm-pickup-address", DomainRules.nonEmpty)
  val form    = Form(id, name.en, name.cs, address)

  def submit: UIO[Unit] =
    val cmd =
      for
        i <- id.valid
        n <- name.valid
        a <- address.valid
      yield ShopPickupLocation(
        id = i,
        name = n,
        address = LocalizedString(a.value, a.value),
        openingHours = Some(LocalizedString("Mon–Fri 8:00–17:00", "Po–Pá 8:00–17:00")),
        isActive = true
      )
    form.submit(cmd)(loc => state.upsertPickupLocation(loc).flatMap(form.reset.when(_).unit))

  def ui: HtmlElement =
    given AppI18n[Language] = state.i18n
    val t                   = state.i18n.t(_: String)
    FormLayout.form(submit)(
      FormLayout.row(
        TextField(id, t("adm-set-f-pickup-id"))(_.required, _.placeholder := "shop-ostrava"),
        TextField(name.en, t("adm-set-f-name-en"))(_.required, _.placeholder := "Ostrava Pick-Up Point"),
        TextField(name.cs, t("adm-set-f-name-cs"))(_.placeholder := "Výdejna Ostrava"),
        TextField(address, t("adm-set-f-address"))(_.required, _.placeholder := "Nádražní 15, Ostrava")
      ),
      FormLayout.actions(Button(t("adm-set-pickup-add"))(_.primary, _.small, _.submit, _.busy <-- form.busy))
    )
end PickupForm

/** Adds a courier service, or replaces the one with the same id. */
final private[views] class CourierForm(state: BackofficeState):
  val id       = FormField.text("adm-courier-id", NameFields.optionId)
  val name     = NameFields("adm-courier")
  val currency = FormField("adm-courier-currency", Currency.CZK, Rule.any[Currency])
  val fee      = FormField.text("adm-courier-fee", DomainRules.money, "149")
  val freeOver = FormField.text("adm-courier-free-over", Rule.optional(DomainRules.money), "2500")
  val form     = Form(id, name.en, name.cs, currency, fee, freeOver)

  def submit: UIO[Unit] =
    val cmd =
      for
        i <- id.valid
        n <- name.valid
        c <- currency.valid
        f <- fee.valid
        o <- freeOver.valid
      yield CourierServiceOption(
        id = i,
        name = n,
        estimatedDelivery = LocalizedString("1–2 business days", "1–2 pracovní dny"),
        feeNet = f,
        currency = c,
        taxRate = TaxRate.czStandard,
        freeShippingThresholdNet = o.filter(_.value > 0)
      )
    form.submit(cmd)(option => state.upsertCourierOption(option).flatMap(form.reset.when(_).unit))

  def ui: HtmlElement =
    given AppI18n[Language] = state.i18n
    val t                   = state.i18n.t(_: String)
    val unit                = currency.raw.map(_.toString)
    FormLayout.form(submit)(
      FormLayout.row(
        TextField(id, t("adm-set-f-courier-id"))(_.required, _.placeholder := "courier-ppl-czk"),
        TextField(name.en, t("adm-set-f-name-en"))(_.required, _.placeholder := "PPL Parcel CZ"),
        TextField(name.cs, t("adm-set-f-name-cs"))(_.placeholder := "PPL Balík ČR")
      ),
      FormLayout.row(
        SelectField(currency, t("adm-set-f-currency"))(Seq(Currency.CZK, Currency.USD), _.toString)(),
        NumberField(fee, t("adm-set-f-fee"))(_.required, _.suffix <-- unit),
        NumberField(freeOver, t("adm-set-f-free-over"))(_.suffix <-- unit)
      ),
      FormLayout.actions(Button(t("adm-set-courier-add"))(_.primary, _.small, _.submit, _.busy <-- form.busy))
    )
end CourierForm

/** Sets the bank account customers pay to in one currency. */
final private[views] class BankForm(state: BackofficeState):
  val currency = FormField("adm-bank-currency", Currency.CZK, Rule.any[Currency])
  val iban     = FormField.text("adm-bank-iban", DomainRules.nonEmpty)
  val bic      = FormField.text("adm-bank-bic", AdminRules.optionalText)
  val holder   = FormField.text("adm-bank-holder", DomainRules.nonEmpty)
  val form     = Form(currency, iban, bic, holder)

  def load(cur: Currency, account: BankAccountConfig): UIO[Unit] =
    currency.load(cur) *> iban.load(account.iban.value) *> bic.load(account.bic.fold("")(_.value)) *>
      holder.load(account.accountHolder.value)

  def submit: UIO[Unit] =
    val cmd =
      for
        c <- currency.valid
        i <- iban.valid
        b <- bic.valid
        h <- holder.valid
      yield (c, BankAccountConfig(iban = i, bic = b, accountHolder = h))
    form.submit(cmd)((cur, account) => state.upsertBankAccount(cur, account))

  def ui: HtmlElement =
    given AppI18n[Language] = state.i18n
    val t                   = state.i18n.t(_: String)
    FormLayout.form(submit)(
      FormLayout.row(
        SelectField(currency, t("adm-set-f-currency"))(Seq(Currency.CZK, Currency.USD, Currency.EUR), _.toString)(),
        TextField(iban, "IBAN")(_.required, _.placeholder := "CZ6508000000192000145399"),
        TextField(bic, "BIC / SWIFT")(_.placeholder := "GIBACZPX"),
        TextField(holder, t("adm-set-f-holder"))(_.required, _.placeholder := "PrintCraft Studio s.r.o.")
      ),
      FormLayout.actions(Button(t("adm-set-bank-save"))(_.primary, _.small, _.submit, _.busy <-- form.busy))
    )
end BankForm
