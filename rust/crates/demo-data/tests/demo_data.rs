//! Every demo data file decodes, re-encodes to the same JSON (no field lost), and seeds the in-memory services.

use std::collections::BTreeMap;
use std::sync::Arc;

use async_trait::async_trait;
use mp_demo_data::*;
use mp_identity::{
    CustomerAccountLookupPort, LoginIdentifier, OtpChallengeId, OtpCode, OtpDeliveryPort,
    Principal, ResolvedAccount,
};
use mp_shared::{BlobStorage, EventBus, InMemoryBlobStorage, Language, Sha256, blob::collect};
use pretty_assertions::assert_eq;
use serde::Serialize;
use serde::de::DeserializeOwned;

fn data(file: &str) -> serde_json::Value {
    let path = format!("{}/data/{file}", env!("CARGO_MANIFEST_DIR"));
    serde_json::from_str(&std::fs::read_to_string(&path).unwrap()).unwrap()
}

/// Arrays compared in order, except where Scala writes a `Set` (hash order): `unordered`.
fn assert_same<T: Serialize + DeserializeOwned>(file: &str, value: &T) {
    assert_same_with(file, value, false)
}

fn assert_same_with<T: Serialize + DeserializeOwned>(file: &str, value: &T, unordered: bool) {
    let expected = data(file);
    let actual = serde_json::to_value(value).unwrap();
    let diffs = mp_shared::testing::json_diff(&expected, &actual, unordered);
    assert!(
        diffs.is_empty(),
        "{file} differs after re-encoding: {diffs:#?}"
    );
}

#[test]
fn every_file_decodes_and_reencodes_identically() {
    assert_same("customers.json", &sample_customers::all());
    assert_same("customer-views.json", &sample_customers::all_views());
    assert_same(
        "company-registry.json",
        &sample_company_registry::companies(),
    );
    assert_same(
        "company-registry-prospects.json",
        &sample_company_registry::prospects(),
    );
    assert_same(
        "demo-credentials.json",
        &sample_identity::demo_credentials(),
    );
    assert_same_with("employees.json", &sample_manufacturing::employees(), true);
    assert_same("machines.json", &sample_manufacturing::machines());
    assert_same(
        "pickup-locations.json",
        &sample_delivery_catalog::pickup_locations(),
    );
    assert_same(
        "couriers-by-currency.json",
        &sample_delivery_catalog::courier_options_by_currency(),
    );
    assert_same(
        "bank-accounts.json",
        &sample_delivery_catalog::bank_accounts(),
    );
    assert_same("orders.json", &sample_seed_orders::initial_orders());
    assert_same("artwork-submissions.json", &sample_artworks::submissions());
    // WorkingHours: set order differs (Scala hash set), compare as sets.
    let wh = serde_json::to_value(sample_manufacturing::working_hours()).unwrap();
    let mut days: Vec<String> = serde_json::from_value(wh["workingDays"].clone()).unwrap();
    days.sort();
    assert_eq!(
        days,
        vec!["FRIDAY", "MONDAY", "THURSDAY", "TUESDAY", "WEDNESDAY"]
    );
    assert_eq!(wh["openTime"], "08:00");
    assert_eq!(wh["closeTime"], "17:00");
}

