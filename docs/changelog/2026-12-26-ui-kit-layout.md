# UI kit wave 4: layout, data and dates

**Date:** 2026-12-26
**Area:** `ui/kit`, `ui/browser`, all apps
**Plan:** [ui-component-catalog.md](../architecture/ui-component-catalog.md), section 7

## What changed

- New kit components: `Card`, `Tabs`, `Disclosure`, `Accordion`, `Stepper`, `Breadcrumbs`, `KeyValues`, `StatCard`, `EmptyState`, `Badge`, `Avatar`, `Pagination`, `SplitLayout`, `DropZone`, `DateField` and `DateRangeField`. All apps use them.
- Tabs work with the arrow keys, Home and End. Table rows and the artwork drop zone open with Enter or Space.
- Screen readers hear which column is sorted, which step an order is at and which tab a content belongs to.
- The expiry of a promo code is chosen in a calendar instead of being typed as `2026-12-31`. It is the calendar of the browser.
- The parts of an order in the detail pane are cards, as on the page of the order. A long order number no longer breaks into three lines there.
- The payment details of a new order stand next to the QR code when there is room.
- Catalog pages for all of them at `/kit/`, with browser checks of keys, focus and dragging.

## Breaking changes in the kit

- `TabBar.render` → `Tabs`; `TabBar.TabItem` → `TabItem`.
- `Badges.badge`, `reactiveBadge` and `BadgeTone` → `Badge` and `Tone` (`Emerald` is `Success`, `Amber` is `Warning`, `Rose` is `Danger`).
- `Controls.avatar` and `Controls.emptyState` → `Avatar` and `EmptyState`.
- The drag and storage code of the split layout moved from `BrowserGlue` to the kit. The storage prefix `mpbuilder.split.` replaces the old one, so widths set before are forgotten once.
- Removed classes: `mp-kpi-*`, `mp-cust-card*`, `mp-cust-stat*`, `mp-cust-kv*`, `mp-chip`, `mp-pd-crumb`, `mp-pd-breadcrumb`, `mp-pd-spec-row`, `mp-dt-split*`, `mp-dt-detail-*`, `mp-dt-pager`, `mp-dropzone-compact`.
- Translation key `adm-pri-promo-date-format` is gone.
