# mp-notifications

Rust port of `modules/notifications` — the customer-notification outbox:

| Rust | Scala |
|---|---|
| crate root (`model.rs`, `ports.rs`) | `01-c-core` `NotificationsApi.scala` |
| `core` (`RetryPolicy`, `NotificationDispatcher`, `core::queries`; private: repository port, `delivery` transitions, `NotificationServiceLive`) | `01-c-core` `core/NotificationsCore.scala` |
| `memory` | `02-o-memory` `NotificationsMemory` |
| `db` (+ `migrations/V1__notifications.sql`, verbatim) | `02-o-db` `NotificationsDb` / `PostgresNotificationRepository` |
| `templates` | `02-o-templates` `EmailNotificationRenderer`, `EmailTemplates`, `BrandingSettings`, `MoneyFormat` |
| `email` | `02-o-email` `EmailNotificationSender`, `EmailEnvelopeConfig` |
| serde derives | `modules/json/NotificationCodecs.scala` |

Not here: the EventBus ACL `02-i-events` (`CustomerNotificationHandler`, `DispatchMode`) → `mp-notifications-events`.

## Public API

Everything below is re-exported at the crate root unless a module path is given. All traits are `#[async_trait]`,
`Send + Sync`, shared as `Arc<dyn …>`.

### Model (wire types = `NotificationCodecs`)

- `NotificationId` (`string_id!`: trimmed, non-blank; `new`/`unchecked`/`value()`), JSON string.
- `NotificationChannel { Email, Sms, WhatsApp }`, `NotificationKind { OrderReceived, PaymentReceived, OrderAccepted,
  OrderOnHold, OrderResumed, ReadyForPickup, OrderDispatched, OrderCancelled, ArtworkChangesRequested, ArtworkRejected,
  LoginOtp }`, `DeliveryStatus { Pending, Sent, Failed }` — `named_enum!` (JSON strings; `ALL`, `name()`, `from_name()`).
- `RecipientAddress::{Email { address: EmailAddress }, Sms { phone: NonEmptyString }, WhatsApp { phone: NonEmptyString }}`
  with `channel()`, `raw() -> &str`, `parse(channel, raw) -> Result<_, String>`, `email(addr)`.
- `Recipient { name: String, language: Language, address: RecipientAddress }` — `Recipient::new(name, lang, addr)`,
  `channel()`.
- `OrderPage::{Account {}, Guest { access_key }}`, `OrderRef { number, page }` (`OrderRef::new`),
  `OrderLineSummary { description, quantity: i32, copies: i32 }`,
  `PickupPlace { name, address, opening_hours: Option<String> }`,
  `DeliveryInfo::{Pickup { place }, Courier { service, address }}`,
  `PaymentInfo::{BankTransfer { iban, bic: Option, account_holder, variable_symbol }, Card {}, OnAccount { due_days: Option<i32> }}`.
- `NotificationContent` (struct variants, `kind() -> NotificationKind`):
  - `OrderReceived { order: OrderRef, lines: Vec<OrderLineSummary>, total_gross: Money, currency: Currency, delivery: DeliveryInfo, payment: PaymentInfo }`
  - `PaymentReceived { order, amount: Money, currency: Currency }`
  - `OrderAccepted { order }`, `OrderOnHold { order, reason: String }`, `OrderResumed { order }`
  - `ReadyForPickup { order, place: Option<PickupPlace> }`, `OrderDispatched { order, service: Option<String> }`
  - `OrderCancelled { order, reason }`
  - `ArtworkChangesRequested { order, item: String, notes: String }`, `ArtworkRejected { order, item, reason }`
  - `LoginOtp { code: String, expires_in_minutes: i32 }` (delivered directly, never through the outbox)
- `RenderedMessage::{Email { subject, text, html }, Sms { text }, WhatsApp { template_name, language_code, parameters: Vec<String> }}`
  + `channel()`.
- `Notification { id, kind, channel, recipient, order_id: Option<OrderId>, message: RenderedMessage, status, attempts: i32,
  last_error: Option<String>, created_at: Instant, next_attempt_at: Option<Instant>, sent_at: Option<Instant> }`.
