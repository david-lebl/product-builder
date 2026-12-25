package mpbuilder.admin.views.customers

import com.raquo.laminar.api.L.{Button as _, *}
import mpbuilder.admin.state.{BackofficeState, StaffIssue}
import mpbuilder.admin.views.customers.CustomerCommands.*
import mpbuilder.admin.views.customers.CustomerUi.*
import mpbuilder.backoffice.BackofficeError
import mpbuilder.customers.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.{Button, ConfirmDialog, Controls, FormLayout, Icons, TextField}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.{Field, FieldIssue, Form}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import zio.*

/** Profile tab: Company, Contacts, Addresses and Tags cards, each with its own Edit button and inline editor. One
  * section is edited at a time; its form is created when editing starts and discarded with it.
  */
private[views] final class CustomerProfileTab(
    state: BackofficeState,
    id: CustomerId,
    customer: Signal[CustomerView],
    dialog: ConfirmDialog.Handle,
    canManage: Signal[Boolean]
):
  import CustomerProfileTab.*

  private given i18n: AppI18n[Language] = state.i18n

  /** The section being edited. */
  val editing: VarRef[Option[Editor]] = VarRef(None)

  private val canEdit: Signal[Boolean] =
    customer.combineWithFn(canManage)((c, manages) => manages && c.status != CustomerStatus.Deactivated).distinct

  /** Edit and quick actions are offered while nothing is being edited. */
  private val idle: Signal[Boolean] = canEdit.combineWithFn(editing.signal)(_ && _.isEmpty).distinct

  // ── Editors ────────────────────────────────────────────────────────────────

  def edit(section: Section): UIO[Unit] = customer.current.flatMap { c =>
    editing.set(Some(section match
      case Section.Company   => CompanyEditor(c)
      case Section.Contacts  => ContactsEditor(c)
      case Section.Addresses => AddressesEditor(c)
      case Section.Tags      => TagsEditor(c)))
  }

  private def editAnd(section: Section)(next: PartialFunction[Editor, UIO[Unit]]): UIO[Unit] =
    edit(section) *> editing.get.flatMap(ZIO.foreachDiscard(_)(next.applyOrElse(_, _ => ZIO.unit)))

  /** The form of one section. */
  sealed abstract class Editor(val section: Section):
    def form: Form
    def content: HtmlElement

    /** The change to the customer as it is now. */
    def command(c: CustomerView): Either[FieldIssue, UpdateCustomerProfileCmd]

    def refused(error: BackofficeError): UIO[Unit] = form.reject(StaffIssue.of(error))

    final lazy val ui: HtmlElement =
      FormLayout.form(
        form.submit(command(customer.unsafeCurrent))(
          state.updateCustomerProfile(_).foldZIO(refused, _ => editing.set(None))
        )
      )(
        content,
        FormLayout.issue(form.issue),
        FormLayout.actions(
          Button.submit(i18n.t("adm-cust-save")).primary.small.icon(Icon.Check).loading(form.busy).ui,
          Button(i18n.t("adm-cat-cancel"), editing.set(None)).ghost.small.ui
        )
      )

  final class CompanyEditor(initial: CustomerView) extends Editor(Section.Company):
    val company = CompanyFields(
      "customer-company",
      initial.company,
      Val(CzechBusinessIds.isCzech(initial.billingAddress.countryCode.value)),
      state.lookupCompany
    )
    val form: Form                                                             = Form(company.fields*)
    def content: HtmlElement                                                   = company.ui
    def command(c: CustomerView): Either[FieldIssue, UpdateCustomerProfileCmd] = company.result.map(companyCmd(c, _))

  final class ContactsEditor(initial: CustomerView) extends Editor(Section.Contacts):
    private val owners = state.customers.map(EmailOwners.of(_, except = Some(id)))

    val primary                                  = ContactFields("customer-contact-1", Some(initial.contact), owners)
    val extras: VarRef[List[Row[ContactFields]]] = VarRef(Nil)
    // The rows look at each other's emails, so they can only be made once `extras` exists.
    extras.unsafeSet(initial.additionalContacts.zipWithIndex.map((contact, i) => row(i + 2, Some(contact))))

    private def row(number: Int, contact: Option[ContactPerson]): Row[ContactFields] =
      val before = extras.signal.flatMapSwitch(rows =>
        Signal
          .sequence((primary :: rows.takeWhile(_.number != number).map(_.fields)).map(_.email.raw.signal))
          .map(_.map(_.trim.toLowerCase).filter(_.nonEmpty).toSet)
      )
      Row(number, ContactFields(s"customer-contact-$number", contact, owners, before))

    val add: UIO[Unit] =
      extras.update(rows => rows :+ row(Row.next(rows, 2), None)) *>
        extras.get.flatMap(rows => ZIO.foreachDiscard(rows.lastOption)(_.fields.firstName.focus))

    val form: Form = Form.dynamic(primary.fields ++ extras.now().flatMap(_.fields.fields))

    def command(c: CustomerView): Either[FieldIssue, UpdateCustomerProfileCmd] =
      for
        main <- primary.result
        more <- collect(extras.now())(_.result)
      yield contactsCmd(c, main, more)

    override def refused(error: BackofficeError): UIO[Unit] = error match
      case BackofficeError.CustomerFailure(CustomerError.EmailAlreadyRegistered(taken)) =>
        (primary :: extras.now().map(_.fields)).find(_.email.result.contains(taken)) match
          case Some(contact) => contact.email.reject(StaffIssue.of(error))
          case None          => super.refused(error)
      case _ => super.refused(error)

    def content: HtmlElement =
      div(
        stackMd,
        div(
          stackSm,
          span(labelStyle, child.text <-- i18n.t("adm-cust-primary-contact")),
          primary.ui()
        ),
        if initial.segment.isB2b then
          div(
            stackSm,
            children <-- extras.signal.split(_.number)((number, row, _) =>
              div(
                cls := "mp-cust-subform",
                div(
                  rowBetween,
                  span(labelStyle, child.text <-- i18n.t("adm-cust-contact-number", Map("number" -> number))),
                  cardAction(
                    Icon.Trash,
                    i18n.t("adm-cust-remove"),
                    extras.update(_.filterNot(_.number == number))
                  ).mods(cls := "mp-cust-danger").ui
                ),
                row.fields.ui()
              )
            ),
            div(rowSm, cardAction(Icon.Plus, i18n.t("adm-cust-add-contact-short"), add).secondary.ui)
          )
        else emptyHint(i18n.t("adm-cust-single-contact-note"))
      )

  final class AddressesEditor(initial: CustomerView) extends Editor(Section.Addresses):
    val billing                                    = AddressFields("customer-billing", Some(initial.billingAddress))
    val shipping: VarRef[List[Row[AddressFields]]] = VarRef(
      initial.shippingAddresses.zipWithIndex.map((address, i) => shippingRow(i + 1, Some(address)))
    )

    /** The row orders are delivered to by default. */
    val defaultRow: VarRef[Int] = VarRef(initial.defaultShippingIndex.getOrElse(0) + 1)

    private def shippingRow(number: Int, address: Option[Address]): Row[AddressFields] =
      Row(number, AddressFields(s"customer-shipping-$number", address))

    val add: UIO[Unit] =
      shipping.update(rows => rows :+ shippingRow(Row.next(rows, 1), None)) *>
        shipping.get.flatMap(rows => ZIO.foreachDiscard(rows.lastOption)(_.fields.street.focus))

    private def defaultIndex(rows: List[Row[AddressFields]], number: Int): Int =
      rows.indexWhere(_.number == number).max(0)

    val form: Form = Form.dynamic(billing.fields ++ shipping.now().flatMap(_.fields.fields))

    def command(c: CustomerView): Either[FieldIssue, UpdateCustomerProfileCmd] =
      for
        invoice <- billing.result
        rows = shipping.now()
        delivery <- collect(rows)(_.result)
      yield addressesCmd(c, invoice, delivery, defaultIndex(rows, defaultRow.now()))

    def content: HtmlElement =
      div(
        stackMd,
        div(stackSm, span(labelStyle, child.text <-- i18n.t("adm-cust-billing")), billing.ui),
        div(
          stackSm,
          span(labelStyle, child.text <-- i18n.t("adm-cust-shipping")),
          children <-- shipping.signal.split(_.number) { (number, row, _) =>
            val position  = shipping.mapDistinct(_.indexWhere(_.number == number))
            val isDefault = position.combineWithFn(shipping.signal, defaultRow.signal)((at, rows, chosen) =>
              defaultIndex(rows, chosen) == at
            )
            div(
              cls := "mp-cust-subform",
              div(
                rowBetween,
                flexWrap := "wrap",
                div(
                  rowXs,
                  span(labelStyle, child.text <-- position.map(at => s"#${at + 1}")),
                  child <-- isDefault.distinct.map {
                    case true  => defaultBadge
                    case false =>
                      Button(i18n.t("adm-cust-set-default"), defaultRow.set(number)).ghost.small
                        .mods(cls := "mp-cust-card-btn")
                        .ui
                  }
                ),
                cardAction(
                  Icon.Trash,
                  i18n.t("adm-cust-remove"),
                  shipping.update(_.filterNot(_.number == number))
                ).mods(cls := "mp-cust-danger").ui
              ),
              row.fields.ui
            )
          },
          div(
            rowSm,
            cardAction(Icon.Plus, i18n.t("adm-cust-add-address"), add).secondary.ui,
            span(
              smallText,
              hidden <-- shipping.mapDistinct(_.nonEmpty),
              child.text <-- i18n.t("adm-cust-no-shipping-note")
            )
          )
        )
      )

  final class TagsEditor(initial: CustomerView) extends Editor(Section.Tags):
    val tags       = Field.text("customer-tags", initial.tags.toList.sorted.mkString(", "))
    val form: Form = Form(tags)

    def command(c: CustomerView): Either[FieldIssue, UpdateCustomerProfileCmd] =
      tags.result.map(raw => currentCmd(c).copy(tags = parseTags(raw)))

    def content: HtmlElement =
      TextField(tags)
        .label(i18n.t("adm-cust-f-tags"))
        .placeholder(i18n.t("adm-cust-f-tags-example"))
        .helper(i18n.t("adm-cust-f-tags-hint"))
        .ui

  // ── Cards ──────────────────────────────────────────────────────────────────

  private def save(cmd: UpdateCustomerProfileCmd): UIO[Unit] =
    state.updateCustomerProfile(cmd).catchAll(state.showError)

  private def confirmRemoval(kind: String, message: UIO[String], cmd: UpdateCustomerProfileCmd): UIO[Unit] =
    for
      title   <- i18n.now(s"adm-cust-remove-$kind-title")
      text    <- message
      confirm <- i18n.now("adm-cust-remove")
      cancel  <- i18n.now("adm-cat-cancel")
      _       <- dialog.open(
        ConfirmDialog.Config(
          title = title,
          message = text,
          confirmLabel = confirm,
          cancelLabel = cancel,
          tone = ConfirmDialog.DialogTone.Danger,
          onConfirm = _ => save(cmd)
        )
      )
    yield ()

  private def defaultBadge: HtmlElement =
    span(display.contents, child <-- i18n.t("adm-cust-default").map(badge(_, BadgeTone.Emerald)))

  /** A card showing `view`, or the editor while its section is being edited. */
  private def card(section: Section, icon: Icon, titleKey: String, extraActions: HtmlElement*)(
      view: Signal[HtmlElement]
  ): HtmlElement =
    val editor = editing.mapDistinct(_.filter(_.section == section))
    sectionCard(
      icon,
      i18n.t(titleKey),
      child.maybe <-- idle.map(
        Option.when(_)(
          div(
            display.contents,
            extraActions,
            cardAction(Icon.Pencil, i18n.t("adm-cust-edit"), edit(section)).ui
          )
        )
      ),
      editor.map(_.isDefined)
    )(child <-- editor.flatMapSwitch(_.fold(view)(open => Val(open.ui))))

  private def ghostAction(textKey: String, onClick: => UIO[Unit]): Button =
    Button(i18n.t(textKey), onClick).ghost.small.mods(cls := "mp-cust-card-btn")

  private def contactRow(contact: ContactPerson, primary: Boolean, actions: Mod[HtmlElement]): HtmlElement =
    div(
      cls := (if primary then "mp-cust-contact mp-cust-contact-primary" else "mp-cust-contact"),
      Controls.avatar(personName(contact), "sm"),
      div(
        flexDirection.column,
        gap      := "2px",
        minWidth := "0",
        flexGrow := 1.0,
        div(
          rowXs,
          flexWrap := "wrap",
          span(fontWeight := "700", color := ink, personName(contact)),
          Option.when(primary)(
            span(display.contents, child <-- i18n.t("adm-cust-primary").map(badge(_, BadgeTone.Brand)))
          ),
          contact.roleTitle.map(r => badge(r.value, BadgeTone.Neutral))
        ),
        div(
          rowXs,
          flexWrap := "wrap",
          span(color := inkMuted, Icons(Icon.Mail, 12)),
          span(smallText, contact.email.value),
          contact.phone.map(phone =>
            div(
              display.contents,
              span(color := inkMuted, margin := "0 0 0 6px", Icons(Icon.Phone, 12)),
              span(smallText, phone.value)
            )
          )
        )
      ),
      div(rowXs, flexShrink := 0.0, flexWrap := "wrap", actions)
    )

  private def removeButton(label: Signal[String], onClick: => UIO[Unit]): HtmlElement =
    Button.icon(Icon.Trash, label, onClick).small.mods(cls := "mp-cust-danger").ui

  private val companyCard: HtmlElement =
    card(Section.Company, Icon.Building, "adm-cust-sec-company")(
      customer.map(_.company match
        case Some(company) =>
          div(
            cls := "mp-cust-kv",
            kv("adm-cust-f-company", company.legalName.value),
            kv("adm-cust-f-regno", company.registrationNumber.value),
            kv("adm-cust-f-vat", company.vatId.fold("—")(_.value))
          )
        case None => emptyHint(i18n.t("adm-cust-no-company")))
    )

  private def contactsCard(b2b: Boolean): HtmlElement =
    card(
      Section.Contacts,
      Icon.Users,
      "adm-cust-contacts-title",
      Option
        .when(b2b)(
          cardAction(
            Icon.Plus,
            i18n.t("adm-cust-add-contact-short"),
            editAnd(Section.Contacts) { case contacts: ContactsEditor => contacts.add }
          ).ui
        )
        .toSeq*
    )(customer.combineWithFn(idle) { (c, actions) =>
      div(
        stackSm,
        contactRow(c.contact, primary = true, emptyMod),
        c.additionalContacts.zipWithIndex.map { (contact, i) =>
          val name = Map("name" -> personName(contact))
          contactRow(
            contact,
            primary = false,
            Option.when(actions)(
              Seq(
                ghostAction("adm-cust-make-primary", ZIO.foreachDiscard(promoteContactCmd(c, i))(save))
                  .icon(Icon.Star)
                  .ui,
                removeButton(
                  i18n.t("adm-cust-remove-name", name),
                  confirmRemoval("contact", i18n.now("adm-cust-remove-contact-text", name), removeContactCmd(c, i))
                )
              )
            )
          )
        },
        Option.when(b2b && c.additionalContacts.isEmpty)(emptyHint(i18n.t("adm-cust-no-contacts")))
      )
    })

  private val addressesCard: HtmlElement =
    card(
      Section.Addresses,
      Icon.Truck,
      "adm-cust-sec-addresses",
      cardAction(
        Icon.Plus,
        i18n.t("adm-cust-add-address"),
        editAnd(Section.Addresses) { case addresses: AddressesEditor => addresses.add }
      ).ui
    )(customer.combineWithFn(idle) { (c, actions) =>
      div(
        stackSm,
        div(
          cls := "mp-cust-address",
          span(labelStyle, child.text <-- i18n.t("adm-cust-billing")),
          span(fontSize := "13px", color := ink, formatAddress(c.billingAddress))
        ),
        div(
          stackXs,
          span(labelStyle, child.text <-- i18n.t("adm-cust-shipping")),
          Option.when(c.shippingAddresses.isEmpty)(emptyHint(i18n.t("adm-cust-no-shipping"))),
          c.shippingAddresses.zipWithIndex.map { (address, i) =>
            val text = Map("name" -> formatAddress(address))
            div(
              cls := "mp-cust-address-row",
              span(fontSize := "13px", color := ink, flexGrow := 1.0, minWidth := "0", formatAddress(address)),
              div(
                rowXs,
                flexShrink := 0.0,
                if c.defaultShippingIndex.getOrElse(0) == i then Some(defaultBadge)
                else Option.when(actions)(ghostAction("adm-cust-set-default", save(setDefaultShippingCmd(c, i))).ui),
                Option.when(actions)(
                  removeButton(
                    i18n.t("adm-cust-remove-name", text),
                    confirmRemoval("address", i18n.now("adm-cust-remove-address-text", text), removeShippingCmd(c, i))
                  )
                )
              )
            )
          }
        )
      )
    })

  private val tagsCard: HtmlElement =
    card(Section.Tags, Icon.Tag, "adm-cust-sec-tags")(
      customer.map(c =>
        if c.tags.isEmpty then emptyHint(i18n.t("adm-cust-no-tags"))
        else div(rowWrap, c.tags.toList.sorted.map(tag => badge(tag, BadgeTone.Neutral)))
      )
    )

  val ui: HtmlElement =
    div(
      stackMd,
      children <-- customer
        .map(_.segment.isB2b)
        .distinct
        .map(b2b => Option.when(b2b)(companyCard).toList ++ List(contactsCard(b2b), addressesCard, tagsCard))
    )

  private def kv(key: String, value: String): HtmlElement =
    div(
      cls := "mp-cust-kv-item",
      span(smallText, child.text <-- i18n.t(key)),
      span(fontSize := "13px", fontWeight := "600", color := ink, value)
    )

private[views] object CustomerProfileTab:

  enum Section derives CanEqual:
    case Company, Contacts, Addresses, Tags

  /** One of several contacts or addresses being edited. `number` names its fields and never changes while the others
    * come and go.
    */
  final case class Row[F](number: Int, fields: F)

  object Row:
    def next(rows: List[Row[?]], first: Int): Int = rows.map(_.number + 1).maxOption.getOrElse(first)

  /** The parsed rows, or the first issue among them. */
  private def collect[F, A](rows: List[Row[F]])(parse: F => Either[FieldIssue, A]): Either[FieldIssue, List[A]] =
    rows.foldRight[Either[FieldIssue, List[A]]](Right(Nil))((row, rest) =>
      parse(row.fields).flatMap(value => rest.map(value :: _))
    )
