# 2026-12-08 — Guest Order Link

**PR:** N/A (branch `feat/guest-order-history`)
**Author:** Claude (agent)
**Type:** feature

## Summary

Guests (checkout without an account) can now follow an order through a private per-order link in their order
e-mails: `#/order/<key>` shows the order, its payment instructions and artwork, and lets them upload / revise print
files and edit production notes under the same rules as account customers. Spec: [guest-order-link.md](../guest-order-link.md).

## Changes Made

- **ordering**: `OrderAccessKey` (opaque, URL-safe, `generate`), `OrderView.accessKey`, `Order.place(cmd, now, key)`
  keeps it for guest orders only, `OrderService.getOrderByAccessKey`, `OrderRepository.findByAccessKey`,
  `OrderError.OrderLinkNotFound`; Postgres `access_key` column + unique index + CHECK (V1 edited); seeded guest
  order `ord-seed-0901` has the fixed key `demo-guest-order-0901`.
- **storefront**: `OrderAccess` (`Mine` | `Link`); order self-service methods take it (new `getOrder`;
  `updateMyOrderLineProductionNote` → `updateOrderLineProductionNote`); one `openOrder` authorisation helper.
- **HTTP**: `/api/v1/storefront/order-link/*` routes with the `X-Order-Key` header (CORS allowed),
  `GET /me/orders/{id}`; `ApiCaller.call` takes extra headers; `HttpStorefrontFacade` routes by `OrderAccess`.
- **notifications** (breaking): `OrderRef(number, page: OrderPage)` replaces `hasAccount`; `BrandingSettings.accountUrl`
  → `storefrontUrl` + `orderUrl(page)`; guest mails link to their order page, *keep this e-mail* note, artwork-change
  mail links to the upload page. The static demo passes its own URL so console e-mails carry working links.
- **config**: `ConfigReaders.branding(defaultUrl)`; the dev entrypoints (`MemoryMain`, `DevPostgresMain`) default
  `STOREFRONT_URL` to `http://localhost:3000/` and `scripts/dev.scala` passes its `--port`, so dev e-mails (also the
  ones only logged to the server console) carry the order link. Production still has no default (no links).
- **UI**: `AppRoute.OrderLink`, `OrderLinkView`, shared `OrderCard` (extracted from `AccountView`), `LinkedOrder`
  state loaded by a `Loaders.latest` key, order upload slots carry `OrderAccess`, checkout confirmation links guests
  to their order page; EN/CS translations.
- **Tests**: ordering domain + Postgres contract, renderer, notification E2E, facade scenario (other session,
  cross-order denial, revision after changes requested, no account grouping), HTTP E2E (header, 404s, preflight),
  UI (link page EN/CS, re-upload, invalid link).

## Decisions & Rationale

- Per-order capability link rather than grouping guest orders by e-mail or matching them to an account with the
  same address: guest-checkout e-mails are unverified, so grouping would leak order history. Matches Shopify /
  WooCommerce guest order pages.
- Key stored in plain text (not hashed) because every later notification must re-render the link; the DB already
  holds the order data the key protects.
- Key in a header on the API and only in the hash fragment in the SPA, so it never appears in request URLs.

## Issues Encountered

- Dev e-mails logged to the server console had no order link because `STOREFRONT_URL` was unset in dev;
  fixed by the dev default above.

## Follow-up Items

- [ ] Backoffice: copy / resend / rotate a guest order link.
- [ ] Optional link expiry after completion.
- [ ] Claim guest orders into an account after verifying the e-mail address.
