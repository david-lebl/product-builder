//! Port of `CustomerRepositoryContractSpec`: the same scenarios against the in-memory and the PostgreSQL
//! repository. In-crate because the repository port is `pub(crate)`. The sample customers are the demo data
//! exported from Scala (`SampleCustomers.all` → `crates/demo-data/data/customers.json`).

use std::sync::Arc;

use indexmap::IndexSet;
use mp_shared::{CustomerTier, EmailAddress, NonEmptyString};
use pretty_assertions::assert_eq;

use crate::core::{Customer, CustomerRepository, search};
use crate::model::*;
use crate::{db, memory};

fn sample_customers() -> Vec<Customer> {
    let path = concat!(
        env!("CARGO_MANIFEST_DIR"),
        "/../demo-data/data/customers.json"
    );
    let raw = std::fs::read_to_string(path).expect("demo customers.json");
    serde_json::from_str(&raw).expect("demo customers decode")
}

fn ids(cs: &[Customer]) -> Vec<String> {
    cs.iter().map(|c| c.id.value().to_string()).collect()
}

fn b2b_with_vat(samples: &[Customer]) -> Customer {
    samples
        .iter()
        .find(|c| c.company.as_ref().is_some_and(|co| co.vat_id.is_some()))
        .cloned()
        .expect("a B2B sample with a VAT id")
}

async fn in_memory() -> Arc<dyn CustomerRepository> {
    Arc::new(memory::repository(Vec::new()))
}

async fn postgres() -> Arc<dyn CustomerRepository> {
    let database = mp_platform_db::testing::fresh_database([db::migrations()]).await;
    Arc::new(db::repository(database))
}

async fn all_sample_customers_round_trip_and_list_newest_first(repo: Arc<dyn CustomerRepository>) {
    let samples = sample_customers();
    for c in &samples {
        repo.save(c).await;
    }
    let all = repo.search(&CustomerFilter::default()).await;
    let mut by_id = Vec::new();
    for c in &samples {
        by_id.push(repo.find_by_id(&c.id).await);
    }
    assert_eq!(all, search::apply(&CustomerFilter::default(), &samples));
    let created: Vec<_> = all.iter().map(|c| c.created_at).collect();
    let mut sorted = created.clone();
    sorted.sort();
    sorted.reverse();
    assert_eq!(created, sorted);
    assert_eq!(by_id, samples.into_iter().map(Some).collect::<Vec<_>>());
}

async fn search_agrees_with_the_reference_filter_semantics(repo: Arc<dyn CustomerRepository>) {
    let samples = sample_customers();
    let b2b = b2b_with_vat(&samples);
    let co = b2b.company.clone().unwrap();
    let extra = ContactPerson::new(
        NonEmptyString::unchecked("Zdeňka"),
        NonEmptyString::unchecked("Šťastná"),
        EmailAddress::unchecked("zdenka@tiskarna.cz"),
    );
    let mut tagged = b2b.clone();
    tagged.tags = IndexSet::from(["Velkoodběratel".to_string(), "vip".to_string()]);
    tagged.additional_contacts = vec![extra];
    let customers: Vec<Customer> = samples
        .into_iter()
        .map(|c| if c.id == b2b.id { tagged.clone() } else { c })
        .collect();
    let q = |s: String| CustomerFilter {
        query: Some(s),
        ..CustomerFilter::default()
    };
    let id = b2b.id.value();
    let filters = vec![
        CustomerFilter::default(),
        CustomerFilter {
            status: Some(CustomerStatus::Active),
            ..CustomerFilter::default()
        },
        CustomerFilter {
            status: Some(CustomerStatus::PendingApproval),
            ..CustomerFilter::default()
        },
        CustomerFilter {
            segment: Some(b2b.segment),
            ..CustomerFilter::default()
        },
        CustomerFilter {
            tier: Some(b2b.tier),
            ..CustomerFilter::default()
        },
        q(id[id.len() - 3..].to_uppercase()),
        q(format!(" {} ", b2b.contact.email.value().to_uppercase())),
        q(format!("{} {}", b2b.contact.first_name, b2b.contact.last_name).to_lowercase()),
        q("ZDEŇKA ŠŤ".to_string()),
        q("zdenka@tiskarna".to_string()),
        q(co.legal_name
            .value()
            .chars()
            .skip(1)
            .collect::<String>()
            .to_uppercase()),
        q(co.registration_number.value().to_string()),
        CustomerFilter {
            query: co.vat_id.as_ref().map(|v| v.value().to_lowercase()),
            ..CustomerFilter::default()
        },
        q("odběr".to_string()),
        q("%".to_string()),
        CustomerFilter {
            segment: Some(b2b.segment),
            tier: Some(b2b.tier),
            status: Some(b2b.status),
            query: Some("vip".to_string()),
        },
    ];
    for c in &customers {
        repo.save(c).await;
    }
    let mut results = Vec::new();
    for f in &filters {
        results.push(repo.search(f).await);
    }
    let actual: Vec<Vec<String>> = results.iter().map(|r| ids(r)).collect();
    let expected: Vec<Vec<String>> = filters
        .iter()
        .map(|f| ids(&search::apply(f, &customers)))
        .collect();
    assert_eq!(actual, expected);
    for i in [6, 7, 8, 9, 10, 11, 12, 13, 15] {
        assert!(
            results[i].iter().any(|c| c.id == b2b.id),
            "filter #{i} {:?} should find {}",
            filters[i],
            b2b.id
        );
    }
    assert!(results[14].is_empty());
}

