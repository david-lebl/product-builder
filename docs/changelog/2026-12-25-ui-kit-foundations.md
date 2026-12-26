# UI kit: form fields, forms and the component catalog

Steps 1–6 of the [component catalog plan](../architecture/ui-component-catalog.md).

**Added**
- `ui/kit`: `form` package (`Rule`, `FormField`, `Form`), `TextField` on the common `FieldChrome`, `Tooltip`, `FormLayout.form`.
- `PasswordField`, `SearchField`, `TextArea`, `NumberField`, `SelectField`, form sections and rows, `ErrorSummary` (step 2).
- `Button`, `IconButton`, `ButtonGroup`; the existing kit components use them (step 3).
- Storefront and `ui/shared` on these components (step 4). Checkout, sign-in and the account addresses are forms: each invalid field is marked, and server errors about a promo code, a sign-in code or an unknown account show at their field, in EN and CS.
- Backoffice: every form, button and table search uses the kit (step 5). `Button.alignStart`, `IconButton.danger`, `TextArea.code`.
- Configurator, calculator and studio (step 6). `NumberBindings` ties a `NumberField` to a number a controller owns; an empty or invalid text stays as typed and the last accepted number stays in use. Studio numbers apply while typing, not on blur.
- `scripts/check-ui-kit-use.sh` (CI): fails when app code writes `mp-input`, `mp-btn` or `mp-icon-btn` itself instead of using a kit component.
- `apps/web/kit-catalog`: live catalog, published at `/kit/` with the GitHub Pages site (`./scripts/dev.scala frontend --app kit`).
- `scripts/kit-browser-check.scala`: types and clicks in Chrome (CI) or Firefox. JVM tests see none of these problems.

**Breaking**
- `DataTable.render` takes the page's `AppI18n` instead of a locale; its searches are kit fields, so typing no longer replaces the input.
- Backoffice form errors are per field and translated. Values that were silently corrected (promo percentage, courier fee, overhead factor, line quantity) are refused with a message.
- `AgreementForm` replaces `AgreementDraft`; `CustomerUi.field` and `boundField` are gone.
- `Controls.iconButton` and `countPill`, `ConfirmDialog.DialogTone` and `ActionMenu`'s `buttonClass` are gone; use `IconButton`, `Button.count` and `ButtonTone`.
- `ConfirmDialog.Handle.render` needs the page's `AppI18n`. Labels of `ActionMenu` and `DataTable.CreateConfig` are text, not `UI`.
- `mp-btn-lg` is no longer full-width; add `fullWidth`.
- `CompanyLookup.Controller.over` works on the form's own IČO field and looks companies up in the background. `CheckoutSession` holds `FormField`s in place of `SignalRef`s and has its own file; `AuthModal.render` takes a `SignInSession`.
- The `mp-input` and `mp-lookup-row` classes, `mmInputField`, `bindIntInput`, `bindDecimalInput` and the studio's `EditorWidgets.field` / `number` / `selectBox` are gone.

**Decisions**
- The input is one region with plain values; nothing above it re-renders while the user types. Anything else replaces the focused input.
- kyo-ui's private `jsProp` is used in one file only, `kyo.mpkit.DomProps`.
- An error shows after the user leaves the field or submits, never while typing for the first time.

The kyo-ui problems found on the way are #31–#39 in the [findings](../../alternatives/findings/kyo-ecosystem-findings.md).

**Not checked:** Safari, and autocorrect of mobile keyboards.
