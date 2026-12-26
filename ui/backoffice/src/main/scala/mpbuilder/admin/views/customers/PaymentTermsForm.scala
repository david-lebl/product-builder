package mpbuilder.admin.views.customers

import zio.*
import com.raquo.laminar.api.L.{Button as _, Span as _, *, given}
import mpbuilder.admin.form.AdminRules
import mpbuilder.admin.state.{BackofficeState, FieldErrors}
import mpbuilder.backoffice.BackofficeError
import mpbuilder.customers.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.{Button, FormLayout, NumberField, RadioGroup, SelectField}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*

/** Payment terms of a customer: prepaid, or an invoice with due days and a credit limit. */
final private[views] class PaymentTermsForm(state: BackofficeState):
  import PaymentTermsForm.*

  /** Whose terms the fields show. */
  private val customer: VarRef[Option[CustomerId]] = VarRef(None)

  val kind        = FormField("cust-terms-kind", Kind.Prepaid, Rule.any[Kind])
  private val net = kind.raw.map(_ == Kind.Net)

  val dueDays  = FormField.text("cust-terms-days", Rule.int(min = Some(1), max = Some(90)), active = net)
  val limit    = FormField.text("cust-terms-limit", AdminRules.positiveMoney, active = net)
  val currency = FormField("cust-terms-currency", Currency.CZK, Rule.any[Currency], net)
  val form     = Form(kind, dueDays, limit, currency)

  def load(id: CustomerId, terms: PaymentTerms): UIO[Unit] =
    val (k, days, amount, cur) = terms match
      case PaymentTerms.PrepaidOnly          => (Kind.Prepaid, 14, BigDecimal(50000), Currency.CZK)
      case PaymentTerms.NetInvoice(d, price) => (Kind.Net, d, price.amount.value, price.currency)
    customer.set(Some(id)) *> form.reset *> kind.load(k) *> dueDays.load(days.toString) *>
      limit.load(amount.bigDecimal.stripTrailingZeros.toPlainString) *> currency.load(cur)

  def submit: UIO[Unit] =
    customer.get.flatMap(ZIO.foreachDiscard(_) { id =>
      form.submit(command)(terms =>
        for
          saved <- state.grantCustomerPaymentTerms(id, terms, fieldErrors)
          // Meanwhile another customer may be open
          open <- customer.get
          _    <- load(id, terms).when(saved && open.contains(id))
        yield ()
      )
    })

  private def command: IO[FormInvalid, PaymentTerms] =
    kind.valid.flatMap {
      case Kind.Prepaid => ZIO.succeed(PaymentTerms.PrepaidOnly)
      case Kind.Net     =>
        for
          days   <- dueDays.valid
          amount <- limit.valid
          cur    <- currency.valid
        yield PaymentTerms.NetInvoice(days, Price(amount, cur))
    }

  private val fieldErrors: FieldErrors =
    case BackofficeError.CustomerFailure(CustomerError.InvalidCreditTerms(_)) =>
      limit.fail(FieldIssue.App("adm-form-amount-positive"))

  /** [[dueDays]] while they are one of the usual numbers. */
  private val quickDays: FieldPort[Option[Int]] =
    FieldPort.of("cust-terms-days-quick", dueDays.raw.map(_.trim.toIntOption))(days =>
      ZIO.succeed(days.foreach(n => dueDays.edit(n.toString)))
    )

  /** Hidden invoice fields do not count as a change. */
  private val changed: Signal[Boolean] =
    Signal.combineWithFn(kind.dirty, kind.raw, form.isDirty)((kindChanged, k, any) =>
      kindChanged || (k == Kind.Net && any)
    )

  /** One element for the life of the page: when the page renders again, it moves with the text being typed. */
  lazy val ui: HtmlElement =
    given AppI18n[Language] = state.i18n
    val t                   = state.i18n.t(_: String)
    // Built once: a region builds its content again on every mount, which would replace the inputs
    val invoiceFields = FormLayout.row(
      NumberField(dueDays, t("adm-cust-f-due"))(_.whole, _.required, _.suffix <-- t("adm-cust-days")),
      NumberField(limit, t("adm-cust-f-limit"))(_.required, _.suffix <-- currency.raw.map(_.toString)),
      SelectField(currency, t("adm-cust-f-currency"))(Currency.values.toSeq, _.toString)()
    )
    FormLayout.form(submit)(
      RadioGroup(kind, t("adm-cust-terms-label"))(
        Kind.values.toSeq,
        {
          case Kind.Prepaid => t("adm-cust-terms-prepaid")
          case Kind.Net     => t("adm-cust-terms-net")
        }
      )(_.segmented, _.hideLabel, _.compact),
      kind.raw.render {
        case Kind.Prepaid => span(cls := "mp-small", t("adm-cust-terms-prepaid-note"))
        case Kind.Net     =>
          UI.fragment(
            invoiceFields,
            RadioGroup.optional(quickDays, t("adm-cust-due-quick"))(Seq(7, 14, 30, 60), _.toString)(_.pills, _.small)
          )
      },
      UI.when(changed)(
        FormLayout.actions(
          Button(t("adm-cust-save-terms"))(
            _.primary,
            _.small,
            _.submit,
            _.icon := Icon.Check,
            _.busy <-- form.busy
          ),
          Button(t("adm-cust-reset"))(_.ghost, _.small, onClick.run(form.reset))
        )
      )
    )
end PaymentTermsForm

private[views] object PaymentTermsForm:

  enum Kind derives CanEqual:
    case Prepaid, Net
