//! The public `notifications` model (Scala `NotificationsApi.scala`, root package `mpbuilder.notifications`) and its
//! wire encodings (`modules/json/NotificationCodecs.scala`).

use std::fmt;

use mp_shared::{Currency, EmailAddress, Instant, Language, Money, NonEmptyString, OrderId};
use serde::{Deserialize, Serialize};

// ── Identity ─────────────────────────────────────────────────────────────────

mp_shared::string_id! {
    /// Identifies one notification. Producers derive it from the event and channel that caused it (e.g.
    /// `order/ord-1/status/Accepted/1733130000000/email`), so handling the same event twice enqueues it once while
    /// fanning out one event across multiple channels stays distinct. Trimmed, non-blank
    /// (`"NotificationId must not be empty"`).
    pub NotificationId
}

// ── Channels & addressing ────────────────────────────────────────────────────

mp_shared::named_enum! {
    /// Delivery channels supported by the notifications context. Adding a provider for a channel requires only a
    /// [`NotificationRenderer`](crate::NotificationRenderer) and [`NotificationSender`](crate::NotificationSender)
    /// adapter — the core outbox is channel-agnostic. JSON: `"Email"`, `"Sms"`, `"WhatsApp"`.
    pub enum NotificationChannel { Email, Sms, WhatsApp }
}

/// Channel-specific destination address. JSON: `{"Email":{"address":…}}`, `{"Sms":{"phone":…}}`,
/// `{"WhatsApp":{"phone":…}}`.
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum RecipientAddress {
    Email { address: EmailAddress },
    Sms { phone: NonEmptyString },
    WhatsApp { phone: NonEmptyString },
}

impl RecipientAddress {
    pub fn channel(&self) -> NotificationChannel {
        match self {
            RecipientAddress::Email { .. } => NotificationChannel::Email,
            RecipientAddress::Sms { .. } => NotificationChannel::Sms,
            RecipientAddress::WhatsApp { .. } => NotificationChannel::WhatsApp,
        }
    }

    /// The address as text (e-mail address or phone number).
    pub fn raw(&self) -> &str {
        match self {
            RecipientAddress::Email { address } => address.value(),
            RecipientAddress::Sms { phone } | RecipientAddress::WhatsApp { phone } => phone.value(),
        }
    }

    /// Validates `raw` as an address of `channel` (Scala `RecipientAddress.parse`).
    pub fn parse(channel: NotificationChannel, raw: &str) -> Result<RecipientAddress, String> {
        match channel {
            NotificationChannel::Email => {
                EmailAddress::new(raw).map(|address| RecipientAddress::Email { address })
            }
            NotificationChannel::Sms => {
                NonEmptyString::new(raw).map(|phone| RecipientAddress::Sms { phone })
            }
            NotificationChannel::WhatsApp => {
                NonEmptyString::new(raw).map(|phone| RecipientAddress::WhatsApp { phone })
            }
        }
    }

    /// Convenience constructor for an e-mail address.
    pub fn email(address: EmailAddress) -> RecipientAddress {
        RecipientAddress::Email { address }
    }
}

/// Who receives a notification, in which language, and on which channel.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Recipient {
    pub name: String,
    pub language: Language,
    pub address: RecipientAddress,
}

impl Recipient {
    pub fn new(
        name: impl Into<String>,
        language: Language,
        address: RecipientAddress,
    ) -> Recipient {
        Recipient {
            name: name.into(),
            language,
            address,
        }
    }

    pub fn channel(&self) -> NotificationChannel {
        self.address.channel()
    }
}

// ── What happened (channel-agnostic domain facts) ────────────────────────────

/// Where the customer follows an order: under *My account* once signed in, or — a guest order — on the order's own
/// page, opened by the secret key of its link. JSON: `{"Account":{}}`, `{"Guest":{"accessKey":…}}`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum OrderPage {
    Account {},
    Guest { access_key: String },
}

/// Order as referenced from a notification.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OrderRef {
    pub number: String,
    pub page: OrderPage,
}

impl OrderRef {
    pub fn new(number: impl Into<String>, page: OrderPage) -> OrderRef {
        OrderRef {
            number: number.into(),
            page,
        }
    }
}

