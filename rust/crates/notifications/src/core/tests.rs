//! Port of `01-c-core` `NotificationsSpec` (in-crate: it drives the `pub(crate)` `NotificationServiceLive`
//! directly, like the Scala spec in the same package).

use std::sync::{Arc, Mutex};

use async_trait::async_trait;
use chrono::Duration;
use mp_shared::{EmailAddress, Language, NonEmptyString, OrderId, time};
use pretty_assertions::assert_eq;

use super::*;
use crate::memory;

fn alice_email() -> Recipient {
    Recipient::new(
        "Alice",
        Language::En,
        RecipientAddress::Email {
            address: EmailAddress::unchecked("alice@example.com"),
        },
    )
}

fn bob_sms() -> Recipient {
    Recipient::new(
        "Bob",
        Language::Cs,
        RecipientAddress::Sms {
            phone: NonEmptyString::unchecked("+420777123456"),
        },
    )
}

fn carol_wa() -> Recipient {
    Recipient::new(
        "Carol",
        Language::En,
        RecipientAddress::WhatsApp {
            phone: NonEmptyString::unchecked("+420777999888"),
        },
    )
}

fn sample_ref() -> OrderRef {
    OrderRef::new("ORD-2026-0042", OrderPage::Account {})
}

struct StubRenderer;

#[async_trait]
impl NotificationRenderer for StubRenderer {
    async fn render(
        &self,
        content: &NotificationContent,
        recipient: &Recipient,
    ) -> Result<RenderedMessage, NotificationError> {
        let kind = content.kind();
        Ok(match recipient.channel() {
            NotificationChannel::Email => RenderedMessage::Email {
                subject: format!("[{kind}]"),
                text: format!("Text for {kind}"),
                html: format!("<p>{kind}</p>"),
            },
            NotificationChannel::Sms => RenderedMessage::Sms {
                text: format!("SMS {kind}"),
            },
            NotificationChannel::WhatsApp => RenderedMessage::WhatsApp {
                template_name: format!("tpl_{kind}"),
                language_code: recipient.language.code().to_string(),
                parameters: vec!["ORD-2026-0042".to_string()],
            },
        })
    }
}

/// Always answers with an SMS payload.
struct BuggyRenderer;

#[async_trait]
impl NotificationRenderer for BuggyRenderer {
    async fn render(
        &self,
        _: &NotificationContent,
        _: &Recipient,
    ) -> Result<RenderedMessage, NotificationError> {
        Ok(RenderedMessage::Sms {
            text: "wrong channel".to_string(),
        })
    }
}

/// A sender running `f` (records, counts, fails, panics …).
struct FnSender<F>(F);

#[async_trait]
impl<F> NotificationSender for FnSender<F>
where
    F: Fn(&OutboundNotification) -> Result<(), DeliveryError> + Send + Sync,
{
    async fn send(&self, notification: &OutboundNotification) -> Result<(), DeliveryError> {
        (self.0)(notification)
    }
}

fn sender(
    f: impl Fn(&OutboundNotification) -> Result<(), DeliveryError> + Send + Sync + 'static,
) -> Arc<dyn NotificationSender> {
    Arc::new(FnSender(f))
}

fn default_policy() -> RetryPolicy {
    RetryPolicy::new(3, vec![Duration::minutes(1), Duration::minutes(5)])
}

fn make_service(
    sender: Arc<dyn NotificationSender>,
    renderer: Arc<dyn NotificationRenderer>,
    policy: RetryPolicy,
) -> NotificationServiceLive {
    NotificationServiceLive::new(memory::repository(), renderer, sender, policy, 50)
}

fn order(id: &str) -> OrderId {
    OrderId::unchecked(id)
}

// ── outbox & retries ────────────────────────────────────────────────────────

#[tokio::test]
async fn outbox_enqueue_is_idempotent_by_notification_id_and_records_the_channel() {
    let sent = Arc::new(Mutex::new(Vec::new()));
    let log_sent = sent.clone();
    let svc = make_service(
        sender(move |n| {
            log_sent.lock().unwrap().push(n.clone());
            Ok(())
        }),
        Arc::new(StubRenderer),
        default_policy(),
    );
    let cmd = NotifyCmd {
        id: NotificationId::unchecked("ord/1/accepted/email"),
        recipient: alice_email(),
        order_id: Some(order("ord-1")),
        content: NotificationContent::OrderAccepted {
            order: sample_ref(),
        },
    };
    let r1 = svc.enqueue(&cmd).await.unwrap();
    let r2 = svc.enqueue(&cmd).await.unwrap();
    let rep = svc.dispatch_due().await;
    let log = svc.list_for_order(&order("ord-1")).await;

    assert!(r1);
    assert!(!r2);
    assert_eq!(rep, DispatchReport::new(1, 0, 0));
    assert_eq!(sent.lock().unwrap().len(), 1);
    assert_eq!(log.len(), 1);
    assert_eq!(log[0].channel, NotificationChannel::Email);
    assert_eq!(log[0].status, DeliveryStatus::Sent);
    assert_eq!(log[0].attempts, 1);
}