- `NotifyCmd { id: NotificationId, recipient: Recipient, order_id: Option<OrderId>, content: NotificationContent }`.
- `NotificationFilter { order_id, channel, limit: i32 }` (`Default`: no filter, limit 100).
- `DispatchReport { sent, retrying, failed: i32 }` — `new(s, r, f)`, `EMPTY`, `attempted()`.
- `NotificationError::{UnsupportedChannel { channel }, ChannelMismatch { expected, actual }, RenderFailed { channel, reason }}`
  — `message()` / `Display` = the Scala texts (checked against `NotificationError.messages.json`).
- `DeliveryError { message: String, permanent: bool }` — `DeliveryError::new(msg)` (transient, retried),
  `DeliveryError::permanent(msg)`.

### Module API — `NotificationService`

```rust
#[async_trait]
pub trait NotificationService: Send + Sync {
    /// Renders and stores as Pending; Ok(false) (nothing stored) when the id already exists.
    async fn enqueue(&self, cmd: &NotifyCmd) -> Result<bool, NotificationError>;
    /// Attempts every due notification (batch of 50): Sent, retry scheduled, or Failed.
    async fn dispatch_due(&self) -> DispatchReport;
    /// Delivery log of one order, newest first (max 100).
    async fn list_for_order(&self, order_id: &OrderId) -> Vec<Notification>;
    /// Newest first; Scala default limit = `DEFAULT_RECENT_LIMIT` (50).
    async fn list_recent(&self, limit: i32) -> Vec<Notification>;
}
```

`enqueue` fails with the renderer's error, or `ChannelMismatch` when the payload's channel differs from the
recipient's. Time comes from `mp_shared::time::now()` (honours `ManualClock`).

For the events ACL: build a `NotifyCmd` (id `order/<orderId>/<eventKey>/email`, recipient from the order's customer,
`order_id: Some(..)`) and call `enqueue`; with inline dispatch call `dispatch_due()` after an `Ok(true)`.

### Ports & implementations

- `NotificationRenderer::render(&self, &NotificationContent, &Recipient) -> Result<RenderedMessage, NotificationError>`
  - `templates::EmailNotificationRenderer::new(BrandingSettings)` / `::default()` — Email only, else `UnsupportedChannel`.
  - `RendererByChannel::new(iter of (NotificationChannel, Arc<dyn NotificationRenderer>))`, or
    `renderer_by_channel(…) -> Arc<dyn NotificationRenderer>` (unknown channel → `UnsupportedChannel`).
- `NotificationSender::send(&self, &OutboundNotification) -> Result<(), DeliveryError>`;
  `OutboundNotification { id, kind, recipient, message }` + `channel()` (= payload channel).
  - `LoggingNotificationSender` (unit struct; WARN log line `[DEV EMAIL] to=… id=… subject="…"\n<text>`,
    `LoggingNotificationSender::describe(&n)`), or `logging_sender() -> Arc<dyn NotificationSender>` (Scala
    `NotificationSender.logging`).
  - `SenderByChannel::new(iter)` / `sender_by_channel(iter) -> Arc<dyn NotificationSender>` (unknown channel →
    permanent `"No sender configured for channel <Channel>"`).
  - `email::EmailNotificationSender::new(Arc<dyn MailClient>, EmailEnvelopeConfig)` /
    `::with_default_envelope(client)`; `mail_message(&n)` exposes the translation. `EmailEnvelopeConfig { from: Mailbox,
    reply_to: Option<EmailAddress> }`, `Default` = `"PrintCraft Studio" <orders@printcraft.demo>`. Recipient name is
    trimmed (blank → no display name), header `X-Notification-Id`, `MailError` → `DeliveryError` (same `permanent`);
    non-email recipient/payload → permanent error without calling the client. Production wiring (Scala
    `MailConfig.notificationSender`): `sender_by_channel([(Email, Arc::new(EmailNotificationSender::new(FilteredMailClient::wrap(c, &suffixes), envelope)))])`.
- `templates::BrandingSettings { shop_name, storefront_url: Option<String> }` (`Default`: `"PrintCraft Studio"`, no URL;
  `new(shop, url)`; `order_url(&OrderPage)`), `templates::EmailTemplates::render(&content, &recipient, &branding) ->
  RenderedEmail { subject, text, html }` (`Into<RenderedMessage>`), `templates::money_format(Money, Currency, Language)`.

### Outbox constructors

- `memory::service(renderer: Arc<dyn NotificationRenderer>, sender: Arc<dyn NotificationSender>) -> Arc<dyn NotificationService>`
  (fresh in-memory outbox; sync fn), `memory::service_with(renderer, sender, RetryPolicy, batch_size)`.
