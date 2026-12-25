//! Test runtime for the HTTP transcript replay: the in-memory context services seeded like the Scala
//! `SampleShowcaseRuntime` (seed + demo data, 4 KiB upload parts), the backoffice router over them, the
//! recorded transcripts, and the alias table that maps random values (upload ids, session tokens, guest order
//! keys, `art-staff-…` ids) between this run and the recording.

#![allow(dead_code)]

pub mod storefront;

use std::collections::{BTreeMap, HashMap};
use std::path::PathBuf;
use std::sync::{Arc, LazyLock};

use async_trait::async_trait;
use axum::Router;
use mp_api_kernel::server::{api_fallbacks, request_body_limit};
use mp_artwork::{ArtworkService, ArtworkStoragePolicy, ArtworkSubmission};
use mp_backoffice::{BackofficeFacade, BackofficeFacadeLive};
use mp_catalog::CatalogService;
use mp_customers::{
    CompanyRegistry, Customer, CustomerIdentifier, CustomerService, CustomerStatus,
    RegisteredCompany,
};
use mp_design::{DesignServices, StubPdfRenderer};
use mp_identity::{
    CustomerAccountLookupPort, IdentityService, LoginIdentifier, OtpChallengeId, OtpCode,
    OtpDeliveryPort, Principal, RegisterPasswordCmd, ResolvedAccount,
};
use mp_manufacturing::ManufacturingService;
use mp_ordering::{
    BankAccountConfig, CourierServiceOption, Order, OrderingServices, ShopPickupLocation,
};
use mp_pricing::{DynamicPricingContext, PricingService};
use mp_shared::{
    BlobKey, BlobStorage, ByteSize, Currency, EventBus, InMemoryBlobStorage, InMemoryIdSequence,
    Language, MediaType, NonEmptyString,
};
use regex::Regex;
use serde::de::DeserializeOwned;
use serde_json::Value;

pub const START: &str = "2025-06-15T12:00:00Z";

pub fn start() -> mp_shared::time::Instant {
    START.parse().unwrap()
}

pub fn part_size() -> ByteSize {
    ByteSize::kib(4)
}

// ── Files ────────────────────────────────────────────────────────────────────

fn rust_dir() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../..")
}

fn demo_data<T: DeserializeOwned>(name: &str) -> T {
    let path = rust_dir().join("crates/demo-data/data").join(name);
    let text = std::fs::read_to_string(&path).unwrap_or_else(|e| panic!("{}: {e}", path.display()));
    serde_json::from_str(&text).unwrap_or_else(|e| panic!("{name}: {e}"))
}

/// Scala `ScenarioFiles`.
pub mod files {
    use std::sync::LazyLock;

    pub static PDF: LazyLock<Vec<u8>> = LazyLock::new(|| {
        let mut v = b"%PDF-1.7\n".to_vec();
        v.extend(std::iter::repeat_n(b'x', 9000));
        v.extend(b"\n%%EOF");
        v
    });
    pub static SMALL_PDF: &[u8] = b"%PDF-1.7\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF";
    pub static SVG: &[u8] = br#"<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"/>"#;
    pub static HTML: &[u8] = b"<html><script>alert(1)</script></html>";
    pub static PNG: &[u8] = &[
        0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x00, 0x00, 0x00, 0x0d, 0x49, 0x48, 0x44,
        0x52, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01, 0x08, 0x02, 0x00, 0x00, 0x00, 0x90,
        0x77, 0x53, 0xde, 0x00, 0x00, 0x00, 0x0c, 0x49, 0x44, 0x41, 0x54, 0x08, 0xd7, 0x63, 0xf8,
        0xcf, 0xc0, 0x00, 0x00, 0x03, 0x01, 0x01, 0x00, 0x18, 0xdd, 0x8d, 0xb0, 0x00, 0x00, 0x00,
        0x00, 0x49, 0x45, 0x4e, 0x44, 0xae, 0x42, 0x60, 0x82,
    ];

