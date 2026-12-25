//! The assembled graph without the facades: seeding of the memory runtime, the ACL adapters, housekeeping and the
//! background loops.

use std::sync::{Arc, Mutex};
use std::time::Duration;

use async_trait::async_trait;
use mp_demo_data::{sample_customers, sample_identity, sample_seed_orders};
use mp_identity::{
    IdentityService, LoginIdentifier, OtpChallengeId, OtpCode, OtpDeliveryPort, Principal,
};
use mp_manufacturing::CapacitySnapshot;
use mp_notifications::{
    DeliveryError, NotificationKind, NotificationSender, OutboundNotification, RenderedMessage,
};
use mp_pricing::BusyPeriodMultiplier;
use mp_shared::{EmailAddress, Language, NonEmptyString};
use mp_wiring::*;
use pretty_assertions::assert_eq;
use rust_decimal::Decimal;

#[derive(Default)]
struct RecordingSender {
    sent: Mutex<Vec<OutboundNotification>>,
}

#[async_trait]
impl NotificationSender for RecordingSender {
    async fn send(&self, n: &OutboundNotification) -> Result<(), DeliveryError> {
        self.sent.lock().unwrap().push(n.clone());
        Ok(())
    }
}

async fn runtime_with_sender() -> (ShowcaseRuntime, Arc<RecordingSender>) {
    let sender = Arc::new(RecordingSender::default());
    let rt = SampleShowcaseRuntime::make(ShowcaseOptions {
        notification_sender: sender.clone(),
        ..ShowcaseOptions::default()
    })
    .await;
    (rt, sender)
}

#[tokio::test]
async fn the_memory_runtime_is_seeded_with_bootstrap_and_demo_data() {
    let rt = SampleShowcaseRuntime::make_default().await;
    assert_eq!(rt.catalog.get_catalog().await.categories.len(), 15);
    assert_eq!(
        rt.customers
            .list_customers(&mp_customers::CustomerFilter::default())
            .await
            .len(),
        sample_customers::all().len()
    );
    assert_eq!(
        rt.orders
            .list_orders(&mp_ordering::OrderFilter::default())
            .await
            .len(),
        4
    );
    // demo artworks and their files
    for s in mp_demo_data::sample_artworks::submissions() {
        rt.artwork.get_by_id(&s.id).await.expect("seeded artwork");
    }
    for (key, _, _) in mp_demo_data::sample_artworks::files() {
        assert!(rt.blobs.stat(&key).await.unwrap().is_some(), "{key}");
    }
    // demo logins
    let admin = sample_identity::admin_employee_principal();
    rt.identity
        .login_with_password(&admin.email, &sample_identity::demo_employee_password())
        .await
        .expect("staff login");
    // ids start at 0
    assert_eq!(rt.id_sequence.next().await, 1);
}

#[tokio::test]
async fn without_sample_orders_the_runtime_starts_empty() {
    let rt = SampleShowcaseRuntime::make(ShowcaseOptions {
        seed_sample_orders: false,
        ..ShowcaseOptions::default()
    })
    .await;
    assert!(
        rt.orders
            .list_orders(&mp_ordering::OrderFilter::default())
            .await
            .is_empty()
    );
    for (key, _, _) in mp_demo_data::sample_artworks::files() {
        assert!(rt.blobs.stat(&key).await.unwrap().is_none());
    }
}

#[tokio::test]
async fn the_customer_notification_handler_is_wired_inline() {
    let (rt, sender) = runtime_with_sender().await;
    rt.orders
        .accept_order(
            &mp_shared::OrderId::unchecked("ord-seed-0901"),
            &mp_shared::EmployeeId::unchecked("emp-1"),
            None,
            None,
        )
        .await
        .unwrap();
    let sent = sender.sent.lock().unwrap().clone();
    assert_eq!(sent.len(), 1);
    assert_eq!(sent[0].kind, NotificationKind::OrderAccepted);
    assert_eq!(sent[0].recipient.address.raw(), "lukas.dvorak@email.cz");
    // a second handler on the same bus is refused
    assert!(
        mp_notifications_events::CustomerNotificationHandler::register(
            &rt.event_bus,
            rt.notifications.clone(),
            rt.orders.clone(),
            rt.checkout_options.clone(),
            DispatchMode::Inline,
        )
        .is_err()
    );
}

