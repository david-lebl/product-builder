//! Port of `02-o-db` `NotificationRepositoryContractSpec`: the same scenarios against the in-memory and the
//! PostgreSQL outbox (in-crate: the repository port is `pub(crate)`, like Scala's `private[notifications]`).

use std::sync::Arc;

use chrono::{DateTime, Duration, Utc};
use mp_shared::{EmailAddress, Instant, Language, NonEmptyString, OrderId};
use pretty_assertions::assert_eq;

use crate::core::{NotificationRepository, RetryPolicy, delivery, queries};
use crate::model::*;
use crate::{db, memory};

fn t0() -> Instant {
    DateTime::parse_from_rfc3339("2026-12-01T10:00:00Z")
        .unwrap()
        .with_timezone(&Utc)
}

fn secs(n: i64) -> Duration {
    Duration::seconds(n)
}

fn order1() -> OrderId {
    OrderId::unchecked("ord-1")
}

fn order2() -> OrderId {
    OrderId::unchecked("ord-2")
}

fn email_note(id: &str, order: Option<OrderId>, at: Instant, lang: Language) -> Notification {
    delivery::create(
        &NotifyCmd {
            id: NotificationId::unchecked(id),
            recipient: Recipient::new(
                "Jana Nováková",
                lang,
                RecipientAddress::Email {
                    address: EmailAddress::unchecked("jana@example.cz"),
                },
            ),
            order_id: order,
            content: NotificationContent::OrderOnHold {
                order: OrderRef::new("ORD-1", OrderPage::Account {}),
                reason: "Barva <Pantone>".to_string(),
            },
        },
        RenderedMessage::Email {
            subject: "Objednávka ORD-1 pozastavena".to_string(),
            text: "Důvod: Barva <Pantone>".to_string(),
            html: "<p>Důvod: Barva &lt;Pantone&gt;</p>".to_string(),
        },
        at,
    )
}

fn sms_note(id: &str, order: Option<OrderId>, at: Instant, lang: Language) -> Notification {
    delivery::create(
        &NotifyCmd {
            id: NotificationId::unchecked(id),
            recipient: Recipient::new(
                "John Doe",
                lang,
                RecipientAddress::Sms {
                    phone: NonEmptyString::unchecked("+420777123456"),
                },
            ),
            order_id: order,
            content: NotificationContent::ReadyForPickup {
                order: OrderRef::new(
                    "ORD-2",
                    OrderPage::Guest {
                        access_key: "guest-order-link-key-2".to_string(),
                    },
                ),
                place: None,
            },
        },
        RenderedMessage::Sms {
            text: "Order ORD-2 is ready for pickup.".to_string(),
        },
        at,
    )
}

fn whatsapp_note(id: &str, order: Option<OrderId>, at: Instant, lang: Language) -> Notification {
    delivery::create(
        &NotifyCmd {
            id: NotificationId::unchecked(id),
            recipient: Recipient::new(
                "Petr Svoboda",
                lang,
                RecipientAddress::WhatsApp {
                    phone: NonEmptyString::unchecked("+420601999888"),
                },
            ),
            order_id: order,
            content: NotificationContent::OrderDispatched {
                order: OrderRef::new("ORD-3", OrderPage::Account {}),
                service: Some("PPL".to_string()),
            },
        },
        RenderedMessage::WhatsApp {
            template_name: "order_dispatched".to_string(),
            language_code: lang.code().to_string(),
            parameters: vec!["ORD-3".to_string(), "PPL".to_string()],
        },
        at,
    )
}

fn ids(ns: &[Notification]) -> Vec<String> {
    ns.iter().map(|n| n.id.value().to_string()).collect()
}

