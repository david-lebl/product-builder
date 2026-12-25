//! `CustomerNotificationHandler` over the in-memory ordering & notification services, seeded with the demo orders.
//! (Scala has no spec in `02-i-events`; the end-to-end `CustomerNotificationsSpec` is ported in `mp-wiring`.)

use std::sync::{Arc, Mutex};

use async_trait::async_trait;
use mp_artwork::{ArtworkChangesRequested, ArtworkOwner, ArtworkRejected};
use mp_demo_data::{sample_delivery_catalog, sample_seed_orders};
use mp_notifications::{
    DeliveryError, DeliveryInfo, DeliveryStatus, NotificationContent, NotificationError,
    NotificationRenderer, NotificationSender, NotificationService, OrderPage, OutboundNotification,
    PaymentInfo, Recipient, RenderedMessage,
};
use mp_notifications_events::{
    CustomerNotificationHandler, CustomerNotificationPolicy, DispatchMode, StatusNotification,
};
use mp_ordering::{OrderPlaced, OrderService, OrderStatus, OrderingServices};
use mp_shared::{
    ArtworkId, ComponentKey, EmployeeId, EventBus, GuestId, Language, NonEmptyString, OrderId,
    Shopper,
};
use pretty_assertions::assert_eq;

/// Records every content it renders (in order) and renders a trivial e-mail.
#[derive(Default)]
struct RecordingRenderer {
    contents: Mutex<Vec<(NotificationContent, Recipient)>>,
}

#[async_trait]
impl NotificationRenderer for RecordingRenderer {
    async fn render(
        &self,
        content: &NotificationContent,
        recipient: &Recipient,
    ) -> Result<RenderedMessage, NotificationError> {
        self.contents
            .lock()
            .unwrap()
            .push((content.clone(), recipient.clone()));
        Ok(RenderedMessage::Email {
            subject: format!("{:?}", content.kind()),
            text: String::new(),
            html: String::new(),
        })
    }
}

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

struct Env {
    bus: EventBus,
    ordering: OrderingServices,
    notifications: Arc<dyn NotificationService>,
    renderer: Arc<RecordingRenderer>,
    sender: Arc<RecordingSender>,
}

impl Env {
    fn new(dispatch: DispatchMode) -> Env {
        let bus = EventBus::new();
        let ordering = mp_ordering::memory::services(
            bus.clone(),
            sample_seed_orders::initial_orders(),
            sample_delivery_catalog::pickup_locations(),
            sample_delivery_catalog::courier_options_by_currency(),
            sample_delivery_catalog::bank_accounts(),
        );
        let renderer = Arc::new(RecordingRenderer::default());
        let sender = Arc::new(RecordingSender::default());
        let notifications = mp_notifications::memory::service(renderer.clone(), sender.clone());
        CustomerNotificationHandler::register(
            &bus,
            notifications.clone(),
            ordering.orders.clone(),
            ordering.checkout_options.clone(),
            dispatch,
        )
        .expect("first handler");
        Env {
            bus,
            ordering,
            notifications,
            renderer,
            sender,
        }
    }

    fn orders(&self) -> &Arc<dyn OrderService> {
        &self.ordering.orders
    }

    fn contents(&self) -> Vec<NotificationContent> {
        self.renderer
            .contents
            .lock()
            .unwrap()
            .iter()
            .map(|(c, _)| c.clone())
            .collect()
    }

    fn sent_ids(&self) -> Vec<String> {
        self.sender
            .sent
            .lock()
            .unwrap()
            .iter()
            .map(|n| n.id.value().to_string())
            .collect()
    }
}

fn admin() -> EmployeeId {
    EmployeeId::unchecked("emp-1")
}

fn nes(s: &str) -> NonEmptyString {
    NonEmptyString::unchecked(s)
}

fn guest_order() -> OrderId {
    OrderId::unchecked("ord-seed-0901")
}

