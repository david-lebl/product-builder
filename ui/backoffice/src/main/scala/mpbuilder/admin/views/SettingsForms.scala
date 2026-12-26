package mpbuilder.admin.views

import kyo.*
import mpbuilder.admin.form.AdminRules
import mpbuilder.admin.state.{BackofficeState, FieldErrors}
import mpbuilder.backoffice.BackofficeError
import mpbuilder.identity.{CreateStaffCmd, EmployeeRole, IdentityError}
import mpbuilder.ordering.{BankAccountConfig, CourierServiceOption, DeliveryOptionId, ShopPickupLocation}
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.{Button, FormLayout, NumberField, SelectField, TextField}
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.shared.form.DomainRules

/** Adds a staff member. */
final private[views] class StaffForm private (
    state: BackofficeState,
    val name: FormField[String, NonEmptyString],
    val email: FormField[String, EmailAddress],
    val password: FormField[String, NonEmptyString],
    val role: FormField[EmployeeRole, EmployeeRole],
    val form: Form
):
  def submit: Unit < Async =
    form.submit(
      for
        n <- name.valid
        e <- email.valid
        p <- password.valid
        r <- role.valid
      yield CreateStaffCmd(EmployeeId.unsafe(s"emp-${e.value.takeWhile(_ != '@').toLowerCase}"), n, e, Set(r), p)
    )(cmd => state.createStaffMember(cmd, fieldErrors).map(added => if added then form.reset else Kyo.unit))

  private val fieldErrors: FieldErrors =
    case BackofficeError.IdentityFailure(IdentityError.CredentialAlreadyExists(_)) =>
      email.fail(FieldIssue.App("adm-set-f-email-used"))

  def ui: UI =
    given AppI18n[Language] = state.i18n
    val t                   = state.i18n.t(_: String)
    FormLayout.form(submit)(
      FormLayout.row(
        TextField(name, t("adm-set-f-name")).required.placeholder("Lukáš Novotný").ui,
        TextField(email, t("adm-set-f-email")).email.required.placeholder("lukas@printshop.cz").autocomplete("off").ui,
        TextField(password, t("adm-set-f-password")).required.autocomplete("off").ui,
        SelectField(role, t("adm-set-f-role"))(EmployeeRole.values.toSeq)(_.toString).ui
      ),
      FormLayout.actions(Button(t("adm-set-staff-add")).primary.small.submit.busy(form.busy).ui)
    )
end StaffForm

private[views] object StaffForm:
  def init(state: BackofficeState): StaffForm < Sync =
    for
      name     <- FormField.text("adm-staff-name", DomainRules.nonEmpty)
      email    <- FormField.text("adm-staff-email", DomainRules.email)
      password <- FormField.text("adm-staff-password", DomainRules.nonEmpty, "staff1234")
      role     <- FormField.init("adm-staff-role", EmployeeRole.Operator, Rule.any[EmployeeRole])
      form     <- Form.init(state.loaders)(name, email, password, role)
    yield StaffForm(state, name, email, password, role, form)

/** A name in both languages; without a Czech one the English one stands for both. */
final private[views] class NameFields private (
    val en: FormField[String, NonEmptyString],
    val cs: FormField[String, Option[NonEmptyString]]
):
  def valid: LocalizedString < (Sync & Abort[FormInvalid]) =
    en.valid.map(name => cs.valid.map(own => LocalizedString(name.value, own.getOrElse(name).value)))

private[views] object NameFields:
  def init(prefix: String): NameFields < Sync =
    for
      en <- FormField.text(s"$prefix-name-en", DomainRules.nonEmpty)
      cs <- FormField.text(s"$prefix-name-cs", AdminRules.optionalText)
    yield NameFields(en, cs)

  val optionId: Rule[String, DeliveryOptionId] =
    DomainRules.nonEmpty.to(id => Result.succeed(DeliveryOptionId.unsafe(id.value)))

/** Adds a pickup location, or replaces the one with the same id. */
final private[views] class PickupForm private (
    state: BackofficeState,
    val id: FormField[String, DeliveryOptionId],
    val name: NameFields,
    val address: FormField[String, NonEmptyString],
    val form: Form
):
  def submit: Unit < Async =
    form.submit(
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
    )(loc => state.upsertPickupLocation(loc).map(saved => if saved then form.reset else Kyo.unit))

  def ui: UI =
    given AppI18n[Language] = state.i18n
    val t                   = state.i18n.t(_: String)
    FormLayout.form(submit)(
      FormLayout.row(
        TextField(id, t("adm-set-f-pickup-id")).required.placeholder("shop-ostrava").ui,
        TextField(name.en, t("adm-set-f-name-en")).required.placeholder("Ostrava Pick-Up Point").ui,
        TextField(name.cs, t("adm-set-f-name-cs")).placeholder("Výdejna Ostrava").ui,
        TextField(address, t("adm-set-f-address")).required.placeholder("Nádražní 15, Ostrava").ui
      ),
      FormLayout.actions(Button(t("adm-set-pickup-add")).primary.small.submit.busy(form.busy).ui)
    )
