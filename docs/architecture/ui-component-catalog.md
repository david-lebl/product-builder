# UI Component Catalog — Plan

**Status:** Accepted (2026-12-25), waves 1 and 2 implemented. Waves 3 and 4 are scoped only.
**Goal:** every control in the apps comes from `ui/kit`, and every kit component is shown in all its states in a runnable catalog. Input fields come first.
**Current design system:** [ui-design-system.md](ui-design-system.md). **Prior art:** the ZIO + Laminar kit in PRs #335, #336 and #338.

## 1. Where we are

Views assemble controls by hand from kyo-ui elements and `mp-*` CSS classes. Counts are from `ui/*/src/main`, themes excluded:

| What | Today | Consequence |
|---|---|---|
| Buttons | 228 `mp-btn` class strings in 38 files | Variants, icons and busy states are re-decided per call site |
| Inputs | 81 `mp-input` class strings in 24 files | No shared read-only, clear, icon, help or error states |
| Field helpers | 6 separate ones: `CheckoutView.textField`, `StaffSettingsView.textField`, `CustomerUi.field`, `CustomerCreateForm.boundField`, `EditorWidgets.field`, `CompanyLookup.field` | Only the customer forms and the company lookup show errors next to the field |
| Labels | No label is linked to its input (`forId` is never used) | Clicking a label does nothing; screen readers announce unnamed inputs |
| Errors | `aria-invalid` only in `CustomerUi`, `aria-describedby` nowhere | Checkout shows one generic banner for any invalid field |
| Error styles | `mp-field-error`, `mp-field-required`, `mp-input-invalid` live in `AdminTheme` | `CompanyLookup` uses two of them on the storefront, where they have no style |
| Dialogs | 4 separate `mp-modal` shells, including the kit's `ConfirmDialog` | None trap focus, although kyo-ui has `focusTrap` and `focusRestore` |

`CustomerCreateForm` already has the right structure: one `SignalRef` per field, and only the messages re-render. Wave 1 generalises it.

## 2. What to take from the ZIO kit, and what to change

**Keep:** the visual anatomy (label row, one bordered box holding icon + input + actions, footer), quiet-until-blur validation, text-based number fields, the `Sm`/`Md` sizes, the `/kit/` catalog app, and the component list.

**Change:**

| ZIO kit | Kyo kit | Why |
|---|---|---|
| `TextField.of` / `bound` / `controlled`, each repeating about 28 parameters (643 lines) | One immutable `TextField(field)` with chained setters, like kyo-ui's own `input.value(..).placeholder(..)` | One place to add an option |
| `Validator[A]: A => Option[String]`; submit re-reads and re-parses the raw values | `Rule[Raw, A]: Raw => Result[FieldIssue, A]`; submit receives the parsed values | Validation and parsing cannot drift apart |
| Error text is a `String` | `FieldIssue` is data, translated when rendered | Errors follow an EN/CS switch, and tests compare values |
| `locale: Signal[Locale] = Val(Locale("en"))` on every component | `(using AppI18n[?])` | A forgotten argument silently gave English |
| Global counter for element ids | The field carries a fixed id | kyo-ui re-runs render code, so a counter would change ids on every render |
| `FocusKeeper` with a `MutationObserver` | Not needed | See 3.1 |
| Own `InputFilter` | kyo-ui's `InputFilter` / `inputMask` | Already built in |

## 3. Constraints from kyo-ui 1.0.0-RC7

kyo-ui has no reactive attributes. `disabled(signal)` and similar setters wrap the element in a region that re-renders. How a field is split into regions therefore decides whether typing works properly. The results below were measured with small pages in headless Chrome.

### 3.1 How the input must be bound

Test: put the caret inside the text, type one character, and let `aria-invalid` change as a result.

| Structure | Same DOM node | Undo works | False `blur` event |
|---|---|---|---|
| `input.value(ref)`, no reactive attributes | yes | yes | no |
| `state.render(s => input.value(ref).aria(..))` | **no** | **no** | **yes** |
| Whole field inside `state.render` | **no** | **no** | **yes** |
| `ref.combineLatest(state).render((v, s) => input.value(v).aria(..).onInput(..))` | yes | yes | no |