#[tokio::test]
async fn a_second_handler_on_the_same_bus_is_refused() {
    let env = Env::new(DispatchMode::Inline);
    let again = CustomerNotificationHandler::register(
        &env.bus,
        env.notifications.clone(),
        env.ordering.orders.clone(),
        env.ordering.checkout_options.clone(),
        DispatchMode::Inline,
    );
    assert!(again.is_err());
}

#[tokio::test]
async fn order_placed_sends_order_received_with_pickup_and_bank_transfer_details() {
    let env = Env::new(DispatchMode::Inline);
    let order = env.orders().get_order(&guest_order()).await.unwrap();
    env.bus
        .publish(OrderPlaced {
            order_id: order.id.clone(),
            order_number: order.order_number.clone(),
            customer_id: None,
            grand_total_gross: order.totals.grand_total_gross,
            currency: order.totals.currency,
            occurred_at: order.placed_at,
        })
        .await;
    let contents = env.contents();
    assert_eq!(contents.len(), 1);
    let NotificationContent::OrderReceived {
        order: r,
        lines,
        total_gross,
        currency,
        delivery,
        payment,
    } = &contents[0]
    else {
        panic!("expected OrderReceived, got {:?}", contents[0]);
    };
    assert_eq!(r.number, order.order_number.value());
    assert_eq!(
        r.page,
        OrderPage::Guest {
            access_key: "demo-guest-order-0901".into()
        }
    );
    assert_eq!(lines.len(), order.lines.len());
    assert_eq!(
        lines[0].description,
        order.lines[0].product.category_name.get(Language::Cs)
    );
    assert_eq!(*total_gross, order.totals.grand_total_gross);
    assert_eq!(*currency, order.totals.currency);
    let DeliveryInfo::Pickup { place } = delivery else {
        panic!("pickup expected: {delivery:?}")
    };
    let prague = &sample_delivery_catalog::pickup_locations()[0];
    assert_eq!(place.name, prague.name.get(Language::Cs));
    assert!(
        matches!(payment, PaymentInfo::BankTransfer { .. }),
        "{payment:?}"
    );
    // sent inline, to the customer in their language
    let (_, recipient) = env.renderer.contents.lock().unwrap()[0].clone();
    assert_eq!(recipient.language, Language::Cs);
    assert_eq!(recipient.address.raw(), "lukas.dvorak@email.cz");
    assert_eq!(
        env.sent_ids(),
        vec![format!(
            "order/ord-seed-0901/placed/{}/email",
            order.placed_at.timestamp_millis()
        )]
    );
}

#[tokio::test]
async fn status_changes_the_customer_cares_about() {
    let env = Env::new(DispatchMode::Inline);
    let id = guest_order();
    let o = env.orders();
    o.accept_order(&id, &admin(), None, None).await.unwrap();
    o.confirm_payment_by_staff(&id, &admin(), None, None)
        .await
        .unwrap();
    o.put_on_hold(&id, &admin(), None, nes("Which paper?"))
        .await
        .unwrap();
    o.resume_from_hold(&id, &admin(), None, None).await.unwrap();
    o.advance_stage(&id, OrderStatus::InProduction {}, &admin(), None, None)
        .await
        .unwrap();
    o.advance_stage(&id, OrderStatus::ReadyForDispatch {}, &admin(), None, None)
        .await
        .unwrap();
    o.advance_stage(&id, OrderStatus::Completed {}, &admin(), None, None)
        .await
        .unwrap();

    let kinds: Vec<_> = env.contents().iter().map(|c| c.kind()).collect();
    use mp_notifications::NotificationKind::*;
    assert_eq!(
        kinds,
        vec![
            OrderAccepted,
            PaymentReceived,
            OrderOnHold,
            OrderResumed,
            ReadyForPickup
        ]
    );
    let contents = env.contents();
    match &contents[2] {
        NotificationContent::OrderOnHold { reason, .. } => assert_eq!(reason, "Which paper?"),
        other => panic!("{other:?}"),
    }
    match &contents[4] {
        NotificationContent::ReadyForPickup { place, .. } => {
            assert_eq!(
                place.as_ref().map(|p| p.name.clone()),
                Some(
                    sample_delivery_catalog::pickup_locations()[0]
                        .name
                        .get(Language::Cs)
                        .to_string()
                )
            )
        }
        other => panic!("{other:?}"),
    }
    let log = env.notifications.list_for_order(&id).await;
    assert_eq!(log.len(), 5);
    assert!(log.iter().all(|n| n.status == DeliveryStatus::Sent));
    assert!(
        env.sent_ids()
            .iter()
            .any(|i| i.starts_with("order/ord-seed-0901/status/OnHold-Accepted/")),
        "{:?}",
        env.sent_ids()
    );
    assert!(
        env.sent_ids()
            .iter()
            .any(|i| i.starts_with("order/ord-seed-0901/payment/Pending-Confirmed/")),
        "{:?}",
        env.sent_ids()
    );
}