#[test]
fn counts_and_ids_match_the_scala_objects() {
    assert_eq!(sample_customers::all().len(), 10);
    let views = sample_customers::all_views();
    let to_views: Vec<_> = sample_customers::all()
        .iter()
        .map(|c| c.to_view())
        .collect();
    assert_eq!(to_views, views);
    for id in [
        sample_customers::print_shop_pro_id(),
        sample_customers::graphic_design_co_id(),
        sample_customers::mega_corp_id(),
        sample_customers::local_print_id(),
        sample_customers::event_agency_id(),
        sample_customers::ad_studio_id(),
        sample_customers::startup_hub_id(),
        sample_customers::packaging_ltd_id(),
        sample_customers::suspended_co_id(),
        sample_customers::pending_co_id(),
    ] {
        assert!(views.iter().any(|v| v.id == id), "{id} missing");
    }

    // companies = every B2B customer's company ++ prospects
    let prospects = sample_company_registry::prospects();
    assert_eq!(prospects.len(), 4);
    let companies = sample_company_registry::companies();
    let b2b = views.iter().filter(|v| v.company.is_some()).count();
    assert_eq!(companies.len(), b2b + prospects.len());
    assert_eq!(companies[b2b..].to_vec(), prospects);

    assert_eq!(sample_identity::demo_credentials().len(), 7);
    assert_eq!(sample_identity::demo_customer_logins().len(), 4);
    assert_eq!(sample_identity::demo_staff().len(), 3);
    assert_eq!(
        sample_identity::admin_employee_principal().email.value(),
        "admin@printshop.cz"
    );
    assert_eq!(
        sample_identity::prepress_employee_principal()
            .display_name
            .value(),
        "Prepress Specialist"
    );
    assert_eq!(
        sample_identity::manager_employee_principal()
            .display_name
            .value(),
        "Operations Manager"
    );

    assert_eq!(sample_manufacturing::employees().len(), 6);
    assert_eq!(sample_manufacturing::machines().len(), 11);
    let pickups = sample_delivery_catalog::pickup_locations();
    assert_eq!(
        pickups.iter().map(|p| p.id.clone()).collect::<Vec<_>>(),
        vec![
            sample_delivery_catalog::shop_prague_id(),
            sample_delivery_catalog::shop_brno_id(),
            sample_delivery_catalog::shop_ostrava_id()
        ]
    );
    let couriers = sample_delivery_catalog::courier_options_by_currency();
    for list in couriers.values() {
        for c in list {
            assert!(
                [
                    sample_delivery_catalog::courier_standard_id(),
                    sample_delivery_catalog::courier_express_id(),
                    sample_delivery_catalog::courier_economy_id()
                ]
                .contains(&c.id)
            );
        }
    }
    assert_eq!(sample_delivery_catalog::bank_accounts().len(), 2);

    let orders = sample_seed_orders::initial_orders();
    assert_eq!(orders.len(), 4);
    assert_eq!(
        orders[0].to_view().access_key,
        Some(sample_seed_orders::guest_access_key())
    );
    assert_eq!(sample_artworks::submissions().len(), 4);
}

#[test]
fn artwork_files_match_their_manifest() {
    let manifest = sample_artworks::file_manifest();
    let files = sample_artworks::files();
    assert_eq!(files.len(), 8);
    for (entry, (key, ct, bytes)) in manifest.iter().zip(files.iter()) {
        assert_eq!(key.value(), entry.key);
        assert_eq!(ct.value(), entry.content_type);
        assert_eq!(bytes.len() as u64, entry.size);
        assert_eq!(Sha256::hex(bytes), entry.sha256);
    }
    // Every revision of every submission references a seeded file.
    let keys: Vec<String> = manifest.iter().map(|m| m.key.clone()).collect();
    let json = serde_json::to_value(sample_artworks::submissions()).unwrap();
    let mut referenced = Vec::new();
    collect_keys(&json, &mut referenced);
    assert!(!referenced.is_empty());
    for k in referenced {
        assert!(keys.contains(&k), "{k} not seeded");
    }
}

fn collect_keys(v: &serde_json::Value, out: &mut Vec<String>) {
    match v {
        serde_json::Value::Object(m) => {
            for (k, v) in m {
                if k == "key" {
                    if let Some(s) = v.as_str() {
                        out.push(s.to_string());
                    }
                } else {
                    collect_keys(v, out);
                }
            }
        }
        serde_json::Value::Array(a) => a.iter().for_each(|v| collect_keys(v, out)),
        _ => {}
    }
}

