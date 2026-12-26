package mpbuilder.admin.views.customers

import cats.data.EitherT
import cats.effect.IO
import cats.syntax.all.*
import com.raquo.laminar.api.L.{Span as _, *, given}
import mpbuilder.admin.state.{BackofficeState, FieldErrors}
import mpbuilder.admin.views.customers.CustomerDrafts.*
import mpbuilder.admin.views.customers.CustomerUi.*
import mpbuilder.backoffice.BackofficeError
import mpbuilder.customers.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.{Button, Controls, ErrorSummary, FormLayout, Icons, TextField}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.state.Ref

/** Customer registration form (rendered in the DataTable create pane). It lives in the state of the page, so a draft
  * survives when the page around it renders again.
  */
final private[views] class CustomerCreateForm(
    state: BackofficeState,
    onCreated: CustomerId => IO[Unit],
    onCancel: IO[Unit]
):
  import CustomerCreateForm.*

  val segment: Ref[CustomerSegment] = Ref.make(CustomerSegment.Business)

  private val isB2b     = segment.mapDistinct(_.isB2b)
  private val customers = state.customers.signal

  val contact = CustomerFields.Contact(
    "cust-new",
    customers.map(all => CustomerFields.emailRule(CustomerFields.emailOwners(all, except = None)))
  )
  val billing = CustomerFields.Location("cust-new")
  val company = CustomerFields.Company("cust-new", billing.country.raw, isB2b, state.lookupCompany)(
    _.address.traverse_(billing.load)
  )

  /** Empty means the [[idPreview]]. */
  val customId = FormField.dynamic("cust-new-id", "", customers.map(all => idRule(all.map(_.id.value).toSet)))

  val form = Form((company.all ++ contact.all ++ billing.all :+ customId)*)

  /** The id an empty "Customer ID" field leads to. */
  val idPreview: Signal[String] =
    Signal.combineWithFn(
      segment.signal,
      company.name.raw,
      contact.firstName.raw,
      contact.lastName.raw,
      contact.email.raw,
      customers
    )((seg, name, first, last, email, all) => suggestedId(seg, name, s"$first $last", email, all.map(_.id.value).toSet))

  def submit: IO[Unit] =
    form.submit(command)(cmd =>
      state.registerCustomer(cmd, fieldErrors).flatMap(_.traverse_(id => reset *> onCreated(id)))
    )

  private def command: EitherT[IO, FormInvalid, RegisterCustomerCmd] =
    for
      seg <- EitherT.liftF(segment.get)
      // Read in the order of the page: the first invalid field gets the focus
      profile <- if seg.isB2b then company.valid.map(Option(_)) else EitherT.pure[IO, FormInvalid](None)
      person  <- contact.valid
      address <- billing.valid
      own     <- customId.valid
      preview <- EitherT.liftF(idPreview.current)
    yield RegisterCustomerCmd(
      id = own.getOrElse(CustomerId.unsafe(preview)),
      segment = seg,
      company = profile.map(_(contactPersonName(person))),
      contact = if seg.isB2b then person else person.copy(roleTitle = None),
      billingAddress = address
    )

  private val fieldErrors: FieldErrors =
    case BackofficeError.CustomerFailure(CustomerError.EmailAlreadyRegistered(_)) =>
      contact.email.fail(FieldIssue.App("adm-cust-email-registered"))
    case BackofficeError.CustomerFailure(CustomerError.CustomerIdAlreadyExists(_))  => customId.fail(IdTaken)
    case BackofficeError.CustomerFailure(CustomerError.InvalidCompanyIdentifier(_)) =>
      company.regNo.fail(CustomerFields.InvalidRegNo)

  def reset: IO[Unit] = form.reset *> company.lookup.reset *> segment.set(CustomerSegment.Business)

  /** One element for the life of the page: when the page renders again, it moves with the text being typed. */
  lazy val ui: HtmlElement =
    given AppI18n[Language] = state.i18n
    val t                   = state.i18n.t(_: String)
    // Built once: a region builds its content again on every mount, which would replace the inputs
    val companySection = FormLayout.section(t("adm-cust-sec-company"))(company.ui)

    FormLayout.form(submit)(
      segmentChoice,
      ErrorSummary(form)(
        company.regNo      -> t("adm-cust-f-regno"),
        company.name       -> t("adm-cust-f-company"),
        company.vatId      -> t("adm-cust-f-vat"),
        contact.firstName  -> t("adm-cust-f-first"),
        contact.lastName   -> t("adm-cust-f-last"),
        contact.email      -> t("adm-cust-f-email"),
        contact.phone      -> t("adm-cust-f-phone"),
        billing.street     -> t("adm-cust-f-street"),
        billing.city       -> t("adm-cust-f-city"),
        billing.postalCode -> t("adm-cust-f-postal"),
        billing.country    -> t("adm-cust-f-country"),
        customId           -> t("adm-cust-f-id")
      ),
      UI.when(isB2b)(companySection),
      FormLayout.section(t("adm-cust-main-contact"))(contact.ui(withRole = isB2b)),
      FormLayout.section(t("adm-cust-billing"))(billing.ui),
      TextField(customId, t("adm-cust-f-id"))(
        _.placeholder := "cust-…",
        _.help <-- idPreview.flatMapSwitch(id => state.i18n.t("adm-cust-f-id-help", Map("id" -> id)))
      ),
      FormLayout.actions(
        Button(t("adm-cust-create-submit"))(_.primary, _.submit, _.icon := Icon.Check, _.busy <-- form.busy),
        Button(t("adm-cat-cancel"))(_.ghost, onClick.run(reset *> onCancel))
      )
    )
  end ui

  private def segmentChoice: UI =
    segment.combineLatest(state.i18n.language).render { (seg, lang) =>
      val isCs = lang == Language.Cs
      div(
        cls := "mp-stack-sm",
        span(cls := "mp-label", state.i18n.t("adm-cust-f-segment")),
        Controls.segmented[CustomerSegment](
          options = List(CustomerSegment.Business, CustomerSegment.Agency, CustomerSegment.Individual)
            .map(s => s -> span(segmentLabel(s, lang))),
          current = seg,
          onSelect = segment.set(_),
          fullWidth = true,
          ariaLabel = if isCs then "Typ zákazníka" else "Customer type"
        ),
        div(
          cls := "mp-cust-inline-note",
          Icons(Icon.Info, 14),
          span(
            flex := "1 1 0",
            if seg.isB2b then
              if isCs then
                "Firemní účet začíná ve stavu „Čeká na schválení“. Po schválení lze nastavit fakturu se splatností."
              else "Business accounts start as Pending approval. Once approved you can grant invoice terms."
            else if isCs then "Účet jednotlivce je aktivní ihned, platí vždy předem."
            else "Individual accounts are active immediately and always pay upfront."
          )
        )
      )
    }

end CustomerCreateForm

private[views] object CustomerCreateForm:

  private val IdTaken: FieldIssue = FieldIssue.App("adm-cust-id-taken")

  private def idRule(taken: Set[String]): Rule[String, Option[CustomerId]] =
    Rule.optional(Rule.required.to { id =>
      if !isValidId(id) then Left(FieldIssue.App("adm-cust-id-format"))
      else if taken.contains(id) then Left(IdTaken)
      else Right(CustomerId.unsafe(id))
    })
