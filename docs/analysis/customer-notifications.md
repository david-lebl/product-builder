# Customer E-mail Notifications

> Decision record and design for telling customers, by e-mail, what happens to their orders: order received,
> payment received, accepted, on hold, ready for pickup, dispatched, cancelled, and artwork that has to be
> re-uploaded. Covers which component owns notifications, how they are triggered, how they are rendered and
> delivered, and how developers see them locally.

## What the customer needs to hear about

Derived from the order lifecycle (`OrderStatus`), the payment record (`PaymentStatus`) and artwork review
(`ArtworkStatus`). "Action" marks messages that ask the customer to do something.

| # | Trigger | E-mail | Notes |
|---|---|---|---|
| 1 | `OrderPlaced` | **Order received** | order number, lines, totals, delivery; bank-transfer details (IBAN, variable symbol, amount) while unpaid |
| 2 | payment `→ Confirmed` | **Payment received** | not for on-account invoices placed as unpaid → they get it when staff mark them paid |
| 3 | status `→ Accepted` | **Order accepted** | artwork checked, production is scheduled |
| 4 | status `→ OnHold(reason)` | **Order on hold** (action) | carries the staff reason ("please confirm the colour…") |
| 5 | status `OnHold → *` | **Order resumed** | |
| 6 | status `→ ReadyForDispatch` + shop pickup | **Ready for pickup** | courier orders skip it — *Dispatched* follows |
| 7 | status `→ Dispatched` | **Order dispatched** | |
| 8 | status `→ Cancelled(reason)` | **Order cancelled** | carries the reason |
| 9 | `ArtworkChangesRequested` on an order line | **New artwork needed** (action) | staff notes + which product line |
| 10 | `ArtworkRejected` on an order line | **Artwork rejected** (action) | reason |

Deliberately **silent**: `InProduction` (the *accepted* mail already says production is next), `Completed`
(after pickup/delivery it is noise), artwork approval (an order-level *accepted* follows), staff-only edits
(internal notes, spec notes, line edits) and draft artwork (no order yet).

Not covered yet, natural next steps on the same component: the passwordless sign-in code (`OtpDeliveryPort`
currently logs it), B2B account approval (`CustomerApproved`), a *new order* alert to the shop's inbox, and
per-customer opt-out of non-transactional messages.

## Decision 1 — a `notifications` bounded context

E-mails span several contexts (ordering, artwork, later identity and customers), and they bring their own
concerns: templates in two languages, a delivery log, retries, provider configuration. None of that belongs in
`ordering` or `artwork`, and putting it in a BFF facade would duplicate it between storefront and backoffice.

So notifications become their own context with the usual layout:

| Module | Role |
|---|---|
| `backend/notifications/01-c-core` (JVM + JS) | notification model, typed message content, EN/CS templates (subject, text, HTML), the outbox service, ports `EmailSender` and `NotificationRepository` |
| `backend/notifications/02-i-events` (JVM + JS) | **inbound** adapter: subscribes to ordering & artwork events and turns them into notifications (the ACL — the only place that knows both sides) |
| `backend/notifications/02-o-db` (JVM) | PostgreSQL outbox (`notifications.notifications`) |
| `backend/notifications/02-o-email` (JVM) | delivery adapters: SMTP (Jakarta Mail / Angus) and a local file drop |
| `backend/sample` | in-memory outbox, recording sender, wiring into `SampleShowcaseRuntime` |

The core depends only on `shared` — like every other core it does not know orders or artwork exist.

## Decision 2 — event-driven, not direct calls

Two ways to trigger a mail:

1. **Direct calls** — after `acceptOrder` the backoffice facade calls `notifications.orderAccepted(...)`.
2. **Domain events** — `ordering` / `artwork` already publish events on the in-process `EventBus`; a
   notifications handler subscribes and decides what to send.

We use **events**:

- **One source of truth.** Status changes enter through the storefront facade, the backoffice facade, `System`
  transitions (`markInProduction`, future manufacturing callbacks) and payment webhooks. With direct calls each
  entry point has to remember to notify; with events the context that *changes* the state announces it once.
- **Business operations never fail or slow down because of e-mail.** The handler only *enqueues* (see 3); an
  SMTP outage cannot roll back an accepted order.
- **The bus was built for this** (`shared.EventBus`: "inbound event adapters (`02-i-events`) subscribe to events
  from other contexts without introducing compile-time dependencies between `01-c-core` modules") but nothing
  consumed it yet.

What that required in the existing contexts (PR 1):

- **Push handlers on the `EventBus`.** It only had pull-style buffered subscriptions (used by tests). It now has
  `register(EventHandler[E](name)(handle))`, where `E` is the event type the handler declares — one class, a
  parent, or a union such as `OrderPlaced | OrderStatusChanged` (Kyo `ConcreteTag`, works on JVM and Scala.js).
  `publish` asks each handler `isApplicable(event)` and runs only the ones that match, in registration order, so a
  handler receives exactly its own events (no catch-all `case _`, no casts). Handler names are unique (a second
  `register` under a taken name fails with `HandlerAlreadyRegistered`), so a log line always points at one handler.
  A failing handler is logged and isolated so it can never fail the publisher. Buffered subscriptions remain as
  package-private test support, built on the same mechanism.
- **Complete, uniform ordering events.** Status changes were announced unevenly (`OrderAccepted`,
  `OrderPutOnHold`, `OrderStageChanged`, `OrderCancelled`; nothing for `System` transitions, resume published as
  a stage change, payment changes only when they flipped the status). They are replaced by one
  `OrderStatusChanged(from, to, actor, note)` published for **every** transition, plus
  `OrderPaymentStatusChanged`, both emitted by a single commit helper in `OrderServiceLive`.
- **`ArtworkRejected`.** `reject` used to publish `ArtworkChangesRequested`.

Events stay *thin* (ids + what changed). The handler reads the details it needs (customer e-mail, lines,
delivery, payment instructions) from the publishing context's public API (`OrderService.getOrder`,
`CheckoutOptionsService`) — so events do not grow presentation fields and the mail shows the current order.