    pub fn all() -> Vec<&'static [u8]> {
        vec![PDF.as_slice(), SMALL_PDF, SVG, HTML, PNG]
    }

    /// The scenario file announced with `size` bytes.
    pub fn of_size(size: usize) -> &'static [u8] {
        all()
            .into_iter()
            .find(|f| f.len() == size)
            .unwrap_or_else(|| panic!("no scenario file of {size} bytes"))
    }
}

pub fn sha256_hex(bytes: &[u8]) -> String {
    use sha2::Digest;
    hex::encode(sha2::Sha256::digest(bytes))
}

// ── Transcripts ──────────────────────────────────────────────────────────────

pub struct Transcript {
    pub n: usize,
    pub file: String,
    pub v: Value,
}

pub fn transcripts(bff: &str) -> Vec<Transcript> {
    let dir = rust_dir().join("fixtures/http").join(bff);
    let mut names: Vec<String> = std::fs::read_dir(&dir)
        .unwrap()
        .map(|e| e.unwrap().file_name().to_string_lossy().into_owned())
        .filter(|n| n.ends_with(".json"))
        .collect();
    names.sort();
    names
        .into_iter()
        .map(|file| {
            let n = file[..3].parse().unwrap();
            let v =
                serde_json::from_str(&std::fs::read_to_string(dir.join(&file)).unwrap()).unwrap();
            Transcript { n, file, v }
        })
        .collect()
}

static STOREFRONT: LazyLock<Vec<Transcript>> = LazyLock::new(|| transcripts("storefront"));
static BACKOFFICE: LazyLock<Vec<Transcript>> = LazyLock::new(|| transcripts("backoffice"));

pub fn sf(k: usize) -> &'static Value {
    &STOREFRONT[k - 1].v
}
pub fn bo(n: usize) -> &'static Value {
    &BACKOFFICE[n - 1].v
}
pub fn backoffice() -> &'static [Transcript] {
    &BACKOFFICE
}

pub fn decode<T: DeserializeOwned>(v: &Value) -> T {
    serde_json::from_value(v.clone())
        .unwrap_or_else(|e| panic!("decode {}: {e}", std::any::type_name::<T>()))
}

// ── Aliases of random values ─────────────────────────────────────────────────

static RANDOM: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"upl_[0-9a-f]{32}|sess-token-\d+|art-staff-\d+-\d+").unwrap());

/// Random values of this run ⇄ of the recording. Learnt from responses (same JSON position) and from the
/// storefront effects; requests are translated recorded → actual, responses actual → recorded.
#[derive(Default)]
pub struct Aliases {
    to_recorded: HashMap<String, String>,
    to_actual: HashMap<String, String>,
}

impl Aliases {
    pub fn learn(&mut self, actual: &str, recorded: &str) {
        if actual == recorded
            || self.to_recorded.contains_key(actual)
            || self.to_actual.contains_key(recorded)
        {
            return;
        }
        self.to_recorded
            .insert(actual.to_string(), recorded.to_string());
        self.to_actual
            .insert(recorded.to_string(), actual.to_string());
    }

    /// Pairs the random values found at the same positions of `recorded` and `actual`.
    pub fn learn_from(&mut self, recorded: &Value, actual: &Value) {
        self.walk(recorded, actual, None);
    }

    fn walk(&mut self, recorded: &Value, actual: &Value, key: Option<&str>) {
        match (recorded, actual) {
            (Value::Object(r), Value::Object(a)) => {
                for (k, rv) in r {
                    if let Some(av) = a.get(k) {
                        self.walk(rv, av, Some(k));
                    }
                }
            }
            (Value::Array(r), Value::Array(a)) if r.len() == a.len() => {
                for (rv, av) in r.iter().zip(a) {
                    self.walk(rv, av, key);
                }
            }
            (Value::String(r), Value::String(a)) => {
                if key == Some("accessKey") {
                    self.learn(a, r);
                    return;
                }
                let rs: Vec<&str> = RANDOM.find_iter(r).map(|m| m.as_str()).collect();
                let acts: Vec<&str> = RANDOM.find_iter(a).map(|m| m.as_str()).collect();
                if rs.len() == acts.len() {
                    for (rv, av) in rs.into_iter().zip(acts) {
                        // only pair values of the same kind
                        if rv.split(|c: char| c.is_ascii_digit() || c == '_').next()
                            == av.split(|c: char| c.is_ascii_digit() || c == '_').next()
                        {
                            self.learn(av, rv);
                        }
                    }
                }
            }
            _ => {}
        }
    }

