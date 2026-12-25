# UI Component Catalog (`ui/kit` + `/kit/`) — Implementation Plan

> Detailed architecture and phased rollout plan for building a complete, domain-free UI component catalog in `ui/kit` and an interactive `/kit/` showcase app on the ZIO + Laminar stack (`origin/zio`).

## 1. Goals & Motivation

1. **One consistent, accessible component system** across Storefront, Backoffice, Configurator, Calculator, and Design Studio — eliminating ad-hoc `<input>`, `<select>`, `<textarea>`, and `<button>` markup, hand-rolled error banners, and duplicated label/validation boilerplate.
2. **Domain-free & open-source ready (`ui/kit`)**: `ui/kit` depends only on Laminar (`17.2.1`) and ZIO (`2.1.27` + `zio-prelude`), enforced by `./mill verifyDeps` (Rule 4: `ui.kit` never depends on `modules.*`). Domain validation bridges live in `ui/shared`.
3. **Compile-time safe, idiomatic Laminar + ZIO APIs**: incorporate five core lessons learned from comparing the earlier ZIO PR stack (`origin/feat/ui-kit-phase1..3`) against our Kyo kit design:
   - **Implicit i18n (`using AppI18n[?]`) + data-driven `FieldIssue`** instead of defaulted `locale: Signal[Locale] = Val(Locale("en"))` and string-typed errors.
   - **Fluent immutable case-class builders** instead of 28-parameter `of`/`bound`/`controlled` overloads.
   - **Parsing `Rule[-Raw, +A]` + typed `Form.submit`** instead of string-returning `Validator[A]: A => Option[String]` that drifts from domain parsing.
   - **Explicit semantic field IDs** instead of a mutable global `nextId` counter.
   - **Fine-grained Laminar reactive bindings** instead of coarse `child <-- combined.map(...)` re-renders propped up by a global `MutationObserver` (`FocusKeeper`).
4. **Interactive `/kit/` catalog app**: a standalone Scala.js bundle (`apps/web/kit-catalog`) with live interactive demos, theme & EN/CS language toggles, and validation playgrounds so every component can be developed and visually verified in isolation.

---

## 2. Current State Inventory (`origin/zio`)

### 2.1 Existing `ui/kit` Surface (23 main files, 3 test files)

`ui/kit` (`mpbuilder.ui.kit.*`) already provides the reactive bridge, design tokens, and several higher-level widgets:

| Package | Existing Files | Status / Notes |
|---|---|---|
| `reactive` | `VarRef`, `UiRuntime` | Solid. `VarRef[A]` wraps Airstream `Var[A]` with ZIO `Ref`-like API (`get`/`set`/`update`/`modify`), implicit `Conversion[VarRef[A], StrictSignal[A]]`, and `.writer`. `UiRuntime` provides `.run` / `.runWith` event handler extensions, fiber tracking (`idle`), `innerHtml`, `attr`. |
| `i18n` | `AppI18n[L]`, `I18nBundles`, `Ftl`, `KitLabels` | `AppI18n[L]` exposes `language: VarRef[L]`, `locale: Signal[Locale]`, `t(key, args): Signal[String]`, `now`, `nowSync`. `KitLabels` has 23 EN/CS strings for chrome/table/theme labels (`KitLabels.of(locale)`). No validation/field/date-picker labels yet. |
| `theme` | `KitTheme`, `ThemeController` | Complete CSS custom-property token palette (`--mp-*`, light + dark), layout/typography modifiers (`stackXs..Lg`, `rowXs..Md`, `rowBetween`, `labelStyle`, `mutedText`, `smallText`, `sectionTitle`, `visuallyHidden`), `baseCss`, `themeCss`, `css`, `documentCss`. |
| `task` | `Loaders` | Scoped ZIO fiber loaders driven by Airstream signals. |
| `components` | `ActionMenu`, `Badges`, `ComboBox`, `ConfirmDialog`, `Controls`, `DataTable`, `DropZoneRegistry`, `FocusKeeper`, `Icons` (79 stroke icons), `InputFilter`, `LoadingIndicators`, `NetworkActivity`, `QrCodeVisual`, `SplitRatio`, `TabBar`, `ToastState` | **Missing:** form field primitives (`TextField`, `NumberField`, `TextArea`, `SelectField`, `FieldChrome`, `FormLayout`), typed `Button` / `ButtonGroup`, `Tooltip`, choice controls (`Checkbox`, `Switch`, `RadioGroup`, `MultiSelectComboBox`), overlays (`Dialog`, `Drawer`, `Popover`), feedback (`Alert`, `ProgressBar`, stacked toasts), layout/nav (`Card`, `Accordion`, `Breadcrumbs`, `Stepper`, `SplitLayout`), and `DatePicker`. |
| `test` | `ConfirmDialogSpec`, `ToastStateSpec`, `LoadersSpec` | Runs on Node.js + jsdom via `ui/testkit`'s `Dom` and `ZSpec`. |

Notable existing primitives to build on or retire:
- **`InputFilter`** (`ui/kit/.../components/InputFilter.scala`) already exists with `Digits`, `Decimal`, and `Allowed(chars)` using `beforeinput` + `inputmode`, used in 5 views (`ConfiguratorView`, `ProductDetailView`, `AgreementEditorView`, `OrderDetailView`, `PricingManagerView`). Wave 1 will integrate it directly into `TextField` / `NumberField` and add signed/phone presets as needed.
- **`FocusKeeper`** (`ui/kit/.../components/FocusKeeper.scala`) is installed globally in `BrowserGlue.installPage`, `CalculatorBoot`, and `EditorMain` to restore focus/caret via a `MutationObserver` when coarse `child <-- state.map(...)` blocks tear down and recreate `<input>` elements on every keystroke. Splitting those coarse views into fine-grained Laminar bindings will let us retire `FocusKeeper`.
- **`ToastState`** currently holds only a single `Option[String]` message; Wave 2 upgrades it to stacked, typed-tone toasts.
- **`ConfirmDialog`** currently renders its own `.mp-modal-backdrop` / `.mp-modal` markup; Wave 2 layers it cleanly over `Dialog`.

