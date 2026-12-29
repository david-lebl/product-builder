# UI Component Catalog — Plan (cats-effect + Laminar)

**Status:** implemented. Section 6 is the state before the work; waves 2–4 have their own plan: [ui-component-catalog-waves-2-4.md](ui-component-catalog-waves-2-4.md).
**Goal:** every control in the apps comes from `ui/kit`, and every kit component is shown in all its states in a runnable catalog. Input fields come first.
**Current design system:** [ui-design-system.md](ui-design-system.md). **Design followed:** the Kyo kit on `develop` (PRs #343–#360).

## 1. Where we started

Before wave 1, views assembled controls by hand from Laminar elements and `mp-*` CSS classes:

| What | Before | Consequence |
|---|---|---|
| Buttons | `mp-btn` class strings in 39 files, `mp-icon-btn` in 18 | Variants, icons and busy states are decided again at every call site |
| Inputs | `mp-input` class strings in 28 files | No shared read-only, clear, icon, help or error states |
| Field helpers | 9 separate ones, e.g. `CheckoutView.textField`, `StaffSettingsView.textField`, `CustomerUi.field`, `CustomerCreateForm.boundField`, `ConfiguratorView.bindIntInput`, `EditorWidgets.field`, `CompanyLookup.field` | Only the customer forms and the company lookup show errors next to the field |
| Labels | No label is linked to its input | Clicking a label does nothing; screen readers announce unnamed inputs |
| Errors | `aria-invalid` only in `CustomerUi`, `aria-describedby` nowhere | Checkout shows one generic banner for any invalid field |
| Error styles | `mp-field-error`, `mp-field-required`, `mp-input-invalid` live in `AdminTheme` | `CompanyLookup` uses two of them on the storefront, where they have no style |

## 2. The Laminar API

A component is a function with two argument lists: what every use needs, then its options. It returns a Laminar element.

```scala
val email = FormField.text("checkout-email", Rule.email)   // plain state, next to the form's other state

TextField(email, t("checkout-email"))(
  _.email,
  _.required,
  _.icon := Icon.Mail,
  _.clearable,
  _.help <-- t("checkout-email-help"),
  _.disabled <-- form.busy,
  autoComplete := "email"                                   // any Laminar modifier goes to the <input>
)

Button(t("save"))(_.primary, _.submit, _.busy <-- form.busy)
Button(t("add"))(_.small, _.icon := Icon.Plus, onClick.run(openForm))
```

- **`_.option`** is an option of that component, completed and checked by the compiler. `:=` sets a fixed value, `<--` binds a signal, exactly as for Laminar's own props. Options that cannot change later (`_.rows`, `_.mask`) only have `:=`.
- **Any other Laminar modifier** is applied to the main element. So the kit needs no option for ids, `autocomplete`, `maxlength`, data attributes, focus on mount or event handlers, and `onClick.run(…)` stays what it is everywhere else in the code base.
- **The label is an argument**, because every control needs one. `_.hideLabel` keeps it for screen readers.

### Differences from the Kyo kit

Names, options, looks and behaviour are the same. These parts differ, because the reason for them does not exist in Laminar:

| Kyo kit | Here | Why |
|---|---|---|
| Immutable builder closed with `.ui`: `TextField(f, l).required.ui` | `TextField(f, l)(_.required)` | Laminar's own style; plain modifiers can be mixed in |
| Options for `id`, `autocomplete`, `onClick`, `data`, `layout`, `onEnter`, `autoFocus` | None | Laminar modifiers do it |
| The control is a region that re-renders with every change; one rule per attribute setter | The control is built once; attributes and texts are bound | Airstream updates the DOM in place, so caret, undo and focus are safe by construction |
| `InputGuard` against late renders overwriting typed text | None | Airstream propagates synchronously, inside the input event |
| `KitDom.silenceNativeValidation`, `notSubmit`, `jsProp` file, `EventRoot`, `SignalOps.prompt` | `noValidate`, `typ := "button"`, normal attributes and events | They work around kyo-ui |
| `PasswordField` needs a `FormField` that remembers whether the text is shown | Local state of the component | A component function runs once, not after every event |
| `NumberBindings` registry kept by the controller | `NumberBinding` created where the field is created | Same reason |
| `FormField` and `Form` created in `Sync`; `Form` needs `Loaders` | Plain constructors | A `Var` needs no effect, and `Run.handle` already lets a handler continue in the background |
| Escape in a tooltip removes the focus | It hides the bubble, the focus stays | A `Var` in the tooltip is enough |

What stays the same although it is not needed for kyo-ui reasons: field ids are given by the caller, not generated, so tests, `ErrorSummary` and server errors can name a field.

### Rules for views

1. **Create a `FormField` where the state of its form lives**, never inside `signal.render`: the region would create an empty one on every change.
2. **Keep a field outside any region that depends on the value it edits.** `signal.render` replaces its content. `Preserve` restores focus and caret, but undo is lost and the field gets a false `blur`, which shows its error too early. Render on what decides the *structure* (which tab, which element is selected) and bind everything else.
3. **Create conditional fields of a form outside `render` / `UI.when`** and only show or hide them there: a region rebuilds its content each time it is mounted.
4. **Hold a larger form in a class of the page state** (`CheckoutSession`, `AddressEditor`, `AgreementForm`), so a rebuilt view shows the same text.

## 3. Wave 1 — fields, forms and buttons

### 3.1 Validation model (`mpbuilder.ui.kit.form`)

```scala
enum FieldIssue:
  case Required, InvalidEmail, InvalidPhone, NotANumber, NotAWholeNumber
  case TooShort(min: Int)
  case TooLong(max: Int)
  case OutOfRange(min: Option[BigDecimal], max: Option[BigDecimal])
  case App(key: String, args: Map[String, String] = Map.empty) // a key from the app's own Fluent bundle
  case Message(text: String)                                   // already localised, e.g. by the server

type Rule[-Raw, +A] = Raw => Either[FieldIssue, A]
```

- **`Rule`** validates and parses in one step: `text`, `required`, `optional(rule)`, `chosen`, `email`, `phone`, `int(min, max)`, `decimal(min, max)`, `minLength`, `maxLength`, `matching`; `to` chains, `or` replaces the issue.
- **`FormField[Raw, A]`**: `id`, `raw`, `rule` (a `Signal`, so the DIČ rule can depend on the country), `active`, `issue`, `edit`, `blur`, `load`, `reset`, `fail(issue)` for server errors, `valid: IO[FormInvalid, A]`.
- **`FieldPort[Raw]`** is all a component needs. `FieldPort.over(id, ref)` binds a search box to a `Ref`; `FieldPort.of` binds a value another controller owns.
- **`NumberBinding[A]`**: for a number that a controller owns and that has no submit (a configurator, an editor). Accepted text goes to the controller at once; incomplete or refused text stays in the field until the controller's number changes otherwise. The typed text also stays when the controller rounds the number.
- **`Form(fields*)`**: `submit`, `issues`, `isDirty`, `busy`, `refused`, `reset`.

```scala
form.submit((name.valid, email.valid).mapN(RegisterCmd.apply))(cmd => save(cmd))
```

`submit` shows the errors of **all** fields, focuses the first invalid one, and runs the action only with parsed values. It ignores a second submit while `busy`.

**When errors show:** after the first blur or a submit, then live on each edit. A server error clears on the next edit of that field.

**Domain types:** `ui/kit` must not depend on `modules.*`, so the bridge lives in `ui/shared`: `DomainRules.of(EmailAddress(_), FieldIssue.InvalidEmail)`. The domain messages are English developer text, so an issue takes their place.

**Asynchronous checks** (ARES lookup, "e-mail already used") are not rules. They run as workflows and report with `fail` or a status message.

### 3.2 Field anatomy

```
 Label *  (?)                              ← linked with `for`; (?) is a tooltip
┌──────────────────────────────────────────────────────────┐
│ icon  prefix │ value or placeholder │ suffix  ✕  action  │
└──────────────────────────────────────────────────────────┘
 Error, warning, success or help text               12 / 80
```

| Capability | Behaviour |
|---|---|
| Label, required `*` | Always linked to the input; `_.hideLabel` keeps it for screen readers |
| Placeholder | An example only, never a replacement for the label |
| Icon, prefix, suffix, action | `Icon.Mail`, `+420`, `mm`, "Load from ARES" |
| Clear button | Only when non-empty and editable; keeps focus in the input; Escape also clears `SearchField` |
| Tooltip `(?)` | Opens on hover, focus and tap; closes on Escape. Not for information needed to fill in the field |
| Help text | Replaced by the error; `_.keepHelp` shows both |
| Message tones | Error, warning, success, info; always icon + text, never colour alone |
| Read-only | Focusable and copyable, dashed border, no clear button |
| Disabled | Not focusable, dimmed |
| Loading | Spinner in the trailing slot; typing stays possible |
| Counter | `12 / 80`, amber from 90 %, red when over |
| Sizes | `Md` 40 px for forms, `Sm` 32 px for toolbars and tables |
| Footer height | `Md` reserves one line, so an error appearing on blur cannot move the Save button away from the pointer; `_.compact` turns it off |

The box takes its colours from the control's own attributes with CSS (`.mp-input-box:has([aria-invalid="true"])`), so what sighted users see and what screen readers say cannot differ.

### 3.3 Components

| Component | Notes |
|---|---|
| `FieldChrome` | Label, box and footer. The one shell for every field, including the `ComboBox` and date fields of later waves |
| `TextField` | `_.email`, `_.phone`, `_.url`; `_.mask` for postal codes |
| `PasswordField` | Show/hide button, `current-password` / `_.newPassword` |
| `SearchField` | Search icon, clear, Escape |
| `TextArea` | `_.rows`, `_.counter`, `_.code` for JSON |
| `NumberField` | A text input with a filter, never `type="number"`. Accepts `,` and `.`; optional −/+ buttons and arrow keys (`_.step`, or `_.arrowStep` for the keys only); unit suffix. Keeps the typed text while it is invalid |
| `SelectField` | Native `<select>` with typed options; for about 10 options or fewer, otherwise `ComboBox` |
| `Tooltip` | Replaces the `data-tooltip` CSS hint |
| `FormLayout` | `form`, `section`, `row` with weighted `cell`s that wrap where they do not fit, `actions` |
| `ErrorSummary` | List of issues that focuses the field on click; for long forms |
| `Button`, `IconButton`, `ButtonGroup` | `Primary` / `Secondary` / `Ghost` / `Success` / `Warning` / `Danger`, `Xs`–`Lg`, icons, `busy`, `count`, `fullWidth`, `submit`; `onColor` on brand backgrounds, `current` for navigation, `iconOnCompact` for headers. `IconButton` requires an accessible label |

The built-in EN/CS copy goes to `KitLabels`; colours and rules go to `FieldTheme` / `KitTheme`. The field rules in `AdminTheme` are deleted.

### 3.4 Catalog app

`apps/web/kit-catalog` depends only on `ui.kit` (a `verifyDeps` rule) and is published at `/kit/` in the Pages site. Each component page shows all states and the code; the text field has a playground with a switch for every option. The header switches EN/CS and light/dark.

```bash
./scripts/dev.scala frontend --app kit      # http://localhost:3000/kit/
```

### 3.5 Tests

- **`ui.kit.test`** (Node + jsdom): rules, when errors show, typed submit, label and `aria-*` wiring, real DOM events, EN and CS text.
- **Browser check**: `./mill apps.web.kit-catalog.fastLinkJS && ./scripts/kit-browser-check.scala [chrome|firefox]` drives the built catalog with real key and mouse input: same input node, caret, undo, no false blur, dead keys, default button, fast typing on a slowed-down CPU. CI runs it in Chrome. jsdom has no layout, undo or composition, so it cannot see these. The bugs found in the Kyo kit ("show password" inside a dialog, Escape after fast typing) have a check here too.
- **Existing suites**: `ui.configurator.test`, `ui.storefront.test`, `ui.backoffice.test`, `ui.calculator.test`, `ui.studio.test`, `ui.e2e.test`.

### 3.6 Keeping it that way

`scripts/check-ui-kit-use.sh` (run by CI) fails when `mp-input`, `mp-btn` or `mp-icon-btn` appears in `ui/` or `apps/` outside `ui/kit`: use the kit component, and add missing options to the kit.

## 4. Behaviour changes in the apps

Taken over from the Kyo migration, so that the alternatives stay comparable:

- Backoffice numbers out of range (e.g. a promo percentage) are refused with a message instead of silently corrected.
- Design Studio numbers apply while typing.
- The checkout country must be a two-letter code.
- Checkout and account forms mark each invalid field instead of showing one banner. Checkout adds a summary that leads to the fields.
- An invalid sender or recipient address keeps the calculator from opening the e-mail client.

## 5. Steps (one PR each)

| # | Branch | Contents | Done when |
|---|---|---|---|
| 0 | `docs/cats-ui-kit-plan` | This plan | — |
| 1 | `feat/cats-ui-kit-1-foundations` | `form` package, `FieldChrome`, `TextField`, `Tooltip`, catalog app with the text field page, browser check | The browser check passes in Chrome and Firefox |
| 2 | `feat/cats-ui-kit-2-buttons` | `Button`, `IconButton`, `ButtonGroup`; the existing kit components use them | No hand-written `mp-btn` left in `ui/kit` |
| 3 | `feat/cats-ui-kit-3-fields` | Remaining fields, `FormLayout`, `ErrorSummary`, `NumberBinding`; `DomainRules` and `CompanyLookup` in `ui/shared` | Catalog shows every state of every field |
| 4 | `feat/cats-ui-kit-4-storefront` | `AuthModal`, `CheckoutView`, `AccountView`, `CartDrawer`, the rest of the storefront | Checkout marks each invalid field; no field helper left |
| 5 | `feat/cats-ui-kit-5-backoffice` | Login, customers, staff settings, agreements, pricing, order detail | `CustomerUi.field`, `boundField` and the `AdminTheme` field rules deleted |
| 6 | `feat/cats-ui-kit-6-configurator` | Configurator, calculator, Design Studio; the CI guard | No `mp-input` or `mp-btn` outside `ui/kit` |

Buttons come before the remaining fields (the Kyo stack had them the other way round), because the form page needs them. Steps 4–6 depend on 1–3 but not on each other; `ui/shared` is settled in step 3 so they do not meet there.

**Largest risk: `CheckoutView`.** The whole page is one region over many signals, including the error and the submitting flag, so any change rebuilds every input. Step 4 splits it into per-section regions first.

## 6. Full catalog

"Extend" means a kit component exists today.

| Component | Today | Wave |
|---|---|---|
| Text, password, search, number, text area, select fields | Hand-written | **1** |
| Form, rules, layout, error summary | Hand-written | **1** |
| Tooltip | CSS attribute | **1** |
| Button, icon button, button group | CSS classes; extend `Controls.iconButton` | **1** |
| Checkbox, checkbox group, switch | Raw checkboxes, custom toggles | 2 |
| Radio group, option cards | `mp-option-card` buttons without radio semantics | 2 |
| Pills / chips | `mp-pill` in 9 files | 2 |
| Segmented control | Extend `Controls.segmented` | 2 |
| Combo box as a field, multi-select | Extend `ComboBox`; the multi-select is inside `DataTable` | 2 |
| Dialog, confirm dialog | `mp-modal` shells in 7 files, none traps the focus | 3 |
| Drawer, popover | Cart drawer; `ActionMenu` panel | 3 |
| Menu | Extend `ActionMenu` with arrow keys | 3 |
| Toasts | Extend `ToastState`: tones, stacking, undo action | 3 |
| Alert | Extend `Badges.alertBanner` | 3 |
| Progress bar, meter, spinner, skeleton | Extend `LoadingIndicators` | 3 |
| Card, section card | `mp-card`, `CustomerUi.sectionCard` | 4 |
| Tabs, accordion, stepper, breadcrumbs | Extend `TabBar`; the stepper is in `CommonComponents` | 4 |
| Key–value list, KPI card, empty state, badge, avatar | `infoRow`, `profileField`, `kpiCard`; extend the rest | 4 |
| Data table, pagination, split layout | Extend `DataTable`; split it into parts | 4 |
| Date and date-range picker | Text input for the promo expiry | 4 |
| File drop zone | In `ui/shared`; the visual part moves to the kit | 4 |
| Slider, color picker, inline edit | Raw inputs in `EditorWidgets` | later |
| Copy button, error state | Hand-written in the apps | later |

Order: wave 2 completes forms, wave 3 fixes keyboard and focus behaviour of overlays, wave 4 is mostly consolidation. Each wave gets its own detailed plan when it starts. Move a component up if a feature needs it.

**Not planned** until something needs them: rich text editor, tree, carousel, time picker, charts.
