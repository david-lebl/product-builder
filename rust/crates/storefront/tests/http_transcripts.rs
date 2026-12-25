//! Replays the storefront HTTP transcripts recorded against the Scala zio-http server
//! (`rust/fixtures/http/storefront/*.json`, see `rust/fixtures/README.md`) through `mp_storefront::http::routes`
//! over the in-memory context services seeded like the Scala `SampleShowcaseRuntime` (seed + demo data, 4 KiB
//! upload parts), with the clock pinned exactly like the exporter (`2025-06-15T12:00:00Z`, +1 s per exchange of the
//! whole scenario — storefront, backoffice and system exchanges interleaved).
//!
//! What the harness reconstructs / normalizes (also listed in the crate README):
//! - **Exchange order & clock**: [`timeline`] interleaves the storefront transcripts with the backoffice and system
//!   exchanges of the same run (derived from `Scenario.scala` / `RawChecks`, checked against the recorded
//!   timestamps); exchange `g` (0-based) runs at `t0 + g` s.
//! - **Backoffice exchanges** are not replayed (other crate); [`emulate_backoffice`] applies the effects that the
//!   storefront later observes, through the context services exactly as `BackofficeFacadeLive` calls them: staff
//!   sign-ins / sign-outs / staff directory (identity token counter), accepting `ord-42`, requesting changes on
//!   `art-44`, the production-output id draw, the catalog-admin version bumps and the customer-profile edit of
//!   Jan's company.
//! - **Bearer tokens** are redacted in the transcripts: [`session_use`] says which scenario session each request
//!   used; the token is taken from the replay's own earlier response (tokens are deterministic and compared).
//! - **Random values**: staged upload ids (`upl_<uuid>`) and guest order access keys are mapped expected ↔ actual
//!   (learned from `uploadId` / `accessKey` fields), substituted into request paths, bodies and `X-Order-Key`, and
//!   mapped back in the actual response before comparing.
//! - **Request bytes** of upload parts > 2 KiB are not in the transcripts (only length + SHA-256): they are rebuilt
//!   from the scenario's files (`ScenarioFiles`) by matching the SHA-256.
//! - Bodies are compared as JSON values (key order ignored; Scala `Set` fields compared as multisets); binary bodies
//!   by length + SHA-256; status, `content-type`, download headers and `retry-after` exactly.
//! - CORS (`OPTIONS` preflights, `access-control-*` headers) is the server crate's layer: those exchanges are
//!   checked for routing only (skipped), see [`SKIPPED`].

use std::collections::BTreeMap;
use std::sync::Arc;

use axum::Router;
use axum::body::Body;
use base64::Engine;
use http::Request;
use http_body_util::BodyExt;
use indexmap::IndexSet;
use serde::Deserialize;
use serde_json::Value;
use tower::ServiceExt;

use mp_api_kernel::server::{RateLimit, RateLimiter, api_fallbacks, request_body_limit};
use mp_artwork::{ArtworkService, ArtworkStoragePolicy, ArtworkSubmission};
use mp_catalog::CatalogService;
use mp_customers::{
    CompanyRegistry, Customer, CustomerActor, CustomerService, RegisteredCompany,
    UpdateCustomerProfileCmd,
};
use mp_identity::{
    CreateStaffCmd, CustomerAccountLookupPort, EmployeeRole, IdentityService, LoginIdentifier,
    OtpChallengeId, OtpCode, OtpDeliveryPort, Principal, RegisterPasswordCmd, ResolvedAccount,
    SessionToken,
};
use mp_manufacturing::{Employee, Machine, ManufacturingService};
use mp_ordering::{
    BankAccountConfig, CourierServiceOption, Order, OrderService, ShopPickupLocation,
};
use mp_pricing::DynamicPricingContext;
use mp_shared::blob::stream_of;
use mp_shared::testing::{fixtures_dir, json_diff, read_fixture};
use mp_shared::{
    BlobKey, BlobStorage, ByteSize, Currency, CustomerId, EmailAddress, EmployeeId, EventBus,
    IdSequence, InMemoryBlobStorage, InMemoryIdSequence, Instant, Language, LocalizedString,
    ManualClock, MediaType, NonEmptyString, OrderId, Sha256,
};
use mp_storefront::{CurrencyConversionService, StorefrontFacadeLive};

// ── Runtime (Scala `SampleShowcaseRuntime.make(storagePolicy = 4 KiB parts)`) ────────────────────────────────────

