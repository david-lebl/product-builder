package mpbuilder.admin.views.customers

import com.raquo.laminar.api.L.{Button as _, *}
import mpbuilder.admin.state.{BackofficeState, StaffIssue}
import mpbuilder.admin.views.customers.CustomerUi.*
import mpbuilder.backoffice.BackofficeError
import mpbuilder.customers.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.{Button, Controls, FormLayout, Icons, TextField}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.{Field, FieldIssue, Form, Rule}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme.*
import zio.*

/** Customer registration form (the create pane of the customer table). The company part applies to business and agency
  * accounts only; an empty customer ID is generated from the names.
  */
private[views] final class CustomerCreateForm(state: BackofficeState):
  private given i18n: AppI18n[Language] = state.i18n

  val segment: VarRef[CustomerSegment] = VarRef(CustomerSegment.Business)
  private val isB2b: Signal[Boolean]   = segment.mapDistinct(_.isB2b)

  val contact = ContactFields("customer-contact", None, state.customers.map(EmailOwners.of(_, except = None)))
  val billing = AddressFields("customer-billing", None)
  val company = CompanyFields(
    "customer-company",
    None,
    billing.isCzech,
    state.lookupCompany,
    onFound = found => ZIO.foreachDiscard(found.address)(billing.fill)
  )

  private val existingIds: Signal[Set[String]] = state.customers.map(_.map(_.id.value).toSet)

  val customId = Field.dynamic(
    "customer-id",
    VarRef(""),
    existingIds.map(taken =>
      Rule.trimmed
        .ensure(CustomerCommands.isValidId, FieldIssue.App("err-cust-id-format"))
        .ensure(!taken.contains(_), FieldIssue.App("err-cust-id-taken"))
        .map(CustomerId.unsafe)
        .optional
    )
  )

  /** The id an empty "Customer ID" field produces. */
  val suggestedId: Signal[String] =
    segment
      .combineLatest(company.legalName.raw)
      .combineWithFn(contact.firstName.raw.signal, contact.lastName.raw.signal, contact.email.raw.signal, existingIds) {
        (kindAndCompany, first, last, email, taken) =>
          val (kind, name) = kindAndCompany
          CustomerCommands.suggestedId(
            Option.when(kind.isB2b)(name).toList ++ List(s"$first $last", email.takeWhile(_ != '@')),
            taken
          )
      }

  val form: Form = Form.dynamic(
    (if segment.now().isB2b then company.fields else Nil) ++ contact.fields ++ billing.fields :+ customId
  )

  def reset: UIO[Unit] = segment.set(CustomerSegment.Business) *>
    ZIO.foreachDiscard(company.fields)(_.reset) *> company.registry.reset() *> form.reset

  def command: Either[FieldIssue, RegisterCustomerCmd] =
    val kind = segment.now()
    for
      identity <- if kind.isB2b then company.result.map(Some(_)) else Right(None)
      person   <- contact.result
      address  <- billing.result
      id       <- customId.result
    yield RegisterCustomerCmd(
      id = id.getOrElse(CustomerId.unsafe(suggestedId.unsafeCurrent)),
      segment = kind,
      company = identity.map(_.profile(person)),
      contact = if kind.isB2b then person else person.copy(roleTitle = None),
      billingAddress = address
    )

  private def submit(onCreated: CustomerId => UIO[Unit]): UIO[Unit] =
    form.submit(command)(cmd => state.registerCustomer(cmd).foldZIO(refused, id => reset *> onCreated(id)))

  private def refused(error: BackofficeError): UIO[Unit] =
    val issue = StaffIssue.of(error)
    error match
      case BackofficeError.CustomerFailure(CustomerError.EmailAlreadyRegistered(_))  => contact.email.reject(issue)
      case BackofficeError.CustomerFailure(CustomerError.CustomerIdAlreadyExists(_)) => customId.reject(issue)
      case _                                                                         => form.reject(issue)

  def ui(onCreated: CustomerId => UIO[Unit], onCancel: UIO[Unit]): HtmlElement =
    FormLayout.form(submit(onCreated))(
      div(
        stackSm,
        span(labelStyle, child.text <-- i18n.t("adm-cust-f-segment")),
        child <-- segment
          .combineLatest(i18n.language)
          .combineWithFn(i18n.t("adm-cust-f-segment")) { case ((current, lang), name) =>
            Controls.segmented[CustomerSegment](
              options = List(CustomerSegment.Business, CustomerSegment.Agency, CustomerSegment.Individual)
                .map(s => s -> span(segmentLabel(s, lang))),
              current = current,
              onSelect = segment.set,
              fullWidth = true,
              ariaLabel = name
            )
          },
        div(
          cls := "mp-cust-inline-note",
          Icons(Icon.Info, 14),
          span(
            child.text <-- isB2b.flatMapSwitch(b2b =>
              i18n.t(if b2b then "adm-cust-b2b-note" else "adm-cust-individual-note")
            )
          )
        )
      ),
      child.maybe <-- isB2b.map(Option.when(_)(FormLayout.section(i18n.t("adm-cust-sec-company"))(company.ui))),
      FormLayout.section(i18n.t("adm-cust-primary-contact"))(contact.ui(withRole = isB2b)),
      FormLayout.section(i18n.t("adm-cust-billing"))(billing.ui),
      TextField(customId)
        .label(i18n.t("adm-cust-f-id"))
        .placeholder("cust-…")
        .helper(suggestedId.distinct.flatMapSwitch(id => i18n.t("adm-cust-id-hint", Map("id" -> id))))
        .ui,
      FormLayout.issue(form.issue),
      FormLayout.actions(
        Button.submit(i18n.t("adm-cust-create-submit")).primary.small.icon(Icon.Check).loading(form.busy).ui,
        Button(i18n.t("adm-cat-cancel"), reset *> onCancel).ghost.small.ui
      )
    )
