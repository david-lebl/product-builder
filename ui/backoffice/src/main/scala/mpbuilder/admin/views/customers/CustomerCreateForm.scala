package mpbuilder.admin.views.customers

import kyo.*
import kyo.UI.*
import kyo.Style.*
import mpbuilder.admin.state.{BackofficeState, FieldErrors}
import mpbuilder.admin.views.customers.CustomerDrafts.*
import mpbuilder.admin.views.customers.CustomerUi.*
import mpbuilder.backoffice.BackofficeError
import mpbuilder.customers.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.{Button, Controls, ErrorSummary, FormLayout, Icons, TextField}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.SignalOps.prompt
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.theme.KitTheme.*

/** Customer registration form (rendered in the DataTable create pane). Its fields live in the page's [[Session]], so
  * they keep their values when the page around them renders again.
  */
private[views] object CustomerCreateForm:

  final class Session private[CustomerCreateForm] (
      state: BackofficeState,
      val segment: SignalRef[CustomerSegment],
      val company: CustomerFields.Company,
      val contact: CustomerFields.Contact,
      val billing: CustomerFields.Location,
      /** Empty means the [[suggestedId]]. */
      val customId: FormField[String, Option[CustomerId]],
      val form: Form
  ):
    /** The id an empty "Customer ID" field leads to. */
    val idPreview: Signal[String] =
      segment
        .combineLatest(company.name.raw)
        .combineLatest(contact.firstName.raw)
        .combineLatest(contact.lastName.raw)
        .combineLatest(contact.email.raw)
        .combineLatest(state.customers)
        .map { case (((((seg, name), first), last), email), all) =>
          suggestedId(seg, name, s"$first $last", email, all.map(_.id.value).toSet)
        }

    def submit(onCreated: CustomerId => Unit < Async): Unit < Async =
      form.submit(command) { cmd =>
        state.registerCustomer(cmd, fieldErrors).map {
          case Some(id) => reset.andThen(onCreated(id))
          case None     => Kyo.unit
        }
      }

    private def command: RegisterCustomerCmd < (Async & Abort[FormInvalid]) =
      for
        seg <- segment.get
        // Read in the order of the page: the first invalid field gets the focus
        profile <- if seg.isB2b then company.valid.map(Some(_)) else Kyo.lift(None)
        person  <- contact.valid
        address <- billing.valid
        own     <- customId.valid
        preview <- idPreview.current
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

    def reset: Unit < Sync =
      for
        _ <- form.reset
        _ <- company.lookup.reset
        _ <- segment.set(CustomerSegment.Business)
      yield ()
  end Session

  private val IdTaken: FieldIssue = FieldIssue.App("adm-cust-id-taken")

  private def idRule(taken: Set[String]): Rule[String, Option[CustomerId]] =
    Rule.optional(Rule.required.to { id =>
      if !isValidId(id) then Result.fail(FieldIssue.App("adm-cust-id-format"))
      else if taken.contains(id) then Result.fail(IdTaken)
      else Result.succeed(CustomerId.unsafe(id))
    })

  object Session:
    def init(state: BackofficeState): Session < Sync =
      val customers = state.customers
      for
        segment <- Signal.initRef[CustomerSegment](CustomerSegment.Business)
        contact <- CustomerFields.Contact.init(
          "cust-new",
          customers.map(all => CustomerFields.emailRule(CustomerFields.emailOwners(all, except = None)))
        )
        billing <- CustomerFields.Location.init("cust-new")
        company <- CustomerFields.Company.init(
          "cust-new",
          billing.country.raw,
          active = segment.map(_.isB2b),
          state.lookupCompany,
          state.loaders
        )(found => found.address.fold(Kyo.unit)(billing.load))
        customId <- FormField.dynamic("cust-new-id", "", customers.map(all => idRule(all.map(_.id.value).toSet)))
        form     <- Form.init(state.loaders)((company.all ++ contact.all ++ billing.all :+ customId)*)
      yield Session(state, segment, company, contact, billing, customId, form)

  def render(
      state: BackofficeState,
      session: Session,
      lang: Language,
      onCreated: CustomerId => Unit < Async,
      onCancel: Unit < Async
  ): UI =
    given AppI18n[Language] = state.i18n
    val isCs                = lang == Language.Cs
    val t                   = state.i18n.t(_: String)

    val segmentBlock: UI =
      session.segment.render { seg =>
        div.style(stackSm)(
          span(t("adm-cust-f-segment")).style(labelStyle),
          Controls.segmented[CustomerSegment](
            options = List(CustomerSegment.Business, CustomerSegment.Agency, CustomerSegment.Individual).map(s =>
              s -> span(segmentLabel(s, lang))
            ),
            current = seg,
            onSelect = s => session.segment.set(s),
            fullWidth = true,
            ariaLabel = if isCs then "Typ zákazníka" else "Customer type"
          ),
          div.cssClass("mp-cust-inline-note")(
            Icons(Icon.Info, 14),
            span(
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

    val isB2b = session.segment.map(_.isB2b)
    import session.{billing, company, contact, customId}

    FormLayout.form(session.submit(onCreated))(
      segmentBlock,
      ErrorSummary(session.form)(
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
      UI.when(isB2b)(FormLayout.section(t("adm-cust-sec-company"))(company.ui)),
      FormLayout.section(t("adm-cust-main-contact"))(contact.ui(withRole = isB2b)),
      FormLayout.section(t("adm-cust-billing"))(billing.ui),
      TextField(customId, t("adm-cust-f-id"))
        .placeholder("cust-…")
        .help(session.idPreview.switchMap(id => state.i18n.t("adm-cust-f-id-help", Dict("id" -> id))).prompt)
        .ui,
      FormLayout.actions(
        Button(t("adm-cust-create-submit")).primary.submit.icon(Icon.Check).busy(session.form.busy).ui,
        Button(t("adm-cat-cancel")).ghost.onClick(session.reset.andThen(onCancel)).ui
      )
    )
  end render

end CustomerCreateForm