#[tokio::test]
async fn seed_files_puts_every_file_idempotently() {
    let blobs = InMemoryBlobStorage::new();
    sample_artworks::seed_files(&blobs).await.unwrap();
    sample_artworks::seed_files(&blobs).await.unwrap();
    for (key, ct, bytes) in sample_artworks::files() {
        let content = blobs.open(&key).await.unwrap().expect("stored");
        assert_eq!(content.info.content_type, ct);
        let got: Vec<u8> = collect(content.body).await.unwrap().to_vec();
        assert_eq!(got.as_slice(), bytes);
    }
}

struct NoLookup;

#[async_trait]
impl CustomerAccountLookupPort for NoLookup {
    async fn resolve_customer(&self, _: &LoginIdentifier) -> Option<ResolvedAccount> {
        None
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

#[tokio::test]
async fn seeds_the_memory_services() {
    let bus = EventBus::new();

    let customers = mp_customers::memory::service(bus.clone(), sample_customers::all());
    let listed = customers
        .list_customers(&mp_customers::CustomerFilter::default())
        .await;
    assert_eq!(listed.len(), 10);

    let identity = mp_identity::memory::service(Arc::new(NoLookup), Arc::new(NoOtp), bus.clone());
    assert_eq!(
        sample_identity::register_demo_credentials(&*identity).await,
        7
    );
    assert_eq!(
        sample_identity::register_demo_credentials(&*identity).await,
        0
    );
    let admin = sample_identity::admin_employee_principal();
    identity
        .login_with_password(&admin.email, &sample_identity::demo_employee_password())
        .await
        .expect("staff login");
    let (_, _, email) = sample_identity::demo_customer_logins().remove(0);
    identity
        .login_with_password(&email, &sample_identity::demo_customer_password())
        .await
        .expect("customer login");

    let manufacturing = mp_manufacturing::memory::service(
        bus.clone(),
        sample_manufacturing::employees(),
        sample_manufacturing::machines(),
        Vec::new(),
    );
    let capacity = manufacturing.current_capacity().await;
    assert!(!capacity.by_station.is_empty());

    let ordering = mp_ordering::memory::services(
        bus.clone(),
        sample_seed_orders::initial_orders(),
        sample_delivery_catalog::pickup_locations(),
        sample_delivery_catalog::courier_options_by_currency(),
        sample_delivery_catalog::bank_accounts(),
    );
    assert_eq!(
        ordering
            .orders
            .list_orders(&mp_ordering::OrderFilter::default())
            .await
            .len(),
        4
    );
    let guest = ordering
        .orders
        .get_order_by_access_key(&sample_seed_orders::guest_access_key())
        .await
        .expect("guest order");
    assert!(guest.order_number.value().ends_with("0901"));
    assert_eq!(
        ordering
            .checkout_options
            .list_all_pickup_locations()
            .await
            .len(),
        3
    );
    let couriers: usize = sample_delivery_catalog::courier_options_by_currency()
        .values()
        .map(Vec::len)
        .sum();
    assert_eq!(
        ordering
            .checkout_options
            .list_all_courier_options()
            .await
            .len(),
        couriers
    );
    assert_eq!(
        ordering.checkout_options.list_bank_accounts().await,
        sample_delivery_catalog::bank_accounts()
            .into_iter()
            .collect::<BTreeMap<_, _>>()
    );

    let blobs: Arc<dyn BlobStorage> = Arc::new(InMemoryBlobStorage::new());
    sample_artworks::seed_files(&*blobs).await.unwrap();
    let artwork = mp_artwork::memory::service(
        bus,
        blobs.clone(),
        mp_artwork::ArtworkStoragePolicy::default(),
        sample_artworks::submissions(),
    );
    for s in sample_artworks::submissions() {
        let view = artwork.get_by_id(&s.id).await.expect("seeded artwork");
        assert_eq!(view.id, s.id);
    }
    let registry = sample_company_registry::registry();
    let first = &sample_company_registry::prospects()[0];
    let found = registry
        .lookup(&mp_customers::Ico::new(first.registration_number.value()).unwrap())
        .await
        .unwrap();
    assert_eq!(&found, first);
}
