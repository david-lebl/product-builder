# mp-customers

Rust port of the `customers` bounded context:

| Rust module | Scala source |
|---|---|
| `model` (re-exported at the crate root) | `01-c-core/.../CustomerApi.scala` — models, commands, `CustomerError`, events, `CustomerService` |
| `company_registry` | `01-c-core/.../CompanyRegistry.scala` — `Ico`, `CzechBusinessIds`, `RegisteredCompany`, `CompanyLookupError`, `CompanyRegistry` port + combinators |
| `core` | `01-c-core/.../core/CustomerCore.scala` — `Customer` aggregate, `CustomerRepository` (crate-private), `CustomerSearch` (crate-private), `CustomerServiceLive` (crate-private) |
| `memory` | `02-o-memory` (`CustomerMemory`) |
| `db` (+ `migrations/V1__customers.sql`, verbatim) | `02-o-db` (`PostgresCustomerRepository`, `CustomersDb`) + `apps/server/dev` `CustomerDevSeeder` |
| `ares` | `02-o-ares` (`AresCompanyRegistry`, `AresHttp`, `AresMapping`) |
| serde derives on the model types | `modules/json/CustomerCodecs.scala` |

## Public API

### `CustomerService` (`Arc<dyn CustomerService>`)

```rust
#[async_trait]
pub trait CustomerService: Send + Sync {
    async fn register(&self, cmd: RegisterCustomerCmd) -> Result<CustomerView, CustomerError>;
    async fn get_by_id(&self, id: &CustomerId) -> Result<CustomerView, CustomerError>;              // only NotFound
    async fn find_by_identifier(&self, identifier: &CustomerIdentifier) -> Result<CustomerView, CustomerError>; // only NotFoundByIdentifier
    async fn list_customers(&self, filter: &CustomerFilter) -> Vec<CustomerView>;                   // newest first
    async fn approve(&self, id: &CustomerId, actor: CustomerActor) -> Result<CustomerView, CustomerError>;
    async fn suspend(&self, id: &CustomerId, reason: NonEmptyString, by: Option<EmployeeId>, by_name: Option<NonEmptyString>) -> Result<CustomerView, CustomerError>;
    async fn deactivate(&self, id: &CustomerId, reason: NonEmptyString, by: Option<EmployeeId>, by_name: Option<NonEmptyString>) -> Result<CustomerView, CustomerError>;
    async fn change_tier(&self, id: &CustomerId, new_tier: CustomerTier, actor: CustomerActor) -> Result<CustomerView, CustomerError>;
    async fn grant_payment_terms(&self, id: &CustomerId, terms: PaymentTerms, actor: CustomerActor) -> Result<CustomerView, CustomerError>;
    async fn update_profile(&self, cmd: UpdateCustomerProfileCmd) -> Result<CustomerView, CustomerError>;
    async fn update_addresses(&self, cmd: UpdateCustomerAddressesCmd) -> Result<CustomerView, CustomerError>;
    async fn add_note(&self, id: &CustomerId, text: NonEmptyString, by: Option<EmployeeId>, by_name: Option<NonEmptyString>) -> Result<CustomerView, CustomerError>;
}
```

Scala default arguments are explicit: `CustomerActor::System {}` (also `CustomerActor::default()`), `None`,
`&CustomerFilter::default()`. Behaviour is the Scala one: `register` checks id then e-mail uniqueness
(`CustomerIdAlreadyExists`, `EmailAlreadyRegistered`), B2B (`Business`/`Agency`) needs a company profile and starts
`PendingApproval`, `Individual` starts `Active`; Czech IČO/DIČ are normalised/validated when the billing country is
`CZ` (`InvalidCompanyIdentifier`); every mutation appends a `CustomerAuditEntry`. `approve` publishes
`CustomerApproved`, `register` `CustomerRegistered`, `change_tier` `CustomerTierChanged` (only when the tier changes).
The time comes from `mp_shared::time::now()`.

### Constructors

| Function | Scala |
|---|---|
| `memory::service(event_bus: EventBus, initial: Vec<Customer>) -> Arc<dyn CustomerService>` (sync) | `CustomerMemory.service(bus, initial)` |
| `db::service(db: Database, event_bus: EventBus) -> Arc<dyn CustomerService>` | `CustomersDb.service(db, bus)` |
| `db::migrations() -> MigrationSet` (schema `customers`, `V1__customers.sql`) | `CustomersDb.migrations` |
| `db::seed_if_empty(db: &Database, customers: &[Customer]) -> bool` (async; `true` when it seeded) | `CustomerDevSeeder.seedIfEmpty` |

