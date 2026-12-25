//! Scala `02-o-db` (`PostgresCustomerRepository`, `CustomersDb`): the relational `customers` schema.

use std::collections::HashMap;
use std::sync::Arc;

use async_trait::async_trait;
use chrono::{DateTime, Utc};
use indexmap::IndexSet;
use mp_platform_db::columns::{corrupt, decoded, enum_name};
use mp_platform_db::{Database, Frag, MigrationSet, Numeric, SqlWhere};
use mp_shared::{
    Address, Currency, CustomerId, CustomerSegment, CustomerTier, EmailAddress, EmployeeId,
    EventBus, Money, NonEmptyString, Price,
};
use rust_decimal::Decimal;
use sqlx::PgConnection;

use crate::company_registry::is_java_ws;
use crate::core::{Customer, CustomerRepository, CustomerServiceLive, search};
use crate::model::*;

/// The `customers` migration set (`migrations/V1__customers.sql`).
pub fn migrations() -> MigrationSet {
    mp_platform_db::migration_set!("customers", ["V1__customers.sql"])
}

/// `CustomerService` backed by PostgreSQL (Scala `CustomersDb.service(db, eventBus)`).
pub fn service(db: Database, event_bus: EventBus) -> Arc<dyn CustomerService> {
    CustomerServiceLive::make(Arc::new(repository(db)), event_bus)
}

/// Seeds `customers` when no customer exists yet (Scala `CustomerDevSeeder.seedIfEmpty` over
/// `CustomersDb.repository`). Returns `true` when seeded.
pub async fn seed_if_empty(db: &Database, customers: &[Customer]) -> bool {
    let repo = repository(db.clone());
    if !repo.search(&CustomerFilter::default()).await.is_empty() {
        return false;
    }
    for c in customers {
        repo.save(c).await;
    }
    true
}

pub(crate) fn repository(db: Database) -> PostgresCustomerRepository {
    PostgresCustomerRepository { db }
}

// ── Rows ─────────────────────────────────────────────────────────────────────

#[derive(sqlx::FromRow)]
struct CustomerRow {
    id: String,
    segment: String,
    status: String,
    tier: String,
    email: String,
    first_name: String,
    last_name: String,
    phone: Option<String>,
    role_title: Option<String>,
    company_legal_name: Option<String>,
    company_reg_no: Option<String>,
    company_vat_id: Option<String>,
    company_contact_person: Option<String>,
    billing_street: String,
    billing_city: String,
    billing_postal_code: String,
    billing_country_code: String,
    payment_terms: String,
    credit_due_days: Option<i32>,
    credit_limit: Option<Numeric>,
    credit_currency: Option<String>,
    tags: Vec<String>,
    default_shipping_index: Option<i32>,
    created_at: DateTime<Utc>,
}

#[derive(sqlx::FromRow)]
struct AddressRow {
    customer_id: String,
    street: String,
    city: String,
    postal_code: String,
    country_code: String,
}

#[derive(sqlx::FromRow)]
struct ContactRow {
    customer_id: String,
    first_name: String,
    last_name: String,
    email: String,
    phone: Option<String>,
    role_title: Option<String>,
}

#[derive(sqlx::FromRow)]
struct NoteRow {
    customer_id: String,
    text: String,
    author_id: Option<String>,
    created_at: DateTime<Utc>,
}

#[derive(sqlx::FromRow)]
struct AuditRow {
    customer_id: String,
    action: String,
    summary: String,
    actor_kind: String,
    actor_ref: Option<String>,
    actor_name: Option<String>,
    occurred_at: DateTime<Utc>,
}

fn nes(raw: String) -> NonEmptyString {
    decoded("NonEmptyString", &raw, NonEmptyString::new(&raw))
}

fn nes_opt(raw: Option<String>) -> Option<NonEmptyString> {
    raw.map(nes)
}

fn email(raw: String) -> EmailAddress {
    decoded("EmailAddress", &raw, EmailAddress::new(&raw))
}

fn customer_id(raw: &str) -> CustomerId {
    decoded("CustomerId", raw, CustomerId::new(raw))
}

fn employee_id(raw: &str) -> EmployeeId {
    decoded("EmployeeId", raw, EmployeeId::new(raw))
}

fn segment(raw: &str) -> CustomerSegment {
    enum_name("CustomerSegment", raw, &CustomerSegment::ALL, |s| {
        segment_name(*s)
    })
}

