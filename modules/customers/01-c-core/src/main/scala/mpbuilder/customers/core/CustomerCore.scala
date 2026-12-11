package mpbuilder.customers
package core

import mpbuilder.shared.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import java.time.Instant

/** Internal Customer aggregate (compile-time isolated via `private[customers]`).
  *
  * Enforces lifecycle transitions, B2B company profile requirement, and NetInvoice eligibility.
  */
private[customers] final case class Customer(
    id: CustomerId,
    segment: CustomerSegment,
    status: CustomerStatus,
    tier: CustomerTier,
    company: Option[CompanyProfile],
    contact: ContactPerson,
    billingAddress: Address,
    shippingAddresses: List[Address],
    paymentTerms: PaymentTerms,
    notes: List[AccountNote],
    tags: Set[String],
    createdAt: Instant,
    additionalContacts: List[ContactPerson] = Nil,
    defaultShippingIndex: Option[Int] = None,
    auditLog: List[CustomerAuditEntry] = Nil
):
  private def appendAudit(
      action: String,
      summary: String,
      actor: CustomerActor,
      at: Instant
  ): List[CustomerAuditEntry] =
    auditLog :+ CustomerAuditEntry(action, summary, actor, at)

  private def normalizeDefaultIndex(addrs: List[Address], idx: Option[Int]): Option[Int] =
    if addrs.isEmpty then None
    else idx.filter(i => i >= 0 && i < addrs.size).orElse(Some(0))

  def approve(actor: CustomerActor, at: Instant): Either[CustomerError, Customer] =
    status match
      case CustomerStatus.PendingApproval | CustomerStatus.Suspended =>
        Right(
          copy(
            status = CustomerStatus.Active,
            auditLog = appendAudit("Approved", s"Status changed from $status to Active", actor, at)
          )
        )
      case other =>
        Left(CustomerError.InvalidStatusTransition(id, other, CustomerStatus.Active))

  def suspend(
      reason: NonEmptyString,
      by: Option[EmployeeId],
      byName: Option[NonEmptyString],
      at: Instant
  ): Either[CustomerError, Customer] =
    val actor = by.map(id => CustomerActor.Employee(id, byName)).getOrElse(CustomerActor.System)
    status match
      case CustomerStatus.Active =>
        Right(
          copy(
            status = CustomerStatus.Suspended,
            paymentTerms = PaymentTerms.PrepaidOnly,
            notes = notes :+ AccountNote(reason, at, by),
            auditLog = appendAudit("Suspended", s"Account suspended: ${reason.value}", actor, at)
          )
        )
      case other =>
        Left(CustomerError.InvalidStatusTransition(id, other, CustomerStatus.Suspended))

  def deactivate(
      reason: NonEmptyString,
      by: Option[EmployeeId],
      byName: Option[NonEmptyString],
      at: Instant
  ): Either[CustomerError, Customer] =
    val actor = by.map(id => CustomerActor.Employee(id, byName)).getOrElse(CustomerActor.System)
    status match
      case CustomerStatus.Deactivated =>
        Left(CustomerError.InvalidStatusTransition(id, CustomerStatus.Deactivated, CustomerStatus.Deactivated))
      case _ =>
        Right(
          copy(
            status = CustomerStatus.Deactivated,
            paymentTerms = PaymentTerms.PrepaidOnly,
            notes = notes :+ AccountNote(reason, at, by),
            auditLog = appendAudit("Deactivated", s"Account deactivated: ${reason.value}", actor, at)
          )
        )

  def addNote(text: NonEmptyString, by: Option[EmployeeId], byName: Option[NonEmptyString], at: Instant): Customer =
    val actor = by.map(id => CustomerActor.Employee(id, byName)).getOrElse(CustomerActor.System)
    copy(
      notes = notes :+ AccountNote(text, at, by),
      auditLog = appendAudit("NoteAdded", s"Internal note added", actor, at)
    )

  def updateProfile(cmd: UpdateCustomerProfileCmd, at: Instant): Either[CustomerError, Customer] =
    val isB2B = segment.isB2b
    if isB2B && cmd.company.isEmpty then Left(CustomerError.CompanyProfileRequired(segment))
    else if !isB2B && cmd.additionalContacts.exists(_.nonEmpty) then
      Left(CustomerError.MultipleContactsNotAllowed(segment))
    else
      Customer.normalizeCompany(cmd.company, cmd.billingAddress).map { nextCompany =>
        val nextContacts = cmd.additionalContacts.getOrElse(additionalContacts)
        val nextShipping = cmd.shippingAddresses.getOrElse(shippingAddresses)
        val nextDefIdx   = normalizeDefaultIndex(nextShipping, cmd.defaultShippingIndex.orElse(defaultShippingIndex))
        val diffs        = List(
          Option.when(nextCompany != company)("company details"),
          Option.when(cmd.contact != contact)("primary contact"),
          Option.when(nextContacts != additionalContacts)(s"additional contacts (${nextContacts.size})"),
          Option.when(cmd.billingAddress != billingAddress)("billing address"),
          Option.when(nextShipping != shippingAddresses || nextDefIdx != defaultShippingIndex)(
            s"delivery addresses (${nextShipping.size})"
          ),
          Option.when(cmd.tags != tags)("tags")
        ).flatten
        val summary = if diffs.nonEmpty then s"Updated ${diffs.mkString(", ")}" else "Profile saved (no field changes)"
        copy(
          company = nextCompany,
          contact = cmd.contact,
          billingAddress = cmd.billingAddress,
          shippingAddresses = nextShipping,
          defaultShippingIndex = nextDefIdx,
          additionalContacts = nextContacts,
          tags = cmd.tags,
          auditLog = appendAudit("ProfileUpdated", summary, cmd.actor, at)
        )
      }

  def updateAddresses(cmd: UpdateCustomerAddressesCmd, at: Instant): Customer =
    val nextDefIdx = normalizeDefaultIndex(cmd.shippingAddresses, cmd.defaultShippingIndex)
    val summary    =
      s"Billing: ${cmd.billingAddress.street.value}, ${cmd.billingAddress.city.value}; ${cmd.shippingAddresses.size} delivery address(es)"
    copy(
      billingAddress = cmd.billingAddress,
      shippingAddresses = cmd.shippingAddresses,
      defaultShippingIndex = nextDefIdx,
      auditLog = appendAudit("AddressesUpdated", summary, cmd.actor, at)
    )

  def withTier(newTier: CustomerTier, actor: CustomerActor, at: Instant): Customer =
    if newTier == tier then this
    else
      copy(
        tier = newTier,
        auditLog = appendAudit("TierChanged", s"Tier changed from $tier to $newTier", actor, at)
      )

  def withPaymentTerms(terms: PaymentTerms, actor: CustomerActor, at: Instant): Either[CustomerError, Customer] =
    terms match
      case PaymentTerms.PrepaidOnly =>
        Right(
          copy(
            paymentTerms = PaymentTerms.PrepaidOnly,
            auditLog = appendAudit("PaymentTermsChanged", "Payment terms set to PrepaidOnly", actor, at)
          )
        )
      case PaymentTerms.NetInvoice(days, limit) =>
        if status != CustomerStatus.Active then
          Left(CustomerError.NetInvoiceNotEligible(id, s"Customer status is $status (must be Active)"))
        else if segment == CustomerSegment.Individual then
          Left(CustomerError.NetInvoiceNotEligible(id, "Individual customers cannot use NetInvoice terms"))
        else if days <= 0 || days > 90 then
          Left(CustomerError.InvalidCreditTerms(s"dueDays must be between 1 and 90, got $days"))
        else if !limit.amount.isPositive then
          Left(CustomerError.InvalidCreditTerms(s"creditLimit must be positive, got ${limit.amount.value}"))
        else
          Right(
            copy(
              paymentTerms = terms,
              auditLog = appendAudit(
                "PaymentTermsChanged",
                s"Granted Net-$days invoice terms (limit ${limit.amount.value} ${limit.currency})",
                actor,
                at
              )
            )
          )

  def toView: CustomerView =
    CustomerView(
      id = id,
      segment = segment,
      status = status,
      tier = tier,
      company = company,
      contact = contact,
      billingAddress = billingAddress,
      shippingAddresses = shippingAddresses,
      paymentTerms = paymentTerms,
      tags = tags,
      createdAt = createdAt,
      notes = notes,
      additionalContacts = additionalContacts,
      defaultShippingIndex = defaultShippingIndex,
      auditLog = auditLog
    )