struct NoOtpDelivery;

#[async_trait::async_trait]
impl OtpDeliveryPort for NoOtpDelivery {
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

/// Port of the wiring ACL `CustomerServiceLookupAdapter`.
struct CustomerLookup(Arc<dyn CustomerService>);

#[async_trait::async_trait]
impl CustomerAccountLookupPort for CustomerLookup {
    async fn resolve_customer(&self, identifier: &LoginIdentifier) -> Option<ResolvedAccount> {
        use mp_customers::CustomerIdentifier as C;
        let id = match identifier {
            LoginIdentifier::Email { email } => C::Email {
                email: email.clone(),
            },
            LoginIdentifier::CompanyRegNo {
                registration_number,
            } => C::CompanyRegNo {
                registration_number: registration_number.clone(),
            },
            LoginIdentifier::VatId { vat_id } => C::VatId {
                vat_id: vat_id.clone(),
            },
        };
        let view = self.0.find_by_identifier(&id).await.ok()?;
        let display = NonEmptyString::unchecked(match &view.company {
            Some(c) => c.legal_name.value().to_string(),
            None => format!(
                "{} {}",
                view.contact.first_name.value(),
                view.contact.last_name.value()
            ),
        });
        let is_active = view.status == mp_customers::CustomerStatus::Active;
        Some(ResolvedAccount {
            principal: Principal::customer(view.id.clone(), display, view.contact.email.clone()),
            is_active,
            inactive_reason: (!is_active)
                .then(|| format!("Customer account is {}", view.status.name())),
        })
    }
}

fn demo<T: serde::de::DeserializeOwned>(file: &str) -> T {
    let path = fixtures_dir().join("../crates/demo-data/data").join(file);
    serde_json::from_str(&std::fs::read_to_string(&path).unwrap())
        .unwrap_or_else(|e| panic!("{file}: {e}"))
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct ManifestEntry {
    key: BlobKey,
    content_type: MediaType,
    path: String,
}

struct Runtime {
    router: Router,
    identity: Arc<dyn IdentityService>,
    orders: Arc<dyn OrderService>,
    artwork: Arc<dyn ArtworkService>,
    catalog: Arc<dyn CatalogService>,
    customers: Arc<dyn CustomerService>,
    ids: Arc<dyn IdSequence>,
}

async fn runtime(limits: Option<RateLimit>) -> Runtime {
    let bus = EventBus::new();
    let ids: Arc<dyn IdSequence> = Arc::new(InMemoryIdSequence::new(0));
    let manufacturing: Arc<dyn ManufacturingService> = mp_manufacturing::memory::service(
        bus.clone(),
        demo::<Vec<Employee>>("employees.json"),
        demo::<Vec<Machine>>("machines.json"),
        mp_seed::speed_policies(),
    );
    let catalog = mp_catalog::memory::service(mp_seed::catalog(), mp_seed::ruleset());
    let m = manufacturing.clone();
    let pricing = mp_pricing::memory::service(
        bus.clone(),
        mp_pricing::capacity_from(move || {
            let m = m.clone();
            async move {
                DynamicPricingContext {
                    global_utilisation: m.current_capacity().await.global_utilisation,
                    ..Default::default()
                }
            }
        }),
        mp_seed::default_pricelists(true),
        mp_seed::agreements(),
        mp_seed::promo_codes(),
        mp_seed::cost_sheets(),
    );
    let customers =
        mp_customers::memory::service(bus.clone(), demo::<Vec<Customer>>("customers.json"));
    let identity = mp_identity::memory::service(
        Arc::new(CustomerLookup(customers.clone())),
        Arc::new(NoOtpDelivery),
        bus.clone(),
    );
    for cmd in demo::<Vec<RegisterPasswordCmd>>("demo-credentials.json") {
        let _ = identity.register_password_credential(cmd).await;
    }
    let blobs = Arc::new(InMemoryBlobStorage::new());
    for f in demo::<Vec<ManifestEntry>>("artwork-files.json") {
        let bytes = std::fs::read(
            fixtures_dir()
                .join("../crates/demo-data/data")
                .join(&f.path),
        )
        .unwrap();
        blobs
            .put(&f.key, &f.content_type, stream_of(bytes))
            .await
            .unwrap();
    }
    let policy = ArtworkStoragePolicy {
        upload_part_size: ByteSize::kib(4),
        ..ArtworkStoragePolicy::default()
    };
    let artwork = mp_artwork::memory::service(
        bus.clone(),
        blobs.clone(),
        policy.clone(),
        demo::<Vec<ArtworkSubmission>>("artwork-submissions.json"),
    );
    let design = mp_design::memory::services(
        blobs.clone(),
        Some(bus.clone()),
        mp_design::StubPdfRenderer::shared(),
    );
    let ordering = mp_ordering::memory::services(
        bus.clone(),
        demo::<Vec<Order>>("orders.json"),
        demo::<Vec<ShopPickupLocation>>("pickup-locations.json"),
        demo::<BTreeMap<Currency, Vec<CourierServiceOption>>>("couriers-by-currency.json"),
        demo::<BTreeMap<Currency, BankAccountConfig>>("bank-accounts.json"),
    );
    let registry: Arc<dyn CompanyRegistry> =
        mp_customers::company_registry::in_memory(demo::<Vec<RegisteredCompany>>(
            "company-registry.json",
        ));
    let facade = StorefrontFacadeLive::make(
        catalog.clone(),
        pricing,
        customers.clone(),
        identity.clone(),
        artwork.clone(),
        ordering.carts.clone(),
        ordering.checkout_options.clone(),
        ordering.orders.clone(),
        manufacturing,
        design.designs.clone(),
        design.production.clone(),
        ids.clone(),
        registry,
        CurrencyConversionService::default(),
    );
    // One limiter per budget, like Scala `Throttles(uploads, guestSessions)`.
    let uploads = limits.map(|l| Arc::new(RateLimiter::new(l)));
    let sessions = limits.map(|l| Arc::new(RateLimiter::new(l)));
    let router = api_fallbacks(mp_storefront::http::routes(
        facade,
        uploads,
        sessions,
        policy.upload_part_size,
    ))
    .layer(request_body_limit(
        (policy.upload_part_size.to_bytes() + 1024 * 1024) as usize,
    ));
    Runtime {
        router,
        identity,
        orders: ordering.orders,
        artwork,
        catalog,
        customers,
        ids,
    }
}

// ── Exchange order ───────────────────────────────────────────────────────────

#[derive(Debug, Clone, Copy, PartialEq)]
enum Step {
    /// `http/storefront/<n>`
    S(usize),
    /// `http/backoffice/<n>` (emulated)
    B(usize),
    /// `http/system/*`
    Sys,
}

/// Every exchange of the recorded run, in order (exchange index = clock offset in seconds).
fn timeline() -> Vec<Step> {
    use Step::*;
    let mut t = Vec::new();
    let s = |t: &mut Vec<Step>, a: usize, b: usize| t.extend((a..=b).map(S));
    let b = |t: &mut Vec<Step>, a: usize, z: usize| t.extend((a..=z).map(B));
    // Scenario
    s(&mut t, 1, 111);
    b(&mut t, 1, 1); // admin signs in
    s(&mut t, 112, 125);
    b(&mut t, 2, 2); // accept ord-42
    s(&mut t, 126, 131);
    b(&mut t, 3, 3); // request artwork changes
    s(&mut t, 132, 167);
    b(&mut t, 4, 11); // production outputs
    s(&mut t, 168, 168);
    b(&mut t, 12, 23); // staff auth
    s(&mut t, 169, 171);
    b(&mut t, 24, 40); // order intake
    s(&mut t, 172, 172);
    b(&mut t, 41, 161); // intake, artwork review, catalog/pricing/customer admin, staff & settings
    s(&mut t, 173, 177); // sign out
    // RawChecks
    t.extend([Sys, Sys, Sys, Sys]);
    s(&mut t, 178, 179);
    b(&mut t, 162, 162);
    s(&mut t, 180, 183);
    b(&mut t, 163, 164);
    s(&mut t, 184, 186);
    b(&mut t, 165, 173);
    s(&mut t, 187, 190);
    b(&mut t, 174, 174);
    s(&mut t, 191, 197);
    t.extend([Sys; 6]);
    s(&mut t, 198, 199);
    t.push(Sys);
    b(&mut t, 175, 177);
    t
}

/// Which scenario session a request's (redacted) bearer token belongs to.
enum Use {
    Var(&'static str),
    Raw(&'static str),
}

fn session_use(n: usize) -> Option<Use> {
    use Use::*;
    Some(match n {
        16 => Var("g1"),
        17 | 86 => Raw("no-such-session-token"),
        20..=22 => Var("g2"),
        26..=28 => Var("g3"),
        29 | 59 | 61..=85 | 187 | 191 => Var("jan"),
        31..=34 | 189 | 190 | 194..=197 | 199 => Var("guest4"),
        35 => Raw("nope"),
        37..=58 => Var("cart"),
        99..=101 | 107 => Var("thief"),
        89..=111 => Var("owner"),
        113 | 137 | 138 => Var("checkout"),
        115..=136 => Var("link"),
        140 => Var("g5"),
        141 | 142 => Var("signed1"),
        144..=151 => Var("dguest"),
        152..=168 => Var("dsigned"),
        171 | 172 => Var("intake"),
        174 => Var("og"),
        175 | 176 => Var("auth"),
        177 => Var("out"),
        183 => Raw("not-a-session"),
        202 | 203 => Var("rl"),
        _ => return None,
    })
}

/// The session a response hands out, by name.
fn session_capture(n: usize) -> Option<&'static str> {
    Some(match n {
        15 => "g1",
        19 => "g2",
        25 => "g3",
        28 => "jan",
        30 => "guest4",
        36 => "cart",
        87 => "owner",
        88 => "thief",
        112 => "checkout",
        114 => "link",
        139 => "g5",
        140 => "signed1",
        143 => "dguest",
        151 => "dsigned",
        170 => "intake",
        173 => "og",
        174 => "auth",
        175 => "out",
        200 => "rl",
        _ => return None,
    })
}

/// Exchanges not compared, and why.
const SKIPPED: [(usize, &str); 2] = [
    (
        178,
        "CORS preflight: answered by the server crate's CORS layer",
    ),
    (
        179,
        "CORS preflight: answered by the server crate's CORS layer",
    ),
];

/// Exchanges whose arrays are compared as multisets, and why. (None any more: `152`'s two designs share
/// `updatedAt`, and `find_by_owner` now breaks the tie by id, descending, in both adapters — the recorded order.)
const UNORDERED: [(usize, &str); 0] = [];

// ── Backoffice effects ───────────────────────────────────────────────────────

fn nes(s: &str) -> NonEmptyString {
    NonEmptyString::unchecked(s)
}
fn email(s: &str) -> EmailAddress {
    EmailAddress::unchecked(s)
}

#[derive(Default)]
struct Staff {
    sessions: BTreeMap<&'static str, (SessionToken, EmployeeId, NonEmptyString)>,
}

/// `BackofficeFacadeLive.loginStaff`: sign in; a non-staff session is revoked straight away.
async fn login_staff(rt: &Runtime, staff: &mut Staff, name: &'static str, mail: &str, pw: &str) {
    if let Ok(session) = rt
        .identity
        .login_with_password(&email(mail), &nes(pw))
        .await
    {
        match session.employee() {
            Some(e) => {
                staff.sessions.insert(
                    name,
                    (
                        session.token.clone(),
                        e.employee_id.clone(),
                        e.display_name.clone(),
                    ),
                );
            }
            None => rt.identity.logout(&session.token).await,
        }
    }
}

const STAFF_PW: &str = "staff1234";

/// Applies the storefront-visible effects of backoffice exchange `n` (see the module docs).
async fn emulate_backoffice(rt: &Runtime, staff: &mut Staff, n: usize) {
    let emp = |staff: &Staff, name: &str| staff.sessions[name].clone();
    match n {
        1 | 139 => login_staff(rt, staff, "admin", "admin@printshop.cz", STAFF_PW).await,
        2 => {
            let (_, id, name) = emp(staff, "admin");
            rt.orders
                .accept_order(&OrderId::unchecked("ord-42"), &id, Some(name), None)
                .await
                .expect("accept ord-42");
        }
        3 => {
            rt.artwork
                .request_changes(
                    &mp_shared::ArtworkId::unchecked("art-44"),
                    nes("Please add 3 mm bleed"),
                )
                .await
                .expect("request changes");
        }
        8 | 11 => {
            // generateProductionPdf draws the output id before the profile is checked (B011 fails after it)
            rt.ids.next().await;
        }
        13 => login_staff(rt, staff, "jan", "jan@printshoppro.cz", "demo1234").await,
        14 => login_staff(rt, staff, "x", "admin@printshop.cz", "wrong-password").await,
        16 | 69 => login_staff(rt, staff, "prep", "prepress@printshop.cz", STAFF_PW).await,
        22 => {
            let (tok, _, _) = emp(staff, "prep");
            rt.identity.logout(&tok).await;
        }
        82 | 100 | 118 | 140 => {
            login_staff(rt, staff, "manager", "manager@printshop.cz", STAFF_PW).await
        }
        83..=99 => catalog_admin(rt, n).await,
        129 => {
            let (_, id, name) = emp(staff, "manager");
            let psp = rt
                .customers
                .get_by_id(&CustomerId::unchecked("cust-print-shop-pro"))
                .await
                .unwrap();
            let mut tags = psp.tags.clone();
            tags.insert("reviewed".to_string());
            let mut extra = mp_customers::ContactPerson::new(
                nes("Eva"),
                nes("Nováková"),
                email("eva@printshoppro.cz"),
            );
            extra.phone = Some(nes("+420 777 111 222"));
            extra.role_title = Some(nes("Billing Lead"));
            let mut contacts = psp.additional_contacts.clone();
            contacts.push(extra);
            let mut cmd = UpdateCustomerProfileCmd::new(
                psp.id.clone(),
                psp.company.clone(),
                psp.contact.clone(),
                psp.billing_address.clone(),
                tags,
            );
            cmd.additional_contacts = Some(contacts);
            cmd.actor = CustomerActor::Employee {
                employee_id: id,
                name: Some(name),
            };
            rt.customers
                .update_profile(cmd)
                .await
                .expect("profile update");
        }
        143 | 144 => {
            let _ = rt.identity.create_staff_member(jana()).await;
        }
        145 => login_staff(rt, staff, "jana", "jana@printshop.cz", "newpass123").await,
        146 => {
            let roles: IndexSet<EmployeeRole> = [EmployeeRole::Operator, EmployeeRole::Prepress]
                .into_iter()
                .collect();
            let _ = rt
                .identity
                .update_staff_roles(&EmployeeId::unchecked("emp-10"), roles)
                .await;
        }
        147 => {
            let _ = rt
                .identity
                .reset_password(&email("jana@printshop.cz"), &nes("changed123"))
                .await;
        }
        148 => {
            let _ = rt
                .identity
                .set_staff_active(&EmployeeId::unchecked("emp-10"), false)
                .await;
        }
        149 => login_staff(rt, staff, "jana2", "jana@printshop.cz", "changed123").await,
        150 => {
            let _ = rt
                .identity
                .set_staff_active(&EmployeeId::unchecked("emp-10"), true)
                .await;
        }
        _ => {}
    }
}

fn jana() -> CreateStaffCmd {
    CreateStaffCmd {
        employee_id: EmployeeId::unchecked("emp-10"),
        display_name: nes("Jana Novotná"),
        email: email("jana@printshop.cz"),
        roles: [EmployeeRole::Operator].into_iter().collect(),
        initial_password: nes("newpass123"),
    }
}

/// `Scenario.catalogAdmin` (B083–B099): only the writes matter (document version bumps); failing calls change
/// nothing and are replayed for parity anyway.
async fn catalog_admin(rt: &Runtime, n: usize) {
    use mp_seed::ids;
    let c = &rt.catalog;
    let doc = c.get_catalog().await;
    let new_cat_id = mp_shared::CategoryId::unchecked("cat-flyers-copy");
    match n {
        85 => {
            let in_use = doc.categories[&ids::flyers()]
                .components
                .first()
                .allowed_material_ids[0]
                .clone();
            let _ = c.delete_material(&in_use).await;
        }
        86 => {
            let mut m = doc.materials[&ids::coated_glossy170gsm()].clone();
            m.id = mp_shared::MaterialId::unchecked("mat-bamboo-300");
            m.name = LocalizedString::new("Bamboo Paper 300g", "Bambusový papír 300g");
            c.upsert_material(m).await.unwrap();
        }
        87 => {
            c.delete_material(&mp_shared::MaterialId::unchecked("mat-bamboo-300"))
                .await
                .unwrap();
        }
        88 => {
            let mut cat = doc.categories[&ids::flyers()].clone();
            cat.id = new_cat_id.clone();
            cat.name = LocalizedString::new("Flyers (copy)", "Letáky (kopie)");
            c.upsert_category(cat).await.unwrap();
        }
        89 => {
            let mut l = doc
                .showcases
                .get(&ids::flyers())
                .or_else(|| doc.showcases.values().next())
                .unwrap()
                .clone();
            l.category_id = new_cat_id;
            l.sort_order = 99;
            c.upsert_showcase_listing(l).await.unwrap();
        }
        90 => {
            c.delete_showcase_listing(&new_cat_id).await.unwrap();
        }
        91 | 92 => {
            let _ = c.delete_category(&new_cat_id).await;
        }
        93 => {
            let mut f = doc.finishes[&ids::matte_lamination()].clone();
            f.id = mp_shared::FinishId::unchecked("fin-test-copy");
            c.upsert_finish(f).await.unwrap();
        }
        94 => {
            c.delete_finish(&mp_shared::FinishId::unchecked("fin-test-copy"))
                .await
                .unwrap();
        }
        95 => {
            let mut p = doc.printing_methods[&ids::digital()].clone();
            p.id = mp_shared::PrintingMethodId::unchecked("pm-test-copy");
            c.upsert_printing_method(p).await.unwrap();
        }
        96 => {
            c.delete_printing_method(&mp_shared::PrintingMethodId::unchecked("pm-test-copy"))
                .await
                .unwrap();
        }
        97 => {
            let mut r = c.get_ruleset().await.rules[0].clone();
            r.id = mp_catalog::RuleId::unchecked("rule-test-copy");
            c.upsert_rule(r).await.unwrap();
        }
        98 | 99 => {
            let _ = c
                .delete_rule(&mp_catalog::RuleId::unchecked("rule-test-copy"))
                .await;
        }
        _ => {}
    }
}

// ── Request bodies ───────────────────────────────────────────────────────────

/// The scenario's upload files (`ScenarioFiles`).
fn scenario_files() -> Vec<Vec<u8>> {
    let pdf = format!("%PDF-1.7\n{}\n%%EOF", "x".repeat(9000)).into_bytes();
    let small_pdf = b"%PDF-1.7\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF".to_vec();
    let svg = br#"<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"/>"#.to_vec();
    let html = b"<html><script>alert(1)</script></html>".to_vec();
    let png: Vec<u8> = vec![
        0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x00, 0x00, 0x00, 0x0d, 0x49, 0x48, 0x44,
        0x52, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01, 0x08, 0x02, 0x00, 0x00, 0x00, 0x90,
        0x77, 0x53, 0xde, 0x00, 0x00, 0x00, 0x0c, 0x49, 0x44, 0x41, 0x54, 0x08, 0xd7, 0x63, 0xf8,
        0xcf, 0xc0, 0x00, 0x00, 0x03, 0x01, 0x01, 0x00, 0x18, 0xdd, 0x8d, 0xb0, 0x00, 0x00, 0x00,
        0x00, 0x49, 0x45, 0x4e, 0x44, 0xae, 0x42, 0x60, 0x82,
    ];
    vec![pdf, small_pdf, svg, html, png]
}

/// The bytes of a `requestBodyBytes` record (`base64` when ≤ 2 KiB, else a 4 KiB-aligned slice of a scenario file,
/// or the 413 probe's `0x01` filler).
fn request_bytes(info: &Value) -> Vec<u8> {
    if let Some(b64) = info["base64"].as_str() {
        return base64::engine::general_purpose::STANDARD
            .decode(b64)
            .unwrap();
    }
    let len = info["length"].as_u64().unwrap() as usize;
    let sha = info["sha256"].as_str().unwrap();
    for file in scenario_files() {
        let mut offset = 0;
        while offset < file.len() {
            let end = (offset + len).min(file.len());
            let slice = &file[offset..end];
            if slice.len() == len && Sha256::digest(slice).value() == sha {
                return slice.to_vec();
            }
            offset += 4096;
        }
    }
    let filler = vec![1u8; len];
    assert_eq!(
        Sha256::digest(&filler).value(),
        sha,
        "unknown request bytes {info}"
    );
    filler
}

// ── Comparison helpers ───────────────────────────────────────────────────────

/// JSON fields holding Scala `Set`s (compared as multisets).
const SET_FIELDS: [&str; 3] = ["allowed", "tags", "requiredRoles"];

fn normalize_sets(value: &Value) -> Value {
    match value {
        Value::Object(m) => Value::Object(
            m.iter()
                .map(|(k, v)| {
                    let v = match normalize_sets(v) {
                        Value::Array(mut a) if SET_FIELDS.contains(&k.as_str()) => {
                            a.sort_by_key(|x| x.to_string());
                            Value::Array(a)
                        }
                        other => other,
                    };
                    (k.clone(), v)
                })
                .collect(),
        ),
        Value::Array(a) => Value::Array(a.iter().map(normalize_sets).collect()),
        other => other.clone(),
    }
}

/// Records `actual → expected` for every random value found at the same place in both bodies.
fn learn_random(expected: &Value, actual: &Value, map: &mut Vec<(String, String)>) {
    match (expected, actual) {
        (Value::Object(e), Value::Object(a)) => {
            for (k, ev) in e {
                if let Some(av) = a.get(k) {
                    if let (Value::String(es), Value::String(as_)) = (ev, av)
                        && (k == "uploadId"
                            || k == "accessKey"
                            || k == "original"
                            || k == "preview")
                        && es != as_
                        && !map.iter().any(|(x, _)| x == as_)
                    {
                        map.push((as_.clone(), es.clone()));
                    }
                    learn_random(ev, av, map);
                }
            }
        }
        (Value::Array(e), Value::Array(a)) => {
            for (ev, av) in e.iter().zip(a) {
                learn_random(ev, av, map);
            }
        }
        _ => {}
    }
}

fn to_actual(s: &str, map: &[(String, String)]) -> String {
    map.iter().fold(s.to_string(), |acc, (act, exp)| {
        acc.replace(exp.as_str(), act)
    })
}
fn to_expected(s: &str, map: &[(String, String)]) -> String {
    map.iter().fold(s.to_string(), |acc, (act, exp)| {
        acc.replace(act.as_str(), exp)
    })
}

fn first_token(v: &Value) -> Option<String> {
    match v {
        Value::Object(m) => m
            .get("token")
            .and_then(|t| t.as_str().map(str::to_string))
            .or_else(|| m.values().find_map(first_token)),
        Value::Array(a) => a.iter().find_map(first_token),
        _ => None,
    }
}

struct Replay {
    sessions: BTreeMap<&'static str, String>,
    random: Vec<(String, String)>,
    failures: Vec<String>,
    compared: usize,
}

async fn replay_one(router: &Router, n: usize, file: &str, r: &mut Replay) {
    let t = read_fixture(format!("http/storefront/{file}"));
    let path = to_actual(t["path"].as_str().unwrap(), &r.random);
    let mut builder = Request::builder()
        .method(t["method"].as_str().unwrap())
        .uri(path);
    for (k, v) in t["requestHeaders"].as_object().unwrap() {
        let v = v.as_str().unwrap();
        let value = if k.eq_ignore_ascii_case("authorization") && v == "Bearer <token>" {
            let token = match session_use(n) {
                Some(Use::Var(name)) => r
                    .sessions
                    .get(name)
                    .cloned()
                    .unwrap_or_else(|| panic!("{n}: no session {name}")),
                Some(Use::Raw(raw)) => raw.to_string(),
                None => panic!("{file}: redacted token without a session mapping"),
            };
            format!("Bearer {token}")
        } else {
            to_actual(v, &r.random)
        };
        builder = builder.header(k.as_str(), value);
    }
    let body: Vec<u8> = if let Some(info) = t.get("requestBodyBytes") {
        request_bytes(info)
    } else {
        match &t["requestBody"] {
            Value::Null => Vec::new(),
            Value::String(s) => s.as_bytes().to_vec(),
            other => to_actual(&other.to_string(), &r.random).into_bytes(),
        }
    };
    if !body.is_empty() || !t["requestBody"].is_null() {
        builder = builder.header("content-length", body.len());
    }
    let response = router
        .clone()
        .oneshot(builder.body(Body::from(body)).unwrap())
        .await
        .unwrap();
    let status = response.status().as_u16();
    let headers = response.headers().clone();
    let bytes = response.into_body().collect().await.unwrap().to_bytes();

    let mut problems = Vec::new();
    if status as u64 != t["status"].as_u64().unwrap() {
        problems.push(format!("status {status}, expected {}", t["status"]));
    }
    let expected_headers = t["responseHeaders"].as_object().unwrap();
    for name in [
        "content-type",
        "content-disposition",
        "x-content-type-options",
        "content-security-policy",
        "cache-control",
        "retry-after",
    ] {
        let exp = expected_headers.get(name).and_then(Value::as_str);
        let act = headers.get(name).and_then(|v| v.to_str().ok());
        if exp != act {
            problems.push(format!("header {name}: {act:?}, expected {exp:?}"));
        }
    }
    let actual_json: Option<Value> = serde_json::from_slice(&bytes).ok();
    if let Some(info) = t.get("responseBodyBytes") {
        if bytes.len() as u64 != info["length"].as_u64().unwrap()
            || Sha256::digest(&bytes).value() != info["sha256"].as_str().unwrap()
        {
            problems.push("binary body differs".to_string());
        }
    } else if t["responseBody"].is_null() {
        if !bytes.is_empty() {
            problems.push(format!(
                "unexpected body {}",
                String::from_utf8_lossy(&bytes)
            ));
        }
    } else {
        let expected = &t["responseBody"];
        match &actual_json {
            None => problems.push(format!(
                "body is not JSON: {}",
                String::from_utf8_lossy(&bytes)
            )),
            Some(actual) => {
                learn_random(expected, actual, &mut r.random);
                let actual: Value =
                    serde_json::from_str(&to_expected(&actual.to_string(), &r.random)).unwrap();
                let unordered = UNORDERED.iter().any(|(u, _)| *u == n);
                let diffs = json_diff(
                    &normalize_sets(expected),
                    &normalize_sets(&actual),
                    unordered,
                );
                if !diffs.is_empty() {
                    problems.push(format!(
                        "{} body difference(s): {:#?}",
                        diffs.len(),
                        &diffs[..diffs.len().min(12)]
                    ));
                }
            }
        }
    }
    if let (Some(name), Some(actual)) = (session_capture(n), &actual_json)
        && let Some(token) = first_token(actual)
    {
        r.sessions.insert(name, token);
    }
    r.compared += 1;
    if !problems.is_empty() {
        r.failures.push(format!("{file}: {}", problems.join("; ")));
    }
}

fn transcript_files() -> BTreeMap<usize, String> {
    std::fs::read_dir(fixtures_dir().join("http/storefront"))
        .unwrap()
        .map(|e| e.unwrap().file_name().into_string().unwrap())
        .map(|f| (f[..3].parse::<usize>().unwrap(), f))
        .collect()
}

fn at(g: usize) -> Instant {
    "2025-06-15T12:00:00Z".parse::<Instant>().unwrap() + chrono::Duration::seconds(g as i64)
}

#[tokio::test]
async fn storefront_transcripts_replay_against_the_rust_routes() {
    let files = transcript_files();
    let steps = timeline();
    assert_eq!(
        steps.iter().filter(|s| matches!(s, Step::S(_))).count(),
        199
    );
    assert_eq!(
        steps.iter().filter(|s| matches!(s, Step::B(_))).count(),
        177
    );
    assert_eq!(steps.len(), 387);
    let skipped: BTreeMap<usize, &str> = SKIPPED.into_iter().collect();
    let r = ManualClock::run(at(0), move |clock| async move {
        let rt = runtime(None).await;
        let mut staff = Staff::default();
        let mut state = Replay {
            sessions: BTreeMap::new(),
            random: Vec::new(),
            failures: Vec::new(),
            compared: 0,
        };
        for (g, step) in steps.iter().enumerate() {
            clock.set(at(g));
            match *step {
                Step::S(n) if skipped.contains_key(&n) => {}
                Step::S(n) => replay_one(&rt.router, n, &files[&n], &mut state).await,
                Step::B(n) => emulate_backoffice(&rt, &mut staff, n).await,
                Step::Sys => {}
            }
        }
        // 429s from a second server with tiny budgets (fresh runtime; the clock no longer moves).
        let tiny = RateLimit {
            per_client_max_requests: 1,
            global_max_requests: 100,
            window_seconds: 600,
            trust_proxy_headers: true,
        };
        clock.set(at(steps.len()));
        let second = runtime(Some(tiny)).await;
        for n in 200..=203 {
            replay_one(&second.router, n, &files[&n], &mut state).await;
        }
        state
    })
    .await;
    let passed = r.compared - r.failures.len();
    println!(
        "storefront transcripts: {passed}/{} compared exchanges match ({} skipped)",
        r.compared,
        SKIPPED.len()
    );
    for f in &r.failures {
        println!("FAIL {f}");
    }
    assert!(
        r.failures.is_empty(),
        "{} of {} transcripts differ",
        r.failures.len(),
        r.compared
    );
}
