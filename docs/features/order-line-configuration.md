# Order-Line Product Configuration

Every cart line and order line stores the complete product configuration the customer priced, so an order is
fully specified for prepress and production without going back to the catalog.

## What a line stores (`ProductSnapshot`)

| Part | Content |
|------|---------|
| Category | id, localized name, catalog version |
| Components (`ComponentSnapshot`) | material (id + name), printing method, ink per side (`InkSnapshot`: process, spot colours, special inks — notation such as `4/0`, `4+W/0` is derived), finished & flat size, sheets used |
| Finishes (`FinishSnapshot`, per component) | finish id + name, finish type key, **applied side** (front / back / both), **settings** (corner count & radius, foil color, grommet spacing, perforation pitch, length, crease count) |
| Physical spec (`ProductSpecSnapshot`) | dimensions (flat, folded + fold type, box, circular, print area), **orientation** (if any), **bleed** (always set — see below), **binding** (if any) (method, total pages, self-cover), **delivery format** (cut singles, kiss-cut sheets, roll labels with core & unwind direction, packed units) |

Quantity, artwork versions, speed and copies stay on the line itself.

The snapshot is frozen when the product is added to the cart (or re-priced for a quick order) and copied
unchanged onto the order line at checkout. Later catalog changes never change a placed order.

`ordering` defines these types itself (no dependency on `catalog`); the storefront ACL
(`toProductSnapshot` in `modules/storefront/01-c-core/src/translators.ts`) translates the catalog's `ConfiguredProduct`.

## Uses

- **Backoffice order detail** — each line lists the physical spec (Format, Orientation, Bleed, Binding,
  Delivery) and each component's finishes with side and settings, e.g. "Matte Lamination (Both sides)",
  "Rounded Corners (4 corners, r 3 mm)".
- **Cart drawer and My orders** — a one-line summary (orientation, bleed, binding, non-default delivery
  format, finishes).
- **Artwork preflight for order lines** (customer and staff uploads, re-uploads, re-run preflight):
  - required bleed = the line's bleed;
  - expected pages = for a bound booklet's body: total pages minus 4 for a separate cover (all pages when
    self-cover); otherwise 1 page per printed side.

## Bleed

The bleed is resolved when the line is frozen: the customer's choice, otherwise 5 mm for large-format inkjet
and 3 mm for everything else. So every line states its bleed explicitly.

## Customer Production Instructions (`productionNote`)

When adding print artwork, a customer can attach optional manufacturing instructions to an individual order
line. This section records the design decision for how per-line instructions relate to artwork review feedback
and a future customer ↔ backoffice order conversation.

### Existing note mechanisms

| Mechanism | Owner | Shape | Visible to customer |
|---|---|---|---|
| `ArtworkStatus.ChangesRequested(notes)` / `Rejected(reason)` | staff | one reason per artwork, part of the review **state machine**, replaced by the next status | yes (amber box under the file) |
| `OrderLine.specNote` | staff | single internal spec override, edited via *Edit line* | no |
| `OrderView.customerNote` | customer | one order-level note entered at checkout (delivery / PO reference) | yes |
| `OrderInternalNote` | staff | append-only internal notes | no |

### Why a dedicated `productionNote` field (not a per-line thread)

Instead of extending artwork feedback into a per-line customer ↔ staff thread, customer production instructions
live on a dedicated `productionNote` field:

- **A note is a spec, a conversation is history.** Prepress and manufacturing need *the current instruction*
  as one value next to the product spec — not "scroll the thread and work out which message still applies".
  A thread can contain the instruction, but it cannot *be* the instruction.
- **Threads at two levels would collide.** A per-line thread now plus an order-level thread later would mean
  two inboxes, two unread states, and ambiguity over where to reply. A single future order conversation whose
  messages carry an optional reference (`line`, `artwork`) covers per-line discussion without a second channel.
- **Artwork review stays a state machine.** `ChangesRequested` drives what the customer may do (re-upload after
  acceptance). Turning it into a thread would mix workflow state with chat. When the conversation arrives, a
  status change can additionally post a system message into it.
- **Low cost and forward-compatible.** One optional field with a default requires no migration (JSONB documents
  simply lack the field) and remains valid once order conversations are introduced.

### Implemented model

- `CartLine.productionNote` / `OrderLine.productionNote` (optional string) — customer-owned, normalised by
  `ProductionNote.normalize` (trimmed, blank → absent, max 1000 chars). Separate from the staff-owned `specNote`.
- Entered in the configurator's artwork step, changed in the cart by editing the whole line (see
  [cart-line-editing.md](cart-line-editing.md); the cart drawer only displays them), and editable in *My orders*
  while `OrderStatus.allowsCustomerArtworkUpload` (before acceptance) — the same window as free artwork uploads.
  Afterwards the API returns `OrderError.ProductionNoteLocked` (HTTP 409); changes go through staff.
- Each customer edit on a placed order appends an `OrderStatusEvent` to the audit timeline.
- Backoffice order detail shows the note per line as *Customer production instructions*.
- `ProductionSpec.customerInstructions` carries it into manufacturing; the generated Prepress step's notes
  include it.

### Future order conversation (sketch, not implemented)

```
OrderMessage(id, orderId, author: Customer | Employee | System, body,
             ref: Option[OrderLineId | ArtworkId], createdAt, readBy…)
```

- One thread per order; line/artwork filters are views on `ref`.
- `ChangesRequested` / `Rejected` post a `System` message with `ref = artwork`.
- The production note remains a field; a message may *propose* a change, and staff can update the line
  (via `specNote`) or reopen the note.
