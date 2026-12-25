# mp-demo-data

Rust port of `apps/runtime/demo-data` — the demo fixtures of the **demo runtimes only** (in-memory showcase /
`MemoryMain`, dev Postgres): demo customers and their company registry, demo logins, shop floor, delivery settings,
the 4 seed orders and their artworks. Production (`PostgresRuntime` bootstrap) never uses it.

The values are **not** re-declared in Rust: `data/*` is what the Scala exporter wrote from the Scala objects
(`./mill apps.server.dev.test.runMain mpbuilder.rustfixtures.ExportRustFixtures rust`, see
`rust/fixtures/README.md`). The JSON files are embedded with `include_str!` and decoded once (`LazyLock`) with the
context crates' serde types; the artwork files with `include_bytes!`. Every accessor returns an owned clone.

Depends on `mp-shared`, `mp-customers`, `mp-identity`, `mp-manufacturing`, `mp-ordering`, `mp-artwork`.

## API (one module per Scala object)

| Rust | Scala | Value |
|---|---|---|
| `sample_customers::all() -> Vec<Customer>` | `SampleCustomers.all` | 10 customers (→ `mp_customers::memory::service` / `db::seed_if_empty`) |
| `sample_customers::all_views() -> Vec<CustomerView>` | `SampleCustomers.allViews` | |
| `sample_customers::{print_shop_pro_id, graphic_design_co_id, mega_corp_id, local_print_id, event_agency_id, ad_studio_id, startup_hub_id, packaging_ltd_id, suspended_co_id, pending_co_id}()` | `SampleCustomers.*Id` | `CustomerId` |
| `sample_company_registry::companies()` / `prospects() -> Vec<RegisteredCompany>` | `SampleCompanyRegistry.companies` / `.prospects` | every B2B customer's company, then 4 registry-only prospects |
| `sample_company_registry::registry() -> Arc<dyn CompanyRegistry>` | `SampleCompanyRegistry.registry` | in-memory (offline ARES) |
| `sample_identity::demo_credentials() -> Vec<RegisterPasswordCmd>` | the commands `registerDemoCredentials` builds | 4 customers, then staff admin / prepress / manager |
| `sample_identity::register_demo_credentials(&dyn IdentityService) -> i32` (async) | `SampleIdentity.registerDemoCredentials` | replays them, ignoring failures; returns how many were new |
| `sample_identity::{demo_customer_password, demo_employee_password}() -> NonEmptyString` | `demoCustomerPassword` / `demoEmployeePassword` | `demo1234` / `staff1234` |
| `sample_identity::{admin,prepress,manager}_employee_principal() -> EmployeePrincipal`, `demo_staff()`, `demo_customer_logins() -> Vec<(CustomerId, String, EmailAddress)>` | `*EmployeePrincipal`, `demoStaff`, `demoCustomerLogins` | derived from `demo-credentials.json` |
| `sample_manufacturing::{employees, machines, working_hours}()` + `emp_*_id()` / `mach_*_id()` | `SampleManufacturing.*` | 6 employees, 11 machines, Mon–Fri 08–17 |
| `sample_delivery_catalog::{pickup_locations, courier_options_by_currency, bank_accounts}()` + `shop_{prague,brno,ostrava}_id()`, `courier_{standard,express,economy}_id()` | `SampleDeliveryCatalog.*` | `Vec<ShopPickupLocation>`, `BTreeMap<Currency, Vec<CourierServiceOption>>`, `BTreeMap<Currency, BankAccountConfig>` |
| `sample_seed_orders::initial_orders() -> Vec<Order>`, `guest_access_key()` | `SampleSeedOrders.initialOrders` / `guestAccessKey` | orders 0901–0904 (0901 = guest, key `demo-guest-order-0901`) |
| `sample_artworks::submissions() -> Vec<ArtworkSubmission>` | `SampleArtworks.submissions` | 4 submissions (`art-seed-0901`…`0904`) |
| `sample_artworks::seed_files(&dyn BlobStorage) -> Result<(), BlobError>` (async) | `SampleArtworks.seedFiles` | puts the 8 files (PDF original + SVG preview each); idempotent |
| `sample_artworks::files()`, `file_manifest()` | – | `(BlobKey, MediaType, &'static [u8])` per file / the `artwork-files.json` manifest |

## Tests (`tests/demo_data.rs`)

Every data file decodes and re-encodes to the same JSON value (Scala `Set`s compared unordered); counts, ids and the
Scala derivations (`allViews = all.map(toView)`, `companies = customers' companies ++ prospects`); the embedded
artwork files match the manifest (size, SHA-256) and cover every key the submissions reference; `seed_files` is
idempotent; and the data seeds the in-memory customers / identity (demo logins work, a second registration adds 0) /
manufacturing / ordering (orders, guest access key, delivery settings) / artwork services and the company registry.

## Left out

- The Scala builders used to *produce* the fixtures (`SampleCustomers` constructors, `SampleArtworks.demoPdf` /
  `proofSvg` generators, `SampleSeedOrders` order builders) — the exported values are used instead.
- `working_hours()` is decoded but, as in Scala, not passed to any adapter.