private[customers] object Customer:
  def register(cmd: RegisterCustomerCmd, now: Instant): Either[CustomerError, Customer] =
    val isB2B = cmd.segment.isB2b
    if isB2B && cmd.company.isEmpty then Left(CustomerError.CompanyProfileRequired(cmd.segment))
    else if !isB2B && cmd.additionalContacts.nonEmpty then Left(CustomerError.MultipleContactsNotAllowed(cmd.segment))
    else
      normalizeCompany(cmd.company, cmd.billingAddress).map { company =>
        val initialStatus =
          if cmd.segment == CustomerSegment.Individual then CustomerStatus.Active
          else CustomerStatus.PendingApproval
        val normDefIdx =
          if cmd.shippingAddresses.isEmpty then None
          else cmd.defaultShippingIndex.filter(i => i >= 0 && i < cmd.shippingAddresses.size).orElse(Some(0))
        Customer(
          id = cmd.id,
          segment = cmd.segment,
          status = initialStatus,
          tier = CustomerTier.Standard,
          company = company,
          contact = cmd.contact,
          billingAddress = cmd.billingAddress,
          shippingAddresses = cmd.shippingAddresses,
          paymentTerms = PaymentTerms.PrepaidOnly,
          notes = List.empty,
          tags = Set.empty,
          createdAt = now,
          additionalContacts = cmd.additionalContacts,
          defaultShippingIndex = normDefIdx,
          auditLog = List(
            CustomerAuditEntry(
              action = "Registered",
              summary = s"Account registered (${cmd.segment}, initial status $initialStatus)",
              actor = CustomerActor.System,
              occurredAt = now
            )
          )
        )
      }

  /** Company identifiers normalised for the billing country (Czech IČO / DIČ must be valid). */
  def normalizeCompany(
      company: Option[CompanyProfile],
      billing: Address
  ): Either[CustomerError, Option[CompanyProfile]] =
    company match
      case None    => Right(None)
      case Some(c) => CzechBusinessIds.normalizeProfile(c, billing.countryCode.value).map(Some(_))

