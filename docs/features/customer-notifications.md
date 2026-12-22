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

Links: with `STOREFRONT_URL` set, every mail links to where the customer follows the order — *My account* for
account orders, the order's own private page (`#/order/<key>`) for guest orders (`OrderRef.page`); a guest's
*new artwork needed* mail links straight to that page to upload. See [guest-order-link.md](guest-order-link.md).

The passwordless sign-in code (`LoginOtp`) uses the same renderer and sender, but is sent directly and never stored in the outbox.

Not covered yet: B2B account approval (`CustomerApproved`), a *new order* alert to the shop's inbox, and per-customer opt-out of
non-transactional messages.

## Decision 1 — a `notifications` bounded context

E-mails span several contexts (ordering, artwork, later identity and customers), and they bring their own
concerns: templates in two languages, a delivery log, retries, provider configuration. None of that belongs in
`ordering` or `artwork`, and putting it in a BFF facade would duplicate it between storefront and backoffice.

So notifications become their own context with the usual layout:

| Module | Role |
|---|---|
| `modules/notifications/01-c-core` | notification model, typed message content, the outbox service, dispatcher and retry policy, ports `NotificationRenderer`, `NotificationSender` and `NotificationRepository` |
| `modules/notifications/02-o-templates` | EN/CS e-mail templates (subject, text, HTML) |
| `modules/notifications/02-i-events` | **inbound** adapter: subscribes to ordering & artwork events and turns them into notifications (the ACL — the only place that knows both sides) |
| `modules/notifications/02-o-db` | PostgreSQL outbox (`notifications.notifications`) |
| `modules/notifications/02-o-email` | sends a rendered message through the `MailClient` of `platform/mail` (SMTP or files) |
| `modules/notifications/02-o-memory` | in-memory outbox |

The handler is registered once, by `assembleApp` (`apps/runtime/wiring`): inline dispatch in memory runtimes, background with PostgreSQL.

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
- **The bus was built for this** (`EventBus` in `modules/shared`): inbound adapters (`02-i-events`) react to other contexts without
  dependencies between `01-c-core` modules.

What that required in the existing contexts:

- **Push handlers on the `EventBus`.** `register(eventHandler(name, tags, handle))` lists the event `_tag`s the handler wants;
  `publish` runs only the matching handlers, in registration order. Handler names are unique (a second
  `register` under a taken name fails with `HandlerAlreadyRegistered`), so a log line always points at one handler.
  A failing handler is logged and isolated so it can never fail the publisher. `subscribe()` buffers events for tests.
- **Complete, uniform ordering events.** Status changes were announced unevenly (`OrderAccepted`,
  `OrderPutOnHold`, `OrderStageChanged`, `OrderCancelled`; nothing for `System` transitions, resume published as
  a stage change, payment changes only when they flipped the status). They are replaced by one
  `OrderStatusChanged(from, to, actor, note)` published for **every** transition, plus
  `OrderPaymentStatusChanged`, both emitted by the order service.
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

- **API server:** a background loop (`NotificationDispatcher.loop`) drains the outbox every few seconds (and right after enqueue).
- **In-memory runtimes (static demo, tests):** inline, right after enqueue — deterministic and no scheduler.

## Decision 4 — templates as typed code, EN + CS

Each mail kind is a case of `NotificationContent` (the data the mail needs, typed). `EmailTemplates` turns it into
subject, text and HTML (a `RenderedMessage`). No template engine:

- compile-checked placeholders, exhaustive over kinds;
- isomorphic — the browser demo renders the same mails;
- both languages side by side; a test asserts every kind renders in both.

HTML is deliberately simple (inline styles, one column, works in mail clients), always sent together with the
plain-text alternative.

The customer's language is recorded on the order (`OrderCustomerSnapshot.language`, taken from the storefront UI
at checkout), so mails come in the language the customer shopped in.

## Decision 5 — delivery adapters

`NotificationSender` is the outbound port. Choices:

| Adapter | Where | Use |
|---|---|---|
| `NotificationSender.logging` | core | default for local dev & the static demo: logs each mail |
| e-mail sender + `createFileDropMailClient` | `02-o-email`, `platform/mail` | writes each mail as `.eml` + `.html` into `MAIL_DIR` (default `./data/mail`) to open in a browser / mail client |
| e-mail sender + `createSmtpClient` | `02-o-email`, `platform/mail` | production SMTP (STARTTLS/TLS, auth). Locally against **Mailpit** (`docker compose up -d mailpit`, UI on <http://localhost:8025>) |

Selected on the server with `MAIL=log|file|smtp` (prod: `log|smtp`) (see [HOW_TO_RUN.md](../../HOW_TO_RUN.md)).