/// One ordered product: what it is and how many (prices are left to the order total, which includes shipping and
/// discounts).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OrderLineSummary {
    pub description: String,
    pub quantity: i32,
    pub copies: i32,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PickupPlace {
    pub name: String,
    pub address: String,
    pub opening_hours: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum DeliveryInfo {
    Pickup { place: PickupPlace },
    Courier { service: String, address: String },
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum PaymentInfo {
    /// Unpaid bank transfer: what the customer needs to pay.
    BankTransfer {
        iban: String,
        bic: Option<String>,
        account_holder: String,
        variable_symbol: String,
    },
    Card {},
    OnAccount {
        due_days: Option<i32>,
    },
}

/// What one notification is about. Each case carries only the (already localised) domain facts a channel renderer
/// needs, so the notifications context knows nothing about the contexts that trigger them.
/// JSON: `{"OrderReceived":{…}}`, `{"OrderAccepted":{"order":{…}}}`, ….
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum NotificationContent {
    OrderReceived {
        order: OrderRef,
        #[serde(default)]
        lines: Vec<OrderLineSummary>,
        total_gross: Money,
        currency: Currency,
        delivery: DeliveryInfo,
        payment: PaymentInfo,
    },
    PaymentReceived {
        order: OrderRef,
        amount: Money,
        currency: Currency,
    },
    OrderAccepted {
        order: OrderRef,
    },
    OrderOnHold {
        order: OrderRef,
        reason: String,
    },
    OrderResumed {
        order: OrderRef,
    },
    ReadyForPickup {
        order: OrderRef,
        place: Option<PickupPlace>,
    },
    OrderDispatched {
        order: OrderRef,
        service: Option<String>,
    },
    OrderCancelled {
        order: OrderRef,
        reason: String,
    },
    ArtworkChangesRequested {
        order: OrderRef,
        item: String,
        notes: String,
    },
    ArtworkRejected {
        order: OrderRef,
        item: String,
        reason: String,
    },
    /// Passwordless sign-in one-time code. Delivered directly (never stored in the persistent outbox).
    LoginOtp {
        code: String,
        expires_in_minutes: i32,
    },
}

impl NotificationContent {
    pub fn kind(&self) -> NotificationKind {
        match self {
            NotificationContent::OrderReceived { .. } => NotificationKind::OrderReceived,
            NotificationContent::PaymentReceived { .. } => NotificationKind::PaymentReceived,
            NotificationContent::OrderAccepted { .. } => NotificationKind::OrderAccepted,
            NotificationContent::OrderOnHold { .. } => NotificationKind::OrderOnHold,
            NotificationContent::OrderResumed { .. } => NotificationKind::OrderResumed,
            NotificationContent::ReadyForPickup { .. } => NotificationKind::ReadyForPickup,
            NotificationContent::OrderDispatched { .. } => NotificationKind::OrderDispatched,
            NotificationContent::OrderCancelled { .. } => NotificationKind::OrderCancelled,
            NotificationContent::ArtworkChangesRequested { .. } => {
                NotificationKind::ArtworkChangesRequested
            }
            NotificationContent::ArtworkRejected { .. } => NotificationKind::ArtworkRejected,
            NotificationContent::LoginOtp { .. } => NotificationKind::LoginOtp,
        }
    }
}

mp_shared::named_enum! {
    /// The case of a [`NotificationContent`] (JSON / DB `TEXT`: the case name).
    pub enum NotificationKind {
        OrderReceived, PaymentReceived, OrderAccepted, OrderOnHold, OrderResumed, ReadyForPickup, OrderDispatched,
        OrderCancelled, ArtworkChangesRequested, ArtworkRejected, LoginOtp
    }
}

// ── Rendered channel payload ─────────────────────────────────────────────────

/// Channel-specific message produced by a [`NotificationRenderer`](crate::NotificationRenderer) adapter and frozen in
/// the outbox (the JSONB `payload` column).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum RenderedMessage {
    /// Plain-text + inline-styled HTML e-mail body.
    Email {
        subject: String,
        text: String,
        html: String,
    },
    /// Short plain-text SMS body.
    Sms { text: String },
    /// Pre-approved WhatsApp Business template + positional parameters.
    WhatsApp {
        template_name: String,
        language_code: String,
        #[serde(default)]
        parameters: Vec<String>,
    },
}

impl RenderedMessage {
    pub fn channel(&self) -> NotificationChannel {
        match self {
            RenderedMessage::Email { .. } => NotificationChannel::Email,
            RenderedMessage::Sms { .. } => NotificationChannel::Sms,
            RenderedMessage::WhatsApp { .. } => NotificationChannel::WhatsApp,
        }
    }
}

// ── Outbox record ────────────────────────────────────────────────────────────

mp_shared::named_enum! {
    /// `Pending`: waiting for its first or next attempt (see [`Notification::next_attempt_at`]); `Failed`: given up
    /// (a permanent error or too many attempts).
    pub enum DeliveryStatus { Pending, Sent, Failed }
}

/// One customer notification in the outbox, rendered when it was enqueued; doubles as the delivery log.
/// (No Scala codec exists; the serde derive follows the `JsonSupport` conventions.)
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Notification {
    pub id: NotificationId,
    pub kind: NotificationKind,
    pub channel: NotificationChannel,
    pub recipient: Recipient,
    pub order_id: Option<OrderId>,
    pub message: RenderedMessage,
    pub status: DeliveryStatus,
    pub attempts: i32,
    pub last_error: Option<String>,
    pub created_at: Instant,
    pub next_attempt_at: Option<Instant>,
    pub sent_at: Option<Instant>,
}

/// What to enqueue: the recipient, the order it is about (for the per-order delivery log) and the typed content.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct NotifyCmd {
    pub id: NotificationId,
    pub recipient: Recipient,
    /// The order the notification is about, for the per-order delivery log.
    pub order_id: Option<OrderId>,
    pub content: NotificationContent,
}