private[customers] trait CustomerRepository:
  def findById(id: CustomerId): IO[Option[Customer]]
  def findByEmail(email: EmailAddress): IO[Option[Customer]]
  def findByRegistrationNumber(regNo: NonEmptyString): IO[Option[Customer]]
  def findByVatId(vatId: NonEmptyString): IO[Option[Customer]]

  /** Customers matching `filter` (semantics: [[CustomerSearch.matches]]), newest first. */
  def search(filter: CustomerFilter): IO[List[Customer]]
  def save(customer: Customer): IO[Unit]

/** The reference semantics of [[CustomerFilter]]. In-memory adapters apply it directly; the Postgres adapter
  * translates it to SQL and must agree with it (checked by the repository contract spec).
  */
private[customers] object CustomerSearch:
  /** The free-text needle: trimmed, lower-cased, `None` when blank. */
  def needle(filter: CustomerFilter): Option[String] = filter.query.map(_.trim.toLowerCase).filter(_.nonEmpty)

  /** Free text matches (case-insensitive substring) the id, primary & additional contacts' name and e-mail,
    * company name, IČO, DIČ and tags.
    */
  def matches(filter: CustomerFilter)(c: Customer): Boolean =
    filter.status.forall(_ == c.status) &&
      filter.segment.forall(_ == c.segment) &&
      filter.tier.forall(_ == c.tier) &&
      needle(filter).forall { q =>
        def contact(p: ContactPerson) =
          p.email.value.toLowerCase.contains(q) || s"${p.firstName.value} ${p.lastName.value}".toLowerCase.contains(q)
        c.id.value.toLowerCase.contains(q) ||
        contact(c.contact) ||
        c.additionalContacts.exists(contact) ||
        c.company.exists(co =>
          co.legalName.value.toLowerCase.contains(q) ||
            co.registrationNumber.value.toLowerCase.contains(q) ||
            co.vatId.exists(_.value.toLowerCase.contains(q))
        ) ||
        c.tags.exists(_.toLowerCase.contains(q))
      }

  /** In-memory reference implementation of [[CustomerRepository.search]]. */
  def apply(filter: CustomerFilter, customers: Iterable[Customer]): List[Customer] =
    customers
      .filter(matches(filter))
      .toList
      .sortBy(c => (c.createdAt, c.id.value))(using Ordering[(Instant, String)].reverse)

