package mpbuilder.admin.views.customers

import cats.data.EitherT
import cats.effect.IO
import cats.syntax.all.*
import com.raquo.laminar.api.L.{Span as _, *, given}
import mpbuilder.admin.form.AdminRules
import mpbuilder.admin.state.{BackofficeState, FieldErrors}
import mpbuilder.backoffice.BackofficeError
import mpbuilder.customers.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.{Button, Controls, FormLayout, NumberField, SelectField}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.state.Ref

/** Payment terms of a customer: prepaid, or an invoice with due days and a credit limit. */
final private[views] class PaymentTermsForm(state: BackofficeState):
  import PaymentTermsForm.*

  /** Whose terms the fields show. */
  private val customer: Ref[Option[CustomerId]] = Ref.make(None)

  val kind        = FormField("cust-terms-kind", Kind.Prepaid, Rule.any[Kind])
  private val net = kind.raw.map(_ == Kind.Net)

  val dueDays  = FormField.text("cust-terms-days", Rule.int(min = Some(1), max = Some(90)), active = net)
  val limit    = FormField.text("cust-terms-limit", AdminRules.positiveMoney, active = net)
  val currency = FormField("cust-terms-currency", Currency.CZK, Rule.any[Currency], net)
  val form     = Form(kind, dueDays, limit, currency)

  def load(id: CustomerId, terms: PaymentTerms): IO[Unit] =
    val (k, days, amount, cur) = terms match
      case PaymentTerms.PrepaidOnly          => (Kind.Prepaid, 14, BigDecimal(50000), Currency.CZK)
      case PaymentTerms.NetInvoice(d, price) => (Kind.Net, d, price.amount.value, price.currency)
    customer.set(Some(id)) *> form.reset *> kind.load(k) *> dueDays.load(days.toString) *>
      limit.load(amount.bigDecimal.stripTrailingZeros.toPlainString) *> currency.load(cur)

  def submit: IO[Unit] =
    customer.get.flatMap(_.traverse_ { id =>
      form.submit(command)(terms =>
        for
          saved <- state.grantCustomerPaymentTerms(id, terms, fieldErrors)
          // Meanwhile another customer may be open
          open <- customer.get
          _    <- load(id, terms).whenA(saved && open.contains(id))
        yield ()
      )
    })

  private def command: EitherT[IO, FormInvalid, PaymentTerms] =
    kind.valid.flatMap {
      case Kind.Prepaid => EitherT.pure(PaymentTerms.PrepaidOnly)
      case Kind.Net     =>
        (dueDays.valid, limit.valid, currency.valid).mapN((days, amount, cur) =>
          PaymentTerms.NetInvoice(days, Price(amount, cur))
        )
    }

  private val fieldErrors: FieldErrors =
    case BackofficeError.CustomerFailure(CustomerError.InvalidCreditTerms(_)) =>
      limit.fail(FieldIssue.App("adm-form-amount-positive"))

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
      kind.raw.combineLatest(state.i18n.language).render { (current, lang) =>
        Controls.segmented[Kind](
          options = List(Kind.Prepaid -> span(t("adm-cust-terms-prepaid")), Kind.Net -> span(t("adm-cust-terms-net"))),
          current = current,
          onSelect = k => IO(kind.edit(k)),
          fullWidth = true,
          ariaLabel = if lang == Language.Cs then "Typ platebních podmínek" else "Payment terms type"
        )
      },
      kind.raw.render {
        case Kind.Prepaid => span(cls := "mp-small", t("adm-cust-terms-prepaid-note"))
        case Kind.Net     =>
          UI.fragment(
            invoiceFields,
            div(
              cls := "mp-row-wrap",
              span(cls := "mp-small", t("adm-cust-due-quick")),
              List(7, 14, 30, 60).map { n =>
                button(
                  typ := "button",
                  cls <-- dueDays.raw.map(days => if days.trim == n.toString then "mp-pill-active" else "mp-pill"),
                  onClick --> (_ => dueDays.edit(n.toString)),
                  n.toString
                )
              }
            )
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
