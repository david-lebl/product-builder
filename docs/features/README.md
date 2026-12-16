# Features & Business Specifications

Living specifications describing **what** the platform does from a print-shop and user perspective. For system-wide technical design see [../architecture/](../architecture/README.md); for component internals see the individual `modules/*/README.md` files.

## Platform & Domain Overview

| Document | Description |
|---|---|
| [overview.md](overview.md) | High-level summary of every major feature area across storefront, backoffice, calculator, and Design Studio |
| [business-specification.md](business-specification.md) | Tech-agnostic business specification — actors, workflows, and behaviour written for a business audience |
| [printing-domain.md](printing-domain.md) | Printing industry domain reference (product categories, substrates, methods, finishes) |
| [sample-catalog-price-list.md](sample-catalog-price-list.md) | Full sample product catalog and CZK sheet-based price list |

## Pricing & B2B

| Document | Description |
|---|---|
| [pricing.md](pricing.md) | Pricing engine specification — 24 rule types, sheet imposition, and worked examples |
| [b2b-agreements.md](b2b-agreements.md) | B2B customer price agreements — rules, precedence, and the backoffice Form/JSON editor |
| [company-registry-autofill.md](company-registry-autofill.md) | Czech IČO / DIČ validation and ARES company autofill |
| [manufacturing-speed-pipeline.md](manufacturing-speed-pipeline.md) | Order completion time estimation — 8-stage speed tier pipeline |

## Storefront, Cart & Orders

| Document | Description |
|---|---|
| [order-line-configuration.md](order-line-configuration.md) | Full product configuration snapshot and per-line customer production instructions (`productionNote`) |
| [cart-line-editing.md](cart-line-editing.md) | Editing cart lines in place, copying as an alternative, and attaching missing artwork |
| [guest-order-link.md](guest-order-link.md) | Private per-order `#/order/<key>` link for guest checkout tracking, payment, and artwork upload |
| [customer-notifications.md](customer-notifications.md) | Customer notification events, triggers, and message behaviour (technical outbox in [modules/notifications/README.md](../../modules/notifications/README.md)) |
| [email-order-option.md](email-order-option.md) | Pre-filled e-mail order modal for custom or incomplete configurations |
| [help-information.md](help-information.md) | Contextual field-level help system (`?` and `i` buttons) |
| [standalone-calculator.md](standalone-calculator.md) | Embeddable price calculator widget (`MPCalculator.mount`) and embedding modes |
| [storefront-ai-assistant.md](storefront-ai-assistant.md) | **Phase 1 implemented (scripted demo):** AI chat (catalog, product & builder pages; open to guests in the demo) that turns "I want shiny business cards" into a validated, priced configurator draft; decisions, architecture, costs; Phase 1 (UI-only scripted demo in `apps.web.demo`) done, Phase 2 (backend & real model) next |

## Staff Backoffice

| Document | Description |
|---|---|
| [backoffice-customer-management.md](backoffice-customer-management.md) | Backoffice customer list, registration, and customer detail (profile, pricing & terms, orders, artworks, activity) |
