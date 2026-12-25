//! Outbox implementation (Scala `core/NotificationsCore.scala`): the repository port, [`RetryPolicy`], the pure
//! delivery state transitions, the live [`NotificationService`], the reference query semantics
//! ([`queries`]) and the background [`NotificationDispatcher`].

mod dispatcher;
pub mod queries;

use std::panic::AssertUnwindSafe;
use std::sync::Arc;

use async_trait::async_trait;
use chrono::{Duration, SecondsFormat};
use futures::FutureExt;
use mp_shared::{Instant, OrderId, time};

use crate::model::*;
use crate::ports::*;

pub use dispatcher::NotificationDispatcher;

// ── Outbound port: outbox persistence ────────────────────────────────────────

#[async_trait]
pub(crate) trait NotificationRepository: Send + Sync {
    /// Stores `n` unless a notification with its id exists; `true` when stored.
    async fn insert_if_absent(&self, n: &Notification) -> bool;

    /// Replaces the stored notification with the same id.
    async fn update(&self, n: &Notification);

    /// `Pending` notifications whose next attempt is at or before `now`, oldest first.
    async fn due(&self, now: Instant, limit: i32) -> Vec<Notification>;

    /// Newest first.
    async fn search(&self, filter: &NotificationFilter) -> Vec<Notification>;
}

// ── Retry policy ─────────────────────────────────────────────────────────────

/// How often and how soon a failed delivery is retried. Attempt `n` (1-based) that fails waits `backoff[n - 1]`
/// (the last value repeats) before the next one; after `max_attempts` the notification is given up.
/// `Default` = 6 attempts, backoff 1 min, 5 min, 15 min, 1 h, 4 h (Scala `RetryPolicy.default`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RetryPolicy {
    pub max_attempts: i32,
    pub backoff: Vec<Duration>,
}

impl RetryPolicy {
    pub fn new(max_attempts: i32, backoff: Vec<Duration>) -> RetryPolicy {
        RetryPolicy {
            max_attempts,
            backoff,
        }
    }

    pub fn delay_after(&self, attempt: i32) -> Duration {
        let index = attempt - 1;
        (index >= 0)
            .then(|| self.backoff.get(index as usize))
            .flatten()
            .or(self.backoff.last())
            .copied()
            .unwrap_or_else(Duration::zero)
    }
}

impl Default for RetryPolicy {
    fn default() -> Self {
        RetryPolicy::new(
            6,
            vec![
                Duration::minutes(1),
                Duration::minutes(5),
                Duration::minutes(15),
                Duration::hours(1),
                Duration::hours(4),
            ],
        )
    }
}

// ── Pure delivery state transitions ──────────────────────────────────────────

pub(crate) mod delivery {
    use super::*;

    pub fn create(cmd: &NotifyCmd, message: RenderedMessage, now: Instant) -> Notification {
        Notification {
            id: cmd.id.clone(),
            kind: cmd.content.kind(),
            channel: cmd.recipient.channel(),
            recipient: cmd.recipient.clone(),
            order_id: cmd.order_id.clone(),
            message,
            status: DeliveryStatus::Pending,
            attempts: 0,
            last_error: None,
            created_at: now,
            next_attempt_at: Some(now),
            sent_at: None,
        }
    }

    pub fn sent(n: &Notification, now: Instant) -> Notification {
        Notification {
            status: DeliveryStatus::Sent,
            attempts: n.attempts + 1,
            last_error: None,
            next_attempt_at: None,
            sent_at: Some(now),
            ..n.clone()
        }
    }

    pub fn failed(
        n: &Notification,
        error: &DeliveryError,
        policy: &RetryPolicy,
        now: Instant,
    ) -> Notification {
        let attempts = n.attempts + 1;
        if error.permanent || attempts >= policy.max_attempts {
            Notification {
                status: DeliveryStatus::Failed,
                attempts,
                last_error: Some(error.message.clone()),
                next_attempt_at: None,
                ..n.clone()
            }
        } else {
            Notification {
                attempts,
                last_error: Some(error.message.clone()),
                next_attempt_at: Some(now + policy.delay_after(attempts)),
                ..n.clone()
            }
        }
    }

    pub fn outbound(n: &Notification) -> OutboundNotification {
        OutboundNotification {
            id: n.id.clone(),
            kind: n.kind,
            recipient: n.recipient.clone(),
            message: n.message.clone(),
        }
    }
}

// ── Live service ─────────────────────────────────────────────────────────────

