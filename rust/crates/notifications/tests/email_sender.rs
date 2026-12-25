//! Port of `02-o-email` `EmailNotificationSenderSpec`.

use std::collections::BTreeMap;
use std::sync::{Arc, Mutex};

use async_trait::async_trait;
use mp_notifications::email::*;
use mp_notifications::*;
use mp_platform_mail::{MailClient, MailError, MailMessage, Mailbox};
use mp_shared::{EmailAddress, Language, NonEmptyString};
use pretty_assertions::assert_eq;

struct RecordingMailClient {
    outcome: Result<(), MailError>,
    sent: Mutex<Vec<MailMessage>>,
}

impl RecordingMailClient {
    fn new(outcome: Result<(), MailError>) -> Arc<RecordingMailClient> {
        Arc::new(RecordingMailClient {
            outcome,
            sent: Mutex::new(Vec::new()),
        })
    }

    fn sent(&self) -> Vec<MailMessage> {
        self.sent.lock().unwrap().clone()
    }
}

#[async_trait]
impl MailClient for RecordingMailClient {
    async fn send(&self, message: &MailMessage) -> Result<(), MailError> {
        self.sent.lock().unwrap().push(message.clone());
        self.outcome.clone()
    }
}

fn email_notification() -> OutboundNotification {
    OutboundNotification {
        id: NotificationId::unchecked("order/ord-7/status/Accepted/1/email"),
        kind: NotificationKind::OrderAccepted,
        recipient: Recipient::new(
            "  Jana Nováková  ",
            Language::Cs,
            RecipientAddress::Email {
                address: EmailAddress::unchecked("jana@example.cz"),
            },
        ),
        message: RenderedMessage::Email {
            subject: "Objednávka ORD-7 přijata".into(),
            text: "Dobrý den, objednávka byla přijata.".into(),
            html: "<p>Dobrý den, objednávka byla přijata.</p>".into(),
        },
    }
}

#[tokio::test]
async fn translates_an_email_notification_to_a_mail_message_with_envelope_defaults_and_x_notification_id()
 {
    let client = RecordingMailClient::new(Ok(()));
    let envelope = EmailEnvelopeConfig {
        from: Mailbox::named(EmailAddress::unchecked("orders@shop.test"), "PrintCraft"),
        reply_to: Some(EmailAddress::unchecked("support@shop.test")),
    };
    let sender = EmailNotificationSender::new(client.clone(), envelope.clone());

    assert_eq!(sender.send(&email_notification()).await, Ok(()));
    let sent = client.sent();
    assert_eq!(sent.len(), 1);
    let msg = &sent[0];
    assert_eq!(msg.from, envelope.from);
    assert_eq!(
        msg.to,
        Mailbox::named(EmailAddress::unchecked("jana@example.cz"), "Jana Nováková")
    );
    assert_eq!(msg.reply_to, envelope.reply_to);
    assert_eq!(msg.subject, "Objednávka ORD-7 přijata");
    assert_eq!(msg.text, "Dobrý den, objednávka byla přijata.");
    assert_eq!(msg.html, "<p>Dobrý den, objednávka byla přijata.</p>");
    assert_eq!(
        msg.headers,
        BTreeMap::from([(
            "X-Notification-Id".to_string(),
            "order/ord-7/status/Accepted/1/email".to_string()
        )])
    );
}

#[tokio::test]
async fn omits_recipient_display_name_when_blank() {
    let client = RecordingMailClient::new(Ok(()));
    let sender = EmailNotificationSender::with_default_envelope(client.clone());
    let mut blank = email_notification();
    blank.recipient.name = "   ".into();

    assert_eq!(sender.send(&blank).await, Ok(()));
    assert_eq!(client.sent()[0].to.name, None);
    assert_eq!(client.sent()[0].from, EmailEnvelopeConfig::default().from);
    assert_eq!(
        client.sent()[0].from,
        Mailbox::named(
            EmailAddress::unchecked("orders@printcraft.demo"),
            "PrintCraft Studio"
        )
    );
}

#[tokio::test]
async fn maps_permanent_and_transient_mail_error_to_delivery_error_preserving_permanence() {
    let perm = RecordingMailClient::new(Err(MailError::permanent("550 no such user")));
    let trans = RecordingMailClient::new(Err(MailError::new("451 try again")));

    let p = EmailNotificationSender::with_default_envelope(perm)
        .send(&email_notification())
        .await;
    let t = EmailNotificationSender::with_default_envelope(trans)
        .send(&email_notification())
        .await;

    assert_eq!(p, Err(DeliveryError::permanent("550 no such user")));
    assert_eq!(t, Err(DeliveryError::new("451 try again")));
}

#[tokio::test]
async fn rejects_non_email_recipient_or_payload_as_a_permanent_delivery_error_without_calling_mail_client()
 {
    let client = RecordingMailClient::new(Ok(()));
    let sender = EmailNotificationSender::with_default_envelope(client.clone());
    let sms_notification = OutboundNotification {
        id: NotificationId::unchecked("order/ord-7/status/Accepted/1/sms"),
        kind: NotificationKind::OrderAccepted,
        recipient: Recipient::new(
            "Jana",
            Language::Cs,
            RecipientAddress::Sms {
                phone: NonEmptyString::unchecked("+420123456789"),
            },
        ),
        message: RenderedMessage::Sms {
            text: "Objednávka přijata".into(),
        },
    };
    let mut mismatched = email_notification();
    mismatched.message = RenderedMessage::Sms {
        text: "Objednávka přijata".into(),
    };

    let r1 = sender.send(&sms_notification).await;
    let r2 = sender.send(&mismatched).await;

    assert!(r1.as_ref().is_err_and(|e| e.permanent));
    assert_eq!(
        r2,
        Err(DeliveryError::permanent(
            "EmailNotificationSender cannot deliver recipient channel Email with Sms payload"
        ))
    );
    assert!(client.sent().is_empty());
}
