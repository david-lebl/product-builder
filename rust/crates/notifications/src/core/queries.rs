//! Reference semantics of the outbox repository queries (Scala `NotificationQueries`), shared by the in-memory
//! adapter and the contract spec; the PostgreSQL adapter evaluates the same in SQL.

use mp_shared::Instant;

use crate::model::{DeliveryStatus, Notification, NotificationFilter};

/// `Pending` notifications whose next attempt is at or before `now`, oldest first (by next attempt, creation, id),
/// at most `limit`.
pub fn due<'a>(
    all: impl IntoIterator<Item = &'a Notification>,
    now: Instant,
    limit: i32,
) -> Vec<Notification> {
    let mut due: Vec<&Notification> = all
        .into_iter()
        .filter(|n| {
            n.status == DeliveryStatus::Pending && n.next_attempt_at.is_some_and(|at| at <= now)
        })
        .collect();
    due.sort_by(|a, b| {
        (a.next_attempt_at, a.created_at, a.id.value()).cmp(&(
            b.next_attempt_at,
            b.created_at,
            b.id.value(),
        ))
    });
    due.into_iter()
        .take(limit.max(0) as usize)
        .cloned()
        .collect()
}

/// Notifications matching `filter` (order, channel), newest first (by creation, then id, both descending), at most
/// `filter.limit`.
pub fn search<'a>(
    all: impl IntoIterator<Item = &'a Notification>,
    filter: &NotificationFilter,
) -> Vec<Notification> {
    let mut found: Vec<&Notification> = all
        .into_iter()
        .filter(|n| {
            filter
                .order_id
                .as_ref()
                .is_none_or(|id| n.order_id.as_ref() == Some(id))
                && filter.channel.is_none_or(|ch| n.channel == ch)
        })
        .collect();
    found.sort_by(|a, b| (b.created_at, b.id.value()).cmp(&(a.created_at, a.id.value())));
    found
        .into_iter()
        .take(filter.limit.max(0) as usize)
        .cloned()
        .collect()
}