fn segment_name(s: CustomerSegment) -> &'static str {
    match s {
        CustomerSegment::Individual => "Individual",
        CustomerSegment::Business => "Business",
        CustomerSegment::Agency => "Agency",
    }
}

fn tier(raw: &str) -> CustomerTier {
    enum_name("CustomerTier", raw, &CustomerTier::ALL, |t| tier_name(*t))
}

fn tier_name(t: CustomerTier) -> &'static str {
    match t {
        CustomerTier::Standard => "Standard",
        CustomerTier::Silver => "Silver",
        CustomerTier::Gold => "Gold",
        CustomerTier::Platinum => "Platinum",
    }
}

fn status(raw: &str) -> CustomerStatus {
    enum_name("CustomerStatus", raw, CustomerStatus::ALL, |s| s.name())
}

fn currency(raw: &str) -> Currency {
    enum_name("Currency", raw, Currency::ALL, |c| c.name())
}

impl AddressRow {
    fn into_address(self) -> Address {
        Address {
            street: nes(self.street),
            city: nes(self.city),
            postal_code: nes(self.postal_code),
            country_code: nes(self.country_code),
        }
    }
}

impl ContactRow {
    fn into_contact(self) -> ContactPerson {
        ContactPerson {
            first_name: nes(self.first_name),
            last_name: nes(self.last_name),
            email: email(self.email),
            phone: nes_opt(self.phone),
            role_title: nes_opt(self.role_title),
        }
    }
}

impl NoteRow {
    fn into_note(self) -> AccountNote {
        AccountNote {
            text: nes(self.text),
            created_at: self.created_at,
            author_id: self.author_id.as_deref().map(employee_id),
        }
    }
}

impl AuditRow {
    fn into_entry(self) -> CustomerAuditEntry {
        let actor = match self.actor_kind.as_str() {
            "CustomerSelf" => CustomerActor::CustomerSelf {
                customer_id: customer_id(self.actor_ref.as_deref().unwrap_or_default()),
                name: nes(self.actor_name.unwrap_or_else(|| {
                    corrupt("CustomerActor", "CustomerSelf", "missing actor_name")
                })),
            },
            "Employee" => CustomerActor::Employee {
                employee_id: employee_id(self.actor_ref.as_deref().unwrap_or_default()),
                name: nes_opt(self.actor_name),
            },
            _ => CustomerActor::System {},
        };
        CustomerAuditEntry {
            action: self.action,
            summary: self.summary,
            actor,
            occurred_at: self.occurred_at,
        }
    }
}

fn actor_columns(a: &CustomerActor) -> (&'static str, Option<String>, Option<String>) {
    match a {
        CustomerActor::System {} => ("System", None, None),
        CustomerActor::CustomerSelf { customer_id, name } => (
            "CustomerSelf",
            Some(customer_id.value().to_string()),
            Some(name.value().to_string()),
        ),
        CustomerActor::Employee { employee_id, name } => (
            "Employee",
            Some(employee_id.value().to_string()),
            name.as_ref().map(|n| n.value().to_string()),
        ),
    }
}

/// Same normalization as the in-memory adapter (and the `customers_*_idx` expression indexes).
fn normalize_reg_no(raw: &str) -> String {
    raw.chars().filter(|c| !is_java_ws(*c)).collect()
}

fn normalize_vat_id(raw: &str) -> String {
    normalize_reg_no(raw).to_uppercase()
}

const SELECT_CUSTOMER: &str = "SELECT id, segment, status, tier, email, first_name, last_name, phone, role_title, \
     company_legal_name, company_reg_no, company_vat_id, company_contact_person, \
     billing_street, billing_city, billing_postal_code, billing_country_code, \
     payment_terms, credit_due_days, credit_limit, credit_currency, tags, \
     default_shipping_index, created_at \
     FROM customers.customers";

fn group_by<R, T>(
    rows: Vec<R>,
    key: impl Fn(&R) -> String,
    to: impl Fn(R) -> T,
) -> HashMap<String, Vec<T>> {
    let mut out: HashMap<String, Vec<T>> = HashMap::new();
    for r in rows {
        out.entry(key(&r)).or_default().push(to(r));
    }
    out
}