#[tokio::test]
async fn otp_codes_are_mailed_directly_recorded_in_the_inbox_and_never_stored() {
    let (rt, sender) = runtime_with_sender().await;
    let ch = rt
        .identity
        .request_customer_otp(
            LoginIdentifier::Email {
                email: EmailAddress::unchecked("jan@printshoppro.cz"),
            },
            Language::Cs,
        )
        .await
        .unwrap();
    let code = rt
        .otp_inbox
        .code_for(&ch.challenge_id)
        .await
        .expect("recorded");
    let sent = sender.sent.lock().unwrap().clone();
    assert_eq!(sent.len(), 1);
    assert_eq!(sent[0].kind, NotificationKind::LoginOtp);
    assert_eq!(
        sent[0].id.value(),
        format!("otp/{}/email", ch.challenge_id.value())
    );
    let RenderedMessage::Email { subject, text, .. } = &sent[0].message else {
        panic!("email expected")
    };
    assert!(subject.contains("přihlašovací kód"), "{subject}");
    assert!(text.contains(code.value()));
    assert!(rt.notifications.list_recent(50).await.is_empty());
    rt.identity
        .verify_otp(&ch.challenge_id, &code)
        .await
        .expect("OTP login");
}

#[tokio::test]
async fn customer_lookup_resolves_company_or_person_names_and_inactive_accounts() {
    let rt = SampleShowcaseRuntime::make_default().await;
    let lookup = CustomerServiceLookupAdapter::new(rt.customers.clone());
    use mp_identity::CustomerAccountLookupPort;
    let jan = lookup
        .resolve_customer(&LoginIdentifier::Email {
            email: EmailAddress::unchecked("jan@printshoppro.cz"),
        })
        .await
        .expect("found");
    assert!(jan.is_active);
    assert_eq!(jan.inactive_reason, None);
    assert_eq!(
        jan.principal.display_name().value(),
        "Print Shop Pro s.r.o."
    );
    let by_ico = lookup
        .resolve_customer(&LoginIdentifier::CompanyRegNo {
            registration_number: NonEmptyString::unchecked("12345601"),
        })
        .await
        .expect("found by IČO");
    assert_eq!(by_ico.principal, jan.principal);
    assert!(
        lookup
            .resolve_customer(&LoginIdentifier::Email {
                email: EmailAddress::unchecked("nobody@example.com")
            })
            .await
            .is_none()
    );
    for view in sample_customers::all_views() {
        let resolved = lookup
            .resolve_customer(&LoginIdentifier::Email {
                email: view.contact.email.clone(),
            })
            .await
            .expect("every demo customer resolves");
        let expected_name = match &view.company {
            Some(c) => c.legal_name.value().to_string(),
            None => format!(
                "{} {}",
                view.contact.first_name.value(),
                view.contact.last_name.value()
            ),
        };
        assert_eq!(resolved.principal.display_name().value(), expected_name);
        let active = view.status == mp_customers::CustomerStatus::Active;
        assert_eq!(resolved.is_active, active);
        if !active {
            assert_eq!(
                resolved.inactive_reason,
                Some(format!("Customer account is {}", view.status.name()))
            );
        }
    }
}

struct Noop;