    fn replace(map: &HashMap<String, String>, text: &str) -> String {
        let mut out = RANDOM
            .replace_all(text, |c: &regex::Captures| {
                map.get(&c[0]).cloned().unwrap_or_else(|| c[0].to_string())
            })
            .into_owned();
        // access keys (64 hex characters, never matched by the regex above: sha256 digests look the same)
        for (from, to) in map {
            if from.len() == 64 && !from.starts_with("upl_") {
                out = out.replace(from.as_str(), to);
            }
        }
        out
    }

    pub fn to_recorded(&self, text: &str) -> String {
        Self::replace(&self.to_recorded, text)
    }

    pub fn to_actual(&self, text: &str) -> String {
        Self::replace(&self.to_actual, text)
    }

    pub fn actual_of(&self, recorded: &str) -> String {
        self.to_actual
            .get(recorded)
            .cloned()
            .unwrap_or_else(|| recorded.to_string())
    }
}

// ── Runtime ──────────────────────────────────────────────────────────────────

/// Scala `CustomerServiceLookupAdapter`.
struct CustomerLookup(Arc<dyn CustomerService>);

#[async_trait]
impl CustomerAccountLookupPort for CustomerLookup {
    async fn resolve_customer(&self, identifier: &LoginIdentifier) -> Option<ResolvedAccount> {
        let id = match identifier {
            LoginIdentifier::Email { email } => CustomerIdentifier::Email {
                email: email.clone(),
            },
            LoginIdentifier::CompanyRegNo {
                registration_number,
            } => CustomerIdentifier::CompanyRegNo {
                registration_number: registration_number.clone(),
            },
            LoginIdentifier::VatId { vat_id } => CustomerIdentifier::VatId {
                vat_id: vat_id.clone(),
            },
        };
        let view = self.0.find_by_identifier(&id).await.ok()?;
        let display = view
            .company
            .as_ref()
            .map(|c| c.legal_name.value().to_string())
            .unwrap_or_else(|| {
                format!(
                    "{} {}",
                    view.contact.first_name.value(),
                    view.contact.last_name.value()
                )
            });
        let active = view.status == CustomerStatus::Active;
        Some(ResolvedAccount {
            principal: Principal::customer(
                view.id.clone(),
                NonEmptyString::new(display).unwrap(),
                view.contact.email.clone(),
            ),
            is_active: active,
            inactive_reason: (!active)
                .then(|| format!("Customer account is {}", view.status.name())),
        })
    }
}

struct NoOtp;

#[async_trait]
impl OtpDeliveryPort for NoOtp {
    async fn send_otp(
        &self,
        _: &OtpChallengeId,
        _: &Principal,
        _: &OtpCode,
        _: Language,
        _: chrono::Duration,
    ) {
    }
}

#[derive(serde::Deserialize)]
struct BlobFile {
    key: String,
    #[serde(rename = "contentType")]
    content_type: String,
    path: String,
}

pub struct Runtime {
    pub catalog: Arc<dyn CatalogService>,
    pub pricing: Arc<dyn PricingService>,
    pub customers: Arc<dyn CustomerService>,
    pub identity: Arc<dyn IdentityService>,
    pub ordering: OrderingServices,
    pub artwork: Arc<dyn ArtworkService>,
    pub design: DesignServices,
    pub ids: Arc<InMemoryIdSequence>,
    pub facade: Arc<dyn BackofficeFacade>,
    pub router: Router,
}