- `db::service(db: Database, renderer, sender) -> Arc<dyn NotificationService>`,
  `db::service_with(db, renderer, sender, RetryPolicy, batch_size)`, `db::migrations() -> MigrationSet` (schema
  `notifications`, `V1__notifications.sql`).
- `RetryPolicy { max_attempts: i32, backoff: Vec<chrono::Duration> }` — `Default` = 6 attempts, 1 m, 5 m, 15 m, 1 h, 4 h;
  `delay_after(attempt)`. `DEFAULT_BATCH_SIZE` = 50.
- `core::queries::{due, search}` — reference semantics of the repository queries (Scala `NotificationQueries`).

### Background dispatcher

`NotificationDispatcher` (Scala `NotificationDispatcher.loop`, forked by `AppServer.run` every 2 s in the Postgres
runtime; in-memory runtimes dispatch inline instead):

- `NotificationDispatcher::run(service, interval: std::time::Duration)` — never completes; stop by dropping / aborting.
- `NotificationDispatcher::run_until(service, interval, shutdown: impl Future<Output = ()>)` — returns once `shutdown`
  completes (finishes a round in progress, cuts the sleep short). E.g.
  `mp_shared::time::spawn(NotificationDispatcher::run_until(svc, NotificationDispatcher::SERVER_INTERVAL, token.cancelled_owned()))`.
- Each round: `dispatch_due()`; WARN `Customer notifications: sent=… retrying=… failed=…` when something failed; a
  panicking round (e.g. database down) is logged at ERROR and the loop continues.

## Tests

`cargo test -p mp-notifications` (needs Docker/colima or `TEST_DATABASE_URL`):

- `src/core/tests.rs` — `NotificationsSpec` (idempotent enqueue, retry/backoff, permanent failure, channel routing,
  address parsing) + retry policy, logging sender, dispatcher loop (background send, panicking rounds, shutdown).
- `src/contract_tests.rs` — `NotificationRepositoryContractSpec` against the in-memory and the PostgreSQL outbox, plus
  an end-to-end Postgres service test (in-crate because the repository port is `pub(crate)`).
- `tests/wire_fixtures.rs` — every file of `rust/fixtures/notifications/` round-trips; `NotificationError.messages.json`
  texts equal `message()`.
- `tests/templates.rs` — `EmailNotificationRendererSpec`, plus **byte-exact** comparison with 192 e-mails and 80 money
  formats rendered by the real Scala code (`tests/golden/*.json`: every `NotificationContent` fixture + hand-made edge
  cases — multi-line/`\r` callouts, `|` margins, emoji labels, rounding, negative amounts — × EN/CS × with/without
  storefront URL), and one scenario mail from `RenderedMessage.json`.
- `tests/email_sender.rs` — `EmailNotificationSenderSpec`.

Regenerate the goldens with `tests/golden/generate.sh` (scala-cli over the Mill compile outputs in `out/`).

## Deviations from Scala

- **Sender panics** (Scala defects) become the transient error `"panic: <message>"` instead of
  `"<ExceptionClass>: <message>"`.
- `enqueue` takes `&NotifyCmd`; senders take `&OutboundNotification`; `list_recent` has no default argument
  (`DEFAULT_RECENT_LIMIT`).
- `NotificationRenderer.byChannel` / `NotificationSender.byChannel` / `NotificationSender.logging` are the structs
  `RendererByChannel` / `SenderByChannel` / `LoggingNotificationSender` and the functions `renderer_by_channel`,
  `sender_by_channel`, `logging_sender`.
- `EmailTemplates.render` returns `RenderedEmail` (a struct) instead of the enum case `RenderedMessage.Email`.
- The dispatcher is a future (`run` / `run_until`) instead of a `UIO[Nothing]`; graceful shutdown via `run_until`.
- `memory::service` is synchronous (Scala `UIO` only for the `Ref`); `NotificationsMemory.repository` is crate-private.
- `Notification` derives serde (camelCase, `None` omitted) although Scala has no codec for it — no wire use today.
- Java `String` semantics are emulated where the output depends on them: `trim` (chars `<= ' '`), `padTo` / `length`
  (UTF-16 units), `linesIterator` (`\n`, `\r`, `\r\n`), and `stripMargin` applied after interpolation.