#[tokio::test]
async fn courier_orders_hear_dispatched_not_ready_and_cancellations_are_sent() {
    let env = Env::new(DispatchMode::Inline);
    let courier = OrderId::unchecked("ord-seed-0904");
    let o = env.orders();
    o.advance_stage(
        &courier,
        OrderStatus::ReadyForDispatch {},
        &admin(),
        None,
        None,
    )
    .await
    .unwrap();
    assert!(env.contents().is_empty());
    o.advance_stage(&courier, OrderStatus::Dispatched {}, &admin(), None, None)
        .await
        .unwrap();
    o.cancel_by_staff(
        &OrderId::unchecked("ord-seed-0903"),
        &admin(),
        None,
        nes("Duplicate"),
    )
    .await
    .unwrap();
    let contents = env.contents();
    assert_eq!(contents.len(), 2);
    match &contents[0] {
        NotificationContent::OrderDispatched { order, service } => {
            assert_eq!(order.page, OrderPage::Account {});
            let order_view = o.get_order(&courier).await.unwrap();
            let expected = sample_delivery_catalog::courier_options_by_currency()
                [&order_view.totals.currency]
                .iter()
                .find(|c| {
                    matches!(&order_view.delivery, mp_ordering::DeliverySelection::Courier { service_id, .. } if service_id.value() == c.id.value())
                })
                .map(|c| c.name.get(Language::En).to_string());
            assert!(expected.is_some());
            assert_eq!(service, &expected);
        }
        other => panic!("{other:?}"),
    }
    match &contents[1] {
        NotificationContent::OrderCancelled { reason, .. } => assert_eq!(reason, "Duplicate"),
        other => panic!("{other:?}"),
    }
}

#[tokio::test]
async fn artwork_events_on_order_lines_notify_drafts_and_missing_lines_do_not() {
    let env = Env::new(DispatchMode::Inline);
    let at = mp_shared::time::now();
    env.bus
        .publish(ArtworkChangesRequested {
            artwork_id: ArtworkId::unchecked("art-seed-0901"),
            owner: ArtworkOwner::OrderLineRef {
                order_id: guest_order(),
                line_index: 0,
            },
            component_key: ComponentKey::main(),
            notes: nes("Please add 3 mm bleed."),
            occurred_at: at,
        })
        .await;
    env.bus
        .publish(ArtworkRejected {
            artwork_id: ArtworkId::unchecked("art-draft"),
            owner: ArtworkOwner::Draft {
                shopper: Shopper::guest(GuestId::unchecked("guest-1")),
            },
            component_key: ComponentKey::main(),
            rejected_by: admin(),
            reason: nes("No"),
            occurred_at: at,
        })
        .await;
    env.bus
        .publish(ArtworkRejected {
            artwork_id: ArtworkId::unchecked("art-x"),
            owner: ArtworkOwner::OrderLineRef {
                order_id: guest_order(),
                line_index: 7,
            },
            component_key: ComponentKey::main(),
            rejected_by: admin(),
            reason: nes("No"),
            occurred_at: at,
        })
        .await;
    env.bus
        .publish(ArtworkRejected {
            artwork_id: ArtworkId::unchecked("art-y"),
            owner: ArtworkOwner::OrderLineRef {
                order_id: OrderId::unchecked("ord-missing"),
                line_index: 0,
            },
            component_key: ComponentKey::main(),
            rejected_by: admin(),
            reason: nes("No"),
            occurred_at: at,
        })
        .await;
    let contents = env.contents();
    assert_eq!(contents.len(), 1);
    let order = env.orders().get_order(&guest_order()).await.unwrap();
    match &contents[0] {
        NotificationContent::ArtworkChangesRequested { item, notes, .. } => {
            assert_eq!(notes, "Please add 3 mm bleed.");
            let product = order.lines[0].product.category_name.get(Language::Cs);
            if order.lines[0].product.components.len() > 1 {
                assert!(item.starts_with(product));
            } else {
                assert_eq!(item, product);
            }
        }
        other => panic!("{other:?}"),
    }
    assert_eq!(
        env.sent_ids(),
        vec![format!(
            "order/ord-seed-0901/artwork/art-seed-0901/changes/{}/email",
            at.timestamp_millis()
        )]
    );
}

