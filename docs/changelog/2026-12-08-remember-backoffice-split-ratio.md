# 2026-12-08 — Backoffice Tables Remember Their Split Ratio

**PR:** feat/remember-backoffice-split-ratio
**Author:** agent (Claude)
**Type:** feature

## Summary

The master/detail splitter of the backoffice `DataTable`s now remembers where the user leaves it. Previously a drag
only moved the pane in the DOM: selecting another row re-rendered the table back to 52 %, and every reload or view
change started over. Each table now keeps its own persisted ratio, so it sticks across rows, views and reloads
without affecting the other tables.

## Changes Made

- New DOM-free `ui-core` `SplitRatio`: page-lifetime ratios keyed by table (clamped 28–72 %, default 52 %) with
  `current(key)` (deduplicated per key), `set`, `adjust`, `reset`, boot-time `restore` and a `persistWith` hook.
- `DataTable` (breaking): `render` takes a required `splitKey`; `State.splitPct` removed. The master pane's
  `flex-basis` and the splitter's `aria-valuenow` (plus new `aria-valuemin` / `aria-valuemax`) bind to
  `SplitRatio.current(splitKey)`; the splitter carries `data-mp-dt-splitter="<splitKey>"`. Arrow keys step ±5 %,
  Home/Enter reset.
- Backoffice tables keyed `orders.intake`, `customers`, `catalog.{categories,materials,finishes,printingMethods,rules,
  showcase}`, `pricing.{promoCodes,agreements,pricelistEntries}`.
- `BrowserGlue.installMasterDetailSplitter`: restores saved ratios from `localStorage`
  (`mpbuilder.dataTable.splitPct.<splitKey>`), persists every change, commits the dragged ratio for that table on
  pointer release; double-click now resets to the default (52 %) instead of 50 %.
- `AdminMain`: removed a stale doc comment.
- Tests: `StorefrontUiSpec` DataTable test asserts the ratio survives selecting another row, is
  isolated from other tables' ratios, is clamped and resets.
