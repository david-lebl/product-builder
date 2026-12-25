# Guest Order Link

> How a customer who checked out **without an account** follows their order afterwards: a private, per-order
> link e-mailed with every order notification opens the order's own page, where they can check it, pay, and
> upload or revise its print files.

## Scope & decisions

| Decision | Choice | Why |
|---|---|---|
| Access model | **Capability link per order** (the secret *is* the credential), like Shopify's order status page or WooCommerce's order key | No account, no password, no OTP round-trip: the link in the e-mail already proves the customer received it |
| Granularity | **One link = one order** | A forwarded or leaked link exposes one order, nothing else |
| Grouping guest orders by e-mail | **No** | The e-mail typed at guest checkout is unverified; grouping (or attaching guest orders to a registered account with the same address) would let anyone who types someone else's address see their history |
| Lookup by order number + e-mail / OTP | **Not offered** | Out of scope; the e-mailed link covers the need. The page's "invalid link" state points the customer to their latest order e-mail or a reply |
| Account orders | Keep the **My account** link (sign-in required) | Registered customers have a verified identity; no bearer links for them |

## Behaviour

- **Key** — every guest order gets an `OrderAccessKey` at placement (`[A-Za-z0-9_-]{16,128}`, generated from two
  random UUIDs, `crypto.randomUUID()` = 244 random bits). Customers' orders have none. It is stored on the
  order (`ordering.orders.access_key`, unique; a `CHECK` ties it to `customer_id IS NULL`) and is part of
  `OrderView.accessKey` (staff see it too).
- **E-mails** — with `STOREFRONT_URL` set, every guest order mail carries a *View your order* button to
  `<STOREFRONT_URL>/#/order/<key>`; account orders link to `#/account`. The *Order received* mail also tells the
  guest to keep the e-mail and not to share the link. *We need updated artwork* links straight to the page
  (*Upload a corrected file*) instead of asking for a reply; without `STOREFRONT_URL` mails keep the reply wording
  and carry no links.
- **Checkout confirmation** — a guest's confirmation shows *View Order* (opens the link page) and a note that the
  link was e-mailed, instead of *View My Orders*.
- **Order page** (`#/order/<key>`, storefront SPA) — works from any storefront session (a new browser's guest session
  is enough; signing in is not needed and does not change anything):
  - order number, status stepper, payment status & method, total, estimated deadline;
  - contact (name, e-mail), billing address, delivery (pickup / courier address);
  - payment instructions for an unpaid order (bank-transfer QR);
  - per line: production note (editable until the order is accepted) and artwork per printed component — upload
    or replace until acceptance; after acceptance only artwork prepress asked to change (or that failed preflight)
    can get a new revision;
  - an unknown or malformed key shows *This order link is not valid*;
  - **Linking to an existing account** — a card on both the guest checkout confirmation and `#/order/<key>` lets the
    customer sign in (if not already) and click *Link to my account* (`linkGuestOrderToAccount`). This attaches the
    signed-in customer's `CustomerId` to the order (keeping the frozen checkout contact/billing snapshot intact),
    revokes `accessKey` (so the bearer link stops working and future notification e-mails point to `#/account`),
    records an audit event in `statusHistory`, and opens `#/account`.
- **Limits** — exactly the rules of a signed-in customer's own order: the link reaches only its order (another
  order's artwork → `OrderNotOwned`), uploads are the session's own staged uploads with standard (non-B2B) limits.

## API

All storefront order self-service operations take an `OrderAccess`:

```ts
type OrderAccess =
  | { _tag: 'Mine'; orderId: OrderId }     // the signed-in customer's own order
  | { _tag: 'Link'; key: OrderAccessKey }  // a guest order, by its link
```

`getOrder`, `getOrderPaymentInstructions`, `listOrderArtworks`, `uploadOrderLineArtwork`,
`updateOrderLineProductionNote`, `reuploadOrderArtwork`. Unknown key → `OrderError.OrderLinkNotFound` (404).

| Route | Purpose |
|---|---|
| `GET /api/v1/storefront/me/orders/{orderId}` (+ existing `…/payment-instructions`, `…/artwork`, …) | own orders (`Mine`) |
| `GET /api/v1/storefront/order-link` | the linked guest order |
| `GET /api/v1/storefront/order-link/payment-instructions` | its payment instructions |
| `GET`/`POST /api/v1/storefront/order-link/artwork` | its artwork / claim staged uploads as a line's artwork |
| `PUT /api/v1/storefront/order-link/lines/{lineId}/production-note` | its line production note |
| `POST /api/v1/storefront/order-link/artwork/{artworkId}/revisions` | a new revision |
| `POST /api/v1/storefront/order-link/claim` | link the guest order to the signed-in customer's account (revokes the link) |

The `/order-link` routes read the key from the **`X-Order-Key` header** (never the URL, so it stays out of access
logs and proxies; allowed in CORS) and need the usual `Authorization: Bearer <session>`. In the SPA the key lives
only in the hash fragment (`#/order/<key>`), which browsers never send to the server.

## Not done (follow-ups)

- Staff action to copy / resend / rotate a guest order's link from the backoffice.
- Link expiry (e.g. some months after completion) — links currently live as long as the order.
- "Create an account from this order" (claiming a guest order after the e-mail address is verified).
