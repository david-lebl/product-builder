import { CustomerActor, type CustomerFilter, type CustomerStatus, PaymentTerms } from '@mpb/customers-core'
import { type Customer, type CustomerRepository, CustomerSearch } from '@mpb/customers-core/ports'
import type { Database, Sql } from '@mpb/platform-db'
import {
  type Address,
  absurd,
  type Currency,
  CustomerId,
  type CustomerSegment,
  type CustomerTier,
  type EmailAddress,
  EmployeeId,
  Instant,
  Money,
  type NonEmptyString,
} from '@mpb/shared'

type CustomerRow = {
  id: CustomerId
  segment: CustomerSegment
  status: CustomerStatus
  tier: CustomerTier
  email: EmailAddress
  first_name: NonEmptyString
  last_name: NonEmptyString
  phone: NonEmptyString | null
  role_title: NonEmptyString | null
  company_legal_name: NonEmptyString | null
  company_reg_no: NonEmptyString | null
  company_vat_id: NonEmptyString | null
  company_contact_person: NonEmptyString | null
  billing_street: NonEmptyString
  billing_city: NonEmptyString
  billing_postal_code: NonEmptyString
  billing_country_code: NonEmptyString
  payment_terms: PaymentTerms['_tag']
  credit_due_days: number | null
  credit_limit: string | null
  credit_currency: Currency | null
  tags: string[]
  default_shipping_index: number | null
  created_at: Date
}
type Child = { customer_id: CustomerId }
type AddressRow = Child & {
  street: NonEmptyString
  city: NonEmptyString
  postal_code: NonEmptyString
  country_code: NonEmptyString
}
type ContactRow = Child & {
  first_name: NonEmptyString
  last_name: NonEmptyString
  email: EmailAddress
  phone: NonEmptyString | null
  role_title: NonEmptyString | null
}
type NoteRow = Child & { text: NonEmptyString; author_id: EmployeeId | null; created_at: Date }
type AuditRow = Child & {
  action: string
  summary: string
  actor_kind: CustomerActor['_tag']
  actor_ref: string | null
  actor_name: NonEmptyString | null
  occurred_at: Date
}

/** Same normalization as the in-memory adapter (and the `customers_*_idx` expression indexes). */
const stripped = (s: string) => s.replace(/\s+/g, '')

const actorColumns = (a: CustomerActor) => {
  switch (a._tag) {
    case 'System':
      return { actor_kind: a._tag, actor_ref: null, actor_name: null }
    case 'CustomerSelf':
      return { actor_kind: a._tag, actor_ref: a.customerId, actor_name: a.name }
    case 'Employee':
      return { actor_kind: a._tag, actor_ref: a.employeeId, actor_name: a.name ?? null }
    default:
      return absurd(a)
  }
}

const toActor = (r: AuditRow): CustomerActor => {
  switch (r.actor_kind) {
    case 'System':
      return CustomerActor.System
    case 'CustomerSelf':
      return CustomerActor.CustomerSelf(CustomerId.unsafe(r.actor_ref!), r.actor_name!)
    case 'Employee':
      return CustomerActor.Employee(EmployeeId.unsafe(r.actor_ref!), r.actor_name ?? undefined)
    default:
      return absurd(r.actor_kind)
  }
}

const toContact = (r: Omit<ContactRow, 'customer_id'>) => ({
  firstName: r.first_name,
  lastName: r.last_name,
  email: r.email,
  phone: r.phone ?? undefined,
  roleTitle: r.role_title ?? undefined,
})
const toAddress = (r: AddressRow): Address => ({
  street: r.street,
  city: r.city,
  postalCode: r.postal_code,
  countryCode: r.country_code,
})

