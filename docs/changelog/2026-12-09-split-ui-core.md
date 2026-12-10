# 2026-12-09 — Split `ui/core` into kit · shared · configurator · storefront · calculator

**PR:** refactor/split-ui-core (3/6 of the module layout restructure, stacked on refactor/remove-backoffice-client)
**Author:** agent (Claude)
**Type:** refactoring

## Summary

`ui/core` was a catch-all: generic components, domain widgets, the configurator, the storefront, the calculator view,
one 2,600-line `AppTheme` and one `Translations` bundle. The backoffice and the studio depended on all of it. It is
now five cross-compiled (JVM + JS) libraries plus a test-only module, following
[module-layout-restructure.md](../analysis/module-layout-restructure.md) §4 and §7:

| Module | Package | Depends on | Contents |
|---|---|---|---|
| `ui/kit` | `mpbuilder.ui.kit.{components,theme,i18n,task}` | kyo-ui, kyo-i18n **only** | generic components, `KitTheme`, `ThemeController`, `AppI18n[L]`, `I18nBundles`, `KitLabels`, `Loaders` |
| `ui/shared` | `mpbuilder.ui.shared.{components,files,i18n,theme}` | kit + BFF facades & domain cores | `ArtworkComponents`, `FileDropRegistry`, `CommonComponents` (domain labels), `CompanyLookup`, `LineSpecFormat`, `PriceMatrixView`, `ProductionNoteEditor`, upload ports, `Languages`, `SharedTranslations`, `SharedTheme` |
| `ui/configurator` | `mpbuilder.ui.configurator` | shared | configurator state & view, `ConfiguratorTheme`, `ConfiguratorTranslations` |
| `ui/storefront` | `mpbuilder.ui.storefront` | configurator | storefront state & views, `StorefrontTheme`, `StorefrontTranslations`, `StorefrontUiSpec` |
| `ui/calculator` | `mpbuilder.ui.calculator` | configurator | `CalculatorView`, `CalculatorTheme`, `CalculatorTranslations`, `CalculatorUiSpec` |
| `ui/e2e` | `mpbuilder.e2e` (tests) | storefront, calculator, backoffice, studio | storefront → backoffice flows, Fluent bundle completeness |

`ui/backoffice`, `ui/studio`, `ui/browser` and `ui/http-client` now depend on `ui/shared` (not on the storefront).

## Changes Made

- **Kit is domain-free** (no `modules.*`, no `import mpbuilder.<domain>`):
  - `AppI18n[L]` is generic in the host language type with a `L => Locale` mapping; `I18nBundles.compose` merges
    the bundles of several libraries. `ui/shared` `Languages` maps `mpbuilder.shared.Language` and builds every
    app's runtime with `Languages.init(lang, bundles*)`.
  - `Controls.languageSwitch` takes its options; `Languages.switchOptions` gives EN / CS. Theme toggles and
    `DataTable` chrome use `KitLabels` (built-in EN/CS copy picked by `Locale`); `DataTable.render` takes
    `locale: Locale` instead of `lang: Language`.
  - Generic pieces of `CommonComponents` moved to the kit (`Badges`: `BadgeTone`, `badge`, `reactiveBadge`,
    `alertBanner`; `QrCodeVisual`); domain labels and formatters stay in `ui/shared` `CommonComponents`.
  - `FileDropRegistry` = kit `DropZoneRegistry[BrowserPickedFile]`; the price-matrix skeleton moved from
    `LoadingIndicators.matrix` to `PriceMatrixView.skeleton`; `Loaders` no longer uses `mpbuilder.shared.Effects`.
- **`AppTheme` split** by class ownership into `KitTheme` (tokens, helpers, `stylesheet`, `bodyStylesheet`,
  `documentCss`), `SharedTheme`, `ConfiguratorTheme`, `StorefrontTheme` (`pageStylesheet`, `pageDocumentCss`) and
  `CalculatorTheme` (`widgetStylesheet`). `AdminTheme.adminStylesheet` = kit + shared + admin, plus
  `AdminTheme.pageDocumentCss`. Every rule, media override and `documentCss` line was moved verbatim.
- **`Translations` split** into `SharedTranslations`, `ConfiguratorTranslations`, `StorefrontTranslations`,
  `CalculatorTranslations`; `AdminTranslations` / `EditorTranslations` compose shared + their own bundle.
- **Entrypoints:** the unified demo composes storefront + admin CSS and bundles; the standalone backoffice uses
  `AdminTheme.pageDocumentCss`; the calculator `CalculatorTheme.widgetStylesheet` + `CalculatorTranslations`; the
  studio kit + shared CSS.
- **Tests:** `StorefrontUiSpec` → `ui/storefront`, calculator tests → `ui/calculator/CalculatorUiSpec`,
  `ConfirmDialogSpec` / `ToastStateSpec` / `LoadersSpec` → `ui/kit`, the two storefront → backoffice flows of
  `BackofficeUiSpec` → `ui/e2e/StorefrontBackofficeE2ESpec`; new `TranslationBundlesSpec` asserts EN/CS key parity per
  bundle and that no key is defined by two bundles.
- `ui/core` deleted; `ui/package.mill`, `apps/web/package.mill`, CLAUDE.md, README, design-system / loading /
  troubleshooting docs updated.

## Decisions & Rationale

- **Ownership rule:** each CSS rule, `documentCss` line and Fluent key lives in the lowest library whose components
  use it (kit → shared → configurator → storefront / calculator; backoffice and studio sit on shared). Usage was
  computed by scanning sources, including dynamic class / key prefixes. Button, pill, field, card and visibility
  helper classes stay in the kit as part of the design system even where only apps use them today.
- **Cascade order:** apps render kit → shared → configurator → app. Class pairs used together on one element were
  checked to keep their original relative order.
- **Kit copy as label packs, not Fluent keys:** kyo-i18n only offers reactive `Signal`s, and the kit strings sit in
  attributes (`placeholder`, `aria-label`) of already reactive views. A plain EN/CS `KitLabels` per `Locale` keeps the
  kit host-agnostic without signal plumbing.
- **`AppI18n[Language]` spelled out** at every use site instead of a type alias (no aliases per CLAUDE.md).
- **`ui/e2e`** rather than a test dependency from backoffice on storefront: the backoffice tests stay
  backoffice-only, and the bundle spec needs every app anyway.
- Fluent keys that no source references (about 36, e.g. `brand-tagline`, `cfg-speed-express`) were kept and
  assigned by prefix; deleting them is a separate cleanup.

## Issues Encountered

- The 1200px "compact desktop" media block (`mp-nav-label`) used a different source layout and was missed by the
  first split pass; caught by a rule-by-rule comparison with the old `AppTheme` and restored in `StorefrontTheme`
  (now covered by a test).

## Follow-up Items

- [ ] Delete the unused Fluent keys and CSS classes (`mp-eyebrow`, `mp-theme-menu`, …).
- [ ] Rename the `mp-` CSS prefix / token names of the kit before publishing it.
- [ ] PR 4–6 of the restructure (entrypoint split, backend runtime, BFF contract split + `verifyDeps`).
