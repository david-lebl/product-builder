# 2026-12-26 — 4-Wave Laminar + ZIO UI Component Kit

## Summary

Ported the complete 4-wave Laminar UI component kit from `cats` onto `zio`, adapted to idiomatic ZIO 2, and migrated all frontend apps (`ui/shared`, `ui/storefront`, `ui/backoffice`, `ui/configurator`, `ui/calculator`, `ui/studio`) to the kit components.

## Highlights

- **Pure-Laminar / ZIO separation in `ui/kit`:** Pure Laminar helpers (`mpbuilder.ui.kit.dsl.{Dsl, HtmlSnapshot}`) and ~43 stateless components have zero `zio.*` imports; ZIO effectful glue (`VarRef`, `UiRuntime`, `Loaders`, `FormField`, `Form`, `ToastState`, `Overlay`, `Dialog`, `Popover`, `SplitLayout`, `DataTable`) sits cleanly alongside it.
- **ZIO-native form validation:** `FormField.valid: IO[FormInvalid, A]` and `Form.submit[C](command: IO[FormInvalid, C])(run: C => UIO[Any]): UIO[Unit]` use ZIO's typed error channel directly (no `EitherT`).
- **4-wave component suite:**
  - Wave 1: `Button`, `IconButton`, `ButtonGroup`, `FieldChrome`, `TextField`, `TextArea`, `NumberField`, `PasswordField`, `SearchField`, `SelectField`, `Tooltip`, `ErrorSummary`, `FormLayout`, `FormField`/`Form`/`Rule`/`NumberBinding`, `DomainRules`.
  - Wave 2: `Checkbox`, `Switch`, `ChoiceGroup`, `RadioGroup`, `CheckboxGroup`, `FilterPills`, `OptionList`, `TextMatch`, `ComboBox`, `MultiSelect`.
  - Wave 3: `Overlay`, `Dialog`, `Drawer`, `ConfirmDialog`, `Popover`, `Menu`, `Alert`, `ToastState`/`ToastStack`, `ProgressBar`, `Meter`, `Spinner`, `Skeleton`, `LoadingIndicators`.
  - Wave 4: `Accordion`, `Avatar`, `Badge`, `CountBadge`, `Breadcrumbs`, `Calendar`, `Card`, `EmptyState`, `Facts`, `Kpi`, `Pagination`, `Stepper`, `Tabs`, `DateField`, `DateRangeField`, `FileDrop`, `SplitLayout`, `DataTable`.
- **Live catalog & guards:** Added `apps/web/kit-catalog`, `scripts/kit-browser-check.scala` (182 Chrome checks), `scripts/check-ui-kit-use.sh`, and CI integration in `.github/workflows/ci.yml`.
- **Full app migrations & cleanup:** Migrated Storefront (including signed-in header overflow & top-centre toast fixes), Backoffice, Configurator, Calculator, and Design Studio; deleted obsolete `ActionMenu`, `Badges`, `DropZoneRegistry`, `TabBar`, and legacy `Controls` helpers.
