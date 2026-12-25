//! `mp-demo-data` — Rust port of `apps/runtime/demo-data`: the demo fixtures of the demo runtimes (in-memory
//! showcase, `MemoryMain`, dev Postgres) — never of production.
//!
//! The values are **not** rebuilt in Rust: they are the JSON (and artwork files) the Scala exporter wrote from the
//! Scala objects (`rust/crates/demo-data/data/*`, see `rust/fixtures/README.md`), embedded at compile time and
//! decoded once with the context crates' serde types. Every accessor returns an owned copy.
//!
//! One module per Scala object: [`sample_customers`], [`sample_company_registry`], [`sample_identity`],
//! [`sample_manufacturing`], [`sample_delivery_catalog`], [`sample_seed_orders`], [`sample_artworks`].

use serde::de::DeserializeOwned;

fn decode<T: DeserializeOwned>(file: &str, json: &str) -> T {
    serde_json::from_str(json).unwrap_or_else(|e| panic!("demo data {file} does not decode: {e}"))
}

macro_rules! data_file {
    ($name:ident: $ty:ty = $file:literal) => {
        static $name: std::sync::LazyLock<$ty> = std::sync::LazyLock::new(|| {
            $crate::decode($file, include_str!(concat!("../data/", $file)))
        });
    };
}

/// Scala `mpbuilder.customers.demo.SampleCustomers`.
pub mod sample_customers {
    use mp_customers::{Customer, CustomerView};
    use mp_shared::CustomerId;

    data_file!(ALL: Vec<Customer> = "customers.json");
    data_file!(ALL_VIEWS: Vec<CustomerView> = "customer-views.json");

    /// `SampleCustomers.all`: the 10 demo customers (→ `mp_customers::memory::service`).
    pub fn all() -> Vec<Customer> {
        ALL.clone()
    }

    /// `SampleCustomers.allViews` (= `all().map(to_view)`).
    pub fn all_views() -> Vec<CustomerView> {
        ALL_VIEWS.clone()
    }

    pub fn print_shop_pro_id() -> CustomerId {
        CustomerId::unchecked("cust-print-shop-pro")
    }
    pub fn graphic_design_co_id() -> CustomerId {
        CustomerId::unchecked("cust-graphic-design-co")
    }
    pub fn mega_corp_id() -> CustomerId {
        CustomerId::unchecked("cust-mega-corp")
    }
    pub fn local_print_id() -> CustomerId {
        CustomerId::unchecked("cust-local-print")
    }
    pub fn event_agency_id() -> CustomerId {
        CustomerId::unchecked("cust-event-agency")
    }
    pub fn ad_studio_id() -> CustomerId {
        CustomerId::unchecked("cust-ad-studio")
    }
    pub fn startup_hub_id() -> CustomerId {
        CustomerId::unchecked("cust-startup-hub")
    }
    pub fn packaging_ltd_id() -> CustomerId {
        CustomerId::unchecked("cust-packaging-ltd")
    }
    pub fn suspended_co_id() -> CustomerId {
        CustomerId::unchecked("cust-suspended-co")
    }
    pub fn pending_co_id() -> CustomerId {
        CustomerId::unchecked("cust-pending-co")
    }
}

/// Scala `mpbuilder.customers.demo.SampleCompanyRegistry`: offline stand-in for ARES (the demo B2B accounts plus a
/// few registry-only prospects). Every IČO has a valid check digit but is not registered in the real ARES.
pub mod sample_company_registry {
    use std::sync::Arc;

    use mp_customers::{CompanyRegistry, RegisteredCompany};

    data_file!(COMPANIES: Vec<RegisteredCompany> = "company-registry.json");
    data_file!(PROSPECTS: Vec<RegisteredCompany> = "company-registry-prospects.json");

    /// `SampleCompanyRegistry.prospects`: companies in the registry that are not (yet) customers.
    pub fn prospects() -> Vec<RegisteredCompany> {
        PROSPECTS.clone()
    }

    /// `SampleCompanyRegistry.companies`: every demo B2B customer's company, then the [`prospects`].
    pub fn companies() -> Vec<RegisteredCompany> {
        COMPANIES.clone()
    }

