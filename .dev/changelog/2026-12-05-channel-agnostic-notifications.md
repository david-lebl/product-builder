# 2026-12-05 — Channel-Agnostic Customer Notifications & Platform Mail Client

**PR:** Stacked PRs (`t3/notifications-3-core` .. `t3/notifications-7-platform-mail`, superseding #229–#232)
**Author:** Antigravity (coordinator + parallel worktree delegates)
**Type:** feature / architecture refactoring

## Summary

Rebuilt the customer notification stack to be channel- and provider-agnostic (`Email | Sms | WhatsApp`), moved EN/CS e-mail template rendering out of `01-c-core` into `02-o-templates`, moved the Kyo `MailClient` (`SmtpClient`, `FileDropMailClient`, `SmtpConfig`) into `backend/platform`, made `02-o-email` a thin domain adapter over `platform.mail`, and codified the `platform` vs `01-c-core` vs `02-*` boundary in `.claude/skills/platform-and-adapters/SKILL.md`.

## Changes Made

- **PR 3/7 (`t3/notifications-3-core`):**
  - `backend/notifications/01-c-core`: `NotificationChannel`, `RecipientAddress`, `Recipient`, `NotificationContent`, `RenderedMessage`, `Notification`, `NotificationRenderer`, `NotificationSender` (`byChannel`, `logging`), `NotificationService`, `RetryPolicy`, `NotificationDispatcher`, and `NotificationsSpec`.
- **PR 4/7 (`t3/notifications-4-templates`):**
  - `backend/notifications/02-o-templates` (JVM + JS): `BrandingSettings`, `MoneyFormat`, `EmailTemplates`, `EmailNotificationRenderer`, and `EmailNotificationRendererSpec`.
- **PR 5/7 (`t3/notifications-5-events`):**
  - `backend/notifications/02-i-events` (JVM + JS): `CustomerNotificationHandler`, `CustomerNotificationPolicy`, channel-scoped IDs (`.../email`).
  - `backend/sample`: `InMemoryNotificationRepository`, `NotificationsSampleWiring`, `SampleShowcaseRuntime` wiring, `CustomerNotificationsSpec`.
- **PR 6/7 (`t3/notifications-6-postgres-outbox`):**
  - `backend/json`: `NotificationCodecs` (`Schema[RenderedMessage]`, `Schema[RecipientAddress]`, `Schema[NotificationChannel]`, …).
  - `backend/notifications/02-o-db`: `V1__notifications.sql` (channel, address, JSONB `payload`), `PostgresNotificationRepository`, `NotificationRepositoryContractSpec`.
  - `backend/app`: PostgreSQL outbox wiring, background `NotificationDispatcher` fiber, `PostgresRuntimeSpec` assertions.
- **PR 7/7 (`t3/notifications-7-platform-mail`):**
  - `backend/platform`: `mpbuilder.platform.mail.{MailClient, SmtpClient, SmtpConfig, FileDropMailClient}` + specs (`angus-mail` lives in `platform`, not in `02-o-email`).
  - `backend/notifications/02-o-email`: thin `EmailNotificationSender` + `EmailEnvelopeConfig` + spec.
  - `backend/app` + `docker-compose.yml`: `--mail=log|file|smtp`, `MAIL_*`/`SMTP_*` config, Mailpit service.
  - `.claude/skills/platform-and-adapters/SKILL.md`, `CLAUDE.md`, `docs/running-the-platform.md`.

## Decisions & Rationale

- **Renamed `Channel` → `NotificationChannel`** to avoid shadowing `kyo.Channel` when importing `kyo.*`.
- **Templates out of `01-c-core`:** `01-c-core` defines `NotificationRenderer` as an outbound port; `02-o-templates` implements EN/CS e-mail rendering. Future SMS or WhatsApp renderers plug in as peer `02-o-templates` adapters without touching core.
- **Provider SDKs in `backend/platform`:** Wrapping Jakarta Mail / Angus into Kyo (`MailClient`, `SmtpConfig.fromEnv`) lives in `backend/platform/mail`, mirroring `backend/platform/db`. `02-o-email` has zero `jakarta.mail` dependency.
- **JSONB `payload` in PostgreSQL:** Each channel's `RenderedMessage` is a frozen snapshot always read back whole, fitting `CLAUDE.md`'s JSONB guideline while keeping `channel`, `recipient_address`, `order_id`, and `status`/`next_attempt_at` relational and indexed.

## Follow-up Items

- Add SMS / WhatsApp `NotificationRenderer` + `backend/platform` provider client + customer opt-in policy when phone numbers are captured at checkout.