#[tokio::test]
async fn background_mode_only_enqueues() {
    let env = Env::new(DispatchMode::Background);
    env.orders()
        .accept_order(&guest_order(), &admin(), None, None)
        .await
        .unwrap();
    assert!(env.sent_ids().is_empty());
    let log = env.notifications.list_for_order(&guest_order()).await;
    assert_eq!(log.len(), 1);
    assert_eq!(log[0].status, DeliveryStatus::Pending);
    let report = env.notifications.dispatch_due().await;
    assert_eq!(report.sent, 1);
    assert_eq!(env.sent_ids().len(), 1);
}

#[tokio::test]
async fn staff_only_changes_send_nothing() {
    let env = Env::new(DispatchMode::Inline);
    env.orders()
        .add_internal_note(&guest_order(), &admin(), None, nes("Check the paper stock"))
        .await
        .unwrap();
    assert!(env.contents().is_empty());
}

#[test]
fn policy_maps_status_changes() {
    let held = OrderStatus::OnHold { reason: nes("r") };
    let p = CustomerNotificationPolicy::for_status_change;
    assert_eq!(
        p(
            &OrderStatus::Accepted {},
            &OrderStatus::Cancelled { reason: nes("x") }
        ),
        Some(StatusNotification::Cancelled { reason: "x".into() })
    );
    assert_eq!(
        p(&OrderStatus::Accepted {}, &held),
        Some(StatusNotification::OnHold { reason: "r".into() })
    );
    assert_eq!(
        p(&held, &OrderStatus::InProduction {}),
        Some(StatusNotification::Resumed)
    );
    assert_eq!(
        p(&OrderStatus::Confirmed {}, &OrderStatus::Accepted {}),
        Some(StatusNotification::Accepted)
    );
    assert_eq!(
        p(
            &OrderStatus::InProduction {},
            &OrderStatus::ReadyForDispatch {}
        ),
        Some(StatusNotification::ReadyForDispatch)
    );
    assert_eq!(
        p(
            &OrderStatus::ReadyForDispatch {},
            &OrderStatus::Dispatched {}
        ),
        Some(StatusNotification::Dispatched)
    );
    for to in [
        OrderStatus::InProduction {},
        OrderStatus::Completed {},
        OrderStatus::Confirmed {},
        OrderStatus::Placed {},
        OrderStatus::AwaitingPayment {},
    ] {
        assert_eq!(p(&OrderStatus::Accepted {}, &to), None, "{to:?}");
    }
}

#[test]
fn component_names() {
    let n = CustomerNotificationPolicy::component_name;
    assert_eq!(n(&ComponentKey::cover(), Language::Cs), "obálka");
    assert_eq!(n(&ComponentKey::cover(), Language::En), "cover");
    assert_eq!(n(&ComponentKey::body(), Language::En), "inner pages");
    assert_eq!(
        n(&ComponentKey::box_base(), Language::Cs),
        "spodní díl krabičky"
    );
    assert_eq!(n(&ComponentKey::back_print(), Language::En), "back");
    assert_eq!(
        n(&ComponentKey::unchecked("pocket"), Language::Cs),
        "pocket"
    );
}