    /// `SampleCompanyRegistry.registry`: an in-memory `CompanyRegistry` over [`companies`].
    pub fn registry() -> Arc<dyn CompanyRegistry> {
        mp_customers::company_registry::in_memory(companies())
    }
}

/// Scala `mpbuilder.identity.demo.SampleIdentity`: demo staff & customer logins.
pub mod sample_identity {
    use mp_identity::{EmployeePrincipal, IdentityService, Principal, RegisterPasswordCmd};
    use mp_shared::{CustomerId, EmailAddress, NonEmptyString};

    data_file!(CREDENTIALS: Vec<RegisterPasswordCmd> = "demo-credentials.json");

    /// `demoCustomerPassword` (`demo1234`).
    pub fn demo_customer_password() -> NonEmptyString {
        NonEmptyString::unchecked("demo1234")
    }

    /// `demoEmployeePassword` (`staff1234`).
    pub fn demo_employee_password() -> NonEmptyString {
        NonEmptyString::unchecked("staff1234")
    }

    /// The password registrations [`register_demo_credentials`] replays, in order: the 4 demo customers, then the
    /// staff admin / prepress / manager.
    pub fn demo_credentials() -> Vec<RegisterPasswordCmd> {
        CREDENTIALS.clone()
    }

    /// `demoCustomerLogins`: `(customer id, display name, e-mail)` (password [`demo_customer_password`]).
    pub fn demo_customer_logins() -> Vec<(CustomerId, String, EmailAddress)> {
        CREDENTIALS
            .iter()
            .filter_map(|cmd| match &cmd.principal {
                Principal::Customer(c) => Some((
                    c.customer_id.clone(),
                    c.display_name.value().to_string(),
                    c.email.clone(),
                )),
                Principal::Employee(_) => None,
            })
            .collect()
    }

    /// `demoStaff`: admin, prepress, manager (password [`demo_employee_password`]).
    pub fn demo_staff() -> Vec<EmployeePrincipal> {
        CREDENTIALS
            .iter()
            .filter_map(|cmd| match &cmd.principal {
                Principal::Employee(e) => Some(e.clone()),
                Principal::Customer(_) => None,
            })
            .collect()
    }

    fn staff(id: &str) -> EmployeePrincipal {
        demo_staff()
            .into_iter()
            .find(|e| e.employee_id.value() == id)
            .unwrap_or_else(|| panic!("demo staff {id} missing"))
    }

    /// `adminEmployeePrincipal` (`emp-1`, Admin + Manager + Operator).
    pub fn admin_employee_principal() -> EmployeePrincipal {
        staff("emp-1")
    }

    /// `prepressEmployeePrincipal` (`emp-2`, Prepress).
    pub fn prepress_employee_principal() -> EmployeePrincipal {
        staff("emp-2")
    }

    /// `managerEmployeePrincipal` (`emp-3`, Manager + Operator).
    pub fn manager_employee_principal() -> EmployeePrincipal {
        staff("emp-3")
    }

    /// `registerDemoCredentials`: registers the demo customer & staff password credentials (idempotent — failures,
    /// e.g. already registered, are ignored). Returns how many were new.
    pub async fn register_demo_credentials(identity: &dyn IdentityService) -> i32 {
        let mut n = 0;
        for cmd in demo_credentials() {
            if identity.register_password_credential(cmd).await.is_ok() {
                n += 1;
            }
        }
        n
    }
}

/// Scala `mpbuilder.manufacturing.demo.SampleManufacturing`: the demo shop floor.
pub mod sample_manufacturing {
    use mp_manufacturing::{Employee, Machine, WorkingHours};
    use mp_shared::{EmployeeId, MachineId};

    data_file!(EMPLOYEES: Vec<Employee> = "employees.json");
    data_file!(MACHINES: Vec<Machine> = "machines.json");
    data_file!(WORKING_HOURS: WorkingHours = "working-hours.json");

    /// `SampleManufacturing.employees` (6, incl. one inactive).
    pub fn employees() -> Vec<Employee> {
        EMPLOYEES.clone()
    }

