//! The reference semantics of [`OrderFilter`] (Scala `core.OrderSearch`). In-memory adapters apply it directly; the
//! Postgres adapter translates it to SQL and must agree with it (checked by the repository contract tests).

use crate::core::order::Order;
use crate::order::OrderFilter;

/// The free-text needle: trimmed, lower-cased, `None` when blank.
pub(crate) fn needle(filter: &OrderFilter) -> Option<String> {
    filter
        .query
        .as_deref()
        .map(|q| q.trim().to_lowercase())
        .filter(|q| !q.is_empty())
}

/// Free text matches (case-insensitive substring) the order number, customer name & e-mail, company name & IČO.
pub(crate) fn matches(filter: &OrderFilter, o: &Order) -> bool {
    let contains = |s: &str, q: &str| s.to_lowercase().contains(q);
    (filter.statuses.is_empty() || filter.statuses.contains(&o.status.kind()))
        && filter
            .payment_status
            .is_none_or(|ps| ps == o.payment.status)
        && filter
            .customer_id
            .as_ref()
            .is_none_or(|cid| o.customer.customer_id.as_ref() == Some(cid))
        && needle(filter).is_none_or(|q| {
            contains(o.order_number.value(), &q)
                || contains(o.customer.full_name.value(), &q)
                || contains(o.customer.email.value(), &q)
                || o.customer
                    .company_name
                    .as_ref()
                    .is_some_and(|c| contains(c.value(), &q))
                || o.customer
                    .company_reg_no
                    .as_ref()
                    .is_some_and(|c| contains(c.value(), &q))
        })
}

/// In-memory reference implementation of `OrderRepository::search`: matching orders, newest first (`placed_at`
/// desc, then id desc).
pub(crate) fn search<'a>(
    filter: &OrderFilter,
    orders: impl IntoIterator<Item = &'a Order>,
) -> Vec<Order> {
    let mut found: Vec<Order> = orders
        .into_iter()
        .filter(|o| matches(filter, o))
        .cloned()
        .collect();
    found.sort_by(|a, b| (b.placed_at, b.id.value()).cmp(&(a.placed_at, a.id.value())));
    found
}
