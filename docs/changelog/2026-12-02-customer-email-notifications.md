# 2026-12-02 — Customer E-mail Notifications

**PR:** stacked branches `t3/email-notifications-port` → `-2-order-language` → `-3-core` → `-4-event-handler` → `-5-postgres-outbox` → `-6-smtp`
**Author:** Claude (agent)
**Type:** feature

## Summary

Customers are now e-mailed about their orders: order received (with bank-transfer details), payment received,
accepted, on hold (with the reason), resumed, ready for pickup, dispatched, cancelled, and artwork that needs a new
upload or was rejected. Mails are in the language the customer shopped in (EN/CS). Locally they go to the log, to
`.eml`/`.html` files or to Mailpit; in production over SMTP. Design and decisions:
[analysis/customer-notifications.md](../analysis/customer-notifications.md).

## Changes Made

1. **Event foundation** — typed push handlers `EventBus.register(EventHandler[E](name)(handle))`: `E` is a class or
   union the handler declares, the bus runs only handlers whose `isApplicable(event)` is true (failures isolated,
   `publish` is `Unit < Async`);
   ordering's `OrderAccepted` / `OrderPutOnHold` / `OrderStageChanged` / `OrderCancelled` replaced by
   `OrderStatusChanged` + `OrderPaymentStatusChanged`, published by one `change()` helper for every mutation
   (System transitions were silent before); `ArtworkRejected` (reject used to publish `ArtworkChangesRequested`);
   review events carry the component.
2. **Order language** — `OrderCustomerSnapshot.language` (default `Cs`) from the storefront UI at checkout;
   `orders.customer_language` column (V1 migration edited).
3. **`notifications` core** — `NotificationContent` per mail kind, `EmailTemplates` (text + HTML, EN/CS),
   `NotificationService` outbox with `RetryPolicy`, `LoggingEmailSender`.
4. **Event handler** — `notifications/02-i-events` `CustomerNotificationHandler` + `CustomerNotificationPolicy`;
   in-memory outbox wired into `SampleShowcaseRuntime` (inline dispatch, browser console in the static demo);
   `notifications/02-o-email` `FileDropEmailSender`; `--mail=log|file`, `--mail-from`, `--storefront-url`.
5. **PostgreSQL outbox** — `notifications/02-o-db` + contract spec; postgres mode enqueues only and
   `NotificationDispatcher.loop` (in `Main`) sends every 5 s.
6. **SMTP** — `SmtpEmailSender` (Angus Mail 2.0.5), `--mail=smtp`, `SMTP_*` settings, `mailpit` compose service.

## Decisions & Rationale

- Own bounded context rather than code in ordering or the BFFs (spans contexts, own concerns: templates, log, retries).
- Event-driven rather than facade calls: one source of truth for every status change regardless of entry point;
  e-mail can never fail or roll back a business operation.
- Thin events + read-back through `OrderService` instead of fat events carrying presentation data.
- Outbox with delivery log rather than send-in-handler: retries, audit ("what did we tell the customer"), idempotent
  ids derived from the event.
- Templates in typed Scala instead of a template engine: exhaustive, compile-checked, cross-compiled.

## Issues Encountered

- Artwork mails silently missing: `Option.fold(())(effect)` discarded a `Unit < Async` (compiler warning only) —
  see troubleshooting.md.
- E2E ordering assertion was flaky: mails created in the same millisecond tie on `created_at`; tests assert the
  sender's order instead.

## Follow-up Items

- [ ] Backoffice order detail: show the delivery log, manual resend.
- [ ] Route the OTP sign-in code and B2B approval mails through `EmailSender`.
- [ ] Multi-instance dispatch (`FOR UPDATE SKIP LOCKED`) and a transactional outbox once there is a persistent event log.