/** The customers of the given rows with all their child rows (one query per child table). */
async function hydrate(sql: Sql, rows: readonly CustomerRow[]): Promise<Customer[]> {
  if (rows.length === 0) return []
  const ids = rows.map(r => r.id)
  const [addresses, contacts, notes, audit] = await Promise.all([
    sql<AddressRow[]>`
      SELECT customer_id, street, city, postal_code, country_code FROM customers.shipping_addresses
      WHERE customer_id = ANY(${ids}) ORDER BY customer_id, position`,
    sql<ContactRow[]>`
      SELECT customer_id, first_name, last_name, email, phone, role_title FROM customers.additional_contacts
      WHERE customer_id = ANY(${ids}) ORDER BY customer_id, position`,
    sql<NoteRow[]>`
      SELECT customer_id, text, author_id, created_at FROM customers.account_notes
      WHERE customer_id = ANY(${ids}) ORDER BY customer_id, position`,
    sql<AuditRow[]>`
      SELECT customer_id, action, summary, actor_kind, actor_ref, actor_name, occurred_at FROM customers.audit_log
      WHERE customer_id = ANY(${ids}) ORDER BY customer_id, seq`,
  ])
  const byCustomer = <R extends Child>(children: readonly R[]) => {
    const groups = Map.groupBy(children, c => c.customer_id)
    return (id: CustomerId): R[] => groups.get(id) ?? []
  }
  const addressesOf = byCustomer(addresses)
  const contactsOf = byCustomer(contacts)
  const notesOf = byCustomer(notes)
  const auditOf = byCustomer(audit)
  return rows.map(r => ({
    id: r.id,
    segment: r.segment,
    status: r.status,
    tier: r.tier,
    company:
      r.company_legal_name === null
        ? undefined
        : {
            legalName: r.company_legal_name,
            registrationNumber: r.company_reg_no!,
            vatId: r.company_vat_id ?? undefined,
            contactPerson: r.company_contact_person!,
          },
    contact: toContact(r),
    billingAddress: {
      street: r.billing_street,
      city: r.billing_city,
      postalCode: r.billing_postal_code,
      countryCode: r.billing_country_code,
    },
    shippingAddresses: addressesOf(r.id).map(toAddress),
    paymentTerms:
      r.payment_terms === 'NetInvoice'
        ? PaymentTerms.NetInvoice(r.credit_due_days!, {
            amount: Money.unsafe(r.credit_limit!),
            currency: r.credit_currency!,
          })
        : PaymentTerms.PrepaidOnly,
    tags: r.tags,
    createdAt: Instant.fromDate(r.created_at),
    notes: notesOf(r.id).map(n => ({
      text: n.text,
      createdAt: Instant.fromDate(n.created_at),
      authorId: n.author_id ?? undefined,
    })),
    additionalContacts: contactsOf(r.id).map(toContact),
    defaultShippingIndex: r.default_shipping_index ?? undefined,
    auditLog: auditOf(r.id).map(e => ({
      action: e.action,
      summary: e.summary,
      actor: toActor(e),
      occurredAt: Instant.fromDate(e.occurred_at),
    })),
  }))
}

const selectCustomer = (sql: Sql) => sql`
  SELECT id, segment, status, tier, email, first_name, last_name, phone, role_title,
         company_legal_name, company_reg_no, company_vat_id, company_contact_person,
         billing_street, billing_city, billing_postal_code, billing_country_code,
         payment_terms, credit_due_days, credit_limit, credit_currency, tags, default_shipping_index, created_at
  FROM customers.customers`

/** `CustomerSearch.matches` in SQL. `strpos` rather than `LIKE`: `%` and `_` in the needle are plain characters. */
const searchConditions = (sql: Sql, filter: CustomerFilter) => {
  const q = CustomerSearch.needle(filter)
  return sql`
    ${filter.status === undefined ? sql`TRUE` : sql`status = ${filter.status}`}
    AND ${filter.segment === undefined ? sql`TRUE` : sql`segment = ${filter.segment}`}
    AND ${filter.tier === undefined ? sql`TRUE` : sql`tier = ${filter.tier}`}
    AND ${
      q === undefined
        ? sql`TRUE`
        : sql`(
            strpos(lower(id), ${q}) > 0
            OR strpos(lower(email), ${q}) > 0
            OR strpos(lower(first_name || ' ' || last_name), ${q}) > 0
            OR strpos(lower(company_legal_name), ${q}) > 0
            OR strpos(lower(company_reg_no), ${q}) > 0
            OR strpos(lower(company_vat_id), ${q}) > 0
            OR EXISTS (SELECT 1 FROM unnest(tags) AS t(tag) WHERE strpos(lower(tag), ${q}) > 0)
            OR EXISTS (
              SELECT 1 FROM customers.additional_contacts ac
              WHERE ac.customer_id = customers.customers.id
                AND (strpos(lower(ac.email), ${q}) > 0
                     OR strpos(lower(ac.first_name || ' ' || ac.last_name), ${q}) > 0)))`
    }`
}

