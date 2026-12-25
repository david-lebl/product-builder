package mpbuilder.admin.views.customers

import kyo.*
import kyo.UI.*
import mpbuilder.admin.state.{BackofficeState, FieldErrors}
import mpbuilder.backoffice.BackofficeError
import mpbuilder.customers.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.{Button, Controls, FormLayout, NumberField, SelectField}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.SignalOps.{mapDistinct, prompt}
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.theme.KitTheme.*

/** Payment terms of a customer: prepaid, or an invoice with due days and a credit limit. */
final private[views] class PaymentTermsForm private (
    state: BackofficeState,
    val kind: FormField[PaymentTermsForm.Kind, PaymentTermsForm.Kind],
    val dueDays: FormField[String, Int],
    val limit: FormField[String, BigDecimal],
    val currency: FormField[Currency, Currency],
    val form: Form
):
  import PaymentTermsForm.*

  def load(terms: PaymentTerms): Unit < Sync =
    val (k, days, amount, cur) = terms match
      case PaymentTerms.PrepaidOnly          => (Kind.Prepaid, 14, BigDecimal(50000), Currency.CZK)
      case PaymentTerms.NetInvoice(d, price) => (Kind.Net, d, price.amount.value, price.currency)
    for
      _ <- form.reset
      _ <- kind.load(k)
      _ <- dueDays.load(days.toString)
      _ <- limit.load(amount.bigDecimal.stripTrailingZeros.toPlainString)
      _ <- currency.load(cur)
    yield ()

  def submit(id: CustomerId): Unit < Async =
    form.submit(command) { terms =>
      state
        .grantCustomerPaymentTerms(id, terms, fieldErrors)
        .map(ok =>
          state.selectedCustomer.get
            .map(open => if ok && open.forall(_.customer.id == id) then load(terms) else Kyo.unit)
        )
    }

  private def command: PaymentTerms < (Async & Abort[FormInvalid]) =
    kind.valid.map {
      case Kind.Prepaid => PaymentTerms.PrepaidOnly
      case Kind.Net     =>
        for
          days   <- dueDays.valid
          amount <- limit.valid
          cur    <- currency.valid
        yield PaymentTerms.NetInvoice(days, Price(Money(amount), cur))
    }

  private val fieldErrors: FieldErrors =
    case BackofficeError.CustomerFailure(CustomerError.InvalidCreditTerms(_)) =>
      limit.fail(FieldIssue.App("adm-cust-limit-positive"))

  /** Hidden invoice fields do not count as a change. */
  private val changed: Signal[Boolean] =
    kind.dirty
      .combineLatest(kind.raw)
      .combineLatest(form.isDirty)
      .mapDistinct { case ((kindChanged, k), any) => kindChanged || (k == Kind.Net && any) }
      .prompt

  def ui(id: CustomerId): UI =
    given AppI18n[Language] = state.i18n
    val t                   = state.i18n.t(_: String)
    FormLayout.form(submit(id))(
      kind.raw.combineLatest(state.i18n.language).render { (current, lang) =>
        Controls.segmented[Kind](
          options = List(Kind.Prepaid -> span(t("adm-cust-terms-prepaid")), Kind.Net -> span(t("adm-cust-terms-net"))),
          current = current,
          onSelect = kind.edit(_),
          fullWidth = true,
          ariaLabel = if lang == Language.Cs then "Typ platebních podmínek" else "Payment terms type"
        )
      },
      kind.raw.render {
        case Kind.Prepaid => span(t("adm-cust-terms-prepaid-note")).style(smallText)
        case Kind.Net     =>
          UI.fragment(
            FormLayout.row(
              NumberField(dueDays, t("adm-cust-f-due")).whole.required.suffix(t("adm-cust-days")).ui,
              NumberField(limit, t("adm-cust-f-limit")).required
                .suffix(currency.raw.map(_.toString))
                .ui,
              SelectField(currency, t("adm-cust-f-currency"))(Currency.values.toSeq)(_.toString).ui
            ),
            div.style(rowWrap)(
              span(t("adm-cust-due-quick")).style(smallText),
              dueDays.raw.render { days =>
                UI.fragment(
                  List(7, 14, 30, 60).map { n =>
                    button
                      .cssClass(if days.trim == n.toString then "mp-pill-active" else "mp-pill")
                      .onClick(dueDays.edit(n.toString))(s"$n")
                  }*
                )
              }
            )
          )
      },
      UI.when(changed)(
        FormLayout.actions(
          Button(t("adm-cust-save-terms")).primary.small.submit.icon(Icon.Check).busy(form.busy).ui,
          Button(t("adm-cust-reset")).ghost.small.onClick(form.reset).ui
        )
      )
    )
end PaymentTermsForm

private[views] object PaymentTermsForm:

  enum Kind derives CanEqual:
    case Prepaid, Net

  def init(state: BackofficeState): PaymentTermsForm < Sync =
    for
      kind <- FormField.init("cust-terms-kind", Kind.Prepaid, Rule.any[Kind])
      net = kind.raw.map(_ == Kind.Net)
      dueDays  <- FormField.text("cust-terms-days", Rule.int(min = Some(1), max = Some(90)), active = net)
      limit    <- FormField.text("cust-terms-limit", positive, active = net)
      currency <- FormField.init("cust-terms-currency", Currency.CZK, Rule.any[Currency], net)
      form     <- Form.init(state.loaders)(kind, dueDays, limit, currency)
    yield PaymentTermsForm(state, kind, dueDays, limit, currency, form)

  private val positive: Rule[String, BigDecimal] =
    Rule.decimal().to(n => if n > 0 then Result.succeed(n) else Result.fail(FieldIssue.App("adm-cust-limit-positive")))