    /// `SampleManufacturing.machines` (11, incl. one in maintenance).
    pub fn machines() -> Vec<Machine> {
        MACHINES.clone()
    }

    /// `SampleManufacturing.workingHours` (Mon–Fri 08:00–17:00; not passed to any adapter today).
    pub fn working_hours() -> WorkingHours {
        WORKING_HOURS.clone()
    }

    pub fn emp_prepress_id() -> EmployeeId {
        EmployeeId::unchecked("emp-1")
    }
    pub fn emp_digital_id() -> EmployeeId {
        EmployeeId::unchecked("emp-2")
    }
    pub fn emp_large_fmt_id() -> EmployeeId {
        EmployeeId::unchecked("emp-3")
    }
    pub fn emp_finishing_id() -> EmployeeId {
        EmployeeId::unchecked("emp-4")
    }
    pub fn emp_lead_all_id() -> EmployeeId {
        EmployeeId::unchecked("emp-5")
    }
    pub fn emp_inactive_id() -> EmployeeId {
        EmployeeId::unchecked("emp-inactive")
    }
    pub fn mach_digital1_id() -> MachineId {
        MachineId::unchecked("mach-xerox-iridesse")
    }
    pub fn mach_offset1_id() -> MachineId {
        MachineId::unchecked("mach-heidelberg-sm52")
    }
    pub fn mach_large_fmt1_id() -> MachineId {
        MachineId::unchecked("mach-mimaki-jv300")
    }
    pub fn mach_uv_flatbed_id() -> MachineId {
        MachineId::unchecked("mach-swissqprint-nyala")
    }
    pub fn mach_laminator_id() -> MachineId {
        MachineId::unchecked("mach-komfi-delta")
    }
    pub fn mach_cutter_id() -> MachineId {
        MachineId::unchecked("mach-polar-78")
    }
    pub fn mach_folder_id() -> MachineId {
        MachineId::unchecked("mach-mbo-t530")
    }
    pub fn mach_binder_id() -> MachineId {
        MachineId::unchecked("mach-horizon-bq270")
    }
    pub fn mach_dtg_id() -> MachineId {
        MachineId::unchecked("mach-brother-gtx")
    }
    pub fn mach_screen_id() -> MachineId {
        MachineId::unchecked("mach-mhm-synchro")
    }
    pub fn mach_maintenance_id() -> MachineId {
        MachineId::unchecked("mach-heidelberg-offline")
    }
}

/// Scala `mpbuilder.ordering.demo.SampleDeliveryCatalog`: pickup shops, couriers and bank accounts.
pub mod sample_delivery_catalog {
    use std::collections::BTreeMap;

    use mp_ordering::{
        BankAccountConfig, CourierServiceOption, DeliveryOptionId, ShopPickupLocation,
    };
    use mp_shared::Currency;

    data_file!(PICKUPS: Vec<ShopPickupLocation> = "pickup-locations.json");
    data_file!(COURIERS: BTreeMap<Currency, Vec<CourierServiceOption>> = "couriers-by-currency.json");
    data_file!(BANK_ACCOUNTS: BTreeMap<Currency, BankAccountConfig> = "bank-accounts.json");

    /// `pickupLocations` (Prague, Brno, Ostrava).
    pub fn pickup_locations() -> Vec<ShopPickupLocation> {
        PICKUPS.clone()
    }

    /// `courierOptionsByCurrency`.
    pub fn courier_options_by_currency() -> BTreeMap<Currency, Vec<CourierServiceOption>> {
        COURIERS.clone()
    }

    /// `bankAccounts`.
    pub fn bank_accounts() -> BTreeMap<Currency, BankAccountConfig> {
        BANK_ACCOUNTS.clone()
    }