#[tokio::test]
async fn outbox_transient_delivery_errors_retry_with_backoff_until_max_attempts_then_fail() {
    let attempts = Arc::new(Mutex::new(0));
    let counter = attempts.clone();
    let svc = make_service(
        sender(move |_| {
            *counter.lock().unwrap() += 1;
            Err(DeliveryError::new("connection reset"))
        }),
        Arc::new(StubRenderer),
        default_policy(),
    );
    let cmd = NotifyCmd {
        id: NotificationId::unchecked("ord/2/hold/email"),
        recipient: alice_email(),
        order_id: Some(order("ord-2")),
        content: NotificationContent::OrderOnHold {
            order: sample_ref(),
            reason: "missing bleed".to_string(),
        },
    };
    svc.enqueue(&cmd).await.unwrap();
    // Attempt 1 fails -> backoff 1m
    let r1 = svc
        .dispatch_due_at(time::now() + Duration::seconds(5))
        .await;
    let l1 = svc.list_for_order(&order("ord-2")).await;
    let next1 = l1[0].next_attempt_at.unwrap();
    // Too early for attempt 2
    let r1b = svc.dispatch_due_at(next1 - Duration::seconds(1)).await;
    // Attempt 2 fails -> backoff 5m
    let r2 = svc.dispatch_due_at(next1).await;
    let l2 = svc.list_for_order(&order("ord-2")).await;
    // Attempt 3 fails -> reaches maxAttempts = 3 -> Failed
    let r3 = svc.dispatch_due_at(l2[0].next_attempt_at.unwrap()).await;
    let l3 = svc.list_for_order(&order("ord-2")).await;

    assert_eq!(r1, DispatchReport::new(0, 1, 0));
    assert_eq!(r1b, DispatchReport::EMPTY);
    assert_eq!(r2, DispatchReport::new(0, 1, 0));
    assert_eq!(r3, DispatchReport::new(0, 0, 1));
    assert_eq!(*attempts.lock().unwrap(), 3);
    assert_eq!(l3[0].status, DeliveryStatus::Failed);
    assert_eq!(l3[0].next_attempt_at, None);
    assert_eq!(l3[0].last_error.as_deref(), Some("connection reset"));
    // backoff: attempt 1 at t+5s waits 1 min, attempt 2 waits 5 min
    assert_eq!(l2[0].next_attempt_at.unwrap() - next1, Duration::minutes(5));
}

#[tokio::test]
async fn outbox_permanent_delivery_errors_fail_immediately_without_retry() {
    let svc = make_service(
        sender(|_| Err(DeliveryError::permanent("550 no such user"))),
        Arc::new(StubRenderer),
        default_policy(),
    );
    let cmd = NotifyCmd {
        id: NotificationId::unchecked("ord/3/accepted/email"),
        recipient: alice_email(),
        order_id: Some(order("ord-3")),
        content: NotificationContent::OrderAccepted {
            order: sample_ref(),
        },
    };
    svc.enqueue(&cmd).await.unwrap();
    let rep = svc
        .dispatch_due_at(time::now() + Duration::seconds(5))
        .await;
    let log = svc.list_for_order(&order("ord-3")).await;

    assert_eq!(rep, DispatchReport::new(0, 0, 1));
    assert_eq!(log[0].status, DeliveryStatus::Failed);
    assert_eq!(log[0].attempts, 1);
    assert_eq!(log[0].next_attempt_at, None);
}

#[tokio::test]
async fn outbox_a_panicking_sender_counts_as_a_transient_error() {
    let svc = make_service(
        sender(|_| panic!("boom")),
        Arc::new(StubRenderer),
        default_policy(),
    );
    let cmd = NotifyCmd {
        id: NotificationId::unchecked("ord/4/accepted/email"),
        recipient: alice_email(),
        order_id: Some(order("ord-4")),
        content: NotificationContent::OrderAccepted {
            order: sample_ref(),
        },
    };
    svc.enqueue(&cmd).await.unwrap();
    let rep = svc.dispatch_due().await;
    let log = svc.list_for_order(&order("ord-4")).await;

    assert_eq!(rep, DispatchReport::new(0, 1, 0));
    assert_eq!(log[0].status, DeliveryStatus::Pending);
    assert_eq!(log[0].last_error.as_deref(), Some("panic: boom"));
}