private[customers] final class CustomerServiceLive(
    repo: CustomerRepository,
    eventBus: EventBus
) extends CustomerService:

  override def register(cmd: RegisterCustomerCmd): EitherT[IO, CustomerError, CustomerView] =
    for
      now      <- Effects.now.liftE
      sameId   <- repo.findById(cmd.id).liftE
      _        <- Effects.failWhen(sameId.isDefined)(CustomerError.CustomerIdAlreadyExists(cmd.id))
      existing <- repo.findByEmail(cmd.contact.email).liftE
      _        <- Effects.failWhen(existing.isDefined)(CustomerError.EmailAlreadyRegistered(cmd.contact.email))
      customer <- (Customer.register(cmd, now)).liftE
      _        <- repo.save(customer).liftE
      _        <- eventBus.publish(CustomerRegistered(customer.id, customer.segment, customer.tier, now)).liftE
    yield customer.toView

  override def getById(id: CustomerId): EitherT[IO, CustomerError.NotFound, CustomerView] =
    repo.findById(id).someOrFail(new CustomerError.NotFound(id)).map(_.toView)

  override def findByIdentifier(
      identifier: CustomerIdentifier
  ): EitherT[IO, CustomerError.NotFoundByIdentifier, CustomerView] =
    val lookup = identifier match
      case CustomerIdentifier.Email(email)        => repo.findByEmail(email)
      case CustomerIdentifier.CompanyRegNo(regNo) => repo.findByRegistrationNumber(regNo)
      case CustomerIdentifier.VatId(vatId)        => repo.findByVatId(vatId)
    lookup.someOrFail(new CustomerError.NotFoundByIdentifier(identifier)).map(_.toView)

  override def listCustomers(filter: CustomerFilter = CustomerFilter()): IO[List[CustomerView]] =
    repo.search(filter).map(_.map(_.toView))

  override def approve(
      id: CustomerId,
      actor: CustomerActor = CustomerActor.System
  ): EitherT[IO, CustomerError, CustomerView] =
    for
      now      <- Effects.now.liftE
      customer <- repo.findById(id).someOrFail(CustomerError.NotFound(id))
      updated  <- (customer.approve(actor, now)).liftE
      _        <- repo.save(updated).liftE
      _        <- eventBus.publish(CustomerApproved(updated.id, now)).liftE
    yield updated.toView

  override def suspend(
      id: CustomerId,
      reason: NonEmptyString,
      by: Option[EmployeeId],
      byName: Option[NonEmptyString] = None
  ): EitherT[IO, CustomerError, CustomerView] =
    for
      now      <- Effects.now.liftE
      customer <- repo.findById(id).someOrFail(CustomerError.NotFound(id))
      updated  <- (customer.suspend(reason, by, byName, now)).liftE
      _        <- repo.save(updated).liftE
    yield updated.toView

  override def deactivate(
      id: CustomerId,
      reason: NonEmptyString,
      by: Option[EmployeeId],
      byName: Option[NonEmptyString] = None
  ): EitherT[IO, CustomerError, CustomerView] =
    for
      now      <- Effects.now.liftE
      customer <- repo.findById(id).someOrFail(CustomerError.NotFound(id))
      updated  <- (customer.deactivate(reason, by, byName, now)).liftE
      _        <- repo.save(updated).liftE
    yield updated.toView

  override def changeTier(
      id: CustomerId,
      newTier: CustomerTier,
      actor: CustomerActor = CustomerActor.System
  ): EitherT[IO, CustomerError, CustomerView] =
    for
      now      <- Effects.now.liftE
      customer <- repo.findById(id).someOrFail(CustomerError.NotFound(id))
      prev    = customer.tier
      updated = customer.withTier(newTier, actor, now)
      _ <- repo.save(updated).liftE
      _ <- eventBus.publish(CustomerTierChanged(updated.id, prev, newTier, now)).whenA(prev != newTier).liftE
    yield updated.toView

  override def grantPaymentTerms(
      id: CustomerId,
      terms: PaymentTerms,
      actor: CustomerActor = CustomerActor.System
  ): EitherT[IO, CustomerError, CustomerView] =
    for
      now      <- Effects.now.liftE
      customer <- repo.findById(id).someOrFail(CustomerError.NotFound(id))
      updated  <- (customer.withPaymentTerms(terms, actor, now)).liftE
      _        <- repo.save(updated).liftE
    yield updated.toView

  override def updateProfile(cmd: UpdateCustomerProfileCmd): EitherT[IO, CustomerError, CustomerView] =
    for
      now      <- Effects.now.liftE
      customer <- repo.findById(cmd.id).someOrFail(CustomerError.NotFound(cmd.id))
      _        <- (repo
        .findByEmail(cmd.contact.email)
        .liftE
        .flatMap(existing =>
          Effects.failWhen(existing.exists(_.id != cmd.id))(CustomerError.EmailAlreadyRegistered(cmd.contact.email))
        ))
        .whenA(cmd.contact.email != customer.contact.email)
      updated <- (customer.updateProfile(cmd, now)).liftE
      _       <- repo.save(updated).liftE
    yield updated.toView

  override def updateAddresses(cmd: UpdateCustomerAddressesCmd): EitherT[IO, CustomerError, CustomerView] =
    for
      now      <- Effects.now.liftE
      customer <- repo.findById(cmd.id).someOrFail(CustomerError.NotFound(cmd.id))
      updated = customer.updateAddresses(cmd, now)
      _ <- repo.save(updated).liftE
    yield updated.toView

  override def addNote(
      id: CustomerId,
      text: NonEmptyString,
      by: Option[EmployeeId],
      byName: Option[NonEmptyString] = None
  ): EitherT[IO, CustomerError, CustomerView] =
    for
      now      <- Effects.now.liftE
      customer <- repo.findById(id).someOrFail(CustomerError.NotFound(id))
      updated = customer.addNote(text, by, byName, now)
      _ <- repo.save(updated).liftE
    yield updated.toView

private[customers] object CustomerServiceLive:
  def make(repo: CustomerRepository, eventBus: EventBus): CustomerService = CustomerServiceLive(repo, eventBus)