## Decision 3 — an outbox with a delivery log

The handler never talks to SMTP. It renders the message and **stores** it as a `Notification`
(`Pending`); a dispatcher sends pending ones and records `Sent` or `Failed(attempts, error)` with retries and
backoff, giving up after a maximum number of attempts.

- Delivery problems (provider down, rate limit) are retried instead of lost.
- The log answers "what did we tell this customer and when?" — per order, for staff.
- A dedup key (`event id`) makes re-processing an event harmless.
- Rendering at enqueue time freezes the mail as it was meant at the moment of the event.

**Known limitation:** the order write and the notification write are separate (in-process bus, separate
repositories), so a crash between them loses that one mail. A transactional outbox would need the event
written in the same database transaction as the order; that is worth doing once the platform has a persistent
event log, not for this first version.

Dispatch runs:

- **API server, PostgreSQL mode:** handlers only enqueue (`DispatchMode.Background`); `NotificationDispatcher.loop`
  (started by `Main`) sends due mails every 5 s and drives retries.
- **In-memory runtimes (`--storage=memory`, static demo, tests):** inline, right after enqueue
  (`DispatchMode.Inline`) — deterministic; on the server the same loop retries failures.

A single dispatcher per database is assumed. Several API instances would need to claim due rows
(`FOR UPDATE SKIP LOCKED`) before sending.

## Decision 4 — templates as typed Scala, EN + CS

Each mail kind is a case of `NotificationContent` (the data the mail needs, typed). `EmailTemplates.render(content,
language)` produces `RenderedEmail(subject, text, html)`. No template engine:

- compile-checked placeholders, exhaustive over kinds;
- cross-compiled — the browser demo renders the same mails;
- both languages side by side, like `Translations.scala`; a test asserts every kind renders in both.

HTML is deliberately simple (inline styles, one column, works in mail clients), always sent together with the
plain-text alternative.

The customer's language is recorded on the order (`OrderCustomerSnapshot.language`, taken from the storefront UI
at checkout), so mails come in the language the customer shopped in.

## Decision 5 — delivery adapters

`EmailSender` is the outbound port. Adapters:

| Adapter | Where | Use |
|---|---|---|
| `LoggingEmailSender` | core (cross-platform) | default for local dev & the static demo: one log line per mail |
| `FileDropEmailSender` | `02-o-email` (JVM) | writes each mail as `.eml` + `.html` into a folder (default `tmp/mail/`) to open in a browser / mail client |
| `SmtpEmailSender` | `02-o-email` (JVM) | production SMTP (STARTTLS/TLS, auth). Locally against **Mailpit** (`docker compose up -d mailpit`, UI on <http://localhost:8025>) |

Selected on the server with `--mail=log|file|smtp` (see `docs/running-the-platform.md`).

## Delivery stack (PRs)

1. Event foundation: `EventBus` push handlers, `OrderStatusChanged` / `OrderPaymentStatusChanged`,
   `ArtworkRejected`, this document.
2. Customer language recorded on orders.
3. `notifications` core: model, templates, outbox service, ports.
4. Event handler (ACL) + in-memory wiring (sample runtime, `--storage=memory`, static demo) + log/file adapters.
5. PostgreSQL outbox + background dispatcher in the API server.
6. SMTP adapter, `--mail=smtp` configuration, Mailpit.

## Implementation map

| Piece | Where |
|---|---|
| Content, settings, ports, service API | `backend/notifications/01-c-core/…/NotificationsApi.scala` |
| EN/CS templates, money format | `backend/notifications/01-c-core/…/EmailTemplates.scala` |
| Outbox service, retry policy, dispatcher loop | `backend/notifications/01-c-core/…/core/NotificationsCore.scala` |
| Event handler & policy (which change → which mail) | `backend/notifications/02-i-events/…/CustomerNotificationHandler.scala` |
| PostgreSQL outbox | `backend/notifications/02-o-db/` (`V1__notifications.sql`) |
| SMTP & file-drop senders | `backend/notifications/02-o-email/` |
| In-memory outbox & wiring | `backend/sample/…/notifications/sample/InMemoryNotificationRepository.scala` |
| Server wiring & `--mail` | `backend/app/…/AppRuntime.scala`, `AppConfig.scala`, `Main.scala` |

## Next steps

- Show the delivery log on the backoffice order detail ("e-mails sent to the customer") and allow a manual resend.
- Route the sign-in code (`OtpDeliveryPort`) and B2B account approval through the same sender.
- A *new order* alert to the shop's inbox; per-customer opt-out of non-essential mails.