/// Loads the given customer rows together with all their child rows (one query per child table).
async fn hydrate(
    c: &mut PgConnection,
    rows: Vec<CustomerRow>,
) -> Result<Vec<Customer>, sqlx::Error> {
    let ids: Vec<String> = rows.iter().map(|r| r.id.clone()).collect();
    let addresses: Vec<AddressRow> = sqlx::query_as(
        "SELECT customer_id, street, city, postal_code, country_code FROM customers.shipping_addresses \
         WHERE customer_id = ANY($1) ORDER BY customer_id, position",
    )
    .bind(&ids)
    .fetch_all(&mut *c)
    .await?;
    let contacts: Vec<ContactRow> = sqlx::query_as(
        "SELECT customer_id, first_name, last_name, email, phone, role_title FROM customers.additional_contacts \
         WHERE customer_id = ANY($1) ORDER BY customer_id, position",
    )
    .bind(&ids)
    .fetch_all(&mut *c)
    .await?;
    let notes: Vec<NoteRow> = sqlx::query_as(
        "SELECT customer_id, text, author_id, created_at FROM customers.account_notes \
         WHERE customer_id = ANY($1) ORDER BY customer_id, position",
    )
    .bind(&ids)
    .fetch_all(&mut *c)
    .await?;
    let audit: Vec<AuditRow> = sqlx::query_as(
        "SELECT customer_id, action, summary, actor_kind, actor_ref, actor_name, occurred_at \
         FROM customers.audit_log WHERE customer_id = ANY($1) ORDER BY customer_id, seq",
    )
    .bind(&ids)
    .fetch_all(&mut *c)
    .await?;
    let mut addresses_by = group_by(
        addresses,
        |r| r.customer_id.clone(),
        AddressRow::into_address,
    );
    let mut contacts_by = group_by(
        contacts,
        |r| r.customer_id.clone(),
        ContactRow::into_contact,
    );
    let mut notes_by = group_by(notes, |r| r.customer_id.clone(), NoteRow::into_note);
    let mut audit_by = group_by(audit, |r| r.customer_id.clone(), AuditRow::into_entry);
    Ok(rows
        .into_iter()
        .map(|r| {
            let company = r.company_legal_name.map(|legal_name| CompanyProfile {
                legal_name: nes(legal_name),
                registration_number: nes(r.company_reg_no.clone().unwrap_or_default()),
                vat_id: nes_opt(r.company_vat_id.clone()),
                contact_person: nes(r.company_contact_person.clone().unwrap_or_default()),
            });
            let payment_terms = match r.payment_terms.as_str() {
                "NetInvoice" => PaymentTerms::NetInvoice {
                    due_days: r.credit_due_days.unwrap_or_default(),
                    credit_limit: Price::new(
                        Money::new(Numeric::unwrap_opt(r.credit_limit).unwrap_or_default()),
                        currency(r.credit_currency.as_deref().unwrap_or_default()),
                    ),
                },
                _ => PaymentTerms::PrepaidOnly {},
            };
            Customer {
                segment: segment(&r.segment),
                status: status(&r.status),
                tier: tier(&r.tier),
                company,
                contact: ContactPerson {
                    first_name: nes(r.first_name),
                    last_name: nes(r.last_name),
                    email: email(r.email),
                    phone: nes_opt(r.phone),
                    role_title: nes_opt(r.role_title),
                },
                billing_address: Address {
                    street: nes(r.billing_street),
                    city: nes(r.billing_city),
                    postal_code: nes(r.billing_postal_code),
                    country_code: nes(r.billing_country_code),
                },
                shipping_addresses: addresses_by.remove(&r.id).unwrap_or_default(),
                payment_terms,
                notes: notes_by.remove(&r.id).unwrap_or_default(),
                tags: r.tags.into_iter().collect::<IndexSet<String>>(),
                created_at: r.created_at,
                additional_contacts: contacts_by.remove(&r.id).unwrap_or_default(),
                default_shipping_index: r.default_shipping_index,
                audit_log: audit_by.remove(&r.id).unwrap_or_default(),
                id: customer_id(&r.id),
            }
        })
        .collect())
}

// ── Repository ───────────────────────────────────────────────────────────────

pub(crate) struct PostgresCustomerRepository {
    db: Database,
}

impl PostgresCustomerRepository {
    async fn query(&self, filter: Frag<'static>) -> Vec<Customer> {
        self.db
            .run(async move |c: &mut PgConnection| {
                let mut qb = (Frag::lit(SELECT_CUSTOMER) + filter).into_builder();
                let rows: Vec<CustomerRow> = qb.build_query_as().fetch_all(&mut *c).await?;
                hydrate(c, rows).await
            })
            .await
    }
}

