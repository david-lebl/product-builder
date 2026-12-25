package mpbuilder.customers
package db

import core.*
import cats.effect.*
import cats.syntax.all.*
import mpbuilder.platform.db.*
import mpbuilder.platform.db.SharedColumns.*
import mpbuilder.shared.*
import skunk.*
import skunk.codec.all.*
import skunk.implicits.*

import java.time.Instant

/** Row shapes of the `customers` schema (column names are the snake_case field names). */
private[customers] object CustomerRows:

  val customerStatus: Codec[CustomerStatus] = SqlColumns.enumName("CustomerStatus", CustomerStatus.values)

  final case class CustomerRow(
      id: CustomerId,
      segment: CustomerSegment,
      status: CustomerStatus,
      tier: CustomerTier,
      email: EmailAddress,
      firstName: NonEmptyString,
      lastName: NonEmptyString,
      phone: Option[NonEmptyString],
      roleTitle: Option[NonEmptyString],
      companyLegalName: Option[NonEmptyString],
      companyRegNo: Option[NonEmptyString],
      companyVatId: Option[NonEmptyString],
      companyContactPerson: Option[NonEmptyString],
      billingStreet: NonEmptyString,
      billingCity: NonEmptyString,
      billingPostalCode: NonEmptyString,
      billingCountryCode: NonEmptyString,
      paymentTerms: String,
      creditDueDays: Option[Int],
      creditLimit: Option[Money],
      creditCurrency: Option[Currency],
      tags: List[String],
      defaultShippingIndex: Option[Int],
      createdAt: Instant
  )

  final case class AddressRow(
      customerId: CustomerId,
      street: NonEmptyString,
      city: NonEmptyString,
      postalCode: NonEmptyString,
      countryCode: NonEmptyString
  ):
    def toAddress: Address = Address(street, city, postalCode, countryCode)

  final case class ContactRow(
      customerId: CustomerId,
      firstName: NonEmptyString,
      lastName: NonEmptyString,
      email: EmailAddress,
      phone: Option[NonEmptyString],
      roleTitle: Option[NonEmptyString]
  ):
    def toContact: ContactPerson = ContactPerson(firstName, lastName, email, phone, roleTitle)

  final case class NoteRow(
      customerId: CustomerId,
      text: NonEmptyString,
      authorId: Option[EmployeeId],
      createdAt: Instant
  ):
    def toNote: AccountNote = AccountNote(text, createdAt, authorId)

  final case class AuditRow(
      customerId: CustomerId,
      action: String,
      summary: String,
      actorKind: String,
      actorRef: Option[String],
      actorName: Option[NonEmptyString],
      occurredAt: Instant
  ):
    def toEntry: CustomerAuditEntry =
      val actor = actorKind match
        case "CustomerSelf" =>
          CustomerActor.CustomerSelf(SqlColumns.decoded("CustomerId", CustomerId(actorRef.get)), actorName.get)
        case "Employee" => CustomerActor.Employee(SqlColumns.decoded("EmployeeId", EmployeeId(actorRef.get)), actorName)
        case _          => CustomerActor.System
      CustomerAuditEntry(action, summary, actor, occurredAt)

  def actorColumns(a: CustomerActor): (String, Option[String], Option[NonEmptyString]) = a match
    case CustomerActor.System                 => ("System", None, None)
    case CustomerActor.CustomerSelf(id, name) => ("CustomerSelf", Some(id.value), Some(name))
    case CustomerActor.Employee(id, name)     => ("Employee", Some(id.value), name)

  /** Same normalization as the in-memory adapter (and the `customers_*_idx` expression indexes). */
  def normalizeRegNo(raw: String): String = raw.replaceAll("\\s+", "")
  def normalizeVatId(raw: String): String = raw.replaceAll("\\s+", "").toUpperCase

  val customerRowCodec: Codec[CustomerRow] =
    (customerId *: customerSegment *: customerStatus *: customerTier *: emailAddress *:
      nonEmptyString *: nonEmptyString *: nonEmptyString.opt *: nonEmptyString.opt *:
      nonEmptyString.opt *: nonEmptyString.opt *: nonEmptyString.opt *: nonEmptyString.opt *:
      nonEmptyString *: nonEmptyString *: nonEmptyString *: nonEmptyString *:
      text *: int4.opt *: money.opt *: currency.opt *: SqlColumns.textList *:
      int4.opt *: instant).to[CustomerRow]

  val addressRowCodec: Codec[AddressRow] =
    (customerId *: nonEmptyString *: nonEmptyString *: nonEmptyString *: nonEmptyString).to[AddressRow]

  val contactRowCodec: Codec[ContactRow] =
    (customerId *: nonEmptyString *: nonEmptyString *: emailAddress *: nonEmptyString.opt *: nonEmptyString.opt)
      .to[ContactRow]

  val noteRowCodec: Codec[NoteRow] =
    (customerId *: nonEmptyString *: employeeId.opt *: instant).to[NoteRow]

  val auditRowCodec: Codec[AuditRow] =
    (customerId *: text *: text *: text *: text.opt *: nonEmptyString.opt *: instant).to[AuditRow]