// ── multi-channel routing ───────────────────────────────────────────────────

#[tokio::test]
async fn routing_renderer_by_channel_rejects_unsupported_channels_and_service_rejects_channel_mismatches()
 {
    let email_only = renderer_by_channel([(
        NotificationChannel::Email,
        Arc::new(StubRenderer) as Arc<dyn NotificationRenderer>,
    )]);
    let svc1 = make_service(logging_sender(), email_only, default_policy());
    let res1 = svc1
        .enqueue(&NotifyCmd {
            id: NotificationId::unchecked("sms/1"),
            recipient: bob_sms(),
            order_id: None,
            content: NotificationContent::OrderAccepted {
                order: sample_ref(),
            },
        })
        .await;
    let svc2 = make_service(logging_sender(), Arc::new(BuggyRenderer), default_policy());
    let res2 = svc2
        .enqueue(&NotifyCmd {
            id: NotificationId::unchecked("email/1"),
            recipient: alice_email(),
            order_id: None,
            content: NotificationContent::OrderAccepted {
                order: sample_ref(),
            },
        })
        .await;

    assert_eq!(
        res1,
        Err(NotificationError::UnsupportedChannel {
            channel: NotificationChannel::Sms
        })
    );
    assert_eq!(
        res2,
        Err(NotificationError::ChannelMismatch {
            expected: NotificationChannel::Email,
            actual: NotificationChannel::Sms
        })
    );
}

#[tokio::test]
async fn routing_sender_by_channel_routes_email_sms_and_whatsapp_to_their_respective_adapters() {
    let email_log = Arc::new(Mutex::new(Vec::new()));
    let sms_log = Arc::new(Mutex::new(Vec::new()));
    let (el, sl) = (email_log.clone(), sms_log.clone());
    let routed = sender_by_channel([
        (
            NotificationChannel::Email,
            sender(move |n| {
                el.lock().unwrap().push(n.id.clone());
                Ok(())
            }),
        ),
        (
            NotificationChannel::Sms,
            sender(move |n| {
                sl.lock().unwrap().push(n.id.clone());
                Ok(())
            }),
        ),
    ]);
    let svc = make_service(routed, Arc::new(StubRenderer), default_policy());
    for (id, recipient, content) in [
        (
            "e1",
            alice_email(),
            NotificationContent::OrderAccepted {
                order: sample_ref(),
            },
        ),
        (
            "s1",
            bob_sms(),
            NotificationContent::ReadyForPickup {
                order: sample_ref(),
                place: None,
            },
        ),
        (
            "w1",
            carol_wa(),
            NotificationContent::OrderDispatched {
                order: sample_ref(),
                service: None,
            },
        ),
    ] {
        svc.enqueue(&NotifyCmd {
            id: NotificationId::unchecked(id),
            recipient,
            order_id: None,
            content,
        })
        .await
        .unwrap();
    }
    let rep = svc
        .dispatch_due_at(time::now() + Duration::seconds(5))
        .await;

    assert_eq!(
        *email_log.lock().unwrap(),
        vec![NotificationId::unchecked("e1")]
    );
    assert_eq!(
        *sms_log.lock().unwrap(),
        vec![NotificationId::unchecked("s1")]
    );
    // WhatsApp has no sender configured -> permanent failure
    assert_eq!(rep, DispatchReport::new(2, 0, 1));
    let wa = svc.list_recent(10).await;
    let wa = wa.iter().find(|n| n.id.value() == "w1").unwrap();
    assert_eq!(
        wa.last_error.as_deref(),
        Some("No sender configured for channel WhatsApp")
    );
}

#[test]
fn routing_recipient_address_parse_validates_per_channel() {
    assert!(RecipientAddress::parse(NotificationChannel::Email, "a@b.cz").is_ok());
    assert!(RecipientAddress::parse(NotificationChannel::Email, "not-an-email").is_err());
    assert!(RecipientAddress::parse(NotificationChannel::Sms, "+420777123456").is_ok());
    assert!(RecipientAddress::parse(NotificationChannel::Sms, "   ").is_err());
    assert!(RecipientAddress::parse(NotificationChannel::WhatsApp, "+420777123456").is_ok());
}