pub(crate) struct NotificationServiceLive {
    repo: Arc<dyn NotificationRepository>,
    renderer: Arc<dyn NotificationRenderer>,
    sender: Arc<dyn NotificationSender>,
    policy: RetryPolicy,
    batch_size: i32,
}

impl NotificationServiceLive {
    pub(crate) fn new(
        repo: Arc<dyn NotificationRepository>,
        renderer: Arc<dyn NotificationRenderer>,
        sender: Arc<dyn NotificationSender>,
        policy: RetryPolicy,
        batch_size: i32,
    ) -> NotificationServiceLive {
        NotificationServiceLive {
            repo,
            renderer,
            sender,
            policy,
            batch_size,
        }
    }

    pub(crate) async fn dispatch_due_at(&self, now: Instant) -> DispatchReport {
        let due = self.repo.due(now, self.batch_size).await;
        let mut report = DispatchReport::EMPTY;
        for n in &due {
            let next = self.attempt(n, now).await;
            match next.status {
                DeliveryStatus::Sent => report.sent += 1,
                DeliveryStatus::Failed => report.failed += 1,
                DeliveryStatus::Pending => report.retrying += 1,
            }
        }
        report
    }

    async fn attempt(&self, n: &Notification, now: Instant) -> Notification {
        let outbound = delivery::outbound(n);
        let result = AssertUnwindSafe(self.sender.send(&outbound))
            .catch_unwind()
            .await;
        let next = match result {
            Ok(Ok(())) => delivery::sent(n, now),
            Ok(Err(error)) => delivery::failed(n, &error, &self.policy, now),
            // Scala turns a defect into a transient `DeliveryError("<Exception>: <message>")`.
            Err(panic) => delivery::failed(
                n,
                &DeliveryError::new(format!("panic: {}", panic_message(&panic))),
                &self.policy,
                now,
            ),
        };
        self.log_failure(&next);
        self.repo.update(&next).await;
        next
    }

    fn log_failure(&self, n: &Notification) {
        let Some(err) = &n.last_error else { return };
        let label = format!(
            "Notification {} ({} to {}, attempt {}/{})",
            n.id.value(),
            n.channel,
            n.recipient.address.raw(),
            n.attempts,
            self.policy.max_attempts
        );
        match n.next_attempt_at {
            Some(at) => tracing::warn!(
                "{label} failed, retrying at {}: {err}",
                at.to_rfc3339_opts(SecondsFormat::AutoSi, true)
            ),
            None => tracing::error!("{label} failed permanently: {err}"),
        }
    }
}

pub(crate) fn panic_message(panic: &Box<dyn std::any::Any + Send>) -> String {
    if let Some(s) = panic.downcast_ref::<&str>() {
        (*s).to_string()
    } else if let Some(s) = panic.downcast_ref::<String>() {
        s.clone()
    } else {
        "unknown panic".to_string()
    }
}

#[async_trait]
impl NotificationService for NotificationServiceLive {
    async fn enqueue(&self, cmd: &NotifyCmd) -> Result<bool, NotificationError> {
        let rendered = self.renderer.render(&cmd.content, &cmd.recipient).await?;
        if rendered.channel() != cmd.recipient.channel() {
            return Err(NotificationError::ChannelMismatch {
                expected: cmd.recipient.channel(),
                actual: rendered.channel(),
            });
        }
        let now = time::now();
        Ok(self
            .repo
            .insert_if_absent(&delivery::create(cmd, rendered, now))
            .await)
    }

    async fn dispatch_due(&self) -> DispatchReport {
        self.dispatch_due_at(time::now()).await
    }

    async fn list_for_order(&self, order_id: &OrderId) -> Vec<Notification> {
        self.repo
            .search(&NotificationFilter {
                order_id: Some(order_id.clone()),
                ..NotificationFilter::default()
            })
            .await
    }

    async fn list_recent(&self, limit: i32) -> Vec<Notification> {
        self.repo
            .search(&NotificationFilter {
                limit,
                ..NotificationFilter::default()
            })
            .await
    }
}

/// Scala `NotificationsCoreLayers.make`: the live service over a repository.
pub(crate) fn make(
    repo: Arc<dyn NotificationRepository>,
    renderer: Arc<dyn NotificationRenderer>,
    sender: Arc<dyn NotificationSender>,
    policy: RetryPolicy,
    batch_size: i32,
) -> Arc<dyn NotificationService> {
    Arc::new(NotificationServiceLive::new(
        repo, renderer, sender, policy, batch_size,
    ))
}

/// The Scala default `batchSize` of one dispatch round.
pub const DEFAULT_BATCH_SIZE: i32 = 50;

#[cfg(test)]
mod tests;
