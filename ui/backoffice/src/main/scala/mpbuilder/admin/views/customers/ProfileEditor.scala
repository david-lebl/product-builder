package mpbuilder.admin.views.customers

import cats.data.EitherT
import cats.effect.IO
import cats.syntax.all.*
import com.raquo.laminar.api.L.{Span as _, *, given}
import mpbuilder.admin.state.{BackofficeState, FieldErrors}
import mpbuilder.admin.views.customers.CustomerDrafts.*
import mpbuilder.admin.views.customers.CustomerUi.emptyHint
import mpbuilder.backoffice.BackofficeError
import mpbuilder.customers.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.{Button, FormLayout, TextField}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.state.Ref

/** The forms of the profile sections. One section of one customer is edited at a time. */
final private[views] class ProfileEditor(state: BackofficeState):
  import ProfileEditor.Row

  /** The open section. It rarely changes, so the page around the forms may render on it. */
  val editing: Ref[Option[(CustomerId, Section)]] = Ref.make(None)

  private val emailRule = state.customers
    .combineLatest(editing)
    .map((all, open) => CustomerFields.emailRule(CustomerFields.emailOwners(all, except = open.map(_._1))))

  val primary                                           = CustomerFields.Contact("cust-edit", emailRule)
  val extras: Ref[List[Row[CustomerFields.Contact]]]    = Ref.make(Nil)
  val billing                                           = CustomerFields.Location("cust-edit")
  val shipping: Ref[List[Row[CustomerFields.Location]]] = Ref.make(Nil)

  /** Key of the default delivery address. */
  val defaultShipping: Ref[Option[Int]] = Ref.make(None)

  val company = CustomerFields.Company("cust-edit", billing.country.raw, Val(true), state.lookupCompany)(_ => IO.unit)
  val tags    = FormField.text("cust-edit-tags", raw => Right(parseTags(raw)))

  private val companyForm   = Form(company.all*)
  private val contactsForm  = Form(primary.all*)
  private val addressesForm = Form(billing.all*)
  private val tagsForm      = Form(tags)

  private var lastKey = 0

  def form(section: Section): Form = section match
    case Section.Company   => companyForm
    case Section.Contacts  => contactsForm
    case Section.Addresses => addressesForm
    case Section.Tags      => tagsForm

  def open(c: CustomerView, section: Section): IO[Unit] =
    for
      _        <- Section.values.toList.traverse_(form(_).reset)
      _        <- company.load(c.company)
      _        <- primary.load(c.contact)
      contacts <- c.additionalContacts.traverse(cp => newContact.flatTap(_.fields.load(cp)))
      _        <- extras.set(contacts)
      _        <- billing.load(c.billingAddress)
      places   <- c.shippingAddresses.traverse(a => newAddress.flatTap(_.fields.load(a)))
      _        <- shipping.set(places)
      _        <- defaultShipping.set(places.lift(c.defaultShippingIndex.getOrElse(0)).map(_.key))
      _        <- tags.load(c.tags.toList.sorted.mkString(", "))
      _        <- editing.set(Some(c.id -> section))
    yield ()

  val close: IO[Unit] = editing.set(None)

  private val nextKey: IO[Int] = IO { lastKey += 1; lastKey }

  private def newContact: IO[Row[CustomerFields.Contact]] =
    nextKey.map(k => Row(k, CustomerFields.Contact(s"cust-edit-contact-$k", emailRule)))

  private def newAddress: IO[Row[CustomerFields.Location]] =
    nextKey.map(k => Row(k, CustomerFields.Location(s"cust-edit-address-$k")))

  def addContact: IO[Unit]              = newContact.flatMap(row => extras.update(_ :+ row))
  def removeContact(key: Int): IO[Unit] = extras.update(_.filterNot(_.key == key))

  def addAddress: IO[Unit] =
    newAddress.flatMap(row => shipping.update(_ :+ row) *> defaultShipping.update(_.orElse(Some(row.key))))

  /** The first address left takes over from a removed default one. */
  def removeAddress(key: Int): IO[Unit] =
    shipping
      .updateAndGet(_.filterNot(_.key == key))
      .flatMap(left => defaultShipping.update(_.filter(_ != key).orElse(left.headOption.map(_.key))))

  // ── Submit ─────────────────────────────────────────────────────────────────

  /** Saves the fields of the open section; everything else of the customer stays as it is. */
  def submit: IO[Unit] =
    editing.get.flatMap(_.traverse_ { case open @ (id, section) =>
      state.customers.get
        .map(_.find(_.id == id))
        .flatMap(_.traverse_ { c =>
          form(section).submit(command(c, section))(cmd =>
            state
              .updateCustomerProfile(cmd, fieldErrors)
              // Meanwhile another customer or section may be open
              .flatMap(editing.update(_.filter(_ != open)).whenA(_))
          )
        })
    })

  private def command(c: CustomerView, section: Section): CustomerFields.Submit[UpdateCustomerProfileCmd] =
    val current = currentCmd(c)
    section match
      case Section.Company   => company.valid.map(p => current.copy(company = Some(p(contactPersonName(c.contact)))))
      case Section.Contacts  => contactsCommand(c, current)
      case Section.Addresses => addressesCommand(current)
      case Section.Tags      => tags.valid.map(t => current.copy(tags = t))

  private def contactsCommand(
      c: CustomerView,
      current: UpdateCustomerProfileCmd
  ): CustomerFields.Submit[UpdateCustomerProfileCmd] =
    for
      rows   <- EitherT.liftF(extras.get.map(all => if c.segment.isB2b then all.map(_.fields) else Nil))
      _      <- EitherT.liftF(rows.flatMap(_.all).traverse_(_.reveal))
      person <- primary.valid
      others <- rows.traverse(_.valid)
      people = person :: others
      _ <- rows.zip(others).zipWithIndex.traverse_ { case ((fields, cp), i) =>
        if people.take(i + 1).exists(_.email.value.equalsIgnoreCase(cp.email.value)) then
          fields.email.reject[Unit](CustomerFields.DuplicateEmail)
        else EitherT.pure[IO, FormInvalid](())
      }
    yield current.copy(
      contact = person,
      additionalContacts = Option.when(c.segment.isB2b)(others),
      company = c.company.map(_.copy(contactPerson = contactPersonName(person)))
    )

  private def addressesCommand(current: UpdateCustomerProfileCmd): CustomerFields.Submit[UpdateCustomerProfileCmd] =
    for
      rows   <- EitherT.liftF(shipping.get)
      _      <- EitherT.liftF(rows.flatMap(_.fields.all).traverse_(_.reveal))
      bill   <- billing.valid
      places <- rows.traverse(_.fields.valid)
      chosen <- EitherT.liftF(defaultShipping.get)
    yield current.copy(
      billingAddress = bill,
      shippingAddresses = Some(places),
      defaultShippingIndex = Option.when(rows.nonEmpty)(rows.indexWhere(row => chosen.contains(row.key)).max(0))
    )

  private val fieldErrors: FieldErrors =
    case BackofficeError.CustomerFailure(CustomerError.InvalidCompanyIdentifier(_)) =>
      company.regNo.fail(CustomerFields.InvalidRegNo)
    case BackofficeError.CustomerFailure(CustomerError.EmailAlreadyRegistered(taken)) =>
      extras.get.flatMap(rows =>
        (primary.email :: rows.map(_.fields.email))
          .filter(_.now().trim.equalsIgnoreCase(taken.value))
          .traverse_(_.fail(FieldIssue.App("adm-cust-email-registered")))
      )

  // ── View ───────────────────────────────────────────────────────────────────

  private given AppI18n[Language] = state.i18n
  private val t                   = state.i18n.t(_: String)

  private def localized(en: String, cs: String): Signal[String] =
    state.i18n.language.map(l => if l == Language.Cs then cs else en)

  /** The open customer is a company or an agency. */
  private val isB2b: Signal[Boolean] = state.customers
    .combineLatest(editing)
    .mapDistinct((all, open) => open.exists((id, _) => all.exists(c => c.id == id && c.segment.isB2b)))

  /** The form of `section`. One element for the life of the page: when the page renders again, it moves with the text
    * being typed.
    */
  def ui(section: Section): HtmlElement = section match
    case Section.Company   => companyUi
    case Section.Contacts  => contactsUi
    case Section.Addresses => addressesUi
    case Section.Tags      => tagsUi

  private def sectionForm(section: Section)(fields: UI*): HtmlElement =
    FormLayout.form(submit)(
      UI.fragment(fields*),
      FormLayout.actions(
        Button(t("adm-cust-save"))(
          _.primary,
          _.small,
          _.submit,
          _.icon := Icon.Check,
          _.busy <-- form(section).busy
        ),
        Button(t("adm-cat-cancel"))(_.ghost, _.small, onClick.run(close))
      )
    )

  /** The entries of an editable list. An entry keeps its elements when others are added or removed. */
  private def entries[A](rows: Ref[List[Row[A]]], remove: Int => IO[Unit])(
      title: (Int, Signal[Int]) => UI,
      fields: A => UI
  ): UI =
    children <-- rows.signal.split(_.key) { (key, row, _) =>
      val position = rows.mapDistinct(_.indexWhere(_.key == key))
      div(
        cls := "mp-cust-subform",
        div(
          cls      := "mp-row-between",
          flexWrap := "wrap",
          title(key, position),
          Button(t("adm-cust-remove"))(_.danger, _.extraSmall, _.icon := Icon.Trash, onClick.run(remove(key)))
        ),
        fields(row.fields)
      )
    }

  private lazy val companyUi: HtmlElement = sectionForm(Section.Company)(company.ui)

  private lazy val contactsUi: HtmlElement =
    // Built once: a region builds its content again on every mount, which would replace the inputs
    val moreContacts = contents(
      UI.fragment(
        entries(extras, removeContact)(
          (_, position) =>
            span(
              cls := "mp-label",
              localized("Contact", "Další kontakt"),
              position.map(i => s" #${i + 2}")
            ),
          _.ui(withRole = Val(true))
        ),
        div(
          cls := "mp-row-sm",
          Button(t("adm-cust-add-contact-short"))(_.extraSmall, _.icon := Icon.Plus, onClick.run(addContact))
        )
      )
    )
    sectionForm(Section.Contacts)(
      span(cls := "mp-label", t("adm-cust-main-contact")),
      primary.ui(withRole = Val(true)),
      isB2b.render {
        case true  => moreContacts
        case false =>
          state.i18n.language.render(l =>
            emptyHint(
              if l == Language.Cs then "Účet jednotlivce má jedinou kontaktní osobu."
              else "Individual accounts have a single contact person."
            )
          )
      }
    )

  private lazy val addressesUi: HtmlElement =
    sectionForm(Section.Addresses)(
      span(cls := "mp-label", t("adm-cust-billing")),
      billing.ui,
      span(cls := "mp-label", t("adm-cust-shipping")),
      entries(shipping, removeAddress)(
        (key, position) =>
          div(
            cls := "mp-row-xs",
            span(cls := "mp-label", position.map(i => s"#${i + 1}")),
            defaultShipping.mapDistinct(_.contains(key)).render {
              case true =>
                state.i18n.language
                  .render(l => badge(if l == Language.Cs then "Výchozí" else "Default", BadgeTone.Emerald))
              case false =>
                Button(t("adm-cust-set-default"))(
                  _.ghost,
                  _.extraSmall,
                  onClick.run(defaultShipping.set(Some(key)))
                )
            }
          ),
        _.ui
      ),
      UI.when(shipping.map(_.isEmpty))(
        span(
          cls := "mp-small",
          localized(
            "Without a delivery address, the billing address is used.",
            "Bez doručovací adresy se použije fakturační."
          )
        )
      ),
      div(
        cls := "mp-row-sm",
        Button(t("adm-cust-add-address"))(_.extraSmall, _.icon := Icon.Plus, onClick.run(addAddress))
      )
    )

  private lazy val tagsUi: HtmlElement =
    sectionForm(Section.Tags)(
      TextField(tags, t("adm-cust-f-tags"))(
        _.placeholder <-- localized("vip, recurring, reseller", "vip, pravidelný, agentura"),
        _.help <-- t("adm-cust-f-tags-help")
      )
    )
end ProfileEditor

private[views] object ProfileEditor:

  /** Fields of one entry of a list; the key stays when entries before it are removed. */
  final case class Row[A](key: Int, fields: A)
