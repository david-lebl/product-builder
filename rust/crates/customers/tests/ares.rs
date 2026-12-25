//! Port of `AresCompanyRegistrySpec` (fake transports only — like Scala, nothing hits the real ARES).

use std::collections::HashMap;
use std::sync::Arc;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::time::Duration;

use async_trait::async_trait;
use mp_customers::ares::{AresCompanyRegistry, AresHttp, AresResponse, mapping};
use mp_customers::company_registry::{self, lookup_query};
use mp_customers::*;
use mp_shared::{ManualClock, NonEmptyString};
use pretty_assertions::assert_eq;

// Trimmed real ARES answer (GET /ekonomicke-subjekty/27074358), unknown fields kept on purpose.
const ASSECO_JSON: &str = r#"{"ico":"27074358","obchodniJmeno":"Asseco Central Europe, a.s.","sidlo":{"kodStatu":"CZ","nazevStatu":"Česká republika",
"kodKraje":19,"nazevKraje":"Hlavní město Praha","nazevObce":"Praha","nazevMestskehoObvodu":"Praha 4",
"nazevMestskeCastiObvodu":"Praha 4","nazevUlice":"Budějovická","cisloDomovni":778,"nazevCastiObce":"Michle",
"cisloOrientacni":3,"cisloOrientacniPismeno":"a","psc":14000,"textovaAdresa":"Budějovická 778/3a, Michle, 14000 Praha 4",
"standardizaceAdresy":true,"typCisloDomovni":1},"pravniForma":"121","financniUrad":"004","datumVzniku":"2003-08-06",
"dic":"CZ27074358","icoId":"27074358","czNace":["62"],"seznamRegistraci":{"stavZdrojeDph":"AKTIVNI"}}"#;

// A village seat without streets, a dissolved company and no VAT registration.
const VILLAGE_JSON: &str = r#"{"ico":"11009900","obchodniJmeno":"Statek   Dolní Lhota s.r.o.","datumZaniku":"2024-01-31",
"sidlo":{"kodStatu":"CZ","nazevObce":"Dolní Lhota","nazevCastiObce":"Horní Lhota","cisloDomovni":12,"psc":7901}}"#;