#[async_trait]
impl OtpDeliveryPort for Noop {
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
async fn notification_otp_delivery_rounds_the_ttl_to_minutes_at_least_one() {
    let sender = Arc::new(RecordingSender::default());
    let delivery = NotificationOtpDelivery::new(
        Arc::new(mp_notifications::templates::EmailNotificationRenderer::default()),
        sender.clone(),
    );
    let principal = Principal::customer(
        mp_shared::CustomerId::unchecked("c-1"),
        NonEmptyString::unchecked("Jan"),
        EmailAddress::unchecked("jan@x.cz"),
    );
    for (ttl, minutes) in [
        (chrono::Duration::seconds(30), "1 minute."),
        (chrono::Duration::minutes(5), "5 minutes."),
        (chrono::Duration::seconds(10 * 60 + 59), "10 minutes."),
    ] {
        delivery
            .send_otp(
                &OtpChallengeId::unchecked("otp-1"),
                &principal,
                &OtpCode::unchecked("123456"),
                Language::En,
                ttl,
            )
            .await;
        let last = sender.sent.lock().unwrap().last().cloned().unwrap();
        let RenderedMessage::Email { text, .. } = &last.message else {
            panic!()
        };
        assert!(
            text.contains(&format!("expires in {minutes}")),
            "{ttl}: {text}"
        );
    }
    let _ = Noop;
}

#[tokio::test]
async fn capacity_bridge_passes_utilisation_and_busy_periods() {
    let snapshot = CapacitySnapshot {
        global_utilisation: Decimal::new(85, 2),
        by_station: Default::default(),
        captured_at: mp_shared::time::now(),
    };
    let busy = vec![BusyPeriodMultiplier {
        name: "Christmas".into(),
        additional_multiplier: Decimal::new(15, 2),
    }];
    let ctx = ManufacturingCapacityBridge::to_dynamic_pricing_context(
        &snapshot,
        busy.clone(),
        ManufacturingCapacityBridge::DEFAULT_EXPRESS_MULTIPLIER_CAP,
    );
    assert_eq!(ctx.global_utilisation, Decimal::new(85, 2));
    assert_eq!(ctx.busy_periods, busy);
    assert_eq!(ctx.express_multiplier_cap, Decimal::TWO);

    let rt = SampleShowcaseRuntime::make(ShowcaseOptions {
        busy_periods: busy.clone(),
        ..ShowcaseOptions::default()
    })
    .await;
    let supplier = ManufacturingCapacityBridge::supplier(rt.manufacturing.clone(), busy.clone());
    let live = supplier().await;
    assert_eq!(
        live.global_utilisation,
        rt.manufacturing.current_capacity().await.global_utilisation
    );
    assert_eq!(live.busy_periods, busy);
}

#[tokio::test]
async fn housekeeping_purges_ended_sessions_and_expired_uploads() {
    let rt = SampleShowcaseRuntime::make_default().await;
    let jobs = Housekeeping::standard(rt.identity.clone(), rt.artwork.clone());
    assert_eq!(
        jobs.iter().map(|j| j.name.as_str()).collect::<Vec<_>>(),
        vec!["ended sessions", "expired uploads"]
    );
    assert!(jobs.iter().all(|j| j.every == Duration::from_secs(3600)));
    // a guest session, ended by logout, is purged
    let session = rt.identity.start_guest_session().await;
    rt.identity.logout(&session.token).await;
    assert_eq!(jobs[0].run_once().await, Some(1));
    assert_eq!(jobs[0].run_once().await, Some(0));
    assert_eq!(jobs[1].run_once().await, Some(0));

    // a panicking job is logged and reported as failed, never propagated
    let failing = Housekeeping {
        name: "boom".into(),
        every: Duration::from_millis(5),
        run: Arc::new(|| Box::pin(async { panic!("down") })),
    };
    assert_eq!(failing.run_once().await, None);
}

#[tokio::test]
async fn background_tasks_run_the_loops_and_stop_gracefully() {
    let runs = Arc::new(Mutex::new(0));
    let counter = runs.clone();
    let job = Housekeeping {
        name: "count".into(),
        every: Duration::from_millis(10),
        run: Arc::new(move || {
            let counter = counter.clone();
            Box::pin(async move {
                *counter.lock().unwrap() += 1;
                0
            })
        }),
    };
    // Background dispatch: a Postgres-like setup where only the dispatcher sends.
    let sender = Arc::new(RecordingSender::default());
    let notifications = mp_notifications::memory::service(
        Arc::new(mp_notifications::templates::EmailNotificationRenderer::default()),
        sender.clone(),
    );
    let rt = SampleShowcaseRuntime::make_default().await;
    let bus = mp_shared::EventBus::new();
    let ordering = mp_ordering::memory::services(
        bus.clone(),
        sample_seed_orders::initial_orders(),
        mp_demo_data::sample_delivery_catalog::pickup_locations(),
        mp_demo_data::sample_delivery_catalog::courier_options_by_currency(),
        mp_demo_data::sample_delivery_catalog::bank_accounts(),
    );
    mp_notifications_events::CustomerNotificationHandler::register(
        &bus,
        notifications.clone(),
        ordering.orders.clone(),
        ordering.checkout_options.clone(),
        DispatchMode::Background,
    )
    .unwrap();
    ordering
        .orders
        .accept_order(
            &mp_shared::OrderId::unchecked("ord-seed-0901"),
            &mp_shared::EmployeeId::unchecked("emp-1"),
            None,
            None,
        )
        .await
        .unwrap();
    assert!(sender.sent.lock().unwrap().is_empty());

    let app_runtime = AppRuntime {
        storefront: rt.storefront.clone(),
        backoffice: rt.backoffice.clone(),
        notifications,
        production: rt.production.clone(),
        blobs: rt.blobs.clone(),
        housekeeping: vec![job],
        storage_label: "memory".into(),
        readiness: always_ready(),
    };
    let tasks = BackgroundTasks::spawn_with(
        &app_runtime,
        BackgroundIntervals {
            notifications: Duration::from_millis(10),
            production_pdf: Duration::from_millis(10),
        },
    );
    for _ in 0..200 {
        if !sender.sent.lock().unwrap().is_empty() && *runs.lock().unwrap() >= 2 {
            break;
        }
        tokio::time::sleep(Duration::from_millis(5)).await;
    }
    tokio::time::timeout(Duration::from_secs(5), tasks.shutdown())
        .await
        .expect("graceful shutdown");
    assert_eq!(sender.sent.lock().unwrap().len(), 1);
    assert!(*runs.lock().unwrap() >= 2);
    let after = *runs.lock().unwrap();
    tokio::time::sleep(Duration::from_millis(40)).await;
    assert_eq!(*runs.lock().unwrap(), after, "stopped");
    assert!((app_runtime.readiness)().await.is_ok());
}

#[tokio::test]
async fn demo_credentials_are_idempotent_on_the_runtime() {
    let rt = SampleShowcaseRuntime::make_default().await;
    let identity: &dyn IdentityService = &*rt.identity;
    assert_eq!(
        sample_identity::register_demo_credentials(identity).await,
        0
    );
}