### Models (crate root; serde = the Scala wire format)

- `CustomerStatus` (`PendingApproval | Active | Suspended | Deactivated`, string enum via `named_enum!`: `name()`, `ALL`).
- `CompanyProfile { legal_name, registration_number, vat_id: Option, contact_person }` (all `NonEmptyString`).
- `ContactPerson { first_name, last_name, email: EmailAddress, phone: Option, role_title: Option }` + `ContactPerson::new(first, last, email)`.
- `PaymentTerms::{PrepaidOnly {}, NetInvoice { due_days: i32, credit_limit: Price }}` (`{"PrepaidOnly":{}}`).
- `CustomerActor::{System {}, CustomerSelf { customer_id, name }, Employee { employee_id, name: Option }}`; `Default` = `System {}`.
- `CustomerAuditEntry { action, summary, actor, occurred_at }`, `AccountNote { text, created_at, author_id: Option<EmployeeId> }`.
- `CustomerView { id, segment, status, tier, company, contact, billing_address, shipping_addresses, payment_terms, tags: IndexSet<String>, created_at, notes, additional_contacts, default_shipping_index: Option<i32>, audit_log }`
  + `default_shipping_address() -> Option<&Address>`, `is_active_b2b() -> bool`.
- `CustomerFilter { status, segment, tier, query }` (all `Option`, `Default`).
- `RegisterCustomerCmd { id, segment, company, contact, billing_address, additional_contacts, shipping_addresses, default_shipping_index }` + `RegisterCustomerCmd::new(id, segment, company, contact, billing_address)` (Scala defaults).
- `UpdateCustomerProfileCmd { id, company, contact, billing_address, tags, additional_contacts: Option<Vec<_>>, shipping_addresses: Option<Vec<_>>, default_shipping_index, actor }` + `::new(id, company, contact, billing_address, tags)` (`None` = keep).
- `UpdateCustomerAddressesCmd { id, billing_address, shipping_addresses, default_shipping_index, actor }`.
- `CustomerIdentifier::{Email { email }, CompanyRegNo { registration_number }, VatId { vat_id }}` (`Display` = Scala `toString`, `Email(a@b.cz)`).
- `Customer` (aggregate, `pub` fields, same JSON shape as `CustomerView` = the exporter's derived codec of `demo-data/data/customers.json`):
  `Customer::register(&cmd, now)`, `normalize_company`, `approve`, `suspend`, `deactivate`, `add_note`, `update_profile`,
  `update_addresses`, `with_tier`, `with_payment_terms`, `to_view()`; `From<CustomerView> for Customer`.

### Errors

`CustomerError` (wrapped JSON, `message()` / `Display` = Scala text, `thiserror`):
`NotFound { id }`, `NotFoundByIdentifier { identifier }`, `EmailAlreadyRegistered { email }`,
`CustomerIdAlreadyExists { id }`, `CompanyProfileRequired { segment }`, `MultipleContactsNotAllowed { segment }`,
`InvalidStatusTransition { id, from, to }`, `NetInvoiceNotEligible { id, reason }`, `InvalidCreditTerms { detail }`,
`InvalidCompanyIdentifier { detail }`.

`CompanyLookupError`: `InvalidIdentifier { input, reason }` (400), `NotResolvable { input }` (400),
`NotFound { registration_number }` (404), `RegistryUnavailable { detail }` (503) — HTTP mapping lives in `mp-api-kernel`.

### Events (`pub`, `impl mp_shared::DomainEvent`, `Clone`)

`CustomerRegistered { customer_id, segment, tier, occurred_at }`, `CustomerApproved { customer_id, occurred_at }`,
`CustomerTierChanged { customer_id, previous_tier, new_tier, occurred_at }`.

### Company registry (`company_registry`, `ares`)

```rust
#[async_trait]
pub trait CompanyRegistry: Send + Sync {
    async fn lookup(&self, ico: &Ico) -> Result<RegisteredCompany, CompanyLookupError>;
}
pub struct RegisteredCompany { registration_number, legal_name, vat_id: Option, address: Option<Address>, active: bool }
```

- `Ico::new(raw) -> Result<Ico, String>` (8 digits, mod-11 check digit, whitespace ignored), `Ico::unchecked`, `value()`,
  `Ico::check_digit(first7)`.
- `CzechBusinessIds::{compact, is_czech, validate_dic, ico_of_dic, normalize_profile}`.
- `company_registry::parse_query(input) -> Result<Ico, CompanyLookupError>` (IČO or legal-entity DIČ),
  `company_registry::lookup_query(&dyn CompanyRegistry, input).await` (what the BFFs' `lookupCompany` calls).
- Combinators (all `-> Arc<dyn CompanyRegistry>`): `company_registry::in_memory(Vec<RegisteredCompany>)`,
  `or_else(primary, secondary)` (secondary only on `NotFound`),
  `cached(underlying, ttl: chrono::Duration, max_entries: usize)` with Scala defaults
  `company_registry::default_cache_ttl()` (6 h) and `DEFAULT_CACHE_MAX_ENTRIES` (1000); outages are never cached.
- ARES: `ares::AresCompanyRegistry::default()` (= Scala `AresCompanyRegistry()`: real ARES over `reqwest`,
  `DEFAULT_BASE_URL = "https://ares.gov.cz/ekonomicke-subjekty-v-be/rest"`, 5 s timeout),
  `AresCompanyRegistry::with_http(Arc<dyn AresHttp>)`, `AresCompanyRegistry::new(http, base_url, timeout)`.
  Production wiring: `company_registry::cached(Arc::new(AresCompanyRegistry::default()), default_cache_ttl(), DEFAULT_CACHE_MAX_ENTRIES)`.
  Transport port `ares::AresHttp { async fn get(&self, url: &str) -> Result<AresResponse { status: u16, body }, String> }`,
  default `ares::ReqwestAresHttp`. Mapping: `ares::mapping::decode(json) -> Result<RegisteredCompany, String>`.
  Status mapping: 200 → mapped company (decode failure → `RegistryUnavailable("unexpected ARES response: …")`),
  404 → `NotFound`, 400 → `InvalidIdentifier(ico, "rejected by ARES")`, other → `RegistryUnavailable("ARES answered HTTP n")`,
  timeout → `RegistryUnavailable("ARES did not answer in time")`, transport error → `RegistryUnavailable(<error text>)`.

## Tests

- `tests/wire_format.rs`: every file of `rust/fixtures/customers/` round-trips (18 files incl. the two
  `*.messages.json`, checked against `message()`); `demo-data/data/{customers, customer-views, company-registry,
  company-registry-prospects}.json` decode and round-trip (`customers` as `Vec<Customer>`, and
  `customers.map(to_view) == customer-views`).
- `tests/customer_domain.rs`: `CustomerDomainSpec` + service-level lifecycle checks (audit summaries, events,
  credit-term errors, e-mail collisions, listing).
- `tests/ares.rs`: `AresCompanyRegistrySpec` (fake transports — like Scala, nothing calls the real ARES) + timeout,
  cache expiry/eviction.
- `src/contract_tests.rs`: `CustomerRepositoryContractSpec` against memory **and** PostgreSQL (Testcontainers /
  `TEST_DATABASE_URL`), seeded with the exported `SampleCustomers.all`; in-crate because the repository is
  crate-private.

## Deviations from Scala

- `Customer` is `pub` (Scala `private[customers]`) so `mp-demo-data` / `mp-server` can seed `memory::service` and
  `db::seed_if_empty` with it; the repository port, `CustomerSearch` and `CustomerServiceLive` stay crate-private.
- Narrowed Scala error types (`IO[CustomerError.NotFound, …]`) are plain `CustomerError` (documented per method).
- `tags` is an `indexmap::IndexSet<String>` (Scala `Set`): keeps the wire order of decoded values (Scala's insertion
  order for ≤ 4 elements) and compares order-insensitively like a Scala `Set`; Postgres stores tags sorted, as Scala.
- The in-memory repository iterates customers in id order (Scala: hash order), so ambiguous IČO/DIČ lookups match the
  Postgres `ORDER BY id LIMIT 1`.
- `AresHttp` returns transport failures as `Err(String)` instead of a ZIO defect; the description is the `reqwest`
  error text (Scala: `Effects.describe(cause)`). Whitespace handling (`\s`, `trim`) follows Java's ASCII semantics.
- `CompanyRegistry` combinators are free functions in `company_registry` (Scala companion-object methods).
- Not ported: the Scala.js `window.fetch` transport (the browser demo stays Scala).
