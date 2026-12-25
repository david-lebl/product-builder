# `modules/notifications` — Customer Notifications Outbox & Delivery

Channel-agnostic bounded context for transactional customer notifications (order lifecycle, payment confirmation, artwork review feedback, and passwordless OTP delivery).

For the complete business event catalog (which order/artwork transitions send messages, which are deliberately silent, and guest/account order links), see [docs/features/customer-notifications.md](../../docs/features/customer-notifications.md).

---

## Packages

| Package | Role |
|---|---|
| `01-c-core` (`@mpb/notifications-core`) | Domain & ports (zero templates, zero provider SDKs): `NotificationContent`, `RenderedMessage`, `NotificationService` (outbox), `RetryPolicy`, `NotificationDispatcher`, `NotificationRenderer` & `NotificationSender` ports (+ logging sender). |
| `02-o-templates` | `createEmailNotificationRenderer(branding)`: EN/CS e-mails (`EmailTemplates`: plain text + inline-styled HTML), `BrandingSettings` (`shopName`, `storefrontUrl`). Isomorphic: the browser demo renders the same mails. |
| `02-i-events` | Inbound `EventBus` ACL (`CustomerNotificationHandler` + `CustomerNotificationPolicy`): turns `ordering` and `artwork` events into notifications. |
| `02-o-db` | PostgreSQL outbox: `notifications.notifications` with channel, address, JSONB `payload` and a partial due-queue index. |
| `02-o-memory` | In-memory outbox; reference adapter of the repository contract test. |
| `02-o-email` | `createEmailNotificationSender`: `OutboundNotification` → `MailClient` of `@mpb/platform-mail`, `MailError` → `DeliveryError`. |

---

## Channel-agnostic core & outbox

- **Channels**: `NotificationChannel` (`Email | Sms | WhatsApp`) and `RecipientAddress`. `NotificationContent` holds typed, already localised facts; a `NotificationRenderer` turns them into a channel-specific `RenderedMessage`, frozen at enqueue time; a `NotificationSender` delivers it. Both are composed with `byChannel({ Email: … })`, so a new channel needs only one adapter of each.
- **Outbox**: `enqueue(cmd)` renders and inserts the message as `Pending` under a deterministic `NotificationId` (`order/<orderId>/<eventKey>/email`), so handling an event twice is harmless. `dispatchDue()` sends what is due and records `Sent`, schedules a retry (`RetryPolicy.default`: 6 attempts, after 1m, 5m, 15m, 1h, 4h) or marks `Failed` on a permanent `DeliveryError` or exhausted attempts. A sender that throws counts as a transient failure.
- **Background delivery**: `NotificationDispatcher.loop(service, intervalMs, signal)` runs rounds until the signal aborts and resolves once the running round is done.
- The table doubles as the per-order delivery log (`listForOrder`, `listRecent`).
- `LoginOtp` is delivered directly (`createNotificationOtpDelivery` in `apps/runtime/wiring`) and never stored in the outbox.

---

## `EventBus` ACL (`02-i-events`)

`CustomerNotificationHandler` is the only component that knows both `notifications` and the publishing contexts. Events stay thin (ids + transition); the handler reads customer, lines, pickup point or courier and bank details through `OrderService` and `CheckoutOptionsService`. It is registered once in `assembleApp` with a `DispatchMode`:

- `Inline`: dispatches right after enqueueing (in-memory runtimes, tests, browser demo).
- `Background`: leaves delivery to the server's `NotificationDispatcher` loop.

---

## Local Dev Mail Setup

Mail transport lives in `platform/mail` and is selected via `MAIL` (see `ConfigReaders` in `apps/server/prod`):

| `MAIL` value | Adapter / Client | Behavior |
|---|---|---|
| `log` (default) | `NotificationSender.logging` | Logs every rendered notification as a warning. |
| `file` (dev servers only) | E-mail sender → `createFileDropMailClient` | Writes each e-mail as `.eml` + `.html` files into a local directory (`MAIL_DIR`, default `./data/mail`) to inspect in a browser or mail client. |
| `smtp` | E-mail sender → `createSmtpClient` | Sends over SMTP (STARTTLS/TLS, optional auth). |

To test real SMTP delivery locally with **Mailpit**:

```bash
docker compose up -d mailpit
# Web UI: http://localhost:8025 (SMTP on localhost:1025)
MAIL=smtp SMTP_HOST=localhost SMTP_PORT=1025 SMTP_SECURITY=plain pnpm dev:server
```

---

## Testing

```bash
pnpm vitest run modules/notifications   # Docker (or TEST_DATABASE_URL) for the outbox contract test
```