end PickupForm

private[views] object PickupForm:
  def init(state: BackofficeState): PickupForm < Sync =
    for
      id      <- FormField.text("adm-pickup-id", NameFields.optionId)
      name    <- NameFields.init("adm-pickup")
      address <- FormField.text("adm-pickup-address", DomainRules.nonEmpty)
      form    <- Form.init(state.loaders)(id, name.en, name.cs, address)
    yield PickupForm(state, id, name, address, form)

/** Adds a courier service, or replaces the one with the same id. */
final private[views] class CourierForm private (
    state: BackofficeState,
    val id: FormField[String, DeliveryOptionId],
    val name: NameFields,
    val currency: FormField[Currency, Currency],
    val fee: FormField[String, Money],
    val freeOver: FormField[String, Option[Money]],
    val form: Form
):
  def submit: Unit < Async =
    form.submit(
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
    )(option => state.upsertCourierOption(option).map(saved => if saved then form.reset else Kyo.unit))

  def ui: UI =
    given AppI18n[Language] = state.i18n
    val t                   = state.i18n.t(_: String)
    val unit                = currency.raw.map(_.toString)
    FormLayout.form(submit)(
      FormLayout.row(
        TextField(id, t("adm-set-f-courier-id")).required.placeholder("courier-ppl-czk").ui,
        TextField(name.en, t("adm-set-f-name-en")).required.placeholder("PPL Parcel CZ").ui,
        TextField(name.cs, t("adm-set-f-name-cs")).placeholder("PPL Balík ČR").ui
      ),
      FormLayout.row(
        SelectField(currency, t("adm-set-f-currency"))(Seq(Currency.CZK, Currency.USD))(_.toString).ui,
        NumberField(fee, t("adm-set-f-fee")).required.suffix(unit).ui,
        NumberField(freeOver, t("adm-set-f-free-over")).suffix(unit).ui
      ),
      FormLayout.actions(Button(t("adm-set-courier-add")).primary.small.submit.busy(form.busy).ui)
    )
end CourierForm

private[views] object CourierForm:
  def init(state: BackofficeState): CourierForm < Sync =
    for
      id       <- FormField.text("adm-courier-id", NameFields.optionId)
      name     <- NameFields.init("adm-courier")
      currency <- FormField.init("adm-courier-currency", Currency.CZK, Rule.any[Currency])
      fee      <- FormField.text("adm-courier-fee", DomainRules.money, "149")
      freeOver <- FormField.text("adm-courier-free-over", Rule.optional(DomainRules.money), "2500")
      form     <- Form.init(state.loaders)(id, name.en, name.cs, currency, fee, freeOver)
    yield CourierForm(state, id, name, currency, fee, freeOver, form)

/** Sets the bank account customers pay to in one currency. */
final private[views] class BankForm private (
    state: BackofficeState,
    val currency: FormField[Currency, Currency],
    val iban: FormField[String, NonEmptyString],
    val bic: FormField[String, Option[NonEmptyString]],
    val holder: FormField[String, NonEmptyString],
    val form: Form
):
  def load(cur: Currency, account: BankAccountConfig): Unit < Sync =
    for
      _ <- currency.load(cur)
      _ <- iban.load(account.iban.value)
      _ <- bic.load(account.bic.fold("")(_.value))
      _ <- holder.load(account.accountHolder.value)
    yield ()

  def submit: Unit < Async =
    form.submit(
      for
        c <- currency.valid
        i <- iban.valid
        b <- bic.valid
        h <- holder.valid
      yield (c, BankAccountConfig(iban = i, bic = b, accountHolder = h))
    )((cur, account) => state.upsertBankAccount(cur, account).unit)

  def ui: UI =
    given AppI18n[Language] = state.i18n
    val t                   = state.i18n.t(_: String)
    FormLayout.form(submit)(
      FormLayout.row(
        SelectField(currency, t("adm-set-f-currency"))(Seq(Currency.CZK, Currency.USD, Currency.EUR))(_.toString).ui,
        TextField(iban, "IBAN").required.placeholder("CZ6508000000192000145399").ui,
        TextField(bic, "BIC / SWIFT").placeholder("GIBACZPX").ui,
        TextField(holder, t("adm-set-f-holder")).required.placeholder("PrintCraft Studio s.r.o.").ui
      ),
      FormLayout.actions(Button(t("adm-set-bank-save")).primary.small.submit.busy(form.busy).ui)
    )
end BankForm

private[views] object BankForm:
  def init(state: BackofficeState): BankForm < Sync =
    for
      currency <- FormField.init("adm-bank-currency", Currency.CZK, Rule.any[Currency])
      iban     <- FormField.text("adm-bank-iban", DomainRules.nonEmpty)
      bic      <- FormField.text("adm-bank-bic", AdminRules.optionalText)
      holder   <- FormField.text("adm-bank-holder", DomainRules.nonEmpty)
      form     <- Form.init(state.loaders)(currency, iban, bic, holder)
    yield BankForm(state, currency, iban, bic, holder, form)
