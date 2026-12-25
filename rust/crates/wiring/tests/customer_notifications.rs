//! Port of `CustomerNotificationsSpec`: storefront checkout and backoffice actions → domain events → outbox →
//! sender.

mod common;

use std::collections::BTreeMap;
use std::sync::{Arc, Mutex};

use async_trait::async_trait;
use common::*;
use mp_demo_data::{sample_delivery_catalog, sample_identity};
use mp_identity::LoginIdentifier;
use mp_notifications::templates::{BrandingSettings, EmailNotificationRenderer};
use mp_notifications::{
    DeliveryError, DeliveryStatus, NotificationChannel, NotificationKind, NotificationSender,
    OutboundNotification, RenderedMessage,
};
use mp_ordering::{DeliveryOptionChoice, OrderCustomerSnapshot, OrderStatus, PaymentMethod};
use mp_shared::{ArtworkId, Currency, CustomerSegment, Language, OrderId};
use mp_storefront::{CheckoutSource, QuickOrderItem, SubmitCheckoutCmd};
use mp_wiring::{SampleShowcaseRuntime, ShowcaseOptions, ShowcaseRuntime};
use pretty_assertions::assert_eq;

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

impl RecordingSender {
    fn get(&self) -> Vec<OutboundNotification> {
        self.sent.lock().unwrap().clone()
    }
}

struct Mail {
    subject: String,
    text: String,
}

fn email_of(n: &OutboundNotification) -> Mail {
    match &n.message {
        RenderedMessage::Email { subject, text, .. } => Mail {
            subject: subject.clone(),
            text: text.clone(),
        },
        other => panic!("Expected RenderedMessage.Email, got {other:?}"),
    }
}

async fn fresh_runtime() -> (ShowcaseRuntime, Arc<RecordingSender>) {
    let sent = Arc::new(RecordingSender::default());
    let rt = SampleShowcaseRuntime::make(ShowcaseOptions {
        notification_renderer: Arc::new(EmailNotificationRenderer::new(BrandingSettings::new(
            "PrintCraft Studio",
            Some("https://shop.test".to_string()),
        ))),
        notification_sender: sent.clone(),
        ..ShowcaseOptions::default()
    })
    .await;
    (rt, sent)
}

async fn admin_token(rt: &ShowcaseRuntime) -> mp_identity::SessionToken {
    rt.backoffice
        .login_staff(
            &sample_identity::admin_employee_principal().email,
            &sample_identity::demo_employee_password(),
        )
        .await
        .unwrap()
        .session
        .token
}

