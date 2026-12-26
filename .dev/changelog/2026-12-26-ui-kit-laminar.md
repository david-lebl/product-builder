# UI kit: form fields, forms, buttons and the component catalog

Steps of the [component catalog plan](../architecture/ui-component-catalog.md).

**Added**
- `ui/kit`: `form` package (`Rule`, `FormField`, `Form`), `TextField` on the common `FieldChrome`, `InputFormat` (filters and masks that keep the caret), `Tooltip` (step 1).
- `apps/web/kit-catalog`: live catalog, published at `/kit/` with the GitHub Pages site (`./scripts/dev.scala frontend --app kit`).
- `scripts/kit-browser-check.scala`: types and clicks in Chrome (CI) or Firefox. The jsdom tests see none of these problems.
- `Button`, `IconButton`, `ButtonGroup`: tones, sizes, icon, count, busy, pressed and link (step 2). A busy button keeps the keyboard focus and ignores clicks.
- `PasswordField`, `SearchField`, `TextArea`, `NumberField`, `SelectField`, `FormLayout`, `ErrorSummary` and `NumberBinding` for numbers without a submit (step 3).
- `ui/shared`: `DomainRules`, rules that end in domain types.
- `scripts/check-ui-kit-use.sh`, run by CI: no `mp-input`, `mp-btn` or `mp-icon-btn` outside `ui/kit` (step 6).

**Changed**
- `CompanyLookup` works over the form's own IČO field and shows its result as that field's message. An answer to a text the user has changed meanwhile no longer fills the form.
- `DataTable` renders in separate regions: searching no longer rebuilds an open side pane, so a half-filled form in it survives. It takes its language from a `using AppI18n`.
- `ActionMenu` and `DataTable.CreateConfig` take a text label, `ConfirmDialog` a `ButtonTone`; `Controls.iconButton` and `countPill` are gone.
- `mp-btn-lg` no longer means full width; that is `_.fullWidth`.
- Storefront, backoffice, configurator, calculator and Design Studio use the kit fields and buttons (steps 4–6). Larger forms are classes held by the page state, e.g. `CheckoutSession`, `AddressEditor`, `AgreementForm`.
- `BackofficeState.login` and `addOrderNote` take parsed values. `StorefrontState.updateMyAddresses` and `applyCartPromo` return their outcome, so the form can show it.
- `inputFilter` and the old `.mp-input` styles are gone; `InputFormat` replaces them.

**Behaviour changes**
- Every form marks all its invalid fields and focuses the first. Server errors go to the field they concern.
- Storefront: the country must be a two-letter code.
- Backoffice: a number out of range is refused with a message, not corrected silently. The duplicate e-mail check ignores case. Order notes are multi-line. A half-typed note or line edit is dropped when another order opens.
- Design Studio: numbers apply while typing; a refused number stays in its field and never reaches the design. Locked elements show read-only fields. An emptied design name returns to the old one.
- Calculator: an invalid sender or recipient address keeps the e-mail client from opening.
- Configurator: sizes and quantities survive an empty field or `12,` while typing.

**Fixed**
- Backoffice: `productionProfiles` never loaded, because its `IO` was dropped.
- Backoffice on a phone: the dashboard's order actions overflowed in Czech, and the top bar title ran under the icons.

**Known**
- The company lookup can mark the 8-digit number of a non-Czech customer as invalid, although submitting accepts it.

**Decisions**
- Component options are Laminar-like settings (`_.required`, `_.disabled <-- busy`), and any other Laminar modifier goes to the control, so the kit has options only for what it adds.
- A component is built once and binds its state; nothing replaces the input while the user types.
- An error shows after the user leaves the field or submits, never while typing for the first time.

## Follow-up fixes

- The storefront header no longer runs over the edge when a customer is signed in: the account button replaces the "My Account" link next to it, and a long company name is cut with "…".
- Toasts show at the top. At the bottom they covered the checkout button of the cart drawer, the phone checkout bar and the assistant button.
