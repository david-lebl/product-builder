# 2026-12-29 — New standalone UI kit components

## Summary

Added `Slider`, `ColorPicker`, `InlineEdit`, `CopyButton` and `ErrorState` to `ui/kit`, 14 icons, and Escape-to-close for `DetailPane`. Each has a page in the kit catalog, jsdom tests, and checks in `scripts/kit-browser-check.scala`. No app uses the new components yet.

## Key files

- `ui/kit/.../components/{Slider,ColorPicker,InlineEdit,CopyButton,ErrorState}.scala`, `dom/Clipboard.scala`, `theme/ControlTheme.scala`
- `ui/kit/.../components/Overlay.scala` (`escapable`), `SplitLayout.scala`, `Icons.scala`; `Rule.hexColor`, `FieldIssue.InvalidColor`
- `apps/web/kit-catalog/.../pages/ControlPages.scala`

## Decisions

- **Slider** writes on `input`, so views follow the drag; `onChange` is left for things that happen once, such as an undo step.
- **ColorPicker** passes on whole colours only, as `#rrggbb`. An unfinished code stays in the field with an error, as in `NumberBinding`. Swatches are native radios: one tab stop, arrow keys move.
- **Escape on `DetailPane`** goes through `Overlay`'s one key listener, not a listener per pane. Open dialogs and menus close first, unless the pane is inside them; hidden panes are skipped. This also applies to every `DataTable` detail and create pane.
- **`Align*` icons** show objects against a line, not lines of text.

## Follow-up

- Use the new components and icons in the Design Studio (`EditorWidgets.slider`, `colorPicker`) and `Clipboard` in `CalculatorBoot` and `BrowserGlue`.
