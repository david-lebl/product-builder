//! Scala `CustomerSearch`: the reference semantics of [`CustomerFilter`]. In-memory adapters apply it directly;
//! the Postgres adapter translates it to SQL and must agree with it (checked by the repository contract tests).

use std::cmp::Reverse;

use crate::company_registry::java_trim;
use crate::core::Customer;
use crate::model::{ContactPerson, CustomerFilter};

/// The free-text needle: trimmed, lower-cased, `None` when blank.
pub(crate) fn needle(filter: &CustomerFilter) -> Option<String> {
    filter
        .query
        .as_deref()
        .map(|q| java_trim(q).to_lowercase())
        .filter(|q| !q.is_empty())
}

/// Free text matches (case-insensitive substring) the id, primary & additional contacts' name and e-mail, company
/// name, IČO, DIČ and tags.
pub(crate) fn matches(filter: &CustomerFilter, c: &Customer) -> bool {
    let q = needle(filter);
    filter.status.is_none_or(|s| s == c.status)
        && filter.segment.is_none_or(|s| s == c.segment)
        && filter.tier.is_none_or(|t| t == c.tier)
        && q.is_none_or(|q| {
            let has = |s: &str| s.to_lowercase().contains(&q);
            let contact = |p: &ContactPerson| {
                has(p.email.value()) || has(&format!("{} {}", p.first_name, p.last_name))
            };
            has(c.id.value())
                || contact(&c.contact)
                || c.additional_contacts.iter().any(contact)
                || c.company.as_ref().is_some_and(|co| {
                    has(co.legal_name.value())
                        || has(co.registration_number.value())
                        || co.vat_id.as_ref().is_some_and(|v| has(v.value()))
                })
                || c.tags.iter().any(|t| has(t))
        })
}

/// In-memory reference implementation of `CustomerRepository::search`: matches, newest first (ties: id descending).
pub(crate) fn apply<'a>(
    filter: &CustomerFilter,
    customers: impl IntoIterator<Item = &'a Customer>,
) -> Vec<Customer> {
    let mut found: Vec<Customer> = customers
        .into_iter()
        .filter(|c| matches(filter, c))
        .cloned()
        .collect();
    found.sort_by_key(|c| Reverse((c.created_at, c.id.value().to_string())));
    found
}