/// Scala `SampleShowcaseRuntime.make(storagePolicy = 4 KiB parts)` (only the services the backoffice uses, plus
/// the manufacturing capacity behind pricing).
pub async fn runtime() -> Runtime {
    let bus = EventBus::new();
    let blobs: Arc<dyn BlobStorage> = Arc::new(InMemoryBlobStorage::new());

    let employees: Vec<mp_manufacturing::Employee> = demo_data("employees.json");
    let machines: Vec<mp_manufacturing::Machine> = demo_data("machines.json");
    let manufacturing: Arc<dyn ManufacturingService> = mp_manufacturing::memory::service(
        bus.clone(),
        employees,
        machines,
        mp_seed::speed_policies(),
    );
    let capacity_source = manufacturing.clone();
    let capacity = mp_pricing::capacity_from(move || {
        let m = capacity_source.clone();
        async move {
            let snapshot = m.current_capacity().await;
            DynamicPricingContext {
                global_utilisation: snapshot.global_utilisation,
                ..DynamicPricingContext::default()
            }
        }
    });

    let catalog = mp_catalog::memory::service(mp_seed::catalog(), mp_seed::ruleset());
    let pricing = mp_pricing::memory::service(
        bus.clone(),
        capacity,
        mp_seed::default_pricelists(true),
        mp_seed::agreements(),
        mp_seed::promo_codes(),
        mp_seed::cost_sheets(),
    );
    let customers =
        mp_customers::memory::service(bus.clone(), demo_data::<Vec<Customer>>("customers.json"));
    let identity = mp_identity::memory::service(
        Arc::new(CustomerLookup(customers.clone())),
        Arc::new(NoOtp),
        bus.clone(),
    );
    for cmd in demo_data::<Vec<RegisterPasswordCmd>>("demo-credentials.json") {
        let _ = identity.register_password_credential(cmd).await;
    }

    let files: Vec<BlobFile> = demo_data("artwork-files.json");
    for f in files {
        let bytes = std::fs::read(rust_dir().join("crates/demo-data/data").join(&f.path)).unwrap();
        blobs
            .put(
                &BlobKey::new(f.key).unwrap(),
                &MediaType::new(f.content_type).unwrap(),
                mp_shared::blob::stream_of(bytes),
            )
            .await
            .unwrap();
    }
    let policy = ArtworkStoragePolicy {
        upload_part_size: part_size(),
        ..ArtworkStoragePolicy::default()
    };
    let artwork = mp_artwork::memory::service(
        bus.clone(),
        blobs.clone(),
        policy,
        demo_data::<Vec<ArtworkSubmission>>("artwork-submissions.json"),
    );
    let ordering = mp_ordering::memory::services(
        bus.clone(),
        demo_data::<Vec<Order>>("orders.json"),
        demo_data::<Vec<ShopPickupLocation>>("pickup-locations.json"),
        demo_data::<BTreeMap<Currency, Vec<CourierServiceOption>>>("couriers-by-currency.json"),
        demo_data::<BTreeMap<Currency, BankAccountConfig>>("bank-accounts.json"),
    );
    let design =
        mp_design::memory::services(blobs.clone(), Some(bus.clone()), StubPdfRenderer::shared());
    // The scenario's only backoffice id draw is `pout-61` (the storefront drew 1..60 from the shared sequence).
    let ids = Arc::new(InMemoryIdSequence::new(60));
    let registry: Arc<dyn CompanyRegistry> = mp_customers::company_registry::in_memory(
        demo_data::<Vec<RegisteredCompany>>("company-registry.json"),
    );

    let facade = BackofficeFacadeLive::make(
        catalog.clone(),
        pricing.clone(),
        customers.clone(),
        identity.clone(),
        ordering.orders.clone(),
        ordering.checkout_options.clone(),
        artwork.clone(),
        design.designs.clone(),
        design.production.clone(),
        ids.clone(),
        registry,
    );
    let router = api_fallbacks(mp_backoffice::routes(facade.clone(), None, part_size())).layer(
        request_body_limit((part_size().to_bytes() + ByteSize::mib(1).to_bytes()) as usize),
    );
    Runtime {
        catalog,
        pricing,
        customers,
        identity,
        ordering,
        artwork,
        design,
        ids,
        facade,
        router,
    }
}
