package mpbuilder.admin.views.customers

import kyo.*
import mpbuilder.admin.state.{BackofficeState, FieldErrors}
import mpbuilder.admin.views.customers.CustomerDrafts.*
import mpbuilder.backoffice.BackofficeError
import mpbuilder.customers.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.form.*

/** The fields of the profile sections and their submits. One section of one customer is edited at a time. */
final private[views] class ProfileEditor private (
    state: BackofficeState,
    /** The open section. It rarely changes, so the page around the fields may render on it. */
    val editing: SignalRef[Option[(CustomerId, Section)]],
    val company: CustomerFields.Company,
    val primary: CustomerFields.Contact,
    val extras: SignalRef[List[ProfileEditor.Row[CustomerFields.Contact]]],
    val billing: CustomerFields.Location,
    val shipping: SignalRef[List[ProfileEditor.Row[CustomerFields.Location]]],
    /** Key of the default delivery address. */
    val defaultShipping: SignalRef[Option[Int]],
    val tags: FormField[String, Set[String]],
    companyForm: Form,
    contactsForm: Form,
    addressesForm: Form,
    tagsForm: Form,
    emailRule: Signal[Rule[String, EmailAddress]],
    keys: AtomicInt
):
  import ProfileEditor.Row

  def form(section: Section): Form = section match
    case Section.Company   => companyForm
    case Section.Contacts  => contactsForm
    case Section.Addresses => addressesForm
    case Section.Tags      => tagsForm

  def open(c: CustomerView, section: Section): Unit < Sync =
    for
      _        <- Kyo.foreachDiscard(Section.values.toSeq)(form(_).reset)
      _        <- company.load(c.company)
      _        <- primary.load(c.contact)
      contacts <- Kyo.foreach(c.additionalContacts)(cp => newContact.map(row => row.fields.load(cp).andThen(row)))
      _        <- extras.set(contacts.toList)
      _        <- billing.load(c.billingAddress)
      places   <- Kyo.foreach(c.shippingAddresses)(a => newAddress.map(row => row.fields.load(a).andThen(row)))
      _        <- shipping.set(places.toList)
      _        <- defaultShipping.set(places.toList.lift(c.defaultShippingIndex.getOrElse(0)).map(_.key))
      _        <- tags.load(c.tags.toList.sorted.mkString(", "))
      _        <- editing.set(Some(c.id -> section))
    yield ()

  val close: Unit < Sync = editing.set(None)

  private def newContact: Row[CustomerFields.Contact] < Sync =
    keys.incrementAndGet.map(k => CustomerFields.Contact.init(s"cust-edit-contact-$k", emailRule).map(Row(k, _)))

  private def newAddress: Row[CustomerFields.Location] < Sync =
    keys.incrementAndGet.map(k => CustomerFields.Location.init(s"cust-edit-address-$k").map(Row(k, _)))

  def addContact: Unit < Async              = newContact.map(row => extras.updateAndGet(_ :+ row).unit)
  def removeContact(key: Int): Unit < Async = extras.updateAndGet(_.filterNot(_.key == key)).unit

  def addAddress: Unit < Async =
    newAddress.map { row =>
      shipping
        .updateAndGet(_ :+ row)
        .andThen(defaultShipping.updateAndGet(_.orElse(Some(row.key))).unit)
    }

  /** The first address left takes over from a removed default one. */
  def removeAddress(key: Int): Unit < Async =
    shipping
      .updateAndGet(_.filterNot(_.key == key))
      .map(left => defaultShipping.updateAndGet(_.filter(_ != key).orElse(left.headOption.map(_.key))).unit)

  /** Saves the fields of `section`; everything else stays as in `c`. */
  def submit(c: CustomerView, section: Section): Unit < Async =
    form(section).submit(command(c, section)) { cmd =>
      state.updateCustomerProfile(cmd, fieldErrors).map {
        // Meanwhile another customer or section may be open
        case true =>
          editing.updateAndGet(cur => if cur.contains(c.id -> section) then None else cur).unit
        case false => Kyo.unit
      }
    }

  private def command(c: CustomerView, section: Section): UpdateCustomerProfileCmd < (Async & Abort[FormInvalid]) =
    val current = currentCmd(c)
    section match
      case Section.Company   => company.valid.map(p => current.copy(company = Some(p(contactPersonName(c.contact)))))
      case Section.Contacts  => contactsCommand(c, current)
      case Section.Addresses => addressesCommand(current)
      case Section.Tags      => tags.valid.map(t => current.copy(tags = t))

  private def contactsCommand(
      c: CustomerView,
      current: UpdateCustomerProfileCmd
  ): UpdateCustomerProfileCmd < (Async & Abort[FormInvalid]) =
    for
      rows   <- if c.segment.isB2b then extras.get.map(_.map(_.fields)) else Kyo.lift(Nil)
      _      <- Kyo.foreachDiscard(rows.flatMap(_.all))(_.reveal)
      person <- primary.valid
      others <- Kyo.foreach(rows)(_.valid)
      people = person +: others
      _ <- Kyo.foreachDiscard(rows.zip(others).zipWithIndex) { case ((fields, cp), i) =>
        if people.take(i + 1).exists(_.email.value == cp.email.value) then
          fields.email.reject(CustomerFields.DuplicateEmail)
        else Kyo.unit
      }
    yield current.copy(
      contact = person,
      additionalContacts = Option.when(c.segment.isB2b)(others.toList),
      company = c.company.map(_.copy(contactPerson = contactPersonName(person)))
    )

  private def addressesCommand(
      current: UpdateCustomerProfileCmd
  ): UpdateCustomerProfileCmd < (Async & Abort[FormInvalid]) =
    for
      rows   <- shipping.get
      _      <- Kyo.foreachDiscard(rows.flatMap(_.fields.all))(_.reveal)
      bill   <- billing.valid
      places <- Kyo.foreach(rows)(_.fields.valid)
      chosen <- defaultShipping.get
    yield current.copy(
      billingAddress = bill,
      shippingAddresses = Some(places.toList),
      defaultShippingIndex = Option.when(rows.nonEmpty)(rows.indexWhere(row => chosen.contains(row.key)).max(0))
    )

  private val fieldErrors: FieldErrors =
    case BackofficeError.CustomerFailure(CustomerError.InvalidCompanyIdentifier(_)) =>
      company.regNo.fail(CustomerFields.InvalidRegNo)
    case BackofficeError.CustomerFailure(CustomerError.EmailAlreadyRegistered(taken)) =>
      extras.get.map { rows =>
        Kyo.foreachDiscard(primary.email +: rows.map(_.fields.email)) { field =>
          field.raw.get.map(raw =>
            if raw.trim.equalsIgnoreCase(taken.value) then field.fail(FieldIssue.App("adm-cust-email-registered"))
            else Kyo.unit
          )
        }
      }
