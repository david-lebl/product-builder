# Engineering & Workflow Backlog

> Tactical inbox for opportunistic improvements spotted while working on something else.
> **Rule:** Never pollute a feature PR with unrelated cleanups. Keep short **S** items as 1–2 line rows here; put larger **M/L** or multi-paragraph items in their own `.dev/backlog/<slug>.md` file and link them from the index below.
>
> For major product features and pre-production hardening, use [PLAN.md](../../PLAN.md).

## AI Workflow & Automation

| Size | Item | Area / File |
|---|---|---|
| S | Add fast `./mill verifyConventions` zero-compile guard (unregistered `V<n>__*.sql` migrations not in `MigrationSet`, ES2015-unsafe `\p{L}`/`\p{M}`/lookbehind regexes in cross-compiled code, `Instant.now()` in `01-c-core`) | `build.mill` |
| S | Add changed-file verifier script mapping `git diff` paths to exact targeted `./mill` test suites + `verifyDeps` + `checkFormatAll` | `scripts/verify.scala` |
| S | Evaluate agent hooks (`.claude/settings.json`): post-edit/stop `./mill verifyDeps` and pre-edit guard protecting `mill-jvm-version` in `build.mill` | `.claude/settings.json` |

## Code & Docs Hygiene

| Size | Item | Area / File |
|---|---|---|
| S | Fix stale `docs/analysis/` references in CI comments (files now live under `.dev/archive/`) | `.github/workflows/ci.yml:50,89` |
| S | Return `PricingError` instead of silently returning `None` (zero ink cost) when ink-pricing basis and print-method rules are incompatible | `modules/pricing/01-c-core` |
| S | `ui.storefront.test` is red: the DataTable spec still asserts the CSS class `.mp-tab-active`, which no stylesheet has since the UI kit migration | `ui/storefront/src/test/.../StorefrontUiSpec.scala:981` |
| S | Studio tool buttons and toggles have hard-coded English accessible names and tooltips ("Delete page", "Duplicate", "Undo (Ctrl+Z)", …); move them to `EditorTranslations` | `ui/studio/.../editor/views/*.scala` |
| S | Use the kit's `Slider`, `ColorPicker` and `Undo`/`Redo`/`Align*` icons in the Design Studio, and `Clipboard.write` / `CopyButton` for the hand-written copy code | `ui/studio/…/EditorWidgets.scala`, `CalculatorBoot.scala`, `BrowserGlue.scala`, `ArtworkComponents.scala` |
| S | Ask before Escape (or the close button) throws away text typed into a create pane: customers, promo codes, agreements. `DetailPane` and `Dialog` have no unsaved-changes check | `ui/kit/…/SplitLayout.scala`, `Overlay.scala`, `ui/backoffice/…/views` |