### 2.2 Raw HTML Form Element Footprint Across UI Modules

Counts of raw Laminar HTML form tags in `src/main/scala` on `origin/zio`:

| Module | Scala Files | `input(` | `textarea(` | `select(` | `button(` | Notable Form / Coarse-Render Hotspots |
|---|---:|---:|---:|---:|---:|---|
| `ui/kit` | 23 | 3 | 0 | 0 | 31 | `ComboBox`, `DataTable`, `ConfirmDialog`, `Controls` |
| `ui/shared` | 12 | 3 | 0 | 1 | 18 | `CompanyLookup` (IČO lookup + autofill), `ProductionNoteEditor` |
| `ui/configurator` | 5 | 9 | 0 | 1 | 30 | `ConfiguratorView` (quantity, width/height mm, pages, custom inputs) |
| `ui/storefront` | 20 | 17 | 0 | 0 | 89 | `CheckoutView` (9-way `combineLatest` coarse render!), `AuthModal` (6-way `combineLatest` coarse render!), `ProductDetailView`, `CartDrawer`, `AccountView` |
| `ui/calculator` | 4 | 3 | 0 | 0 | 4 | `CalculatorView` (embeds configurator + currency/quantity controls) |
| `ui/backoffice` | 22 | 25 | 0 | 18 | 91 | `AdminLoginView`, `CustomerCreateForm`, `CustomerProfileTab`, `CustomerCommercialTab`, `StaffSettingsView` (coarse 5-way `combineLatest`), `AgreementEditorView`, `PricingManagerView`, `OrderDetailView`, `CatalogManagerView` |
| `ui/studio` | 14 | 4 | 0 | 4 | 61 | `EditorWidgets`, `InspectorView`, `HomeView` |
| **Total (apps + shared)** | **77** | **61** | **0** | **24** | **293** | **85 raw form fields + 293 raw buttons** |

### 2.3 Module Layering Rules (`build.mill` & `./mill verifyDeps`)

Relevant dependency guard rules enforced in CI:
- **Rule 4 (`ui.*`)**: `ui.*` never depends on a BFF `01-c-core`, a `02-o-*` / `02-i-http` adapter, or `apps.*`. Only `ui.http-client` sees a BFF `01-i-http-api`.
- **Rule 4 (`ui.kit`)**: `ui.kit` is strictly domain-free — **no `modules.*` dependencies**, not even `modules.shared`.
- **Rule 5 (production web bundles)**: `apps.web.{storefront, backoffice, calculator, studio}` never depend on `apps.runtime.*`.
- **Catalog app (`apps.web.kit-catalog`)**: depends **only** on `ui.kit` (so it also acts as a compile-time proof that `ui.kit` is completely self-contained and domain-free).

---

## 3. Core Architecture & API Design

### 3.1 Implicit i18n Context (`using AppI18n[?]`) & Data-Driven `FieldIssue`

#### Why not `locale: Signal[Locale] = Val(Locale("en"))`?
In the earlier `origin/feat/ui-kit-phase3` prototype, every component took `locale: Signal[Locale] = Val(Locale("en"))`. Forgetting to pass `locale` compiled silently and left clear buttons, password toggles, and validation messages stuck in English even when the user switched to Czech.

#### New design
1. **Ambient `using i18n: AppI18n[?]`**:
   - Every localized kit component (form fields, `FieldChrome`, `Button` when using kit labels, `DatePicker`, `ComboBox`, etc.) takes `(using i18n: AppI18n[?])`.
   - Forgetting to have an `AppI18n` in scope is a **compile error**, never silent English.
   - Views already receive `state.i18n` (or `i18n: AppI18n[Language]`); adding a single `given AppI18n[?] = state.i18n` at the top of a view function wires every nested kit component automatically.
   - `AppI18n` itself stays unchanged (`locale: Signal[Locale]`, `t(key, args): Signal[String]`); kit components derive `KitLabels` via `i18n.locale.map(KitLabels.of)` and translate application-level keys via `i18n.t(key, args)`.

2. **Data-driven `FieldIssue` (in `mpbuilder.ui.kit.form`)**:
   ```scala
   enum FieldIssue derives CanEqual:
     case Required
     case InvalidEmail
     case InvalidPhone
     case NotANumber
     case NotAnInteger
     case TooShort(min: Int)
     case TooLong(max: Int)
     case OutOfRange(min: Option[BigDecimal], max: Option[BigDecimal])
     case InvalidFormat
     case App(key: String, args: Map[String, Any] = Map.empty)
   ```
   - Built-in kit issues (`Required`, `InvalidEmail`, `TooShort`, `OutOfRange`, …) are translated inside `FieldChrome` via `i18n.locale.map(loc => KitLabels.of(loc).formatIssue(issue))`.
   - Domain/app-specific issues use `FieldIssue.App("err-ico-invalid")` (or with args `Map("min" -> 10)`), translated inside `FieldChrome` via `i18n.t(key, args)` — which also participates in `TranslationBundlesSpec` EN/CS completeness checks!
   - **Benefits:**
     - Forms and `Rule`s never capture `KitLabels` or `Signal[KitLabels]`.
     - Switching EN ↔ CS live-updates every visible validation error automatically.
     - Unit tests assert exact ADTs (`FieldIssue.TooShort(8)`, `FieldIssue.App("err-ico-format")`) instead of brittle English strings.

3. **Reactive `Button.tooltip`**:
   - `Button.tooltip: Option[Signal[String]]` (with an overload accepting plain `String` via `.tooltip(i18n.t("..."))` or `.tooltip("...")`), matching `FieldChrome.tooltip: Option[Signal[String]]`.