#[async_trait]
impl CustomerRepository for PostgresCustomerRepository {
    async fn find_by_id(&self, id: &CustomerId) -> Option<Customer> {
        self.query(Frag::lit(" WHERE id = ") + Frag::bind(id.value().to_string()))
            .await
            .into_iter()
            .next()
    }

    async fn find_by_email(&self, email: &EmailAddress) -> Option<Customer> {
        self.query(Frag::lit(" WHERE email = ") + Frag::bind(email.value().to_string()))
            .await
            .into_iter()
            .next()
    }

    async fn find_by_registration_number(&self, reg_no: &NonEmptyString) -> Option<Customer> {
        self.query(
            Frag::lit(" WHERE regexp_replace(company_reg_no, '\\s+', '', 'g') = ")
                + Frag::bind(normalize_reg_no(reg_no.value()))
                + Frag::lit(" ORDER BY id LIMIT 1"),
        )
        .await
        .into_iter()
        .next()
    }

    async fn find_by_vat_id(&self, vat_id: &NonEmptyString) -> Option<Customer> {
        self.query(
            Frag::lit(" WHERE upper(regexp_replace(company_vat_id, '\\s+', '', 'g')) = ")
                + Frag::bind(normalize_vat_id(vat_id.value()))
                + Frag::lit(" ORDER BY id LIMIT 1"),
        )
        .await
        .into_iter()
        .next()
    }

    async fn search(&self, filter: &CustomerFilter) -> Vec<Customer> {
        let mut conditions: Vec<Frag<'static>> = Vec::new();
        if let Some(s) = filter.status {
            conditions.push(Frag::lit("status = ") + Frag::bind(s.name().to_string()));
        }
        if let Some(s) = filter.segment {
            conditions.push(Frag::lit("segment = ") + Frag::bind(segment_name(s).to_string()));
        }
        if let Some(t) = filter.tier {
            conditions.push(Frag::lit("tier = ") + Frag::bind(tier_name(t).to_string()));
        }
        if let Some(q) = search::needle(filter) {
            conditions.push(SqlWhere::any_of([
                SqlWhere::contains_any(
                    &q,
                    &[
                        "id",
                        "email",
                        "first_name || ' ' || last_name",
                        "company_legal_name",
                        "company_reg_no",
                        "company_vat_id",
                    ],
                ),
                Frag::lit("EXISTS (SELECT 1 FROM unnest(tags) AS t(tag) WHERE ")
                    + SqlWhere::contains("tag", &q)
                    + Frag::lit(")"),
                Frag::lit(
                    "EXISTS (SELECT 1 FROM customers.additional_contacts ac WHERE ac.customer_id = customers.customers.id AND ",
                ) + SqlWhere::contains_any(&q, &["ac.email", "ac.first_name || ' ' || ac.last_name"])
                    + Frag::lit(")"),
            ]));
        }
        self.query(
            SqlWhere::all(conditions)
                + Frag::lit(" ORDER BY created_at DESC, id COLLATE \"C\" DESC"),
        )
        .await
    }