async function save(sql: Sql, c: Customer): Promise<void> {
  const { company, contact, billingAddress: billing } = c
  const credit = c.paymentTerms._tag === 'NetInvoice' ? c.paymentTerms : undefined
  const row = {
    id: c.id,
    segment: c.segment,
    status: c.status,
    tier: c.tier,
    email: contact.email,
    first_name: contact.firstName,
    last_name: contact.lastName,
    phone: contact.phone ?? null,
    role_title: contact.roleTitle ?? null,
    company_legal_name: company?.legalName ?? null,
    company_reg_no: company?.registrationNumber ?? null,
    company_vat_id: company?.vatId ?? null,
    company_contact_person: company?.contactPerson ?? null,
    billing_street: billing.street,
    billing_city: billing.city,
    billing_postal_code: billing.postalCode,
    billing_country_code: billing.countryCode,
    payment_terms: c.paymentTerms._tag,
    credit_due_days: credit?.dueDays ?? null,
    credit_limit: credit?.creditLimit.amount.toString() ?? null,
    credit_currency: credit?.creditLimit.currency ?? null,
    tags: [...c.tags].sort(),
    default_shipping_index: c.defaultShippingIndex ?? null,
  }
  await sql`
    INSERT INTO customers.customers ${sql({ ...row, created_at: c.createdAt })}
    ON CONFLICT (id) DO UPDATE SET ${sql(row)}, updated_at = now()`

  // Mutable child collections are replaced wholesale.
  const customer_id = c.id
  await sql`DELETE FROM customers.shipping_addresses WHERE customer_id = ${customer_id}`
  await sql`DELETE FROM customers.additional_contacts WHERE customer_id = ${customer_id}`
  await sql`DELETE FROM customers.account_notes WHERE customer_id = ${customer_id}`
  if (c.shippingAddresses.length > 0)
    await sql`INSERT INTO customers.shipping_addresses ${sql(
      c.shippingAddresses.map((a, position) => ({
        customer_id,
        position,
        street: a.street,
        city: a.city,
        postal_code: a.postalCode,
        country_code: a.countryCode,
      })),
    )}`
  if (c.additionalContacts.length > 0)
    await sql`INSERT INTO customers.additional_contacts ${sql(
      c.additionalContacts.map((p, position) => ({
        customer_id,
        position,
        first_name: p.firstName,
        last_name: p.lastName,
        email: p.email,
        phone: p.phone ?? null,
        role_title: p.roleTitle ?? null,
      })),
    )}`
  if (c.notes.length > 0)
    await sql`INSERT INTO customers.account_notes ${sql(
      c.notes.map((n, position) => ({
        customer_id,
        position,
        text: n.text,
        author_id: n.authorId ?? null,
        created_at: n.createdAt,
      })),
    )}`
  // The audit log is append-only: insert just the entries not yet persisted.
  const [persisted] = await sql<{ n: number }[]>`
    SELECT count(*) AS n FROM customers.audit_log WHERE customer_id = ${customer_id}`
  const entries = c.auditLog.map((e, seq) => ({
    customer_id,
    seq,
    action: e.action,
    summary: e.summary,
    ...actorColumns(e.actor),
    occurred_at: e.occurredAt,
  }))
  const added = entries.slice(persisted!.n)
  if (added.length > 0)
    await sql`INSERT INTO customers.audit_log ${sql(added)} ON CONFLICT (customer_id, seq) DO NOTHING`
}

export function createPostgresCustomerRepository(db: Database): CustomerRepository {
  const query = (where: (sql: Sql) => ReturnType<typeof selectCustomer>): Promise<Customer[]> =>
    db.run(async sql => hydrate(sql, await sql<CustomerRow[]>`${selectCustomer(sql)} WHERE ${where(sql)}`))
  return {
    findById: async id => (await query(sql => sql`id = ${id}`))[0],
    findByEmail: async email => (await query(sql => sql`email = ${email}`))[0],
    findByRegistrationNumber: async regNo =>
      (
        await query(
          sql => sql`regexp_replace(company_reg_no, '\\s+', '', 'g') = ${stripped(regNo)} ORDER BY id LIMIT 1`,
        )
      )[0],
    findByVatId: async vatId =>
      (
        await query(
          sql =>
            sql`upper(regexp_replace(company_vat_id, '\\s+', '', 'g')) = ${stripped(vatId).toUpperCase()}
                ORDER BY id LIMIT 1`,
        )
      )[0],
    search: filter => query(sql => sql`${searchConditions(sql, filter)} ORDER BY created_at DESC, id COLLATE "C" DESC`),
    save: customer => db.tx(sql => save(sql, customer)),
  }
}