#[tokio::test]
async fn a_guest_order_is_followed_by_mails_for_the_steps_the_customer_cares_about_in_their_language()
 {
    let (rt, sent) = fresh_runtime().await;
    let sf = &rt.storefront;
    let bo = &rt.backoffice;
    let admin = admin_token(&rt).await;
    let cat = sf.get_catalog().await;
    let item = QuickOrderItem::new(
        preset_cmd(&cat, &mp_seed::ids::business_cards(), None, "cfg-mail"),
        Currency::CZK,
    );
    let guest = sf.start_session().await;
    let confirm = sf
        .submit_checkout(
            guest.token(),
            SubmitCheckoutCmd {
                source: CheckoutSource::QuickSingleLine { item },
                customer: OrderCustomerSnapshot {
                    customer_id: None,
                    segment: CustomerSegment::Individual,
                    full_name: nes("Emma Brown"),
                    email: email("emma@example.com"),
                    phone: None,
                    company_name: None,
                    company_reg_no: None,
                    vat_id: None,
                    language: Language::En,
                },
                billing_address: addr("Spálená 12", "Praha", "11000", "CZ"),
                delivery_choice: DeliveryOptionChoice::ShopPickup {
                    location_id: sample_delivery_catalog::shop_prague_id(),
                },
                payment_method: PaymentMethod::BankTransferQR,
                promo_code: None,
                customer_note: None,
            },
        )
        .await
        .unwrap();
    let id = confirm.order.id.clone();
    let number = confirm.order.order_number.value().to_string();
    bo.accept_order(&admin, &id, None).await.unwrap();
    bo.confirm_order_payment(&admin, &id, None).await.unwrap();
    bo.put_order_on_hold(&admin, &id, nes("Which paper finish do you prefer?"))
        .await
        .unwrap();
    bo.resume_order_from_hold(&admin, &id, None).await.unwrap();
    bo.advance_order_stage(&admin, &id, OrderStatus::InProduction {}, None)
        .await
        .unwrap();
    bo.advance_order_stage(&admin, &id, OrderStatus::ReadyForDispatch {}, None)
        .await
        .unwrap();
    bo.advance_order_stage(&admin, &id, OrderStatus::Completed {}, None)
        .await
        .unwrap();
    let log = rt.notifications.list_for_order(&id).await;
    let mails = sent.get();

    // Mails sent in the same millisecond tie in the log, so the order is the sender's.
    let kind_of: BTreeMap<String, NotificationKind> = log
        .iter()
        .map(|n| (n.id.value().to_string(), n.kind))
        .collect();
    let sequence: Vec<NotificationKind> = mails.iter().map(|m| kind_of[m.id.value()]).collect();
    assert_eq!(
        sequence,
        vec![
            NotificationKind::OrderReceived,
            NotificationKind::OrderAccepted,
            NotificationKind::PaymentReceived,
            NotificationKind::OrderOnHold,
            NotificationKind::OrderResumed,
            NotificationKind::ReadyForPickup,
        ]
    );
    assert!(
        log.iter()
            .all(|n| n.status == DeliveryStatus::Sent && n.recipient.language == Language::En)
    );
    assert!(
        mails.len() == log.len()
            && mails
                .iter()
                .all(|m| m.recipient.address.raw() == "emma@example.com")
    );
    assert!(
        mails
            .iter()
            .all(|m| m.channel() == NotificationChannel::Email)
    );
    let received = email_of(&mails[0]);
    assert_eq!(
        received.subject,
        format!("We received your order {number} | PrintCraft Studio")
    );
    assert!(received.text.contains("Variable symbol") && received.text.contains("Account (IBAN)"));
    let link = format!(
        "https://shop.test/#/order/{}",
        confirm.order.access_key.as_ref().unwrap().value()
    );
    // Guests have no account: every mail links to the order's own page instead.
    assert!(mails.iter().all(|m| {
        let t = email_of(m).text;
        t.contains(&link) && !t.contains("#/account")
    }));
    assert!(received.text.contains("Keep this e-mail"));
    assert!(
        email_of(&mails[3])
            .text
            .contains("Which paper finish do you prefer?")
    );
    assert!(
        email_of(mails.last().unwrap())
            .subject
            .contains("ready for pickup")
    );
}