    pub fn shop_prague_id() -> DeliveryOptionId {
        DeliveryOptionId::unchecked("shop-prague")
    }
    pub fn shop_brno_id() -> DeliveryOptionId {
        DeliveryOptionId::unchecked("shop-brno")
    }
    pub fn shop_ostrava_id() -> DeliveryOptionId {
        DeliveryOptionId::unchecked("shop-ostrava")
    }
    pub fn courier_standard_id() -> DeliveryOptionId {
        DeliveryOptionId::unchecked("courier-standard")
    }
    pub fn courier_express_id() -> DeliveryOptionId {
        DeliveryOptionId::unchecked("courier-express")
    }
    pub fn courier_economy_id() -> DeliveryOptionId {
        DeliveryOptionId::unchecked("courier-economy")
    }
}

/// Scala `mpbuilder.ordering.demo.SampleSeedOrders`: the 4 demo orders (0901–0904).
pub mod sample_seed_orders {
    use mp_ordering::{Order, OrderAccessKey};

    data_file!(ORDERS: Vec<Order> = "orders.json");

    /// `guestAccessKey`: the link secret of the guest order 0901.
    pub fn guest_access_key() -> OrderAccessKey {
        OrderAccessKey::unchecked("demo-guest-order-0901")
    }

    /// `initialOrders`.
    pub fn initial_orders() -> Vec<Order> {
        ORDERS.clone()
    }
}

/// Scala `mpbuilder.artwork.demo.SampleArtworks`: the demo artworks attached to the seeded demo orders, with their
/// files (real, verifiable PDF originals and SVG previews).
pub mod sample_artworks {
    use mp_artwork::ArtworkSubmission;
    use mp_shared::{BlobError, BlobKey, BlobStorage, MediaType, blob::stream_of};
    use serde::Deserialize;

    data_file!(SUBMISSIONS: Vec<ArtworkSubmission> = "artwork-submissions.json");
    data_file!(MANIFEST: Vec<SeedFileEntry> = "artwork-files.json");

    /// One entry of `artwork-files.json`.
    #[derive(Debug, Clone, Deserialize)]
    #[serde(rename_all = "camelCase")]
    pub struct SeedFileEntry {
        pub key: String,
        pub content_type: String,
        pub size: u64,
        pub sha256: String,
        pub path: String,
    }

    macro_rules! files {
        ($($path:literal),* $(,)?) => {
            &[$(($path, include_bytes!(concat!("../data/", $path)) as &[u8])),*]
        };
    }

    static FILES: &[(&str, &[u8])] = files![
        "artwork-files/artwork/art-seed-0901/r1-original.pdf",
        "artwork-files/artwork/art-seed-0901/r1-preview.svg",
        "artwork-files/artwork/art-seed-0902/r1-original.pdf",
        "artwork-files/artwork/art-seed-0902/r1-preview.svg",
        "artwork-files/artwork/art-seed-0903/r1-original.pdf",
        "artwork-files/artwork/art-seed-0903/r1-preview.svg",
        "artwork-files/artwork/art-seed-0904/r1-original.pdf",
        "artwork-files/artwork/art-seed-0904/r1-preview.svg",
    ];

    /// `SampleArtworks.submissions` (sorted by id); their files are written by [`seed_files`].
    pub fn submissions() -> Vec<ArtworkSubmission> {
        SUBMISSIONS.clone()
    }

    /// The manifest of the demo files.
    pub fn file_manifest() -> Vec<SeedFileEntry> {
        MANIFEST.clone()
    }

    /// `(blob key, content type, bytes)` of every demo file.
    pub fn files() -> Vec<(BlobKey, MediaType, &'static [u8])> {
        MANIFEST
            .iter()
            .map(|e| {
                let bytes = FILES
                    .iter()
                    .find(|(p, _)| *p == e.path)
                    .unwrap_or_else(|| panic!("demo artwork file {} not embedded", e.path))
                    .1;
                (
                    BlobKey::unchecked(e.key.clone()),
                    MediaType::unchecked(e.content_type.clone()),
                    bytes,
                )
            })
            .collect()
    }

    /// `SampleArtworks.seedFiles`: writes the files the demo artworks reference into `blobs` (idempotent: same
    /// keys, same bytes).
    pub async fn seed_files(blobs: &dyn BlobStorage) -> Result<(), BlobError> {
        for (key, content_type, bytes) in files() {
            blobs.put(&key, &content_type, stream_of(bytes)).await?;
        }
        Ok(())
    }
}