end ProfileEditor

private[views] object ProfileEditor:

  /** Fields of one entry of a list; the key stays when entries before it are removed. */
  final case class Row[A](key: Int, fields: A)
  object Row:
    given [A] => CanEqual[Row[A], Row[A]] = CanEqual.derived

  def init(state: BackofficeState): ProfileEditor < Sync =
    for
      editing <- Signal.initRef[Option[(CustomerId, Section)]](None)
      emailRule = state.customers
        .combineLatest(editing)
        .map((all, open) => CustomerFields.emailRule(CustomerFields.emailOwners(all, except = open.map(_._1))))
      primary  <- CustomerFields.Contact.init("cust-edit", emailRule)
      extras   <- Signal.initRef(List.empty[Row[CustomerFields.Contact]])
      billing  <- CustomerFields.Location.init("cust-edit")
      shipping <- Signal.initRef(List.empty[Row[CustomerFields.Location]])
      default  <- Signal.initRef(Option.empty[Int])
      company  <- CustomerFields.Company.init(
        "cust-edit",
        billing.country.raw,
        active = Signal.initConst(true),
        state.lookupCompany,
        state.loaders
      )(_ => Kyo.unit)
      tags      <- FormField.text("cust-edit-tags", raw => Result.succeed(parseTags(raw)))
      companyF  <- Form.init(state.loaders)(company.all*)
      contactsF <- Form.init(state.loaders)(primary.all*)
      addressF  <- Form.init(state.loaders)(billing.all*)
      tagsF     <- Form.init(state.loaders)(tags)
      keys      <- AtomicInt.init(0)
    yield ProfileEditor(
      state,
      editing,
      company,
      primary,
      extras,
      billing,
      shipping,
      default,
      tags,
      companyF,
      contactsF,
      addressF,
      tagsF,
      emailRule,
      keys
    )
