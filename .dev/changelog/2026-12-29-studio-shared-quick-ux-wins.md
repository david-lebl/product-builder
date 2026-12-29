# Studio & shared UI: quick UX wins (2026-12-29)

## Summary
- Studio sliders update the canvas while dragging; a continuous drag is one undo step.
- Clicking a preflight issue closes the review dialog.
- Deleting a design or a page asks for confirmation.
- Failed artwork uploads have a Retry button.
- The price matrix quantity column stays put when scrolled sideways.
- The production note editor has a busy state, a save error and Escape to cancel.

## Key files
- `ui/studio/.../views/SidePanels.scala`, `EditorWidgets.scala`, `EditorController.scala`
- `ui/shared/.../files/FileUploads.scala`, `components/ProductionNoteEditor.scala`, `theme/SharedTheme.scala`
- `ui/shared/src/test/` (new `ui.shared.test` module)

## Decisions
- The cut panel renders controls per cut kind, not per value, so a slider is not replaced during its own drag.
- Editor keyboard shortcuts are off while a modal dialog is open.

## Follow-ups
- Retry is offered for every upload failure, including ones it cannot fix (file too large).
- Live drag and the sticky column are covered by jsdom only, not checked in a real browser.
