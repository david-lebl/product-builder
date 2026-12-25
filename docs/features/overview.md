# Feature Overview

What the platform does, area by area, with links to the detailed specifications.

## Product configuration

- **Catalog** (`modules/catalog`): the seed has 15 categories, 50 materials, 29 finishes, 9 printing methods and 24 ready-made
  presets, all with EN/CS names; see [sample-catalog-price-list.md](sample-catalog-price-list.md). Staff edit it in the
  backoffice.
- **Components**: a category defines its parts (business card: `main`; booklet: `cover` + `body`; roll-up: `main` + `stand`), each
  with its allowed materials, finishes and printing methods.
- **Ink**: per side, process colours, spot colours and special inks (white, metallics), written as `4/4`, `4+W/0`.
- **Specifications**: flat, folded, box, circular or print-area dimensions, quantity, artwork versions, orientation, binding,
  bleed, delivery format.
- **Rules are data**: a `CompatibilityRule` says *when* a predicate holds, *another must hold*, with an EN/CS reason, a scope
  (global or category) and a severity (`Error` blocks, `Warning` advises). Predicates combine with `And` / `Or` / `Not` and
  explicit quantifiers over components.
- **All problems at once**: `configure` in `configuration-engine.ts` resolves the selection, then evaluates the rules, and returns every
  error together. `compatibleFinishes` and `finishParameterLimits` let the UI offer only valid choices.
- **Configurator UI** (`ui/configurator`): searchable material picker (diacritics-insensitive EN/CS, weight filters such as
  `200-300` or `>=250`), one-click change of grammage, live price, quantity × speed matrix.

## Pricing

Pricelists as data, volume curves, setup fees, minimum order, promo codes, VAT, customer agreements and a margin check:
[pricing.md](pricing.md), [b2b-agreements.md](b2b-agreements.md). Production speeds:
[manufacturing-speed-pipeline.md](manufacturing-speed-pipeline.md).

## Design Studio

A print-true editor (`modules/design`, `ui/studio`) for business cards, flyers, posters, postcards, wall and desk calendars, photo
books and die-cut or kiss-cut stickers: text, images, shapes, clipart and generated calendars, page strip, templates,
undo/redo, live checks (resolution, bleed, safe area, cut contour). It runs at `/editor/` and is embedded in the storefront; a
finished design becomes the component's artwork. See [modules/design/README.md](../../modules/design/README.md).

Manufacturing PDFs for several RIPs are modelled and queued, but the renderer is a stub: this branch does not produce
print-ready PDFs.

## Cart, checkout and orders

- Cart lines keep a frozen product snapshot, can be edited in place or copied: [cart-line-editing.md](cart-line-editing.md),
  [order-line-configuration.md](order-line-configuration.md).
- Checkout for guests, individuals and companies (company details from ARES:
  [company-registry-autofill.md](company-registry-autofill.md)); pickup or courier; bank transfer with QR code, or invoice for
  approved business customers; quick order straight from the configurator.
- Artwork upload with preflight and staff review ([modules/artwork/README.md](../../modules/artwork/README.md)).
- Order tracking in *My account*, or through a private link for guests: [guest-order-link.md](guest-order-link.md).
- E-mails on every relevant change: [customer-notifications.md](customer-notifications.md).
- Demo only: a scripted chat assistant that fills the configurator: [storefront-ai-assistant.md](storefront-ai-assistant.md).

## Backoffice

Dashboard; order intake and order detail (accept, hold, cancel, artwork review, notes, manufacturing PDF outputs); catalog, rules
and showcase; pricelists, agreements, promo codes, cost sheets and margin simulator; customers
([backoffice-customer-management.md](backoffice-customer-management.md)); staff, pickup places and couriers. Access depends on
the role (`Operator`, `Prepress`, `Manager`, `Admin`).

## Manufacturing

`modules/manufacturing` derives a workflow (a DAG of steps) from each order line: prepress → print, finish and cut per component →
binding → quality control → packaging, over 18 station types. Employees claim steps at stations they are capable of, on
an online machine; a failed step schedules rework. The context also answers which production speeds are available and how
busy the shop is. It has no persistence, HTTP endpoints or UI yet; see [PLAN.md](../../PLAN.md).

## Calculator widget

`MPCalculator.mount` puts the configurator into any website: [standalone-calculator.md](standalone-calculator.md),
[email-order-option.md](email-order-option.md).

## Languages

Everything customer- or staff-facing exists in English and Czech: catalog names and rule reasons as `LocalizedString`, UI copy
in Fluent bundles, e-mails in the language recorded on the order.
