package mpbuilder.customers
package db

import core.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import doobie.*
import doobie.implicits.*
import doobie.postgres.implicits.*
import doobie.generic.auto.*
import mpbuilder.platform.db.*
import mpbuilder.platform.db.SharedColumns.given
import mpbuilder.shared.*

import java.time.Instant

/** Row shapes of the `customers` schema (column names are the snake_case field names). */
private[customers] object CustomerRows:

  given Meta[CustomerStatus] = SqlColumns.enumName("CustomerStatus", CustomerStatus.values)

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

import CustomerRows.{given, *}

private[customers] final class PostgresCustomerRepository(db: Database) extends CustomerRepository:

  private def selectCustomer =
    sql"""SELECT id, segment, status, tier, email, first_name, last_name, phone, role_title,
              company_legal_name, company_reg_no, company_vat_id, company_contact_person,
              billing_street, billing_city, billing_postal_code, billing_country_code,
              payment_terms, credit_due_days, credit_limit, credit_currency, tags,
              default_shipping_index, created_at
       FROM customers.customers"""

  /** Loads the given customer rows together with all their child rows (one query per child table). */
  private def hydrate(rows: List[CustomerRow]): DbHydrate =
    val ids = List.from(rows.map(_.id.value))
    for
      addresses <- sql"""SELECT customer_id, street, city, postal_code, country_code FROM customers.shipping_addresses
                         WHERE customer_id = ANY($ids) ORDER BY customer_id, position""".query[AddressRow].to[List]
      contacts <-
        sql"""SELECT customer_id, first_name, last_name, email, phone, role_title FROM customers.additional_contacts
                         WHERE customer_id = ANY($ids) ORDER BY customer_id, position""".query[ContactRow].to[List]
      notes <- sql"""SELECT customer_id, text, author_id, created_at FROM customers.account_notes
                         WHERE customer_id = ANY($ids) ORDER BY customer_id, position""".query[NoteRow].to[List]
      audit <- sql"""SELECT customer_id, action, summary, actor_kind, actor_ref, actor_name, occurred_at
                         FROM customers.audit_log
                         WHERE customer_id = ANY($ids) ORDER BY customer_id, seq""".query[AuditRow].to[List]
    yield
      val addressesBy = addresses.toList.groupMap(_.customerId)(_.toAddress)
      val contactsBy  = contacts.toList.groupMap(_.customerId)(_.toContact)
      val notesBy     = notes.toList.groupMap(_.customerId)(_.toNote)
      val auditBy     = audit.toList.groupMap(_.customerId)(_.toEntry)
      rows.toList.map { r =>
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

  private type DbHydrate = ConnectionIO[List[Customer]]

  private def query(where: Fragment): IO[List[Customer]] =
    db.run((selectCustomer ++ where).query[CustomerRow].to[List].flatMap(hydrate))

  override def findById(id: CustomerId): IO[Option[Customer]] =
    query(sql" WHERE id = $id").map(_.headOption)

  override def findByEmail(email: EmailAddress): IO[Option[Customer]] =
    query(sql" WHERE email = $email").map(_.headOption)

  override def findByRegistrationNumber(regNo: NonEmptyString): IO[Option[Customer]] =
    query(
      sql" WHERE regexp_replace(company_reg_no, '\s+', '', 'g') = ${normalizeRegNo(regNo.value)} ORDER BY id LIMIT 1"
    )
      .map(_.headOption)

  override def findByVatId(vatId: NonEmptyString): IO[Option[Customer]] =
    query(
      sql" WHERE upper(regexp_replace(company_vat_id, '\s+', '', 'g')) = ${normalizeVatId(vatId.value)} ORDER BY id LIMIT 1"
    )
      .map(_.headOption)

  override def search(filter: CustomerFilter): IO[List[Customer]] =
    val conditions = List(
      filter.status.map(s => sql"status = $s"),
      filter.segment.map(s => sql"segment = $s"),
      filter.tier.map(t => sql"tier = $t"),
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
            Fragment.const0("EXISTS (SELECT 1 FROM unnest(tags) AS t(tag) WHERE ") ++ SqlWhere.contains("tag", q) ++
              Fragment.const0(")"),
            Fragment.const0(
              "EXISTS (SELECT 1 FROM customers.additional_contacts ac WHERE ac.customer_id = customers.customers.id AND "
            ) ++ SqlWhere.containsAny(q, "ac.email", "ac.first_name || ' ' || ac.last_name") ++ Fragment.const0(")")
          )
        )
      }
    ).flatten
    query(SqlWhere(conditions) ++ sql""" ORDER BY created_at DESC, id COLLATE "C" DESC""")

  override def save(c: Customer): IO[Unit] =
    val co                                     = c.company
    val (terms, dueDays, limit, limitCurrency) = c.paymentTerms match
      case PaymentTerms.PrepaidOnly              => ("PrepaidOnly", None, None, None)
      case PaymentTerms.NetInvoice(days, credit) =>
        ("NetInvoice", Some(days), Some(credit.amount), Some(credit.currency))
    val tags = List.from(c.tags.toList.sorted)
    db.tx {
      for
        _ <- sql"""INSERT INTO customers.customers
                     (id, segment, status, tier, email, first_name, last_name, phone, role_title,
                      company_legal_name, company_reg_no, company_vat_id, company_contact_person,
                      billing_street, billing_city, billing_postal_code, billing_country_code,
                      payment_terms, credit_due_days, credit_limit, credit_currency, tags,
                      default_shipping_index, created_at)
                   VALUES (${c.id}, ${c.segment}, ${c.status}, ${c.tier}, ${c.contact.email},
                           ${c.contact.firstName}, ${c.contact.lastName}, ${c.contact.phone}, ${c.contact.roleTitle},
                           ${co.map(_.legalName)}, ${co.map(_.registrationNumber)}, ${co.flatMap(_.vatId)},
                           ${co.map(_.contactPerson)},
                           ${c.billingAddress.street}, ${c.billingAddress.city}, ${c.billingAddress.postalCode},
                           ${c.billingAddress.countryCode},
                           $terms, $dueDays, $limit, $limitCurrency, $tags, ${c.defaultShippingIndex}, ${c.createdAt})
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
                     updated_at = now()""".update.run
        // Mutable child collections are replaced wholesale.
        _ <- sql"DELETE FROM customers.shipping_addresses WHERE customer_id = ${c.id}".update.run
        _ <- sql"DELETE FROM customers.additional_contacts WHERE customer_id = ${c.id}".update.run
        _ <- sql"DELETE FROM customers.account_notes WHERE customer_id = ${c.id}".update.run
        _ <- c.shippingAddresses.zipWithIndex.traverse_ { (a, i) =>
          sql"""INSERT INTO customers.shipping_addresses (customer_id, position, street, city, postal_code, country_code)
                     VALUES (${c.id}, $i, ${a.street}, ${a.city}, ${a.postalCode}, ${a.countryCode})""".update.run
        }
        _ <- c.additionalContacts.zipWithIndex.traverse_ { (p, i) =>
          sql"""INSERT INTO customers.additional_contacts (customer_id, position, first_name, last_name, email, phone, role_title)
                     VALUES (${c.id}, $i, ${p.firstName}, ${p.lastName}, ${p.email}, ${p.phone}, ${p.roleTitle})""".update.run
        }
        _ <- c.notes.zipWithIndex.traverse_ { (n, i) =>
          sql"""INSERT INTO customers.account_notes (customer_id, position, text, author_id, created_at)
                     VALUES (${c.id}, $i, ${n.text}, ${n.authorId}, ${n.createdAt})""".update.run
        }
        // The audit log is append-only: insert just the entries not yet persisted.
        persisted <- sql"SELECT count(*) FROM customers.audit_log WHERE customer_id = ${c.id}".query[Long].to[List]
        _         <- (c.auditLog.zipWithIndex.drop(persisted.head.toInt)).traverse_ { (e, seq) =>
          val (kind, ref, name) = actorColumns(e.actor)
          sql"""INSERT INTO customers.audit_log (customer_id, seq, action, summary, actor_kind, actor_ref, actor_name, occurred_at)
                     VALUES (${c.id}, $seq, ${e.action}, ${e.summary}, $kind, $ref, $name, ${e.occurredAt})
                     ON CONFLICT (customer_id, seq) DO NOTHING""".update.run
        }
      yield ()
    }

object CustomersDb:
  val migrations: MigrationSet = MigrationSet("customers", "V1__customers.sql")

  /** `CustomerService` backed by PostgreSQL. */
  def service(db: Database, eventBus: EventBus): CustomerService =
    CustomerServiceLive.make(new PostgresCustomerRepository(db), eventBus)

  private[customers] def repository(db: Database): CustomerRepository = new PostgresCustomerRepository(db)
