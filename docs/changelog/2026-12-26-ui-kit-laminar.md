# UI kit: form fields, forms, buttons and the component catalog

Steps of the [component catalog plan](../architecture/ui-component-catalog.md).

**Added**
- `ui/kit`: `form` package (`Rule`, `FormField`, `Form`), `TextField` on the common `FieldChrome`, `InputFormat` (filters and masks that keep the caret), `Tooltip` (step 1).
- `apps/web/kit-catalog`: live catalog, published at `/kit/` with the GitHub Pages site (`./scripts/dev.scala frontend --app kit`).
- `scripts/kit-browser-check.scala`: types and clicks in Chrome (CI) or Firefox. The jsdom tests see none of these problems.

**Decisions**
- Component options are Laminar-like settings (`_.required`, `_.disabled <-- busy`), and any other Laminar modifier goes to the control, so the kit has options only for what it adds.
- A component is built once and binds its state; nothing replaces the input while the user types.
- An error shows after the user leaves the field or submits, never while typing for the first time.