async fn insert_if_absent_is_idempotent_and_round_trips_payloads(
    repo: Arc<dyn NotificationRepository>,
) {
    let email = email_note("n-email", Some(order1()), t0(), Language::En);
    let sms = sms_note("n-sms", Some(order1()), t0() + secs(1), Language::Cs);
    let wa = whatsapp_note("n-wa", None, t0() + secs(2), Language::Cs);
    let e1 = repo.insert_if_absent(&email).await;
    let e2 = repo
        .insert_if_absent(&Notification {
            attempts: 3,
            ..email.clone()
        })
        .await;
    let s1 = repo.insert_if_absent(&sms).await;
    let w1 = repo.insert_if_absent(&wa).await;
    let back = repo.search(&NotificationFilter::default()).await;

    assert!(e1 && !e2 && s1 && w1);
    assert_eq!(back, vec![wa, sms, email]);
}

async fn delivery_state_transitions_round_trip(repo: Arc<dyn NotificationRepository>) {
    let a = email_note("a", Some(order1()), t0(), Language::Cs);
    let b = sms_note("b", Some(order2()), t0() + secs(1), Language::En);
    let c = whatsapp_note("c", None, t0() + secs(2), Language::Cs);
    let policy = RetryPolicy::default();
    let a_retry = delivery::failed(
        &a,
        &DeliveryError::new("421 busy"),
        &policy,
        t0() + secs(10),
    );
    let a_sent = delivery::sent(&a_retry, t0() + secs(70));
    let b_retry = delivery::failed(
        &b,
        &DeliveryError::new("SMS gateway timeout"),
        &policy,
        t0() + secs(10),
    );
    let c_failed = delivery::failed(
        &c,
        &DeliveryError::permanent("Template rejected"),
        &policy,
        t0() + secs(10),
    );
    for n in [&a, &b, &c] {
        repo.insert_if_absent(n).await;
    }
    repo.update(&a_retry).await;
    let mid_a = repo
        .search(&NotificationFilter {
            order_id: Some(order1()),
            ..NotificationFilter::default()
        })
        .await;
    for n in [&a_sent, &b_retry, &c_failed] {
        repo.update(n).await;
    }
    let mut back = repo.search(&NotificationFilter::default()).await;
    back.sort_by(|x, y| x.id.value().cmp(y.id.value()));

    assert_eq!(mid_a, vec![a_retry]);
    assert_eq!(back, vec![a_sent, b_retry, c_failed]);
}

async fn due_and_search_agree_with_notification_queries(repo: Arc<dyn NotificationRepository>) {
    let policy = RetryPolicy::default();
    let all = vec![
        email_note("p-old", Some(order1()), t0(), Language::Cs),
        sms_note("p-new", Some(order2()), t0() + secs(30), Language::En),
        delivery::failed(
            &whatsapp_note("p-retry", Some(order1()), t0() + secs(5), Language::Cs),
            &DeliveryError::new("transient"),
            &policy,
            t0() + secs(10),
        ),
        delivery::sent(
            &email_note("s", Some(order1()), t0() + secs(20), Language::Cs),
            t0() + secs(21),
        ),
        delivery::failed(
            &sms_note("f", None, t0() + secs(25), Language::En),
            &DeliveryError::permanent("invalid number"),
            &policy,
            t0() + secs(26),
        ),
    ];
    let instants = [t0() - secs(1), t0(), t0() + secs(30), t0() + secs(3600)];
    let filters = [
        NotificationFilter::default(),
        NotificationFilter {
            order_id: Some(order1()),
            ..Default::default()
        },
        NotificationFilter {
            channel: Some(NotificationChannel::Email),
            ..Default::default()
        },
        NotificationFilter {
            channel: Some(NotificationChannel::Sms),
            ..Default::default()
        },
        NotificationFilter {
            channel: Some(NotificationChannel::WhatsApp),
            ..Default::default()
        },
        NotificationFilter {
            order_id: Some(order1()),
            channel: Some(NotificationChannel::Email),
            ..Default::default()
        },
        NotificationFilter {
            order_id: Some(order1()),
            channel: Some(NotificationChannel::WhatsApp),
            ..Default::default()
        },
        NotificationFilter {
            limit: 2,
            ..Default::default()
        },
    ];
    for n in &all {
        repo.insert_if_absent(&Notification {
            status: DeliveryStatus::Pending,
            next_attempt_at: Some(n.created_at),
            sent_at: None,
            ..n.clone()
        })
        .await;
        repo.update(n).await;
    }
    let mut dues = Vec::new();
    for at in instants {
        dues.push(ids(&repo.due(at, 10).await));
    }
    let due_top = repo.due(t0() + secs(3600), 1).await;
    let mut found = Vec::new();
    for f in &filters {
        found.push(ids(&repo.search(f).await));
    }

    assert_eq!(
        dues,
        instants
            .iter()
            .map(|at| ids(&queries::due(&all, *at, 10)))
            .collect::<Vec<_>>()
    );
    assert_eq!(dues[2], vec!["p-old", "p-new"]);
    assert_eq!(ids(&due_top), vec!["p-old"]);
    assert_eq!(
        found,
        filters
            .iter()
            .map(|f| ids(&queries::search(&all, f)))
            .collect::<Vec<_>>()
    );
}