#[tokio::test]
async fn courier_dispatch_cancellation_and_artwork_review_reach_the_right_customers() {
    let (rt, sent) = fresh_runtime().await;
    let bo = &rt.backoffice;
    let admin = admin_token(&rt).await;
    let courier = OrderId::unchecked("ord-seed-0904"); // English customer, courier, in production
    bo.advance_order_stage(&admin, &courier, OrderStatus::ReadyForDispatch {}, None)
        .await
        .unwrap();
    bo.advance_order_stage(&admin, &courier, OrderStatus::Dispatched {}, None)
        .await
        .unwrap();
    bo.cancel_order(
        &admin,
        &OrderId::unchecked("ord-seed-0903"),
        nes("Duplicate of ORD-2026-0902"),
    )
    .await
    .unwrap();
    bo.request_artwork_changes(
        &admin,
        &ArtworkId::unchecked("art-seed-0901"),
        nes("Please add 3 mm bleed."),
    )
    .await
    .unwrap();
    bo.reject_artwork(
        &admin,
        &ArtworkId::unchecked("art-seed-0902"),
        nes("This is a different product."),
    )
    .await
    .unwrap();
    let recent = rt
        .notifications
        .list_recent(mp_notifications::DEFAULT_RECENT_LIMIT)
        .await;
    let mails = sent.get();

    let by_id: BTreeMap<String, _> = recent
        .iter()
        .map(|n| (n.id.value().to_string(), n.clone()))
        .collect();
    let kinds: Vec<(NotificationKind, Option<String>)> = mails
        .iter()
        .map(|m| &by_id[m.id.value()])
        .map(|n| (n.kind, n.order_id.as_ref().map(|o| o.value().to_string())))
        .collect();
    assert_eq!(
        kinds,
        vec![
            (
                NotificationKind::OrderDispatched,
                Some("ord-seed-0904".into())
            ),
            (
                NotificationKind::OrderCancelled,
                Some("ord-seed-0903".into())
            ),
            (
                NotificationKind::ArtworkChangesRequested,
                Some("ord-seed-0901".into())
            ),
            (
                NotificationKind::ArtworkRejected,
                Some("ord-seed-0902".into())
            ),
        ]
    );
    let [dispatched, cancelled, changes, rejected] = &mails[..] else {
        panic!("4 mails expected")
    };
    assert!(
        dispatched.recipient.address.raw() == "marie@graphicdesign.cz"
            && email_of(dispatched).subject.contains("is on its way")
    );
    assert!(
        email_of(dispatched)
            .text
            .contains("https://shop.test/#/account"),
        "registered customers get a link"
    );
    assert!(
        email_of(cancelled).subject.contains("byla zrušena")
            && email_of(cancelled)
                .text
                .contains("Duplicate of ORD-2026-0902")
    );
    assert!(
        changes.recipient.address.raw() == "lukas.dvorak@email.cz"
            && email_of(changes).text.contains("Please add 3 mm bleed.")
    );
    assert!(
        email_of(changes)
            .text
            .contains("Nahrát upravený soubor: https://shop.test/#/order/demo-guest-order-0901"),
        "guests upload the corrected file on their order's page"
    );
    assert!(
        email_of(rejected)
            .text
            .contains("This is a different product.")
    );
}

#[tokio::test]
async fn staff_only_changes_and_draft_artwork_send_nothing() {
    let (rt, sent) = fresh_runtime().await;
    let bo = &rt.backoffice;
    let admin = admin_token(&rt).await;
    bo.add_order_internal_note(
        &admin,
        &OrderId::unchecked("ord-seed-0901"),
        nes("Check the paper stock"),
    )
    .await
    .unwrap();
    bo.advance_order_stage(
        &admin,
        &OrderId::unchecked("ord-seed-0904"),
        OrderStatus::ReadyForDispatch {},
        None,
    )
    .await
    .unwrap();
    assert!(sent.get().is_empty());
}

#[tokio::test]
async fn otp_login_requests_email_the_6_digit_code_in_the_requested_language_without_storing_it_in_the_outbox()
 {
    let (rt, sent) = fresh_runtime().await;
    let ident = LoginIdentifier::Email {
        email: email("jan@printshoppro.cz"),
    };
    let ch_cs = rt
        .storefront
        .request_customer_otp(ident.clone(), Language::Cs)
        .await
        .unwrap();
    let ch_en = rt
        .storefront
        .request_customer_otp(ident, Language::En)
        .await
        .unwrap();
    let code_cs = rt.otp_inbox.code_for(&ch_cs.challenge_id).await.unwrap();
    let code_en = rt.otp_inbox.code_for(&ch_en.challenge_id).await.unwrap();
    let mails = sent.get();
    let outbox = rt
        .notifications
        .list_recent(mp_notifications::DEFAULT_RECENT_LIMIT)
        .await;

    assert_eq!(mails.len(), 2);
    let (cs_mail, en_mail) = (&mails[0], &mails[1]);
    assert!(
        cs_mail.kind == NotificationKind::LoginOtp
            && cs_mail.recipient.address.raw() == "jan@printshoppro.cz"
    );
    assert!(
        email_of(cs_mail).subject.contains("přihlašovací kód")
            && email_of(cs_mail).text.contains(code_cs.value())
    );
    assert!(
        en_mail.kind == NotificationKind::LoginOtp
            && en_mail.recipient.address.raw() == "jan@printshoppro.cz"
    );
    assert!(
        email_of(en_mail).subject.contains("sign-in code")
            && email_of(en_mail).text.contains(code_en.value())
    );
    assert!(
        outbox.is_empty(),
        "plaintext OTP codes must never be stored in the persistent outbox"
    );
}