---

### 3.2 Parsing `Rule[-Raw, +A]`, `Field[Raw, A]`, and Typed `Form`

Package: `mpbuilder.ui.kit.form` (replacing the old `mpbuilder.ui.kit.validation`).

#### `Rule[-Raw, +A]` — Parse, Don't Just Validate
Instead of `Validator[A]: A => Option[String]` (where a form validates a `String` and then parses it a second time on submit), a `Rule` parses raw input into a typed value `A` or fails with a `FieldIssue`:

```scala
final case class Rule[-Raw, +A](parse: Raw => Either[FieldIssue, A]):
  def apply(raw: Raw): Either[FieldIssue, A] = parse(raw)

  def map[B](f: A => B): Rule[Raw, B] =
    Rule(raw => parse(raw).map(f))

  def flatMap[R <: Raw, B](f: A => Rule[R, B]): Rule[R, B] =
    Rule(raw => parse(raw).flatMap(a => f(a).parse(raw)))

  /** Compose parsing sequentially: parse Raw => A, then A => B. */
  def andThen[B](next: Rule[A, B]): Rule[Raw, B] =
    Rule(raw => parse(raw).flatMap(next.parse))

  /** Add a predicate guard after parsing. */
  def ensure(pred: A => Boolean, issue: => FieldIssue): Rule[Raw, A] =
    Rule(raw => parse(raw).flatMap(a => if pred(a) then Right(a) else Left(issue)))

  /** Turn a Rule[String, A] into an optional rule: blank input yields Right(None). */
  def optional(using Raw =:= String): Rule[String, Option[A]] =
    Rule(s => if s.trim.isEmpty then Right(None) else parse(s.asInstanceOf[Raw]).map(Some(_)))
```

Standard combinators in `object Rule`:
- `Rule.identity[A]`: `Rule(Right(_))`
- `Rule.required`: `Rule[String, String]` (trims and checks non-empty, else `FieldIssue.Required`)
- `Rule.requiredOption[A]`: `Rule[Option[A], A]`
- `Rule.trimmed`: `Rule[String, String]` (`Right(s.trim)`)
- `Rule.minLength(min)` / `Rule.maxLength(max)`
- `Rule.email`: `Rule[String, String]` (validates format, fails `FieldIssue.InvalidEmail`)
- `Rule.phone`: `Rule[String, String]` (normalizes spaces/dashes, fails `FieldIssue.InvalidPhone`)
- `Rule.int` / `Rule.decimal`: parses `String => Either[FieldIssue, Int | BigDecimal]` (accepts `.` or `,` for decimals, fails `NotAnInteger` / `NotANumber`)
- `Rule.between(min, max)` / `Rule.min(v)` / `Rule.max(v)` (for `Int` and `BigDecimal`, fails `FieldIssue.OutOfRange`)
- `Rule.pattern(regex, issue)`
- `Rule.fromEither[Raw, A](f: Raw => Either[Any, A], onError: FieldIssue)`: lifts domain smart constructors cleanly without leaking raw error strings.
- `Rule.when(cond: => Boolean)(rule: Rule[String, A])`: conditional validation (e.g. shipping fields only required when `sameAsBilling == false`).

#### `Field[Raw, A]` — Explicit Stable ID + Raw & Parsed State
```scala
enum ValidateMode derives CanEqual:
  case OnBlurThenLive // default: quiet until blur or submit, then live-clears on edit
  case Live           // validates from first keystroke
  case OnSubmit       // validates only on form submit

final class Field[Raw, A] private (
    val id: String,                // explicit semantic DOM id, e.g. "checkout-email"
    val raw: VarRef[Raw],          // bound directly to the input control
    val touched: VarRef[Boolean],
    val submitted: VarRef[Boolean],
    val serverIssue: VarRef[Option[FieldIssue]], // cleared automatically on next raw edit
    val mode: ValidateMode,
    rule: Rule[Raw, A],
    initial: Raw
):
  def parsed: Signal[Either[FieldIssue, A]]
  def value: Signal[Option[A]]                  // parsed.map(_.toOption)
  def rawIssue: Signal[Option[FieldIssue]]      // client rule issue or serverIssue
  def visibleIssue: Signal[Option[FieldIssue]]  // gated by mode / touched / submitted
  def isValid: Signal[Boolean]
  def set(v: Raw): UIO[Unit]                    // updates raw + clears serverIssue
  def touch: UIO[Unit]                          // called on blur
  def reveal: UIO[Unit]                         // sets submitted = true, returns Either[FieldIssue, A]
  def validateNow: UIO[Either[FieldIssue, A]]
  def setServerIssue(issue: Option[FieldIssue]): UIO[Unit]
  def reset: UIO[Unit]
  def focus: UIO[Unit]                          // focuses DOM element by `id`
```

Key properties:
- **No mutable global `nextId` counter**: `Field.text(id = "checkout-email", initial = "", rule = Rule.required.andThen(Rule.email))` (and `Field.optional`, `Field.int`, `Field.decimal`, `Field.select`). Semantic IDs make DOM inspection, jsdom tests, ARIA `aria-describedby` (`s"$id-hint"`, `s"$id-error"`), and focus-first-invalid deterministic and SSR/test-safe.
- **Server-side errors** (e.g. "email already registered" or "invalid credentials") attach cleanly via `field.setServerIssue(Some(FieldIssue.App("err-email-taken")))` and auto-clear as soon as the user edits `field`.

