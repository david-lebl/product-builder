# UI Component Catalog — Waves 2–4 (cats-effect + Laminar)

**Status:** implemented in the stack of section 6. Sections 1–5 are the plan; what turned out differently is in section 9.
**Before this:** [ui-component-catalog.md](ui-component-catalog.md) — wave 1 (fields, forms, buttons), the Laminar API and the rules for views. All of it applies here.
**Reference:** the Kyo kit has no waves 2–4 yet. The ZIO kit (PR #357) has choices and overlays in Laminar; its behaviour is taken over, its builder API (`.label(…).ui`) is not.

## 1. What is wrong today

| Area | Today | Consequence |
|---|---|---|
| Choices | Pills in 9 files, option cards in 5, segmented controls: all plain buttons with a class | Screen readers do not announce a choice; every option is a tab stop; arrow keys do nothing |
| Checkboxes | 2 raw ones, a drawn one in `DataTable` | Three looks, one without a real checkbox |
| Dialogs | `mp-modal` shells in 7 files, the cart drawer | Tab leaves the dialog, focus is lost on close, Escape works nowhere |
| Menus | `ActionMenu` panel over an invisible backdrop | No arrow keys, no Escape |
| Toasts | One at a time, always green | A failure looks like a success and hides the message before it |
| Banners | `Badges.alertBanner` | Colour is the only sign of the tone; not announced |
| Tabs, cards, facts, KPIs | Class strings and private helpers per app | Tabs have no tab semantics; the same helper exists twice |
| Dates | Text input, `YYYY-MM-DD` | The only field where the user must know a format |

## 2. Rules for the new components

1. **Same API as wave 1:** `Component(what it needs)(options and Laminar modifiers)`, fixed or live texts (`Live[String]`), `(using AppI18n[?])` where the kit has words of its own.
2. **State belongs to the caller.** What is open, chosen or active is a `Ref`/`Signal` of the page. A component keeps only what nobody else can need (the highlighted row of a list).
3. **Native first.** Real `<input type="checkbox|radio">`, `<table>`, `<nav>`, `<dl>`. ARIA only where HTML has no element.
4. **Built once, bound after.** No component re-renders its content on a change of its own state; lists use `split`, so an item keeps its element.
5. **Content of overlays is built when they open** (by-name argument) and dropped when they close. Form state lives outside, as for any region.
6. **One place for shared behaviour:** `FieldChrome` for anything with a label and an error, `Overlay` for anything that floats, `Tone` for anything with a colour that means something.
7. **Own files per wave:** `ChoiceTheme`, `OverlayTheme`, `LayoutTheme` next to `FieldTheme`; catalog pages and tests per component.

`Tone` (`Neutral`, `Info`, `Success`, `Warning`, `Danger`) replaces `BadgeTone` and is used by alerts, toasts, badges, progress and menu items. It has one icon and one colour set per value.

## 3. Wave 2 — choices

```scala
Checkbox(session.sameAddress, t("checkout-same-address"))(_.help <-- t("…"))
Switch(settings.active, t("adm-active"))()                         // takes effect at once, no submit
CheckboxGroup(form.roles, t("adm-roles"))(Role.values.toSeq, r => t(r.key))(_.horizontal)

RadioGroup(session.delivery, t("checkout-delivery"))(methods, m => m.name)(
  _.cards(3), _.describe(m => m.eta), _.trailing(m => badge(price(m))), _.optionDisabled(m => m.reason.isDefined)
)
RadioGroup(quantity, t("quantity"))(Seq(25, 50, 100), _.toString)(_.pills)
RadioGroup(session.buyer, t("buying-as"))(Buyer.values.toSeq, b => t(b.key))(_.segmented)

ComboBox(draft.material, t("material"))(materials, _.name)(_.groupBy(_.family), _.meta(_.weight), _.search(find))
MultiSelect(filter.customers, t("customers"))(customers, _.name)()
```

| Component | Behaviour |
|---|---|
| `Checkbox` | Native. Label and help are part of the click area; `_.indeterminate <-- …`; required and errors through `FieldChrome` messages |
| `Switch` | Native checkbox with `role="switch"` |
| `CheckboxGroup` | `<fieldset>` semantics (`role="group"`, labelled), value `Set[A]` |
| `RadioGroup` | Native radios: one tab stop, arrow keys move the choice. One component, four looks: list (default), `_.cards(columns)`, `_.pills`, `_.segmented`. `RadioGroup.optional` starts empty. Per option: `describe`, `leading`, `trailing`, `optionDisabled` |
| `FilterPills` | Pills that filter a list on the page: a labelled group of toggle buttons with counts. Not a form field |
| `ComboBox` | Now on `FieldPort` and `FieldChrome`: label, error, read-only, clear. Search with highlighted matches, groups, meta line, PageUp/Down, Home/End. The list opens in an overlay layer |
| `MultiSelect` | The same list with several choices; chosen ones as removable chips; Backspace removes the last |

`Controls.segmented` and the `mp-pill` / `mp-seg` / `mp-option-card` classes go away once the apps are moved. The language and theme switches are `RadioGroup`s in the segmented look.

A choice whose value a controller owns uses `FieldPort.of`, as in wave 1: when the controller refuses the choice, the control shows the old one again.

## 4. Wave 3 — overlays and feedback

### 4.1 `Overlay`: the stack of open layers

Dialogs, drawers, popovers, menus and combo box lists register as layers while mounted. The stack does, once for all:

- **Escape** closes the topmost layer only.
- **A click or focus outside** closes non-modal layers above the target; a modal layer closes on its backdrop, but not when a text selection was dragged out of it.
- **Focus** moves in on opening (`autofocus` control, else the first field, else the panel; never the close button first), stays inside a modal (Tab and Shift+Tab wrap) and goes back to the opener on closing. If a re-render replaced the opener, the element with the same id gets it.
- **The page behind a modal** does not scroll and does not jump when the scrollbar disappears.
- **Placement:** a popup opens upwards or aligned to the other edge where the window would cut it off.

Escape inside a component that uses it itself (search field, tooltip, combo box) does not reach the layer.

### 4.2 Components

```scala
Dialog("order-edit", t("order-edit-title"), open)(
  _.body(fields), _.footer(Button(t("cancel"))(onClick.run(open.set(false))), Button(t("save"))(_.primary, _.submit)),
  _.onSubmit(save), _.small, _.dismissible <-- busy.map(!_)
)
Drawer("cart", t("cart-title"), state.cartDrawerOpen)(_.body(…), _.footer(…))      // right; `_.bottomOnPhone`
Menu(t("actions"))(MenuItem(t("edit"))(_.icon := Icon.Pencil, onClick.run(edit)), MenuDivider, MenuItem(t("delete"))(_.danger, …))
Alert(Tone.Warning, t("title"))(_.text <-- t("…"), _.lines(reasons), _.action(Button(…)(…)), _.onDismiss(close))
toasts.show(text)                    // success
toasts.show(text, Tone.Danger)       // stays longer, announced at once
toasts.show(text, action = Some(Toast.Action(t("undo"), restore)))
```

| Component | Behaviour |
|---|---|
| `Dialog` | `role="dialog"`, title is its name. Sizes `Sm`–`Lg`, `_.full`. Body scrolls, footer stays. `_.onSubmit` makes it a form |
| `Drawer` | Same frame at an edge |
| `ConfirmDialog` | Same `Handle`, on `Dialog`; focus starts on *cancel* for a destructive action |
| `Popover` | Panel next to its trigger, `aria-expanded` / `aria-controls` wired |
| `Menu` | `role="menu"`; arrows, Home/End, first letter; Enter and Space choose; Tab closes. Replaces `ActionMenu` |
| `ToastState`, `ToastStack` | Up to 4 stacked, newest last, at the top of the page. Tones, one action. The timer stops while the pointer or focus is on the stack. Errors `role="alert"`, the rest `role="status"` |
| `Alert` | Icon + tone + title, optional text, list, action, dismiss. `role="alert"` only with `_.announced`, for alerts that appear after an action |
| `ProgressBar`, `Meter` | Native semantics; determinate and indeterminate; label and value text. For uploads, capacity, credit limits |
| `Spinner`, `Skeleton` | The parts of `LoadingIndicators`, usable alone |

## 5. Wave 4 — layout, navigation and data

| Component | Behaviour |
|---|---|
| `Card` | `Card(_.title(…), _.subtitle(…), _.actions(…))(content)`; `_.section` for a card inside a card, `_.tight`. Renders a `<section>` named by its title |
| `Tabs` | `role="tablist"`; arrows move, Home/End; count badge; `_.compact`; optional `panels`, else the page renders the content and links it with `Tabs.panel(id)`. Replaces `TabBar` |
| `Accordion` | Native `<details>`; `_.single` closes the others |
| `Stepper` | Ordered list with done / current / upcoming / failed; horizontal, vertical on phones. The domain part of the order timeline stays in `ui/shared` |
| `Breadcrumbs` | `<nav>` with a list; the last item is the page itself |
| `Facts` | Key–value list as `<dl>`; `_.columns(n)`; replaces `infoRow` and `profileField` |
| `Kpi` | Label, value, hint, tone, icon; a link when it leads somewhere |
| `EmptyState`, `Badge`, `Avatar`, `CountBadge` | From `Controls` / `Badges`, with the common option style. A `Badge` text can be live, so `reactiveBadge` goes |
| `DataTable` | Same features, split into `TableState`, `TableToolbar`, `TableBody`, `Pagination`, `SplitLayout`; filters use `CheckboxGroup`/`MultiSelect`. Rows keep their elements; sortable headers are buttons with `aria-sort`; a clickable row has a real button or link in its first cell |
| `Pagination` | Also alone: previous/next, pages with gaps, page size, "11–20 of 57" |
| `SplitLayout` | Master and detail with a drag handle that also takes the arrow keys (`role="separator"`); on phones the detail covers the list |
| `DateField` | Text input + calendar popover. Accepts what the locale writes (`31. 12. 2026`, `31/12/2026`) and ISO; value `Option[LocalDate]`; `_.min`, `_.max`, `_.dayDisabled`. The calendar is a grid with arrow keys, PageUp/Down for months, Monday first |
| `DateRangeField` | Two linked `DateField`s with one calendar; end before start is an error at the end |
| `FileDrop` | The visual part of the artwork drop zone: real `<input type="file">`, drag state, accepted types, progress slot. What a file is and how it uploads stays in `ui/shared` |

`LocalDate` needs `scala-java-time` in the browser; the apps already ship it, the kit gets it as its third dependency.

## 6. Steps (one PR each)

| # | Branch | Contents | Done when |
|---|---|---|---|
| 7 | `fix/cats-ui-kit-7-header-toast` | Header width, toast position | — |
| 8 | `docs/cats-ui-kit-8-waves-plan` | This plan | — |
| 9 | `feat/cats-ui-kit-9-choices` | Shared base (`Tone`, `Overlay`); `Checkbox`, `Switch`, `CheckboxGroup`, `RadioGroup`, `FilterPills` | Catalog and browser check: arrow keys, one tab stop, refused choice |
| 10 | `feat/cats-ui-kit-10-combobox` | `ComboBox` as a field, `MultiSelect` | The configurator's material search runs on it |
| 11 | `feat/cats-ui-kit-11-overlays` | `Dialog`, `Drawer`, `Popover`, `Menu`, `ConfirmDialog` | Browser check: focus trap, focus back, Escape order |
| 12 | `feat/cats-ui-kit-12-feedback` | Toast stack, `Alert`, `ProgressBar`, `Meter`, `Spinner`, `Skeleton` | Apps show stacked toasts |
| 13 | `feat/cats-ui-kit-13-layout` | `Card`, `Tabs`, `Accordion`, `Stepper`, `Breadcrumbs`, `Facts`, `Kpi`, `EmptyState`, `Badge`, `Avatar` | Catalog pages |
| 14 | `feat/cats-ui-kit-14-data` | `DataTable` split, `Pagination`, `SplitLayout`, `DateField`, `DateRangeField`, `FileDrop` | Backoffice tables unchanged for the user, with keyboard use |
| 15 | `feat/cats-ui-kit-15-storefront` | Storefront and `ui/shared` on waves 2–4 | No old class or helper left there |
| 16 | `feat/cats-ui-kit-16-backoffice` | Backoffice | Same |
| 17 | `feat/cats-ui-kit-17-configurator` | Configurator, calculator, Design Studio; the old kit API and CSS deleted; the CI guard covers the new classes; docs | Guard passes |

**Why the apps come last, one PR per app:** the same view needs choices, dialogs, alerts and cards. Going through it once is less work, for reviewers too, than once per wave. Until step 17 the old helpers stay next to the new components, so every PR compiles and works.

`Tone` and `Overlay` come first because every later kit step needs one of them. After that the waves do not depend on each other, so they are built in parallel and stacked in this order.

## 7. Checks

- **`ui.kit.test`** per component: roles and names, keyboard, controlled and refused changes, EN/CS.
- **`scripts/kit-browser-check.scala`** in Chrome (CI) and Firefox: what jsdom cannot see — focus trap and return, scroll lock, popup placement, native radio keys, drag handle.
- **Each app** looked at in Chrome: desktop and 390 px, light and dark, EN and CS.
- **Guard:** `scripts/check-ui-kit-use.sh` also refuses the classes of the new components in views, and bare checkboxes, radios, date and file inputs.

## 8. Not planned

As in the first plan (rich text, tree, carousel, colour and time picker, charts). Also left out: drag-and-drop sorting, virtualised tables, nested menus.

## 9. What turned out differently

- `StepState.Waiting` was added for orders on hold. `DetailPane`, `DateRange` and `Dates` are public because pages need them.
- `DropZoneRegistry` and the page-wide drop listener are gone: `FileDrop` hands the page its files, and `PickedFileRegistry` moved to `ui/shared`.
- `Controls` stays, with only the language and theme switches.
- The Design Studio keeps its own tool buttons, swatches, sliders and template tiles: they are tools of an editor, not form controls.