struct FakeHttp(HashMap<&'static str, AresResponse>);

#[async_trait]
impl AresHttp for FakeHttp {
    async fn get(&self, url: &str) -> Result<AresResponse, String> {
        Ok(self
            .0
            .iter()
            .find(|(suffix, _)| url.ends_with(*suffix))
            .map(|(_, r)| r.clone())
            .unwrap_or(AresResponse {
                status: 404,
                body: "{}".to_string(),
            }))
    }
}

struct FailingHttp;

#[async_trait]
impl AresHttp for FailingHttp {
    async fn get(&self, _url: &str) -> Result<AresResponse, String> {
        Err("connection refused".to_string())
    }
}

struct SlowHttp;

#[async_trait]
impl AresHttp for SlowHttp {
    async fn get(&self, _url: &str) -> Result<AresResponse, String> {
        tokio::time::sleep(Duration::from_secs(5)).await;
        Ok(AresResponse {
            status: 200,
            body: ASSECO_JSON.to_string(),
        })
    }
}

fn registry() -> AresCompanyRegistry {
    AresCompanyRegistry::with_http(Arc::new(FakeHttp(HashMap::from([
        (
            "/ekonomicke-subjekty/27074358",
            AresResponse {
                status: 200,
                body: ASSECO_JSON.to_string(),
            },
        ),
        (
            "/ekonomicke-subjekty/12345601",
            AresResponse {
                status: 500,
                body: "oops".to_string(),
            },
        ),
        (
            "/ekonomicke-subjekty/25596641",
            AresResponse {
                status: 400,
                body: "{}".to_string(),
            },
        ),
    ]))))
}

fn unavailable(r: &Result<RegisteredCompany, CompanyLookupError>) -> bool {
    matches!(r, Err(CompanyLookupError::RegistryUnavailable { .. }))
}

fn invalid(r: &Result<RegisteredCompany, CompanyLookupError>) -> bool {
    matches!(r, Err(CompanyLookupError::InvalidIdentifier { .. }))
}

#[test]
fn mapping_prague_company_with_house_orientation_numbers_and_vat_id() {
    let company = mapping::decode(ASSECO_JSON).unwrap();
    assert_eq!(company.registration_number.value(), "27074358");
    assert_eq!(company.legal_name.value(), "Asseco Central Europe, a.s.");
    assert_eq!(
        company.vat_id.as_ref().map(|v| v.value()),
        Some("CZ27074358")
    );
    assert!(company.active);
    let addr = company.address.unwrap();
    assert_eq!(addr.street.value(), "Budějovická 778/3a");
    assert_eq!(addr.city.value(), "Praha 4");
    assert_eq!(addr.postal_code.value(), "14000");
    assert_eq!(addr.country_code.value(), "CZ");
}

#[test]
fn mapping_village_seat_pads_postal_code_and_flags_dissolution() {
    let company = mapping::decode(VILLAGE_JSON).unwrap();
    assert_eq!(company.legal_name.value(), "Statek Dolní Lhota s.r.o.");
    assert!(company.vat_id.is_none());
    assert!(!company.active);
    let addr = company.address.unwrap();
    assert_eq!(addr.street.value(), "Horní Lhota 12");
    assert_eq!(addr.city.value(), "Dolní Lhota");
    assert_eq!(addr.postal_code.value(), "07901");
}

#[test]
fn mapping_rejects_malformed_answers_and_drops_incomplete_seats() {
    assert!(mapping::decode("not json").is_err());
    assert!(mapping::decode(r#"{"ico":"1"}"#).is_err());
    assert!(mapping::decode(r#"{"ico":" ","obchodniJmeno":"X"}"#).is_err());
    let no_psc = mapping::decode(
        r#"{"ico":"1","obchodniJmeno":"X","sidlo":{"nazevObce":"Brno","nazevUlice":"A","kodStatu":"sk"}}"#,
    )
    .unwrap();
    assert_eq!(no_psc.address, None);
    let foreign = mapping::decode(
        r#"{"ico":"1","obchodniJmeno":"X","datumZaniku":" ","sidlo":{"nazevObce":"Brno","psc":60200,"kodStatu":"sk"}}"#,
    )
    .unwrap();
    assert!(foreign.active);
    let a = foreign.address.unwrap();
    assert_eq!(
        (a.street.value(), a.city.value(), a.country_code.value()),
        ("Brno", "Brno", "SK")
    );
}

#[tokio::test]
async fn registry_finds_a_company_by_ico_and_by_legal_entity_dic() {
    let registry = registry();
    let by_ico = lookup_query(&registry, " 270 74 358 ").await;
    let by_dic = lookup_query(&registry, "cz27074358").await;
    assert_eq!(
        by_ico.as_ref().map(|c| c.legal_name.value().to_string()),
        Ok("Asseco Central Europe, a.s.".to_string())
    );
    assert_eq!(by_dic, by_ico);
}

#[tokio::test]
async fn registry_reports_not_found_invalid_input_natural_person_dics_and_outages() {
    let registry = registry();
    let missing = lookup_query(&registry, "87654326").await;
    let bad_sum = lookup_query(&registry, "27074359").await;
    let too_short = lookup_query(&registry, "1234").await;
    let person = lookup_query(&registry, "CZ8001011234").await;
    let outage = lookup_query(&registry, "12345601").await;
    let rejected = lookup_query(&registry, "25596641").await;
    let down = lookup_query(
        &AresCompanyRegistry::with_http(Arc::new(FailingHttp)),
        "27074358",
    )
    .await;
    assert_eq!(
        missing,
        Err(CompanyLookupError::NotFound {
            registration_number: "87654326".to_string()
        })
    );
    assert!(invalid(&bad_sum));
    assert!(invalid(&too_short));
    assert_eq!(
        person,
        Err(CompanyLookupError::NotResolvable {
            input: "CZ8001011234".to_string()
        })
    );
    assert!(unavailable(&outage));
    assert_eq!(
        outage.unwrap_err().message(),
        "The company registry is unavailable: ARES answered HTTP 500"
    );
    assert_eq!(
        rejected,
        Err(CompanyLookupError::InvalidIdentifier {
            input: "25596641".to_string(),
            reason: "rejected by ARES".to_string()
        })
    );
    assert_eq!(
        down,
        Err(CompanyLookupError::RegistryUnavailable {
            detail: "connection refused".to_string()
        })
    );
    assert_eq!(
        lookup_query(&registry, "27074359")
            .await
            .unwrap_err()
            .message(),
        "'27074359' is not a valid IČO or DIČ: IČO '27074359' has an invalid check digit"
    );
}

#[tokio::test]
async fn registry_times_out() {
    let slow = AresCompanyRegistry::new(
        Arc::new(SlowHttp),
        "https://example.invalid/rest/",
        Duration::from_millis(20),
    );
    assert_eq!(
        lookup_query(&slow, "27074358").await,
        Err(CompanyLookupError::RegistryUnavailable {
            detail: "ARES did not answer in time".to_string()
        })
    );
}

struct Counting {
    calls: AtomicUsize,
    answer: Result<RegisteredCompany, CompanyLookupError>,
}

#[async_trait]
impl CompanyRegistry for Counting {
    async fn lookup(&self, _ico: &Ico) -> Result<RegisteredCompany, CompanyLookupError> {
        self.calls.fetch_add(1, Ordering::SeqCst);
        self.answer.clone()
    }
}

#[tokio::test]
async fn cached_answers_repeat_lookups_without_calling_the_registry_again() {
    let counting = Arc::new(Counting {
        calls: AtomicUsize::new(0),
        answer: Err(CompanyLookupError::NotFound {
            registration_number: "87654326".to_string(),
        }),
    });
    let cached = company_registry::cached(
        counting.clone(),
        company_registry::default_cache_ttl(),
        company_registry::DEFAULT_CACHE_MAX_ENTRIES,
    );
    let _ = lookup_query(cached.as_ref(), "87654326").await;
    let _ = lookup_query(cached.as_ref(), "87654326").await;
    assert_eq!(counting.calls.load(Ordering::SeqCst), 1);
}

#[tokio::test]
async fn cache_never_stores_outages_expires_after_ttl_and_evicts_the_oldest() {
    let t0 = "2025-06-15T12:00:00Z".parse().unwrap();
    ManualClock::run(t0, |clock| async move {
        let outage = Arc::new(Counting {
            calls: AtomicUsize::new(0),
            answer: Err(CompanyLookupError::RegistryUnavailable {
                detail: "down".to_string(),
            }),
        });
        let cached = company_registry::cached(outage.clone(), chrono::Duration::hours(1), 2);
        let _ = lookup_query(cached.as_ref(), "87654326").await;
        let _ = lookup_query(cached.as_ref(), "87654326").await;
        assert_eq!(outage.calls.load(Ordering::SeqCst), 2);

        let found = Arc::new(Counting {
            calls: AtomicUsize::new(0),
            answer: Ok(mapping::decode(VILLAGE_JSON).unwrap()),
        });
        let cached = company_registry::cached(found.clone(), chrono::Duration::hours(1), 2);
        let calls = || found.calls.load(Ordering::SeqCst);
        let _ = lookup_query(cached.as_ref(), "27074358").await; // 1 (cached at t0)
        clock.advance(chrono::Duration::minutes(10));
        let _ = lookup_query(cached.as_ref(), "25596641").await; // 2
        let _ = lookup_query(cached.as_ref(), "27074358").await; // hit
        assert_eq!(calls(), 2);
        clock.advance(chrono::Duration::minutes(10));
        let _ = lookup_query(cached.as_ref(), "87654326").await; // 3, evicts the oldest (27074358)
        let _ = lookup_query(cached.as_ref(), "25596641").await; // hit
        assert_eq!(calls(), 3);
        let _ = lookup_query(cached.as_ref(), "27074358").await; // 4 (evicted)
        assert_eq!(calls(), 4);
        clock.advance(chrono::Duration::hours(2));
        let _ = lookup_query(cached.as_ref(), "25596641").await; // 5 (expired / evicted)
        assert_eq!(calls(), 5);
    })
    .await
}

#[tokio::test]
async fn or_else_asks_the_secondary_registry_only_for_companies_the_primary_does_not_know() {
    let sample = company_registry::in_memory(vec![mapping::decode(VILLAGE_JSON).unwrap()]);
    let registry = company_registry::or_else(
        sample,
        Arc::new(AresCompanyRegistry::with_http(Arc::new(FailingHttp))),
    );
    let found = lookup_query(registry.as_ref(), "11009900").await;
    let outage = lookup_query(registry.as_ref(), "87654326").await;
    assert!(found.is_ok());
    assert!(unavailable(&outage));
}

#[test]
fn ico_and_czech_business_ids_validate_check_digit_and_dic_format() {
    assert!(Ico::new("27074358").is_ok());
    assert!(Ico::new("25596641").is_ok());
    assert!(Ico::new("27074359").is_err());
    assert!(Ico::new("2707435").is_err());
    assert_eq!(
        Ico::new("2707435"),
        Err("IČO must have exactly 8 digits, got '2707435'".to_string())
    );
    assert_eq!(
        CzechBusinessIds::validate_dic("cz 27074358"),
        Ok("CZ27074358".to_string())
    );
    assert!(CzechBusinessIds::validate_dic("SK2020123456").is_err());
    assert_eq!(
        CzechBusinessIds::validate_dic("DE1"),
        Err("DIČ must be 'CZ' followed by 8–10 digits, got 'DE1'".to_string())
    );
    assert_eq!(
        CzechBusinessIds::ico_of_dic("CZ27074358").map(|i| i.value().to_string()),
        Some("27074358".to_string())
    );
    assert!(CzechBusinessIds::ico_of_dic("CZ8001011234").is_none());
    assert!(CzechBusinessIds::is_czech(" cz "));
    let foreign = CzechBusinessIds::normalize_profile(
        &CompanyProfile {
            legal_name: NonEmptyString::unchecked("X"),
            registration_number: NonEmptyString::unchecked("hrb 12"),
            vat_id: Some(NonEmptyString::unchecked("de 1")),
            contact_person: NonEmptyString::unchecked("Y"),
        },
        "DE",
    )
    .unwrap();
    assert_eq!(foreign.registration_number.value(), "HRB12");
    assert_eq!(foreign.vat_id.unwrap().value(), "DE1");
}