/// Delivery-log query. `Default` = no filter, `limit` 100.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct NotificationFilter {
    pub order_id: Option<OrderId>,
    pub channel: Option<NotificationChannel>,
    pub limit: i32,
}

impl Default for NotificationFilter {
    fn default() -> Self {
        NotificationFilter {
            order_id: None,
            channel: None,
            limit: 100,
        }
    }
}

/// Outcome of one [`NotificationService::dispatch_due`](crate::NotificationService::dispatch_due) round.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct DispatchReport {
    pub sent: i32,
    pub retrying: i32,
    pub failed: i32,
}

impl DispatchReport {
    pub const EMPTY: DispatchReport = DispatchReport {
        sent: 0,
        retrying: 0,
        failed: 0,
    };

    pub const fn new(sent: i32, retrying: i32, failed: i32) -> DispatchReport {
        DispatchReport {
            sent,
            retrying,
            failed,
        }
    }

    pub fn attempted(&self) -> i32 {
        self.sent + self.retrying + self.failed
    }
}

// ── Errors ───────────────────────────────────────────────────────────────────

/// Errors when rendering/enqueueing a notification (not delivery transport errors).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum NotificationError {
    UnsupportedChannel {
        channel: NotificationChannel,
    },
    ChannelMismatch {
        expected: NotificationChannel,
        actual: NotificationChannel,
    },
    RenderFailed {
        channel: NotificationChannel,
        reason: String,
    },
}

impl NotificationError {
    /// The Scala `message` text.
    pub fn message(&self) -> String {
        match self {
            NotificationError::UnsupportedChannel { channel } => {
                format!("No notification renderer configured for channel {channel}")
            }
            NotificationError::ChannelMismatch { expected, actual } => {
                format!("Renderer returned {actual} payload for {expected} recipient")
            }
            NotificationError::RenderFailed { channel, reason } => {
                format!("Failed to render {channel} notification: {reason}")
            }
        }
    }
}

impl fmt::Display for NotificationError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&self.message())
    }
}

impl std::error::Error for NotificationError {}

/// Why a notification could not be delivered. `permanent` errors (bad address, rejected message) are not retried.
#[derive(Debug, Clone, PartialEq, Eq, thiserror::Error)]
#[error("{message}")]
pub struct DeliveryError {
    pub message: String,
    pub permanent: bool,
}

impl DeliveryError {
    /// A transient (retryable) error — Scala `DeliveryError(message)`.
    pub fn new(message: impl Into<String>) -> DeliveryError {
        DeliveryError {
            message: message.into(),
            permanent: false,
        }
    }

    /// A permanent error: the notification is failed without retrying.
    pub fn permanent(message: impl Into<String>) -> DeliveryError {
        DeliveryError {
            message: message.into(),
            permanent: true,
        }
    }
}
