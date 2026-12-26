# UI kit: form fields, forms, buttons and the component catalog

Steps of the [component catalog plan](../architecture/ui-component-catalog.md).

**Added**
- `ui/kit`: `form` package (`Rule`, `FormField`, `Form`), `TextField` on the common `FieldChrome`, `InputFormat` (filters and masks that keep the caret), `Tooltip` (step 1).
- `apps/web/kit-catalog`: live catalog, published at `/kit/` with the GitHub Pages site (`./scripts/dev.scala frontend --app kit`).
- `scripts/kit-browser-check.scala`: types and clicks in Chrome (CI) or Firefox. The jsdom tests see none of these problems.
- `Button`, `IconButton`, `ButtonGroup`: tones, sizes, icon, count, busy, pressed and link (step 2). A busy button keeps the keyboard focus and ignores clicks.

**Changed**
- `ActionMenu` and `DataTable.CreateConfig` take a text label, `ConfirmDialog` a `ButtonTone`; `Controls.iconButton` and `countPill` are gone.
- `mp-btn-lg` no longer means full width; that is `_.fullWidth`.

**Decisions**
- Component options are Laminar-like settings (`_.required`, `_.disabled <-- busy`), and any other Laminar modifier goes to the control, so the kit has options only for what it adds.
- A component is built once and binds its state; nothing replaces the input while the user types.
- An error shows after the user leaves the field or submits, never while typing for the first time.
