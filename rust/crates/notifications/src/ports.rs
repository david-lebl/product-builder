//! Ports of the `notifications` context (Scala `NotificationsApi.scala`): the [`NotificationService`] module API,
//! the outbound [`NotificationRenderer`] / [`NotificationSender`] ports, their channel routers and the
//! [`LoggingNotificationSender`].

use std::collections::HashMap;
use std::sync::Arc;

use async_trait::async_trait;
use mp_shared::OrderId;

use crate::model::*;

// ── Outbound port: message rendering ─────────────────────────────────────────

/// Renders typed [`NotificationContent`] into a channel-specific [`RenderedMessage`].
///
/// Template copy, localisation and markup live in outbound adapters (e.g. [`crate::templates`]), never in the core.
#[async_trait]
pub trait NotificationRenderer: Send + Sync {
    async fn render(
        &self,
        content: &NotificationContent,
        recipient: &Recipient,
    ) -> Result<RenderedMessage, NotificationError>;
}

/// Routes rendering to the adapter registered for the recipient's channel (Scala `NotificationRenderer.byChannel`);
/// an unregistered channel fails with [`NotificationError::UnsupportedChannel`].
pub struct RendererByChannel {
    renderers: HashMap<NotificationChannel, Arc<dyn NotificationRenderer>>,
}

impl RendererByChannel {
    pub fn new(
        renderers: impl IntoIterator<Item = (NotificationChannel, Arc<dyn NotificationRenderer>)>,
    ) -> RendererByChannel {
        RendererByChannel {
            renderers: renderers.into_iter().collect(),
        }
    }
}

#[async_trait]
impl NotificationRenderer for RendererByChannel {
    async fn render(
        &self,
        content: &NotificationContent,
        recipient: &Recipient,
    ) -> Result<RenderedMessage, NotificationError> {
        match self.renderers.get(&recipient.channel()) {
            Some(renderer) => renderer.render(content, recipient).await,
            None => Err(NotificationError::UnsupportedChannel {
                channel: recipient.channel(),
            }),
        }
    }
}

/// Scala `NotificationRenderer.byChannel(map)` as a shared trait object.
pub fn renderer_by_channel(
    renderers: impl IntoIterator<Item = (NotificationChannel, Arc<dyn NotificationRenderer>)>,
) -> Arc<dyn NotificationRenderer> {
    Arc::new(RendererByChannel::new(renderers))
}

// ── Outbound port: channel delivery ──────────────────────────────────────────

/// What a [`NotificationSender`] delivers.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct OutboundNotification {
    pub id: NotificationId,
    pub kind: NotificationKind,
    pub recipient: Recipient,
    pub message: RenderedMessage,
}

impl OutboundNotification {
    /// The channel of the rendered payload.
    pub fn channel(&self) -> NotificationChannel {
        self.message.channel()
    }
}

/// Delivers one rendered notification over its channel. `Err(DeliveryError { permanent: false, .. })` is retried by
/// the outbox; a panic counts as a transient error too.
#[async_trait]
pub trait NotificationSender: Send + Sync {
    async fn send(&self, notification: &OutboundNotification) -> Result<(), DeliveryError>;
}

/// Routes each outbound notification to the sender registered for its (payload) channel (Scala
/// `NotificationSender.byChannel`); an unregistered channel fails permanently with
/// `"No sender configured for channel <Channel>"`.
pub struct SenderByChannel {
    senders: HashMap<NotificationChannel, Arc<dyn NotificationSender>>,
}

impl SenderByChannel {
    pub fn new(
        senders: impl IntoIterator<Item = (NotificationChannel, Arc<dyn NotificationSender>)>,
    ) -> SenderByChannel {
        SenderByChannel {
            senders: senders.into_iter().collect(),
        }
    }
}

#[async_trait]
impl NotificationSender for SenderByChannel {
    async fn send(&self, notification: &OutboundNotification) -> Result<(), DeliveryError> {
        match self.senders.get(&notification.channel()) {
            Some(sender) => sender.send(notification).await,
            None => Err(DeliveryError::permanent(format!(
                "No sender configured for channel {}",
                notification.channel()
            ))),
        }
    }
}

/// Scala `NotificationSender.byChannel(map)` as a shared trait object.
pub fn sender_by_channel(
    senders: impl IntoIterator<Item = (NotificationChannel, Arc<dyn NotificationSender>)>,
) -> Arc<dyn NotificationSender> {
    Arc::new(SenderByChannel::new(senders))
}

/// Scala `NotificationSender.logging`: logs each notification instead of sending it — the default for local
/// development and the static demo.
pub fn logging_sender() -> Arc<dyn NotificationSender> {
    Arc::new(LoggingNotificationSender)
}

/// Logs each notification at WARN (like dev OTP delivery) so it shows with the server's default log level:
/// `[DEV EMAIL] to=<address> id=<id> subject="<subject>"\n<text>` (SMS: the text; WhatsApp:
/// `template=<t> lang=<l> params=[a, b]`).
#[derive(Debug, Clone, Copy, Default)]
pub struct LoggingNotificationSender;

impl LoggingNotificationSender {
    /// The logged line.
    pub fn describe(notification: &OutboundNotification) -> String {
        let header = format!(
            "[DEV {}] to={} id={}",
            notification.channel().name().to_uppercase(),
            notification.recipient.address.raw(),
            notification.id.value()
        );
        let detail = match &notification.message {
            RenderedMessage::Email { subject, text, .. } => {
                format!("subject=\"{subject}\"\n{text}")
            }
            RenderedMessage::Sms { text } => text.clone(),
            RenderedMessage::WhatsApp {
                template_name,
                language_code,
                parameters,
            } => format!(
                "template={template_name} lang={language_code} params=[{}]",
                parameters.join(", ")
            ),
        };
        format!("{header} {detail}")
    }
}

#[async_trait]
impl NotificationSender for LoggingNotificationSender {
    async fn send(&self, notification: &OutboundNotification) -> Result<(), DeliveryError> {
        tracing::warn!("{}", LoggingNotificationSender::describe(notification));
        Ok(())
    }
}

// ── Inbound port (Module API) ────────────────────────────────────────────────

/// The customer-notification outbox (module API).
#[async_trait]
pub trait NotificationService: Send + Sync {
    /// Renders the notification and stores it as `Pending`. Returns `false` (and stores nothing) when a notification
    /// with the same id already exists.
    async fn enqueue(&self, cmd: &NotifyCmd) -> Result<bool, NotificationError>;

    /// Attempts every notification that is due: marks it `Sent`, schedules a retry, or gives up.
    async fn dispatch_due(&self) -> DispatchReport;

    /// The delivery log of one order, newest first.
    async fn list_for_order(&self, order_id: &OrderId) -> Vec<Notification>;

    /// The newest `limit` notifications (Scala default: [`DEFAULT_RECENT_LIMIT`]).
    async fn list_recent(&self, limit: i32) -> Vec<Notification>;
}

/// The Scala default of `NotificationService.listRecent(limit)`.
pub const DEFAULT_RECENT_LIMIT: i32 = 50;