async fn lookup_by_email_whitespace_insensitive_ico_and_case_insensitive_dic(
    repo: Arc<dyn CustomerRepository>,
) {
    let samples = sample_customers();
    let b2b = b2b_with_vat(&samples);
    let co = b2b.company.clone().unwrap();
    for c in &samples {
        repo.save(c).await;
    }
    let spaced: String = co
        .registration_number
        .value()
        .chars()
        .flat_map(|ch| [ch, ' '])
        .collect();
    let email = repo.find_by_email(&b2b.contact.email).await;
    let reg_no = repo
        .find_by_registration_number(&NonEmptyString::unchecked(format!(" {spaced}")))
        .await;
    let vat = repo
        .find_by_vat_id(&NonEmptyString::unchecked(
            co.vat_id.as_ref().unwrap().value().to_lowercase(),
        ))
        .await;
    let none = repo
        .find_by_email(&EmailAddress::unchecked("missing@nowhere.cz"))
        .await;
    assert_eq!(email.map(|c| c.id), Some(b2b.id.clone()));
    assert_eq!(reg_no.map(|c| c.id), Some(b2b.id.clone()));
    assert_eq!(vat.map(|c| c.id), Some(b2b.id.clone()));
    assert!(none.is_none());
}

async fn save_overwrites_an_existing_customer(repo: Arc<dyn CustomerRepository>) {
    let c = sample_customers().remove(0);
    repo.save(&c).await;
    let mut changed = c.clone();
    changed.tier = CustomerTier::Platinum;
    changed.tags = IndexSet::from(["vip".to_string()]);
    repo.save(&changed).await;
    let back = repo.find_by_id(&c.id).await;
    let all = repo.search(&CustomerFilter::default()).await;
    assert_eq!(back.as_ref().map(|b| b.tier), Some(CustomerTier::Platinum));
    assert_eq!(
        back.map(|b| b.tags),
        Some(IndexSet::from(["vip".to_string()]))
    );
    assert_eq!(all.len(), 1);
}

async fn service_mutations_persist_children_and_append_only_audit(
    repo: Arc<dyn CustomerRepository>,
) {
    // Not in the Scala spec: the audit log / notes written through repeated saves come back identical.
    let mut c = sample_customers().remove(0);
    repo.save(&c).await;
    let t = c.created_at + chrono::Duration::hours(1);
    c = c.add_note(NonEmptyString::unchecked("Called back"), None, None, t);
    c = c.with_tier(CustomerTier::Silver, CustomerActor::System {}, t);
    repo.save(&c).await;
    c = c
        .suspend(
            NonEmptyString::unchecked("Overdue"),
            Some(mp_shared::EmployeeId::unchecked("emp-1")),
            Some(NonEmptyString::unchecked("Ops")),
            t,
        )
        .unwrap_or_else(|_| c.clone());
    repo.save(&c).await;
    assert_eq!(repo.find_by_id(&c.id).await, Some(c));
}

async fn a_zero_credit_limit_keeps_its_scale(repo: Arc<dyn CustomerRepository>) {
    // Not in the Scala spec: `NUMERIC` round trips keep the scale of zero (`mp_platform_db::Numeric`), so the wire
    // JSON after a database round trip is the one of the in-memory adapter (`"0.00"`, not `"0"`).
    let mut c = b2b_with_vat(&sample_customers());
    c.payment_terms = PaymentTerms::NetInvoice {
        due_days: 14,
        credit_limit: mp_shared::Price::new(
            mp_shared::Money::new(rust_decimal::Decimal::new(0, 2)),
            mp_shared::Currency::CZK,
        ),
    };
    repo.save(&c).await;
    let found = repo.find_by_id(&c.id).await.expect("saved customer");
    let json = serde_json::to_value(&found).unwrap();
    assert_eq!(
        json["paymentTerms"]["NetInvoice"]["creditLimit"]["amount"],
        serde_json::json!("0.00")
    );
    assert_eq!(found, c);
}

macro_rules! contract {
    ($($name:ident),* $(,)?) => {
        mod in_memory_repository {
            $(#[tokio::test] async fn $name() { super::$name(super::in_memory().await).await })*
        }
        mod postgres_repository {
            $(#[tokio::test] async fn $name() { super::$name(super::postgres().await).await })*
        }
    };
}

contract!(
    all_sample_customers_round_trip_and_list_newest_first,
    search_agrees_with_the_reference_filter_semantics,
    lookup_by_email_whitespace_insensitive_ico_and_case_insensitive_dic,
    save_overwrites_an_existing_customer,
    service_mutations_persist_children_and_append_only_audit,
    a_zero_credit_limit_keeps_its_scale,
);