    async fn save(&self, c: &Customer) {
        let co = c.company.as_ref();
        let (terms, due_days, limit, limit_currency): (
            &str,
            Option<i32>,
            Option<Decimal>,
            Option<&str>,
        ) = match &c.payment_terms {
            PaymentTerms::PrepaidOnly {} => ("PrepaidOnly", None, None, None),
            PaymentTerms::NetInvoice {
                due_days,
                credit_limit,
            } => (
                "NetInvoice",
                Some(*due_days),
                Some(credit_limit.amount.value()),
                Some(credit_limit.currency.name()),
            ),
        };
        let mut tags: Vec<&str> = c.tags.iter().map(String::as_str).collect();
        tags.sort();
        let id = c.id.value();
        self.db
            .tx(async |tx: &mut PgConnection| {
                sqlx::query(
                    "INSERT INTO customers.customers
                       (id, segment, status, tier, email, first_name, last_name, phone, role_title,
                        company_legal_name, company_reg_no, company_vat_id, company_contact_person,
                        billing_street, billing_city, billing_postal_code, billing_country_code,
                        payment_terms, credit_due_days, credit_limit, credit_currency, tags,
                        default_shipping_index, created_at)
                     VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13, $14, $15, $16, $17,
                             $18, $19, $20, $21, $22, $23, $24)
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
                       updated_at = now()",
                )
                .bind(id)
                .bind(segment_name(c.segment))
                .bind(c.status.name())
                .bind(tier_name(c.tier))
                .bind(c.contact.email.value())
                .bind(c.contact.first_name.value())
                .bind(c.contact.last_name.value())
                .bind(c.contact.phone.as_ref().map(|v| v.value()))
                .bind(c.contact.role_title.as_ref().map(|v| v.value()))
                .bind(co.map(|v| v.legal_name.value()))
                .bind(co.map(|v| v.registration_number.value()))
                .bind(co.and_then(|v| v.vat_id.as_ref()).map(|v| v.value()))
                .bind(co.map(|v| v.contact_person.value()))
                .bind(c.billing_address.street.value())
                .bind(c.billing_address.city.value())
                .bind(c.billing_address.postal_code.value())
                .bind(c.billing_address.country_code.value())
                .bind(terms)
                .bind(due_days)
                .bind(Numeric::opt(limit))
                .bind(limit_currency)
                .bind(&tags)
                .bind(c.default_shipping_index)
                .bind(c.created_at)
                .execute(&mut *tx)
                .await?;
                // Mutable child collections are replaced wholesale.
                for table in ["shipping_addresses", "additional_contacts", "account_notes"] {
                    sqlx::query(&format!("DELETE FROM customers.{table} WHERE customer_id = $1"))
                        .bind(id)
                        .execute(&mut *tx)
                        .await?;
                }
                for (i, a) in c.shipping_addresses.iter().enumerate() {
                    sqlx::query(
                        "INSERT INTO customers.shipping_addresses (customer_id, position, street, city, postal_code, country_code)
                         VALUES ($1, $2, $3, $4, $5, $6)",
                    )
                    .bind(id)
                    .bind(i as i32)
                    .bind(a.street.value())
                    .bind(a.city.value())
                    .bind(a.postal_code.value())
                    .bind(a.country_code.value())
                    .execute(&mut *tx)
                    .await?;
                }
                for (i, p) in c.additional_contacts.iter().enumerate() {
                    sqlx::query(
                        "INSERT INTO customers.additional_contacts (customer_id, position, first_name, last_name, email, phone, role_title)
                         VALUES ($1, $2, $3, $4, $5, $6, $7)",
                    )
                    .bind(id)
                    .bind(i as i32)
                    .bind(p.first_name.value())
                    .bind(p.last_name.value())
                    .bind(p.email.value())
                    .bind(p.phone.as_ref().map(|v| v.value()))
                    .bind(p.role_title.as_ref().map(|v| v.value()))
                    .execute(&mut *tx)
                    .await?;
                }
                for (i, n) in c.notes.iter().enumerate() {
                    sqlx::query(
                        "INSERT INTO customers.account_notes (customer_id, position, text, author_id, created_at)
                         VALUES ($1, $2, $3, $4, $5)",
                    )
                    .bind(id)
                    .bind(i as i32)
                    .bind(n.text.value())
                    .bind(n.author_id.as_ref().map(|v| v.value()))
                    .bind(n.created_at)
                    .execute(&mut *tx)
                    .await?;
                }
                // The audit log is append-only: insert just the entries not yet persisted.
                let persisted: i64 =
                    sqlx::query_scalar("SELECT count(*) FROM customers.audit_log WHERE customer_id = $1")
                        .bind(id)
                        .fetch_one(&mut *tx)
                        .await?;
                for (seq, e) in c.audit_log.iter().enumerate().skip(persisted as usize) {
                    let (kind, actor_ref, actor_name) = actor_columns(&e.actor);
                    sqlx::query(
                        "INSERT INTO customers.audit_log (customer_id, seq, action, summary, actor_kind, actor_ref, actor_name, occurred_at)
                         VALUES ($1, $2, $3, $4, $5, $6, $7, $8)
                         ON CONFLICT (customer_id, seq) DO NOTHING",
                    )
                    .bind(id)
                    .bind(seq as i32)
                    .bind(&e.action)
                    .bind(&e.summary)
                    .bind(kind)
                    .bind(actor_ref)
                    .bind(actor_name)
                    .bind(e.occurred_at)
                    .execute(&mut *tx)
                    .await?;
                }
                Ok(())
            })
            .await
    }
}
