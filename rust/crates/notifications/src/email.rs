//! E-mail delivery adapter (Scala `02-o-email` `EmailNotificationSender`): translates channel-agnostic
//! [`OutboundNotification`]s onto the platform [`MailClient`] and maps [`MailError`](mp_platform_mail::MailError)
//! onto [`DeliveryError`] (keeping `permanent`).

use std::collections::BTreeMap;
use std::sync::Arc;

use async_trait::async_trait;
use mp_platform_mail::{MailClient, MailMessage, Mailbox};
use mp_shared::EmailAddress;

use crate::model::*;
use crate::ports::{NotificationSender, OutboundNotification};

/// Envelope defaults (sender and optional Reply-To) applied to outbound notification e-mails. `Default` = from
/// `"PrintCraft Studio" <orders@printcraft.demo>`, no Reply-To.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct EmailEnvelopeConfig {
    pub from: Mailbox,
    pub reply_to: Option<EmailAddress>,
}

impl Default for EmailEnvelopeConfig {
    fn default() -> Self {
        EmailEnvelopeConfig {
            from: Mailbox::named(
                EmailAddress::unchecked("orders@printcraft.demo"),
                "PrintCraft Studio",
            ),
            reply_to: None,
        }
    }
}

/// Thin outbound adapter delivering [`RenderedMessage::Email`] payloads to [`RecipientAddress::Email`] recipients
/// over a [`MailClient`], with an `X-Notification-Id` header. Anything else fails permanently without calling the
/// client.
pub struct EmailNotificationSender {
    client: Arc<dyn MailClient>,
    envelope: EmailEnvelopeConfig,
}

impl EmailNotificationSender {
    pub fn new(
        client: Arc<dyn MailClient>,
        envelope: EmailEnvelopeConfig,
    ) -> EmailNotificationSender {
        EmailNotificationSender { client, envelope }
    }

    /// With the default [`EmailEnvelopeConfig`].
    pub fn with_default_envelope(client: Arc<dyn MailClient>) -> EmailNotificationSender {
        EmailNotificationSender::new(client, EmailEnvelopeConfig::default())
    }

    /// The mail sent for `notification` (or the permanent error when it is not an e-mail).
    pub fn mail_message(
        &self,
        notification: &OutboundNotification,
    ) -> Result<MailMessage, DeliveryError> {
        match (&notification.recipient.address, &notification.message) {
            (
                RecipientAddress::Email { address },
                RenderedMessage::Email {
                    subject,
                    text,
                    html,
                },
            ) => {
                let name = notification.recipient.name.trim_matches(|c: char| c <= ' ');
                Ok(MailMessage {
                    from: self.envelope.from.clone(),
                    to: Mailbox {
                        email: address.clone(),
                        name: (!name.is_empty()).then(|| name.to_string()),
                    },
                    reply_to: self.envelope.reply_to.clone(),
                    subject: subject.clone(),
                    text: text.clone(),
                    html: html.clone(),
                    headers: BTreeMap::from([(
                        "X-Notification-Id".to_string(),
                        notification.id.value().to_string(),
                    )]),
                })
            }
            (addr, msg) => Err(DeliveryError::permanent(format!(
                "EmailNotificationSender cannot deliver recipient channel {} with {} payload",
                addr.channel(),
                msg.channel()
            ))),
        }
    }
}

#[async_trait]
impl NotificationSender for EmailNotificationSender {
    async fn send(&self, notification: &OutboundNotification) -> Result<(), DeliveryError> {
        let message = self.mail_message(notification)?;
        self.client.send(&message).await.map_err(|e| DeliveryError {
            message: e.message,
            permanent: e.permanent,
        })
    }
}