// ── retry policy, logging sender & dispatcher ───────────────────────────────

#[test]
fn retry_policy_delay_after_repeats_the_last_backoff() {
    let p = RetryPolicy::default();
    assert_eq!(p.max_attempts, 6);
    assert_eq!(p.delay_after(1), Duration::minutes(1));
    assert_eq!(p.delay_after(5), Duration::hours(4));
    assert_eq!(p.delay_after(9), Duration::hours(4));
    assert_eq!(p.delay_after(0), Duration::hours(4));
    assert_eq!(RetryPolicy::new(3, vec![]).delay_after(1), Duration::zero());
}

#[test]
fn logging_sender_describes_each_channel() {
    let out = |recipient: Recipient, message: RenderedMessage| OutboundNotification {
        id: NotificationId::unchecked("n-1"),
        kind: NotificationKind::OrderAccepted,
        recipient,
        message,
    };
    assert_eq!(
        LoggingNotificationSender::describe(&out(
            alice_email(),
            RenderedMessage::Email {
                subject: "Hi".into(),
                text: "Body".into(),
                html: "<p>Body</p>".into()
            }
        )),
        "[DEV EMAIL] to=alice@example.com id=n-1 subject=\"Hi\"\nBody"
    );
    assert_eq!(
        LoggingNotificationSender::describe(&out(
            bob_sms(),
            RenderedMessage::Sms { text: "Hey".into() }
        )),
        "[DEV SMS] to=+420777123456 id=n-1 Hey"
    );
    assert_eq!(
        LoggingNotificationSender::describe(&out(
            carol_wa(),
            RenderedMessage::WhatsApp {
                template_name: "tpl".into(),
                language_code: "en".into(),
                parameters: vec!["a".into(), "b".into()]
            }
        )),
        "[DEV WHATSAPP] to=+420777999888 id=n-1 template=tpl lang=en params=[a, b]"
    );
}

#[tokio::test]
async fn dispatcher_sends_in_the_background_survives_panicking_rounds_and_stops_on_shutdown() {
    let sent = Arc::new(Mutex::new(0));
    let counter = sent.clone();
    let service = memory::service(
        Arc::new(StubRenderer),
        sender(move |_| {
            *counter.lock().unwrap() += 1;
            Ok(())
        }),
    );
    service
        .enqueue(&NotifyCmd {
            id: NotificationId::unchecked("bg/1"),
            recipient: alice_email(),
            order_id: None,
            content: NotificationContent::OrderAccepted {
                order: sample_ref(),
            },
        })
        .await
        .unwrap();

    let (stop, stopped) = tokio::sync::oneshot::channel::<()>();
    let worker = tokio::spawn(NotificationDispatcher::run_until(
        service.clone(),
        std::time::Duration::from_millis(10),
        async move {
            stopped.await.ok();
        },
    ));
    for _ in 0..200 {
        if *sent.lock().unwrap() > 0 {
            break;
        }
        tokio::time::sleep(std::time::Duration::from_millis(5)).await;
    }
    assert_eq!(*sent.lock().unwrap(), 1);
    assert_eq!(
        service.list_recent(10).await[0].status,
        DeliveryStatus::Sent
    );
    stop.send(()).unwrap();
    tokio::time::timeout(std::time::Duration::from_secs(5), worker)
        .await
        .expect("dispatcher stops on shutdown")
        .unwrap();

    // A round that panics (e.g. the database is down) is logged and the loop goes on.
    struct Exploding(Arc<Mutex<i32>>);
    #[async_trait]
    impl NotificationService for Exploding {
        async fn enqueue(&self, _: &NotifyCmd) -> Result<bool, NotificationError> {
            unreachable!()
        }
        async fn dispatch_due(&self) -> DispatchReport {
            *self.0.lock().unwrap() += 1;
            panic!("database down")
        }
        async fn list_for_order(&self, _: &OrderId) -> Vec<Notification> {
            unreachable!()
        }
        async fn list_recent(&self, _: i32) -> Vec<Notification> {
            unreachable!()
        }
    }
    let rounds = Arc::new(Mutex::new(0));
    let worker = tokio::spawn(NotificationDispatcher::run(
        Arc::new(Exploding(rounds.clone())),
        std::time::Duration::from_millis(5),
    ));
    for _ in 0..200 {
        if *rounds.lock().unwrap() >= 3 {
            break;
        }
        tokio::time::sleep(std::time::Duration::from_millis(5)).await;
    }
    assert!(*rounds.lock().unwrap() >= 3);
    assert!(!worker.is_finished());
    worker.abort();
}