import CustomerRows.*

private[customers] final class PostgresCustomerRepository(db: Database) extends CustomerRepository:

  private val selectCustomer: AppliedFragment =
    sql"""SELECT id, segment, status, tier, email, first_name, last_name, phone, role_title,
              company_legal_name, company_reg_no, company_vat_id, company_contact_person,
              billing_street, billing_city, billing_postal_code, billing_country_code,
              payment_terms, credit_due_days, credit_limit, credit_currency, tags,
              default_shipping_index, created_at
       FROM customers.customers"""(Void)

  private val shippingAddressesQuery: Query[List[String], AddressRow] =
    sql"""SELECT customer_id, street, city, postal_code, country_code FROM customers.shipping_addresses
          WHERE customer_id = ANY(${SqlColumns.textList}) ORDER BY customer_id, position""".query(addressRowCodec)

  private val additionalContactsQuery: Query[List[String], ContactRow] =
    sql"""SELECT customer_id, first_name, last_name, email, phone, role_title FROM customers.additional_contacts
          WHERE customer_id = ANY(${SqlColumns.textList}) ORDER BY customer_id, position""".query(contactRowCodec)

  private val accountNotesQuery: Query[List[String], NoteRow] =
    sql"""SELECT customer_id, text, author_id, created_at FROM customers.account_notes
          WHERE customer_id = ANY(${SqlColumns.textList}) ORDER BY customer_id, position""".query(noteRowCodec)

  private val auditLogQuery: Query[List[String], AuditRow] =
    sql"""SELECT customer_id, action, summary, actor_kind, actor_ref, actor_name, occurred_at
          FROM customers.audit_log
          WHERE customer_id = ANY(${SqlColumns.textList}) ORDER BY customer_id, seq""".query(auditRowCodec)

  private val upsertCustomerCmd: Command[CustomerRow] =
    sql"""INSERT INTO customers.customers
            (id, segment, status, tier, email, first_name, last_name, phone, role_title,
             company_legal_name, company_reg_no, company_vat_id, company_contact_person,
             billing_street, billing_city, billing_postal_code, billing_country_code,
             payment_terms, credit_due_days, credit_limit, credit_currency, tags,
             default_shipping_index, created_at)
          VALUES ($customerRowCodec)
          ON CONFLICT (id) DO UPDATE SET
            segment = EXCLUDED.segment, status = EXCLUDED.status, tier = EXCLUDED.tier,
            email = EXCLUDED.email, first_name = EXCLUDED.first_name, last_name = EXCLUDED.last_name,
            phone = EXCLUDED.phone, role_title = EXCLUDED.role_title,
            company_legal_name = EXCLUDED.company_legal_name, company_reg_no = EXCLUDED.company_reg_no,
            company_vat_id = EXCLUDED.company_vat_id, company_contact_person = EXCLUDED.company_contact_person,
            billing_street = EXCLUDED.billing_street, billing_city = EXCLUDED.billing_city,
            billing_postal_code = EXCLUDED.billing_postal_code, billing_country_code = EXCLUDED.billing_country_code,
            payment_terms = EXCLUDED.payment_terms, credit_due_days = EXCLUDED.credit_due_days,
            credit_limit = EXCLUDED.credit_limit, credit_currency = EXCLUDED.credit_currency,
            tags = EXCLUDED.tags, default_shipping_index = EXCLUDED.default_shipping_index,
            updated_at = now()""".command

  private val deleteShippingCmd: Command[CustomerId] =
    sql"DELETE FROM customers.shipping_addresses WHERE customer_id = $customerId".command

  private val deleteContactsCmd: Command[CustomerId] =
    sql"DELETE FROM customers.additional_contacts WHERE customer_id = $customerId".command

  private val deleteNotesCmd: Command[CustomerId] =
    sql"DELETE FROM customers.account_notes WHERE customer_id = $customerId".command

  private val insertShippingCmd
      : Command[(CustomerId, Int, NonEmptyString, NonEmptyString, NonEmptyString, NonEmptyString)] =
    sql"""INSERT INTO customers.shipping_addresses (customer_id, position, street, city, postal_code, country_code)
          VALUES ($customerId, $int4, $nonEmptyString, $nonEmptyString, $nonEmptyString, $nonEmptyString)""".command

  private val insertContactCmd: Command[
    (CustomerId, Int, NonEmptyString, NonEmptyString, EmailAddress, Option[NonEmptyString], Option[NonEmptyString])
  ] =
    sql"""INSERT INTO customers.additional_contacts (customer_id, position, first_name, last_name, email, phone, role_title)
          VALUES ($customerId, $int4, $nonEmptyString, $nonEmptyString, $emailAddress, ${nonEmptyString.opt}, ${nonEmptyString.opt})""".command

  private val insertNoteCmd: Command[(CustomerId, Int, NonEmptyString, Option[EmployeeId], Instant)] =
    sql"""INSERT INTO customers.account_notes (customer_id, position, text, author_id, created_at)
          VALUES ($customerId, $int4, $nonEmptyString, ${employeeId.opt}, $instant)""".command

  private val countAuditQuery: Query[CustomerId, Long] =
    sql"SELECT count(*) FROM customers.audit_log WHERE customer_id = $customerId".query(int8)

  private val insertAuditCmd
      : Command[(CustomerId, Int, String, String, String, Option[String], Option[NonEmptyString], Instant)] =
    sql"""INSERT INTO customers.audit_log (customer_id, seq, action, summary, actor_kind, actor_ref, actor_name, occurred_at)
          VALUES ($customerId, $int4, $text, $text, $text, ${text.opt}, ${nonEmptyString.opt}, $instant)
          ON CONFLICT (customer_id, seq) DO NOTHING""".command

  /** Loads the given customer rows together with all their child rows (one query per child table). */
  private def hydrate(s: Session[IO], rows: List[CustomerRow]): IO[List[Customer]] =
    if rows.isEmpty then IO.pure(Nil)
    else
      val ids = rows.map(_.id.value)
      for
        addresses <- s.execute(shippingAddressesQuery)(ids)
        contacts  <- s.execute(additionalContactsQuery)(ids)
        notes     <- s.execute(accountNotesQuery)(ids)
        audit     <- s.execute(auditLogQuery)(ids)
      yield
        val addressesBy = addresses.groupMap(_.customerId)(_.toAddress)
        val contactsBy  = contacts.groupMap(_.customerId)(_.toContact)
        val notesBy     = notes.groupMap(_.customerId)(_.toNote)
        val auditBy     = audit.groupMap(_.customerId)(_.toEntry)
        rows.map { r =>
          val company = r.companyLegalName.map { legalName =>
            CompanyProfile(legalName, r.companyRegNo.get, r.companyVatId, r.companyContactPerson.get)
          }
          val terms = r.paymentTerms match
            case "NetInvoice" =>
              PaymentTerms.NetInvoice(r.creditDueDays.get, Price(r.creditLimit.get, r.creditCurrency.get))
            case _ => PaymentTerms.PrepaidOnly
          Customer(
            id = r.id,
            segment = r.segment,
            status = r.status,
            tier = r.tier,
            company = company,
            contact = ContactPerson(r.firstName, r.lastName, r.email, r.phone, r.roleTitle),
            billingAddress = Address(r.billingStreet, r.billingCity, r.billingPostalCode, r.billingCountryCode),
            shippingAddresses = addressesBy.getOrElse(r.id, Nil),
            paymentTerms = terms,
            notes = notesBy.getOrElse(r.id, Nil),
            tags = r.tags.toSet,
            createdAt = r.createdAt,
            additionalContacts = contactsBy.getOrElse(r.id, Nil),
            defaultShippingIndex = r.defaultShippingIndex,
            auditLog = auditBy.getOrElse(r.id, Nil)
          )
        }

  private def query(where: AppliedFragment): IO[List[Customer]] =
    val af = selectCustomer |+| where
    db.run { s =>
      s.execute(af.fragment.query(customerRowCodec))(af.argument).flatMap(hydrate(s, _))
    }

  override def findById(id: CustomerId): IO[Option[Customer]] =
    query(sql" WHERE id = $customerId"(id)).map(_.headOption)

  override def findByEmail(email: EmailAddress): IO[Option[Customer]] =
    query(sql" WHERE email = $emailAddress"(email)).map(_.headOption)

  override def findByRegistrationNumber(regNo: NonEmptyString): IO[Option[Customer]] =
    query(
      sql""" WHERE regexp_replace(company_reg_no, '\s+', '', 'g') = $text ORDER BY id LIMIT 1"""(
        normalizeRegNo(regNo.value)
      )
    ).map(_.headOption)

  override def findByVatId(vatId: NonEmptyString): IO[Option[Customer]] =
    query(
      sql""" WHERE upper(regexp_replace(company_vat_id, '\s+', '', 'g')) = $text ORDER BY id LIMIT 1"""(
        normalizeVatId(vatId.value)
      )
    ).map(_.headOption)

  override def search(filter: CustomerFilter): IO[List[Customer]] =
    val conditions: List[AppliedFragment] = List(
      filter.status.map(s => sql"status = $customerStatus"(s)),
      filter.segment.map(s => sql"segment = $customerSegment"(s)),
      filter.tier.map(t => sql"tier = $customerTier"(t)),
      CustomerSearch.needle(filter).map { q =>
        SqlWhere.anyOf(
          List(
            SqlWhere.containsAny(
              q,
              "id",
              "email",
              "first_name || ' ' || last_name",
              "company_legal_name",
              "company_reg_no",
              "company_vat_id"
            ),
            sql"EXISTS (SELECT 1 FROM unnest(tags) AS t(tag) WHERE "(Void) |+| SqlWhere.contains("tag", q) |+|
              sql")"(Void),
            sql"EXISTS (SELECT 1 FROM customers.additional_contacts ac WHERE ac.customer_id = customers.customers.id AND "(
              Void
            ) |+| SqlWhere.containsAny(q, "ac.email", "ac.first_name || ' ' || ac.last_name") |+| sql")"(Void)
          )
        )
      }
    ).flatten
    query(SqlWhere(conditions) |+| sql""" ORDER BY created_at DESC, id COLLATE "C" DESC"""(Void))

  override def save(c: Customer): IO[Unit] =
    val co                                     = c.company
    val (terms, dueDays, limit, limitCurrency) = c.paymentTerms match
      case PaymentTerms.PrepaidOnly              => ("PrepaidOnly", None, None, None)
      case PaymentTerms.NetInvoice(days, credit) =>
        ("NetInvoice", Some(days), Some(credit.amount), Some(credit.currency))
    val tags = c.tags.toList.sorted
    val row  = CustomerRow(
      id = c.id,
      segment = c.segment,
      status = c.status,
      tier = c.tier,
      email = c.contact.email,
      firstName = c.contact.firstName,
      lastName = c.contact.lastName,
      phone = c.contact.phone,
      roleTitle = c.contact.roleTitle,
      companyLegalName = co.map(_.legalName),
      companyRegNo = co.map(_.registrationNumber),
      companyVatId = co.flatMap(_.vatId),
      companyContactPerson = co.map(_.contactPerson),
      billingStreet = c.billingAddress.street,
      billingCity = c.billingAddress.city,
      billingPostalCode = c.billingAddress.postalCode,
      billingCountryCode = c.billingAddress.countryCode,
      paymentTerms = terms,
      creditDueDays = dueDays,
      creditLimit = limit,
      creditCurrency = limitCurrency,
      tags = tags,
      defaultShippingIndex = c.defaultShippingIndex,
      createdAt = c.createdAt
    )
    db.tx { s =>
      for
        _ <- s.execute(upsertCustomerCmd)(row)
        // Mutable child collections are replaced wholesale.
        _ <- s.execute(deleteShippingCmd)(c.id)
        _ <- s.execute(deleteContactsCmd)(c.id)
        _ <- s.execute(deleteNotesCmd)(c.id)
        _ <- c.shippingAddresses.zipWithIndex.traverse_ { (a, i) =>
          s.execute(insertShippingCmd)((c.id, i, a.street, a.city, a.postalCode, a.countryCode))
        }
        _ <- c.additionalContacts.zipWithIndex.traverse_ { (p, i) =>
          s.execute(insertContactCmd)((c.id, i, p.firstName, p.lastName, p.email, p.phone, p.roleTitle))
        }
        _ <- c.notes.zipWithIndex.traverse_ { (n, i) =>
          s.execute(insertNoteCmd)((c.id, i, n.text, n.authorId, n.createdAt))
        }
        // The audit log is append-only: insert just the entries not yet persisted.
        persisted <- s.unique(countAuditQuery)(c.id)
        _         <- c.auditLog.zipWithIndex.drop(persisted.toInt).traverse_ { (e, seq) =>
          val (kind, ref, name) = actorColumns(e.actor)
          s.execute(insertAuditCmd)((c.id, seq, e.action, e.summary, kind, ref, name, e.occurredAt))
        }
      yield ()
    }

object CustomersDb:
  val migrations: MigrationSet =
    MigrationSet.fromEmbedded("customers", EmbeddedMigrations.scripts, "V1__customers.sql")

  /** `CustomerService` backed by PostgreSQL. */
  def service(db: Database, eventBus: EventBus): CustomerService =
    CustomerServiceLive.make(new PostgresCustomerRepository(db), eventBus)

  private[customers] def repository(db: Database): CustomerRepository = new PostgresCustomerRepository(db)