#### `Form` — Typed `submit(command)(run)` with Built-in `busy` & Focus-First-Invalid
```scala
final class Form private (
    fields: () => Seq[Field[?, ?]],
    val busy: VarRef[Boolean],
    val formIssue: VarRef[Option[FieldIssue]]
):
  /** Reveals all field errors, focuses the first invalid field by its semantic ID,
    * guards against double-submit via `busy`, and runs `run(cmd)` only when `build` succeeds.
    */
  def submit[Cmd](build: => Either[FieldIssue, Cmd])(run: Cmd => UIO[Unit]): UIO[Unit]

  /** Convenience overload using ZIO Prelude `Validation` or applicative field tuple parsing:
    * validates all registered fields first, then runs `extract` to assemble `Cmd`.
    */
  def submitParsed[Cmd](extract: => Option[Cmd])(run: Cmd => UIO[Unit]): UIO[Unit]

  def reset: UIO[Unit]
  def isDirty: Signal[Boolean]
```
How `Form.submit` works step by step:
1. If `busy.now()` is `true`, return immediately (prevents double-submit).
2. Clear `formIssue`.
3. Call `reveal` on every registered field (supporting dynamic field lists, e.g. when "Business customer" or "Different shipping address" toggles extra fields in/out).
4. If any field is invalid, focus the first invalid field via `dom.document.getElementById(firstInvalid.id)` and return without calling `run`.
5. Otherwise, evaluate `build` (which reads each field's parsed `A` directly — guaranteed to match the validated values!).
6. Set `busy := true`, execute `run(cmd)` with `ZIO.ensuring(busy.set(false))`.

#### `DomainRules` in `ui/shared`
`ui/kit` stays 100% domain-free. In `ui/shared` (`mpbuilder.ui.shared.form.DomainRules`), we bridge domain smart constructors from `modules/shared` and `modules/customers` to `Rule[String, DomainType]`, mapping failures to `FieldIssue.App("...")` keys (with EN + CS translations in `SharedTranslations`):
- `DomainRules.nonEmptyString: Rule[String, NonEmptyString]`
- `DomainRules.emailAddress: Rule[String, EmailAddress]`
- `DomainRules.ico: Rule[String, Ico]` (8-digit Czech company ID)
- `DomainRules.positiveMm: Rule[String, PositiveMm]`
- `DomainRules.nonNegativeMm: Rule[String, NonNegativeMm]`
- `DomainRules.quantity(min: Int = 1): Rule[String, Quantity]`
- `DomainRules.money: Rule[String, Money]`
- `DomainRules.percentage: Rule[String, Percentage]`

Raw English error strings from domain constructors (like `"EmailAddress must contain @"` or `"Ico must be 8 digits"`) never reach the UI.

---

### 3.3 `FieldChrome` & `Tooltip`

`FieldChrome` (`mpbuilder.ui.kit.components.FieldChrome`) renders the shared wrapper around every form control (`TextField`, `NumberField`, `TextArea`, `SelectField`, `DatePicker`, `ComboBox`):

```
[Label *] [?]                         <- label (for = id), required asterisk, optional Tooltip
[ leadingIcon | prefix | <control> | clearBtn | suffix | trailingIcon ]   <- .mp-field-box
[ helper text  OR  inline error ]  [ 42/200 ]  <- .mp-field-footer (aria-describedby)
```

- Takes `(using i18n: AppI18n[?])`.
- Renders `visibleIssue: Signal[Option[FieldIssue]]` reactively inside `.mp-field-error` with `role="alert"` and `id := s"$id-error"`.
- Translates `FieldIssue` via `i18n`: built-in issues use `KitLabels.of(locale)`, `FieldIssue.App(key, args)` uses `i18n.t(key, args)`.
- Supports `keepHelperOnError: Boolean` (default `false`: error replaces helper text to avoid layout jump; `true` keeps helper visible above error).
- Supports `FieldSize` (`Sm`, `Md`, `Lg`) via CSS classes `.mp-field-sm`, `.mp-field-md`, `.mp-field-lg`.
- `Tooltip` (`mpbuilder.ui.kit.components.Tooltip`) wraps any element or renders an info-icon trigger with `Signal[String]` content, placement (`Top`, `Bottom`, `Left`, `Right`), and `aria-describedby` / hover+focus visibility.

---

### 3.4 Fluent Immutable Builder Constructors

Instead of 28-parameter `of(...)` / `bound(...)` / `controlled(...)` methods with long lists of default arguments, every component is an **immutable case class** with chained builder methods and a terminal `.ui` (or implicit `Conversion[Builder, HtmlElement]` if desired — explicit `.ui` is clearest and avoids implicit-conversion surprises):

```scala
// Bound to a Field[String, A] (primary path — auto-wires id, value, blur, error, clear)
TextField(emailField)
  .label(i18n.t("checkout-email"))
  .required
  .placeholder(i18n.t("checkout-email-placeholder"))
  .icon(Icon.Mail)
  .clearable
  .autoComplete("email")
  .ui

// Preset constructors return the exact same TextField builder:
TextField.email(emailField).label(i18n.t("auth-email")).required.ui
TextField.password(passwordField).label(i18n.t("auth-password")).required.ui
TextField.search(queryRef).placeholder(i18n.t("catalog-search")).clearable.ui
TextField.phone(phoneField).label(i18n.t("checkout-phone")).ui

// Thin 1-line constructors for non-Field bindings (same builder):
TextField.of(ref, id = "promo-code").placeholder(i18n.t("promo-placeholder")).ui
TextField.controlled(value, onInput, id = "custom-name").size(FieldSize.Sm).ui

// Escape hatch for arbitrary Laminar Mod[Input]*:
TextField(field).mods(dataAttr("testid") := "email-input", onFocus --> ...).ui
```

The same fluent builder pattern applies uniformly across all Wave 1–4 components:
- **`NumberField`**: `NumberField(qtyField).label(...).min(1).max(10000).step(10).stepper.suffix("ks").ui` (with `.integer`, `.decimal`, `.stepper`, `.of(ref, id)`, `.controlled(v, onInput, id)`). Uses `<input type="text">` + `InputFilter.Digits` / `InputFilter.Decimal` (never `<input type="number">`) so the caret never jumps and locale decimal commas work cleanly.
- **`TextArea`**: `TextArea(notesField).label(...).rows(4).maxLength(500).showCounter.autoResize.ui`
- **`SelectField[A]`**: `SelectField(countryField, options, renderOption).label(...).placeholder(...).ui`
- **`Button`**:
  ```scala
  Button(i18n.t("checkout-place-order"), onSubmit)
    .primary
    .size(Button.Size.Lg)
    .icon(Icon.Check)
    .loading(form.busy)
    .disabled(cannotSubmit)
    .tooltip(i18n.t("checkout-submit-hint"))
    .fullWidth
    .ui
  ```
  Shorthands: `.primary`, `.secondary`, `.ghost`, `.danger`, `.success`, `.sm`, `.lg`, `.icon(...)`, `.iconEnd(...)`, `.count(sig)`, `.submit` (`typ := "submit"`), `.tooltip(sig: Signal[String])`, `.tooltip(s: String)`, `.mods(...)`.

---

### 3.5 Playing to Laminar's Strengths & Retiring `FocusKeeper`

1. **Native Laminar reactive attributes** inside every kit component:
   - `cls("mp-field-invalid") <-- hasIssue`
   - `cls("mp-field-disabled") <-- disabled`
   - `cls("mp-field-readonly") <-- readOnly`
   - `disabled <-- effDisabled`
   - `readOnly <-- readOnlySig`
   - `aria.invalid <-- hasIssue`
   - `aria.describedBy <-- describedBySig`
   - `typ := "button"` (explicit default on `Button` so buttons inside `<form>` never accidentally trigger native form submit)
   - `autoComplete`, `maxLength`, `inputMode` bound directly on the DOM element.
2. **Splitting coarse `child <-- state.map(...)` views**:
   - Currently, views like `CheckoutView` (9-way `combineLatest` wrapping the entire page) and `AuthModal` (6-way `combineLatest` wrapping the entire modal body) rebuild the DOM subtree on every unrelated signal tick, which forces `FocusKeeper`'s global `MutationObserver` to hack focus back.
   - During Wave 1 migrations, we refactor those views so the form structure mounts **once** and only narrow leaf regions (`child.text <--`, `cls <--`, `hidden <--`, or small conditional sections like the shipping address block or confirmation screen) subscribe to the specific signals they depend on.
   - Once all form views use fine-grained Laminar bindings (completed across Waves 1–4), `FocusKeeper` can be removed completely.

---

## 4. Wave 1 — Detailed Implementation Plan

Wave 1 delivers the core form/validation architecture, all primary input & button components, the interactive `/kit/` catalog app, comprehensive tests, and the first wave of view migrations across all apps.

### 4.1 Foundations (`ui/kit`)

| Item | Package / File | Details |
|---|---|---|
| `FieldChrome` | `mpbuilder.ui.kit.components.FieldChrome` | Shared chrome wrapper (`FieldSize`: `Sm`, `Md`, `Lg`), `(using AppI18n[?])`, reactive label/required/tooltip, affix box (`.mp-field-box`), reactive `FieldIssue` error (`role="alert"`), helper text, character counter, ARIA wiring (`for`, `aria-invalid`, `aria-describedby`). |
| `Tooltip` | `mpbuilder.ui.kit.components.Tooltip` | Hover/focus tooltip wrapper + info-icon trigger (`Tooltip.info(text)`), reactive `Signal[String]` text, placement (`Top`, `Bottom`, `Left`, `Right`), keyboard accessible. |
| `FormLayout` | `mpbuilder.ui.kit.components.FormLayout` | Responsive form layout helpers: `FormLayout.section(title, description, body*)`, `FormLayout.row(cols, fields*)` (auto-collapses to 1 column at `<= 640px`), `FormLayout.actions(buttons*)`, `FormLayout.errorSummary(issues)`. |
| `InputFilter` | `mpbuilder.ui.kit.components.InputFilter` | Keep existing `Digits`, `Decimal`, `Allowed(chars)`. Add `SignedDigits`, `SignedDecimal`, and `Phone` (`0-9 + - ( ) space`) presets. |
| `KitLabels` | `mpbuilder.ui.kit.i18n.KitLabels` | Add EN + CS strings for `FieldIssue` formatting (`required`, `invalidEmail`, `invalidPhone`, `notANumber`, `notAnInteger`, `tooShort(n)`, `tooLong(n)`, `outOfRange(min, max)`, `invalidFormat`), plus `showPassword`, `hidePassword`, `increment`, `decrement`, `selectPlaceholder`, `optional`. |
| `KitTheme` | `mpbuilder.ui.kit.theme.KitTheme` | Add CSS classes for `.mp-field*`, `.mp-field-box`, `.mp-field-sm/md/lg`, `.mp-field-invalid`, `.mp-field-readonly`, `.mp-field-disabled`, `.mp-field-affix`, `.mp-field-clear`, `.mp-field-error`, `.mp-field-helper`, `.mp-field-counter`, `.mp-stepper*`, `.mp-tooltip*`, `.mp-form-section`, `.mp-form-row`, `.mp-btn-spinner`. All colors via `Palette.*` tokens (automatic light/dark support). |
| `Icons` | `mpbuilder.ui.kit.components.Icons` | Add any missing icons needed by Wave 1 fields (`Eye`, `EyeOff`, `Info`, `HelpCircle`, `AlertCircle`, `Minus`, `Plus`, `ChevronDown` — reuse existing where already present in the 79-icon set). |

### 4.2 Form & Validation Model (`ui/kit` + `ui/shared`)

| Item | Module / File | Details |
|---|---|---|
| `FieldIssue` | `ui/kit` (`mpbuilder.ui.kit.form.FieldIssue`) | Data enum (`Required`, `InvalidEmail`, `InvalidPhone`, `NotANumber`, `NotAnInteger`, `TooShort`, `TooLong`, `OutOfRange`, `InvalidFormat`, `App(key, args)`). |
| `Rule` | `ui/kit` (`mpbuilder.ui.kit.form.Rule`) | `Rule[-Raw, +A]` parsing combinator with `map`, `flatMap`, `andThen`, `ensure`, `optional`, `fromEither`, `when`, and built-in rules (`required`, `email`, `phone`, `int`, `decimal`, `minLength`, `maxLength`, `between`, `min`, `max`, `pattern`). |
| `Field` | `ui/kit` (`mpbuilder.ui.kit.form.Field`) | `Field[Raw, A]` with explicit semantic `id: String`, `raw: VarRef[Raw]`, `ValidateMode`, `parsed`, `visibleIssue`, `serverIssue`, `touch`, `reveal`, `reset`, `focus`. Factory helpers: `Field.text`, `Field.optionalText`, `Field.int`, `Field.decimal`, `Field.select`. |
| `Form` | `ui/kit` (`mpbuilder.ui.kit.form.Form`) | `Form` with `busy: VarRef[Boolean]`, `formIssue: VarRef[Option[FieldIssue]]`, typed `submit(build)(run)` (reveals all, focuses first invalid by ID, prevents double-submit), `reset`, `isDirty`. |
| `DomainRules` | `ui/shared` (`mpbuilder.ui.shared.form.DomainRules`) | Bridges `NonEmptyString`, `EmailAddress`, `Ico`, `PositiveMm`, `NonNegativeMm`, `Quantity`, `Money`, `Percentage` to `Rule[String, A]` with `FieldIssue.App(...)` keys in `SharedTranslations` (EN + CS). |

### 4.3 Wave 1 Components (`ui/kit`)

1. **`TextField`** (`mpbuilder.ui.kit.components.TextField`):
   - Immutable builder: `TextField(field)`, `TextField.of(ref, id)`, `TextField.controlled(value, onInput, id)`.
   - Presets: `TextField.email(...)`, `TextField.password(...)` (with built-in show/hide eye toggle & translated `aria-label`), `TextField.search(...)` (with search icon & clearable default), `TextField.phone(...)` (with `InputFilter.Phone` & `tel` autocomplete).
   - Fluent setters: `.label(...)`, `.required`, `.placeholder(...)`, `.tooltip(...)`, `.helper(...)`, `.keepHelperOnError`, `.icon(...)`, `.iconEnd(...)`, `.prefix(...)`, `.suffix(...)`, `.clearable`, `.readOnly(...)`, `.disabled(...)`, `.size(...)`, `.inputFilter(...)`, `.autoComplete(...)`, `.maxLength(...)`, `.showCounter`, `.onEnter(...)`, `.ariaLabel(...)`, `.extraClass(...)`, `.mods(...)`, `.ui`.
2. **`NumberField`** (`mpbuilder.ui.kit.components.NumberField`):
   - Built on `<input type="text">` + `InputFilter.Digits` / `InputFilter.Decimal` (or signed variants).
   - Supports `Field[String, Int]` / `Field[String, BigDecimal]` / `VarRef[String]` / controlled snapshots.
   - Optional `.stepper` (`-` / `+` buttons with `step`, `min`, `max` clamping and disabled states at bounds), `.prefix(...)` / `.suffix(...)` (e.g. `"mm"`, `"ks"`, `"CZK"`), keyboard ArrowUp/ArrowDown stepping.
3. **`TextArea`** (`mpbuilder.ui.kit.components.TextArea`):
   - Fluent builder matching `TextField`: `.rows(n)`, `.maxLength(n)`, `.showCounter`, `.autoResize`, `.readOnly(...)`, `.disabled(...)`, `.mods(...)`, `.ui`.
4. **`SelectField[A]`** (`mpbuilder.ui.kit.components.SelectField`):
   - Typed wrapper over native `<select>` with `FieldChrome`, supporting `Field[Option[A], A]`, `Field[A, A]`, `VarRef[A]`, or controlled `(value, onChange)`.
   - Optional `.placeholder(...)`, grouped options support (`optgroup`), custom `optionLabel: A => String`, `CanEqual[A, A]`.
5. **`Button` & `ButtonGroup`** (`mpbuilder.ui.kit.components.Button`):
   - Fluent immutable builder: `Button(label, onClick)`.
   - Variants: `Primary`, `Secondary` (default), `Ghost`, `Danger`, `Success` (+ shorthand methods `.primary`, `.ghost`, `.danger`, etc.).
   - Sizes: `Sm`, `Md`, `Lg`.
   - Features: `.icon(...)`, `.iconEnd(...)`, `.loading(Signal[Boolean])` (replaces icon with `.mp-btn-spinner`, sets `aria-busy`, blocks clicks), `.disabled(Signal[Boolean])`, `.fullWidth`, `.count(Signal[Int] | Int)`, `.tooltip(Signal[String] | String)`, `.submit` / `.buttonType(...)`, `.mods(...)`, `.ui`.
   - `ButtonGroup(buttons*)` renders `.mp-btn-group` with `role="group"`.

### 4.4 Interactive `/kit/` Catalog App (`apps/web/kit-catalog`)

A dedicated, zero-domain Scala.js app that exercises every component in `ui/kit`:
- **Mill module**: `apps.web.kit-catalog` in `apps/web/package.mill` (`extends UiJsModule`, `scalaJSUseMainModuleInitializer = true`, `moduleDeps = Seq(ui.kit)`).
- **`scripts/dev.scala`**: add `AppSpec.kitCatalog` (`subPath = "kit"`, URL `http://localhost:$port/kit/`) and `AppTarget.Kit` (`--app kit`). Include in `Site.Demo` (GitHub Pages `/kit/`) and local `frontend` dev server; exclude from `Site.Prod` (Docker production image).
- **Features**:
  - Sticky top header with **Theme switch** (System / Light / Dark), **Language switch** (EN / CS — proves live re-translation of `FieldIssue` and `KitLabels`), and section navigation.
  - **Wave 1 sections**:
    1. *Inputs*: `TextField` (all sizes, icons, affixes, clearable, password toggle, search, phone, read-only, disabled, counter), `NumberField` (integer, decimal, stepper, bounds), `TextArea` (counter, auto-resize), `SelectField`.
    2. *Buttons*: `Button` (all variants × sizes, icons, loading toggle, disabled, reactive tooltip, count pill, `ButtonGroup`).
    3. *Forms & Validation*: interactive multi-field form demonstrating `Field[Raw, A]`, `Rule` composition, `ValidateMode` switcher (`OnBlurThenLive` / `Live` / `OnSubmit`), `Form.submit` with focus-first-invalid, simulated `busy` state, and server-side `setServerIssue`.
    4. *Existing Kit Showcase*: `Badges`, `Controls`, `DataTable`, `ComboBox`, `TabBar`, `ActionMenu`, `ConfirmDialog`, `LoadingIndicators`, `Icons` gallery.

### 4.5 Tests (Wave 1)

- **`ui/kit` tests** (Node.js + jsdom via `Dom` & `ZSpec`):
  - `RuleSpec`: every built-in `Rule` combinator, composition (`andThen`, `ensure`, `optional`, `when`, `fromEither`), decimal comma/dot parsing, edge cases.
  - `FieldFormSpec`: `Field` lifecycle (`OnBlurThenLive` / `Live` / `OnSubmit`), `serverIssue` auto-clear on edit, `Form.submit` double-submit guard (`busy`), focus-first-invalid by semantic ID, dynamic field lists.
  - `FormFieldsSpec`: jsdom rendering & interaction tests for `TextField` (clear button, password toggle, counter, `InputFilter`), `NumberField` (stepper clamping, arrow keys), `TextArea`, `SelectField`, and live EN → CS re-translation of `FieldIssue` errors without re-creating the `<input>`.
  - `ButtonSpec`: variants, `loading` spinner + `aria-busy` + click suppression, reactive `tooltip` updates on locale switch, `typ := "button"` default.
- **`ui/shared` tests**: `DomainRulesSpec` verifying each domain rule maps invalid inputs to translated `FieldIssue.App` keys and never leaks raw domain error strings.
- **`ui/e2e` tests**: `TranslationBundlesSpec` automatically verifies EN & CS completeness for all new `SharedTranslations` keys.
- **CI guard**: `./mill verifyDeps` verifies `ui.kit` has zero `modules.*` deps and `apps.web.kit-catalog` depends only on `ui.kit`.

### 4.6 PR-by-PR Rollout Plan for Wave 1

Keep PRs focused, reviewable, and independently green (`./mill verifyDeps && ./mill __.test`):

1. **PR 1 — Kit Form Core & Foundations (`ui/kit` + `ui/shared`)**:
   - `FieldIssue`, `Rule`, `Field`, `Form`, `FieldChrome`, `Tooltip`, `FormLayout`, `InputFilter` extensions, `KitLabels` EN/CS additions, `KitTheme` form CSS, `Icons` additions.
   - `DomainRules` + `SharedTranslations` EN/CS error keys in `ui/shared`.
   - Unit & jsdom tests (`RuleSpec`, `FieldFormSpec`, `DomainRulesSpec`).
2. **PR 2 — Wave 1 Input Fields, `Button`, & `/kit/` Catalog App (`ui/kit` + `apps/web/kit-catalog`)**:
   - `TextField` (+ presets), `NumberField`, `TextArea`, `SelectField`, `Button`, `ButtonGroup`.
   - `apps/web/kit-catalog` + `scripts/dev.scala` wiring (`--app kit`, `/kit/`).
   - jsdom specs (`FormFieldsSpec`, `ButtonSpec`).
3. **PR 3 — Migrate `ui/shared` & Storefront Forms (`CheckoutView`, `AuthModal`, `ProductDetailView`)**:
   - Migrate `CompanyLookup` and `ProductionNoteEditor` in `ui/shared`.
   - **Refactor `AuthModal`**: replace the 6-way `combineLatest` coarse `child <--` render with fine-grained Laminar bindings + `Field`/`Form`/`TextField`/`Button`.
   - **Refactor `CheckoutView`**: split the 9-way `combineLatest` coarse render into fine-grained sections (contact, billing, shipping choice, delivery/payment, summary, confirmation) backed by `Field`/`Form` + `DomainRules`, so typing never rebuilds the DOM.
   - Migrate `ProductDetailView` quantity input & primary buttons.
   - Verify `ui.storefront.test` and `ui.e2e.test` pass.
4. **PR 4 — Migrate Backoffice Forms**:
   - `AdminLoginView` (email/password `Form` + `TextField` + `Button` with `loading(state.busy)`).
   - `CustomerCreateForm`, `CustomerProfileTab`, `CustomerCommercialTab`, `CustomerUi` (replace manual `errors: VarRef[Map[String, String]]` with `Field`/`Form` + `DomainRules`).
   - `StaffSettingsView` (split coarse 5-way `combineLatest` tab render into fine-grained bindings; migrate staff/delivery/bank forms).
   - `AgreementEditorView`, `PricingManagerView`, `OrderDetailView` numeric & select inputs.
   - Verify `ui.backoffice.test` and `ui.e2e.test` pass.
5. **PR 5 — Migrate Configurator, Calculator & Design Studio**:
   - `ConfiguratorView` (quantity, width/height mm, pages `NumberField` + `SelectField` + `Button`).
   - `CalculatorView` (inputs & action buttons).
   - `EditorWidgets` & `InspectorView` in `ui/studio` (dimension/text inputs & selects).
   - Verify `ui.configurator` / `ui.calculator.test` / `ui.studio.test` pass.

---

## 5. Waves 2–4 Scope (High-Level)

All subsequent waves follow the same conventions: `(using AppI18n[?])`, fluent immutable builders, explicit semantic IDs, native Laminar reactive attributes, jsdom tests, and live `/kit/` catalog sections.

### Wave 2 — Choice Controls, Overlays & Feedback
- **Choice Controls (`ui/kit`)**:
  - `Checkbox` & `CheckboxGroup` (indeterminate state, `Field[Boolean, Boolean]` / `Field[Set[A], Set[A]]`, description subtext).
  - `Switch` (accessible `role="switch"`, `aria-checked`, label + description).
  - `RadioGroup[A]` (standard vertical/horizontal list + rich card-style variant for checkout shipping/payment selection).
  - `MultiSelectComboBox[A]` (searchable multi-select with removable chips, keyboard navigation, grouped options) + `ComboBox` alignment with `FieldChrome` and `(using AppI18n[?])`.
- **Overlays & Feedback (`ui/kit`)**:
  - `Dialog` (modal with backdrop click/Escape dismiss, focus trap, restore focus on close, header/body/footer slots, sizes `Sm`/`Md`/`Lg`).
  - `Drawer` (slide-over panel from right/left/bottom, shared backdrop/Escape/focus handling; used by `CartDrawer` and mobile nav).
  - `Popover` (anchored floating panel for inline pickers/filters).
  - `ConfirmDialog` refactored to build on `Dialog` + `Button`.
  - `Alert` (inline status banner with tone, icon, title, body, optional dismiss & action — replaces `Badges.alertBanner`).
  - Stacked `ToastState` + `ToastContainer` (multiple concurrent toasts, tones `Info`/`Success`/`Warning`/`Error`, pause-on-hover auto-dismiss, optional action).
- **Migrations**: `CartDrawer` → `Drawer`, `AuthModal` → `Dialog`, `CheckoutView` delivery/payment cards → `RadioGroup` card variant, `PriceMatrixView` modal → `Dialog`, inline error banners → `Alert`.

### Wave 3 — Layout, Navigation & Data Display
- **Layout & Navigation (`ui/kit`)**:
  - `Card` (surface container with optional header, actions, footer, interactive/selected states).
  - `Accordion` (single or multi-open collapsible sections with keyboard navigation and smooth expand).
  - `Breadcrumbs` (semantic `<nav aria-label="Breadcrumb">` with separator and current-page `aria-current="page"`).
  - `Stepper` (multi-step progress indicator: completed, active, upcoming, clickable completed steps).
  - `SplitLayout` (master/detail resizable split pane integrating existing `SplitRatio` with keyboard-accessible drag handle and mobile stack fallback).
- **Feedback & Data (`ui/kit`)**:
  - `ProgressBar` (determinate percentage + indeterminate mode, tone, label — integrates cleanly with artwork upload progress).
  - `DataTable` polish (adopt `TextField.search`, `Button`, `SelectField`, `Checkbox` for row selection, `(using AppI18n[?])`).
- **Migrations**: `PricingManagerView`, `CustomerManagerView`, `OrderIntakeView`, `CatalogManagerView`, `CommonComponents` cleanup.

### Wave 4 — Date Pickers, Final Cleanup & `FocusKeeper` Removal
- **Date & Time (`ui/kit`)**:
  - `DatePicker` & `DateRangePicker` (calendar popover built on `Popover` + `FieldChrome`, `java.time.LocalDate`, locale-aware month/weekday names and Monday-first week start for CS/EU via `KitLabels`, keyboard grid navigation, `min`/`max` bounds, disabled dates).
- **Migrations & Cleanup**:
  - Adopt `DatePicker` in B2B agreement validity dates (`AgreementEditorView`), promo code expiry, and order date filters.
  - Audit remaining views for any coarse `child <--` wrappers around inputs; split any stragglers.
  - **Delete `FocusKeeper`** from `ui/kit` and remove `FocusKeeper.install()` calls in `BrowserGlue`, `CalculatorBoot`, and `EditorMain`.
  - Update [ui-design-system.md](ui-design-system.md) to reflect the completed catalog.

---

## 6. Open Decisions to Confirm Before Starting Wave 1

1. **Terminal builder method (`.ui` vs `.render` vs implicit conversion)**:
   - *Recommendation*: explicit `.ui` (returns `HtmlElement`), short and unambiguous in Laminar element trees, avoiding extra implicit conversions alongside `VarRef.toSignal`.
2. **Error type in `Rule[-Raw, +A]` (`Either[FieldIssue, A]` vs `zio.prelude.Validation[FieldIssue, A]`)**:
   - *Recommendation*: `Either[FieldIssue, A]` for single-field `Rule` (fail-fast per field: a single input only displays one primary error at a time), and `Validation[FieldIssue, Cmd]` (or applicative combination over fields) inside `Form.submit` so all fields reveal their errors simultaneously.
3. **`/kit/` catalog deployment**:
   - *Recommendation*: include `apps.web.kit-catalog` in `Site.Demo` (GitHub Pages at `/kit/`) and local `./scripts/dev.scala frontend`, and exclude it from `Site.Prod` (the Docker production image).
4. **Coarse-view refactor scope in Wave 1**:
   - *Recommendation*: refactor `AuthModal`, `CheckoutView`, and `StaffSettingsView` in Wave 1 (PRs 3–4) alongside their form migrations, keeping `FocusKeeper` installed until Wave 4 confirms zero remaining coarse-rendered inputs across `ui/configurator`, `ui/backoffice`, and `ui/studio`.
