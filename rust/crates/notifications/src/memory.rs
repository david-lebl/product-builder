//! In-memory outbox (Scala `02-o-memory` `NotificationsMemory`): the reference adapter for the PostgreSQL contract
//! spec and the outbox of in-memory runtimes.

use std::collections::HashMap;
use std::sync::{Arc, Mutex};

use async_trait::async_trait;
use mp_shared::Instant;

use crate::core::{self, NotificationRepository, RetryPolicy, queries};
use crate::model::*;
use crate::ports::*;

#[derive(Default)]
pub(crate) struct InMemoryNotificationRepository {
    state: Mutex<HashMap<NotificationId, Notification>>,
}

impl InMemoryNotificationRepository {
    fn lock(&self) -> std::sync::MutexGuard<'_, HashMap<NotificationId, Notification>> {
        self.state.lock().expect("notification outbox lock")
    }
}

#[async_trait]
impl NotificationRepository for InMemoryNotificationRepository {
    async fn insert_if_absent(&self, n: &Notification) -> bool {
        let mut map = self.lock();
        if map.contains_key(&n.id) {
            false
        } else {
            map.insert(n.id.clone(), n.clone());
            true
        }
    }

    async fn update(&self, n: &Notification) {
        self.lock().insert(n.id.clone(), n.clone());
    }

    async fn due(&self, now: Instant, limit: i32) -> Vec<Notification> {
        queries::due(self.lock().values(), now, limit)
    }

    async fn search(&self, filter: &NotificationFilter) -> Vec<Notification> {
        queries::search(self.lock().values(), filter)
    }
}

/// A fresh, empty in-memory outbox (Scala `NotificationsMemory.repository`).
pub(crate) fn repository() -> Arc<InMemoryNotificationRepository> {
    Arc::new(InMemoryNotificationRepository::default())
}

/// `NotificationService` over a fresh in-memory outbox, with [`RetryPolicy::default`] and batch size 50 (Scala
/// `NotificationsMemory.service(renderer, sender)`; event subscription is wired by the composition root).
pub fn service(
    renderer: Arc<dyn NotificationRenderer>,
    sender: Arc<dyn NotificationSender>,
) -> Arc<dyn NotificationService> {
    service_with(
        renderer,
        sender,
        RetryPolicy::default(),
        core::DEFAULT_BATCH_SIZE,
    )
}

/// [`service`] with an explicit retry policy and batch size.
pub fn service_with(
    renderer: Arc<dyn NotificationRenderer>,
    sender: Arc<dyn NotificationSender>,
    policy: RetryPolicy,
    batch_size: i32,
) -> Arc<dyn NotificationService> {
    core::make(repository(), renderer, sender, policy, batch_size)
}