async fn postgres() -> Arc<dyn NotificationRepository> {
    db::repository(mp_platform_db::testing::fresh_database([db::migrations()]).await)
}

fn in_memory() -> Arc<dyn NotificationRepository> {
    memory::repository()
}

#[tokio::test]
async fn in_memory_insert_if_absent_is_idempotent_per_id_and_round_trips_email_sms_and_whatsapp_payloads()
 {
    insert_if_absent_is_idempotent_and_round_trips_payloads(in_memory()).await;
}

#[tokio::test]
async fn in_memory_delivery_state_transitions_round_trip() {
    delivery_state_transitions_round_trip(in_memory()).await;
}

#[tokio::test]
async fn in_memory_due_and_search_agree_with_notification_queries() {
    due_and_search_agree_with_notification_queries(in_memory()).await;
}

#[tokio::test]
async fn postgres_insert_if_absent_is_idempotent_per_id_and_round_trips_email_sms_and_whatsapp_payloads()
 {
    insert_if_absent_is_idempotent_and_round_trips_payloads(postgres().await).await;
}

#[tokio::test]
async fn postgres_delivery_state_transitions_round_trip() {
    delivery_state_transitions_round_trip(postgres().await).await;
}

#[tokio::test]
async fn postgres_due_and_search_agree_with_notification_queries() {
    due_and_search_agree_with_notification_queries(postgres().await).await;
}

/// The whole service over PostgreSQL: enqueue → dispatch → delivery log.
#[tokio::test]
async fn postgres_service_enqueues_dispatches_and_lists_the_delivery_log() {
    let database = mp_platform_db::testing::fresh_database([db::migrations()]).await;
    let service = db::service(
        database,
        Arc::new(crate::templates::EmailNotificationRenderer::default()),
        crate::logging_sender(),
    );
    let cmd = NotifyCmd {
        id: NotificationId::unchecked("order/ord-9/placed/1/email"),
        recipient: Recipient::new(
            "Jana",
            Language::Cs,
            RecipientAddress::Email {
                address: EmailAddress::unchecked("jana@example.cz"),
            },
        ),
        order_id: Some(OrderId::unchecked("ord-9")),
        content: NotificationContent::OrderAccepted {
            order: OrderRef::new("ORD-9", OrderPage::Account {}),
        },
    };
    assert_eq!(service.enqueue(&cmd).await, Ok(true));
    assert_eq!(service.enqueue(&cmd).await, Ok(false));
    assert_eq!(service.dispatch_due().await, DispatchReport::new(1, 0, 0));
    let log = service.list_for_order(&OrderId::unchecked("ord-9")).await;
    assert_eq!(log.len(), 1);
    assert_eq!(log[0].status, DeliveryStatus::Sent);
    assert_eq!(log[0].kind, NotificationKind::OrderAccepted);
    assert_eq!(service.list_recent(crate::DEFAULT_RECENT_LIMIT).await, log);
}