The false `blur` matters most: it would mark a field as visited while the user is still typing, so the error appears too early. Typing 26 characters with no delay lost nothing in the last structure.

**Rule 1: the control is one region holding exactly one `<input>`, given the value as a plain `String`, never as a `SignalRef`.** This lets kyo-ui patch the focused input in place.

**Rule 2: nothing above the input re-renders on field or form state.** The box gets its colours from the input's attributes with CSS: `.mp-input-box:has([aria-invalid="true"])`, `:has(:disabled)`, `:has([readonly])`. The clear button and the footer are separate regions.

**Rule 3: a `FormField` is created once in the page's state or session, never inside a render function.**

### 3.2 Gaps and workarounds

| Problem | Workaround |
|---|---|
| Every kyo `button` is `type="submit"`. In a form with a clearable field, the browser's default button was "Clear", so Enter would clear instead of save. | `notSubmit` on every kit button except the submit button: `type` property `button`, and the click does not propagate, because kyo-ui itself submits the form for any button |
| No API for `autocomplete` or `name` | Set them as DOM properties (checked for `autocomplete`). `maxLength` and `inputMode` **cannot** be set this way (names are lower-cased), so length is a counter plus a rule |
| A focused checkbox keeps its old tick when the state changes | Set the `checked` property (`""` means unticked) |
| `select.value(x)` does not select after a re-render (finding #24) | `SelectField` sets `selected` on the option |
| A late render overwrites text typed since | `InputGuard` (in `scala-js`) ignores writes of values older than the typed text |
| An event in a region skips the handlers of static elements above it, up to the enclosing region | `EventRoot(element)`; `FormLayout.form` uses it |
| `combineLatest` signals can show a change one second late | `SignalOps.prompt`, put after all combining |
| A click on the label or icon inside a submit button does not submit | `pointer-events: none` inside the kit's buttons |
| The browser shows its own message for an invalid e-mail | `KitDom.silenceNativeValidation` for `.mp-form` |
| `onKeyDown` makes Enter run twice: a button clicks twice, an input submits twice | Inputs: `FieldChrome.onKeys` keeps the key from the form. Overlays: `Overlays` in `scala-js` listens on the document (section 6). Other buttons: no kit button uses `onKeyDown` |
| No way to focus an element by id | `KitDom.focus(id)` in `ui/kit/src/main/scala-js`, a no-op in `scala-jvm` |

The property workarounds use kyo-ui's `jsProp`, which is `private[kyo]`. The kit reaches it from one small file in a `kyo.*` package. That may break on a Kyo upgrade, so everything goes through that file and is covered by the browser check in section 4.7.

**Browsers:** Chrome passes everything, including dead keys, which Czech keyboards rely on. Firefox passes too, but its headless window on macOS sends no focus events and cannot compose text, so those checks are skipped there. Safari and mobile autocorrect still need a check by hand.

## 4. Wave 1 — fields, forms and buttons

### 4.1 Validation model (`mpbuilder.ui.kit.form`)

A prototype of this API compiles and runs against RC7.

```scala
enum FieldIssue derives CanEqual:
  case Required, InvalidEmail, InvalidPhone, NotANumber
  case TooShort(min: Int)
  case TooLong(max: Int)
  case OutOfRange(min: Option[BigDecimal], max: Option[BigDecimal])
  case App(key: String, args: Map[String, String] = Map.empty) // a key from the app's own Fluent bundle

type Rule[-Raw, +A] = Raw => Result[FieldIssue, A]
```

- **`Rule`**: `text`, `required`, `optional(rule)`, `email`, `phone`, `int(min, max)`, `decimal(min, max)`, `maxLength`, and `to` for chaining.
- **`FormField[Raw, A]`** (`kyo.Field` is taken): `id`, `raw`, `rule` (a `Signal`, so the DIČ rule can depend on the country), `issue`, `edit`, `blur`, `reset`, `fail(issue)` for server errors, and `valid: A < (Async & Abort[FormInvalid])`.
- **`NumberBinding[A]`**: for a number that a controller owns and that has no submit (a configurator, an editor). Accepted text goes to the controller at once; incomplete or refused text stays in the field until the controller's number changes otherwise. The controller keeps one `NumberBindings`, which makes them and remembers the typed texts by field id: kyo-ui builds a region's content again for every event in it, so state created in a render function is lost.
- **`Form(fields*)`**: `submit`, `issues`, `isDirty`, `busy`, `reset`.

```scala
form.submit(for n <- name.valid; e <- email.valid yield RegisterCmd(n, e))(cmd => save(cmd))
```

`submit` shows the errors of **all** fields, focuses the first invalid one, and runs the action only with parsed values. It ignores a second submit while `busy`.

**When errors show:** after the first blur or a submit, then live on each edit. A server error clears on the next edit of that field.

**Domain types:** `ui/kit` must not depend on `modules.*`, so the bridge lives in `ui/shared`: `DomainRules.of(EmailAddress(_), FieldIssue.InvalidEmail)`. The domain messages are English developer text (`"String must not be empty"`), so the bridge replaces them with an issue instead of showing them, as `AuthModal` does today.

**Asynchronous checks** (ARES lookup, "e-mail already used") never run in a rule. They go through `Loaders` and report with `fail` or a status message, because an awaiting handler blocks every later click.

### 4.2 Field anatomy

```
 Label *  (?)                              ← linked with forId; (?) is a tooltip
┌──────────────────────────────────────────────────────────┐
│ icon  prefix │ value or placeholder │ suffix  ✕  action  │
└──────────────────────────────────────────────────────────┘
 Error, warning, success or help text               12 / 80
```

| Capability | Behaviour |
|---|---|
| Label, required `*` | Always linked to the input. The label is a constructor argument; `hideLabel` keeps it for screen readers |
| Placeholder | An example only, never a replacement for the label |
| Leading icon, prefix, suffix, trailing action | `Icon.Mail`, `+420`, `mm`, "Load from ARES" |
| Clear button | Only when non-empty and editable; keeps focus in the input; Escape also clears `SearchField` |
| Tooltip `(?)` | Opens on hover, focus and tap; closes on Escape. Not for information needed to fill in the field |
| Help text | Replaced by the error; `keepHelp` shows both |
| Message tones | Error, warning, success; always icon + text, never colour alone |
| Read-only | Focusable and copyable, dashed border, no clear button |
| Disabled | Not focusable, dimmed |
| Loading | Spinner in the trailing slot; typing stays possible |
| Counter | `12 / 80`, amber from 90 %, red when over |
| Sizes | `Md` 40 px for forms, `Sm` 32 px for toolbars and tables |
| Footer height | `Md` reserves one line, so an error appearing on blur cannot move the Save button away from the pointer |

```scala
TextField(session.email, t("checkout-email")).required
  .placeholder("jan@example.com")
  .icon(Icon.Mail).clearable
  .help(t("checkout-email-help"))
  .autocomplete("email")
  .ui
```

### 4.3 Components

| Component | Notes |
|---|---|
| `FieldChrome` | Label, box and footer. The one shell for every field, including the `ComboBox` and date fields of later waves |
| `TextField` | Kinds `text`, `email`, `tel`, `url`; `inputMask` for postal codes |
| `PasswordField` | Show/hide button, `current-password` / `new-password` |
| `SearchField` | Search icon, clear, Escape |
| `TextArea` | Rows, counter, `code` for JSON |
| `NumberField` | A text input with `InputFilter`, never `type="number"`. Accepts `,` and `.`; optional −/+ buttons and arrow keys (`step`, or `arrowStep` for the keys only); unit suffix. Keeps the typed text while it is invalid |
| `SelectField[A]` | Native `<select>` with typed options; for about 10 options or fewer, otherwise `ComboBox` |
| `Tooltip` | Replaces the `data-tooltip` CSS hint |
| `FormLayout` | `form`, `section`, `row` with weighted `cell`s that wrap where they do not fit, `actions` |
| `ErrorSummary` | List of issues that focuses the field on click; for long forms |
| `Button`, `IconButton`, `ButtonGroup` | `Primary` / `Secondary` / `Ghost` / `Danger` / `Success`, `Sm` / `Md` / `Lg`, icons, `busy`, `count`, `fullWidth`, `.submit`; `onColor` on brand backgrounds, `current` for navigation, `iconOnCompact` for headers. `IconButton` requires an accessible label; `danger` for deleting |

The built-in EN/CS copy goes to `KitLabels`; colours and rules go to `KitTheme`. The field rules in `AdminTheme` are deleted.

### 4.4 Catalog app

`apps/web/kit-catalog` depends only on `ui.kit.js` and is published at `/kit/` in the Pages site. Each component page has a live example with switches for its options, a table of all states, and the code snippet. The header switches EN/CS, light/dark and size. `verifyDeps` gets a rule that this module sees only `ui.kit`.

### 4.5 Steps (one PR each)

| # | PR | Contents | Done when |
|---|---|---|---|
| 1 | Foundations | `form` package, `FieldChrome`, `TextField`, `Tooltip`, `KitDom`, the property file, catalog app with the TextField page, browser check | The browser check passes in Chrome and Firefox |
| 2 | All fields | Remaining field components, `FormLayout`, `ErrorSummary` | Catalog shows every state of every field |
| 3 | Buttons | `Button`, `IconButton`, `ButtonGroup`; convert the existing kit components | No hand-written `mp-btn` left in `ui/kit` |
| 4 | Storefront | `AuthModal`, `CheckoutView`, `AccountView`, `CompanyLookup`, `CartDrawer` | Checkout marks each invalid field; no field helper left in the storefront |
| 5 | Backoffice | Login, customers, staff settings, agreements, pricing, order detail | `CustomerUi.field`, `boundField` and the `AdminTheme` field rules deleted |
| 6 | Configurator, calculator, studio | Including `mmInputField`, `bindIntInput`, `bindDecimalInput`, `EditorWidgets.field` | No `"mp-input"` or `"mp-btn"` outside `ui/kit` |

Steps 4–6 depend on 1–3 but not on each other.

**Largest risk: `CheckoutView`.** The whole page is one region over nine signals, including the error and the submitting flag, so any change rebuilds every input. Step 4 must split it into per-section regions first. `AuthModal` has the same shape with six signals.

### 4.6 Keeping it that way

`scripts/check-ui-kit-use.sh` (run by CI) fails when a kit class such as `mp-input`, `mp-btn`, `mp-dialog`, `mp-card` or `mp-tab`, or a raw `checkbox` or `radio`, appears in `ui/` or `apps/` outside `ui/kit`: use the kit component, and add missing options to the kit.

### 4.7 Tests

- **`ui.kit.jvm.test`**: rules, when errors show, typed submit, label / `aria-*` wiring, EN and CS text.
- **Browser check**: `./mill apps.web.kit-catalog.fastLinkJS && ./scripts/kit-browser-check.scala [chrome|firefox]` drives the built catalog with real key and mouse input and asserts section 3 — same node, caret, undo, no false blur, default button. CI runs it in Chrome. JVM tests cannot see any of these.
- **Existing suites**: `StorefrontUiSpec`, `BackofficeUiSpec`, `ui.e2e.test`.

## 5. Wave 2 — choices

| Component | Notes |
|---|---|
| `ChoiceGroup` | One of a few visible options, as native radio buttons in four looks: list, `cards`, `pills`, `segmented`. `ChoiceItem` adds an icon, badge, count, details and `disabled`. `otherwise` shows a value outside the options |
| `CheckboxGroup` | The same looks and items for a `Set[A]` |
| `Checkbox`, `Switch` | One yes or no. `Checkbox.card` opens more fields while ticked. `Rule.accepted` for terms |
| `ComboBox` | Now a field: label, help, errors, `disabled`. Finds words in any order without accents |
| `MultiSelect` | Tags plus a searchable checklist; moved out of `DataTable`, which uses it for long filters |
| `Chip`, `RemovableTag`, `CardButton` | Buttons that look like choices but run an action |

**Which one:** up to about seven options `ChoiceGroup`, up to about ten `SelectField`, more `ComboBox`. For several values `CheckboxGroup`, then `MultiSelect`.

They replace `Controls.segmented`, `ComboBox.render` and the `mp-pill*`, `mp-seg*`, `mp-option-card*` and `mp-dt-check*` classes. The old ones were buttons that only looked like choices: screen readers did not say which one was chosen, and arrow keys did nothing.

| kyo-ui problem | Workaround |
|---|---|
| Inside a form, a radio group could show no choice at all. kyo-ui parses the HTML of the first render again to compare it, and the browser counts the parsed buttons to the group of the same name in the form. | `ChoiceGroup` sets `name` as a DOM property, which parsed HTML does not have |
| The browser changes a box before the click handler runs. When the change is refused, nothing is rendered, and the box stays wrong. | `KitDom.whileChecking` shows the real state after the edit |
| Focus is lost when a popup with the focused input closes | `KitDom.focus` waits a few frames for the element, so the field gets the focus back |

## 6. Wave 3 — overlays and feedback

| Component | Notes |
|---|---|
| `Dialog` | Header, scrolling content, fixed footer; three sizes. `keepOnOutsideClick` for forms |
| `Drawer` | The same at the right edge; a sheet from the bottom on phones |
| `ConfirmDialog` | A question with an optional or required reason, now a `Dialog` |
| `Popover` | A small panel at a control; `MultiSelect` uses it |
| `ActionMenu` | Now a real menu: `role="menu"`, arrow keys, Home, End |
| `Toasts` | Tones, up to three at once, an action such as "Undo". Errors stay twice as long |
| `Alert` | Tone, icon, lines, buttons, close button, `small`, `live` |
| `Progress`, `Spinner`, `Skeleton`, `NetworkBar` | `Skeleton` and `NetworkBar` were `LoadingIndicators` |
| `Tone` | Neutral, brand, success, warning, danger: one set of names for all of them |

**Which one:** the result of an action is a toast. What the user must know or correct is an alert, or the message of a field. A question is a `ConfirmDialog`. A few settings are a popover, anything longer a dialog.

They replace seven hand-written dialog shells, `Badges.alertBanner`, `Controls.toast`, `ToastState`, about a dozen coloured boxes and the classes `mp-modal*`, `mp-backdrop`, `mp-upload-track` and `mp-upload-fill`. Before, no dialog kept Tab inside, closed on Escape or gave the focus back.

**How the keyboard behaviour works.** kyo-ui has a `focusTrap`, but its browser backend ignores it, and there is no `preventDefault`. So components only mark their elements, and one listener per page (`Overlays` in `ui/kit/src/main/scala-js`) does the rest:

- `data-mp-overlay="modal | menu | popover"` with a unique `id` marks an open panel. Its appearance and removal are the only signals; there is no open or close call to forget.
- `data-mp-dismiss` marks what closes it. Escape clicks that element in the newest overlay, so closing has one code path.
- The focus goes into the panel and back to the control that opened it. That control may have been rendered again, so it is found by `id` or kyo's path. A dialog opened from a menu returns the focus to the menu's button.
- Escape in a search field with text empties the field first.

`Meter` was planned but nothing needs one yet; `Progress` with a tone covers the known cases.

## 7. Wave 4 — layout, data and dates

| Component | Notes |
|---|---|
| `Card` | Title, subtitle, icon, badges, buttons; `small`, `active` while it is edited, `centered` for a message instead of a page |
| `Tabs` | Now real tabs: `role="tablist"`, arrow keys, Home, End. `.panel(content)` names the content after its tab |
| `Disclosure`, `Accordion` | A title that opens its content; the content is built only when it is open |
| `Stepper` | Read-only progress; the tone shows an order on hold |
| `Breadcrumbs` | Levels marked with `hideOnPhone` are left out on small screens |
| `KeyValues` | Labels with values: as a bill, `lined`, `stacked` or in `columns`; `strong` for a total |
| `StatCard` | A number with its label; with `onClick` it is a button |
| `EmptyState`, `Badge`, `Avatar` | Moved out of `Controls` and `Badges`. `Badge` takes a `Tone` and an icon, and replaces `mp-chip` |
| `DataTable` | Made of `Pagination` and `SplitLayout`, which also work alone. Rows open with Enter or Space, and `aria-sort` tells the sorting |
| `DateField`, `DateRangeField` | The browser's date input as a field, with `Rule.date` and `DateRange` |
| `DropZone` | The visual part of the artwork upload, now also for the keyboard |

**Which one:** parts of a page are cards, not cards inside cards. Of several equal parts only one shows: tabs. Something few users need: a disclosure. A choice that is a value of a form is a `ChoiceGroup(..).segmented`, not tabs.

They replace 54 `mp-card` blocks, `TabBar`, `CustomerUi.sectionCard`, the helpers `kvRow`, `infoRow`, `totalRow`, `profileField`, `kpiCard`, `statTile`, `statBox`, and two hand-made breadcrumbs and one stepper.

**Why the browser's own calendar.** It works with the keyboard, with screen readers and on phones, knows the user's date format, and costs no code. The price: its look differs between browsers, and it follows the language of the system, not the one chosen on the page. A calendar of our own is worth its effort only when days need marks, such as a delivery calendar with full days.

**Keyboard and mouse in the browser.** As with overlays, components only mark their elements. `Keys` and `Splits` in `ui/kit/src/main/scala-js` do the rest, once per page:

- `role="tablist"`: arrow keys, Home and End open a tab and keep the focus on it, although the tabs are rendered again.
- `data-mp-activate="true"`: Enter and Space click an element that is not a button, such as a table row, without scrolling the page.
- `data-mp-split-handle="<id>"`: drags the border of a `SplitLayout` and keeps its width in `localStorage`. This was part of `ui/browser` before.

## 8. Full catalog

All four waves are done. "Today" describes the state before them; "extend" means a kit component existed.

| Component | Today | Wave |
|---|---|---|
| Text, password, search, number, text area, select fields | Hand-written | **1** |
| Form, rules, layout, error summary | Hand-written | **1** |
| Tooltip | CSS attribute | **1** |
| Button, icon button, button group | CSS classes; extend `Controls.iconButton` | **1** |
| Checkbox, checkbox group, switch | 2 raw checkboxes, custom toggles | **2** |
| Radio group, option cards | `mp-option-card` buttons without radio semantics | **2** |
| Pills / chips | 33 `mp-pill` uses | **2** |
| Segmented control | Extend `Controls.segmented` | **2** |
| Combo box as a field, multi-select | Extend `ComboBox`; the multi-select is inside `DataTable` | **2** |
| Dialog, confirm dialog | 7 `mp-modal` shells; `ConfirmDialog` moves onto the new `Dialog` | **3** |
| Drawer, popover | Cart drawer; `ActionMenu` panel | **3** |
| Menu | Extend `ActionMenu` with arrow keys | **3** |
| Toasts | Extend `ToastState`: tones, stacking, undo action | **3** |
| Alert | Extend `Badges.alertBanner` (25 uses) | **3** |
| Progress bar, spinner, skeleton | Extend `LoadingIndicators` | **3** |
| Card, section card | 54 `mp-card` uses, `CustomerUi.sectionCard` | **4** |
| Tabs, accordion, stepper, breadcrumbs | Extend `TabBar`; the stepper is in `CommonComponents` | **4** |
| Key–value list, KPI card, empty state, badge, avatar | `infoRow`, `kvRow`, `profileField`, `kpiCard`; extend the rest | **4** |
| Data table, pagination, split layout | Extend `DataTable`; split it into parts | **4** |
| Date and date-range picker | Text input for the promo expiry | **4** |
| File drop zone | In `ui/shared`; the visual part moves to the kit | **4** |

**Not planned** until something needs them: rich text editor, tree, carousel, colour picker, time picker, charts (kyo-ui has its own).

## 9. Decisions (confirmed 2026-12-25)

1. **`private[kyo]` `jsProp` is used through one file.** Without it there is no `autocomplete`, and `<form>` cannot be used with clearable fields.
2. **The catalog is published on GitHub Pages at `/kit/`**, as in the ZIO branch.
3. **`Button` is part of wave 1.** Fields and forms need it, and it is the most duplicated control.

The kyo-ui problems found on the way are #31–#39 in [kyo-ecosystem-findings.md](../../alternatives/findings/kyo-ecosystem-findings.md).
