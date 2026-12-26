# UI kit wave 2: choices

**Date:** 2026-12-26
**Area:** `ui/kit`, all apps
**Plan:** [ui-component-catalog.md](../architecture/ui-component-catalog.md), section 5

## What changed

- New kit components: `ChoiceGroup` (list, cards, pills, segmented), `CheckboxGroup`, `Checkbox`, `Switch`, `MultiSelect`, `Chip`, `RemovableTag`, `CardButton`. `ComboBox` is now a field with a label, help and errors.
- All hand-written pills, option cards, segmented controls and checkboxes of the storefront, configurator, backoffice and calculator use them. Choices are native radio buttons and checkboxes, so arrow keys, Space and screen readers work.
- `DataTable` filters are `CheckboxGroup` or, for long lists, `MultiSelect`.
- Catalog pages for all of them at `/kit/`, and browser checks of clicks, keys and focus.

## Breaking changes in the kit

- Removed: `Controls.segmented`, `ComboBox.render`, `ComboBox.Labels`, and the classes `mp-pill*`, `mp-seg*`, `mp-option-card*`, `mp-dt-check*`, `mp-dt-ms-*`.
- `Controls.languageSwitch` takes an `id`; a page with two switches must give them different ones.
- `ArtworkComponents.PreviewModal.Handle.render` takes the `AppI18n` instead of the language signal.
