# 2026-12-10 — Stack Alternatives: `kyo-ui` & `laminar-ui`, One Structure for Every Layer

**PR:** [#311](https://github.com/david-lebl/product-builder/pull/311)
**Author:** Claude Code (agent)
**Type:** docs

## Summary

`develop` keeps its Kyo UI. The complete Laminar rewrite of the frontend (#310) becomes the `laminar-ui` alternative
instead of replacing it, and the current Kyo UI is snapshotted as `kyo-ui`. `docs/backend-alternatives/` is
generalised into `docs/stack-alternatives/`: one set of rules for rewriting any layer (backend, UI, …) on another
stack, one folder per layer, and one findings document per library ecosystem, so that rewrites (Tyrian, cats-effect,
…) can be compared and their library bugs reported upstream.

## Changes Made

- **Branches**: `kyo-ui` (= `develop` @ `964c4376`) and `laminar-ui` (= #310 @ `1335591e`, based on `6024fb4a`).
- **docs/stack-alternatives/** (replaces `docs/backend-alternatives/`):
  - `README.md`: all alternatives across layers, the findings documents, rules (one layer per alternative, done
    means green, `<stack>-<layer>` branches, snapshots, combinations), how to add one or move `develop` to one, and
    the outline every alternative page follows.
  - `backend/`: the former backend-alternatives pages (`README.md` with the backend scope, summary and history,
    `kyo-backend.md`, `zio-backend.md`, `benchmarks.md`), links updated.
  - `ui/`: `README.md` (UI scope, summary, history, candidates), `kyo-ui.md`, `laminar-ui.md`, and `comparison.md`
    (bundle sizes, link / compile / test times, code size; Kyo UI vs Laminar, measured in one session).
- **docs/analysis/laminar-ecosystem-findings.md** (new, 9 entries; #1, #2 and #4 reproduced in isolation with pure
  Laminar / Airstream) and **kyo-ecosystem-findings.md** #23–#28 (kyo-ui / kyo-i18n: one event queue per page,
  `<select>` value, `Style.row`, children typing, private Fluent parser, JVM-only tests).
- **README.md**: *Stack alternatives* section (backend and UI tables) replacing *Backend alternatives*;
  **CLAUDE.md** pointer, **docs/INDEX.md**, and links in `zio-ecosystem-findings.md`.

## Decisions & Rationale

- **`<stack>-<layer>` branches, one layer per alternative**: each comparison isolates one stack change; layers
  meet through the BFF facade contracts, so a UI alternative and a backend alternative can be combined in a
  throw-away branch without either being maintained against the other.
- **Layer folders under one README**: shared rules live once; each layer states its own scope and keeps its own
  measurements (server benchmarks for backends, bundle / test metrics for UIs). A new layer (build tool, JSON, …)
  gets a folder.
- **Findings per ecosystem, not per alternative**: Kyo UI bugs go into the existing Kyo document next to the other
  Kyo modules; Laminar gets its own document in the same format.
- **A fixed outline per alternative page**, so pages can be read side by side.

## Follow-up Items

- [ ] Decide what happens to PR #310: merge it (move `develop` to Laminar) or close it in favour of `laminar-ui`.
- [ ] Visual check of `laminar-ui` in a real browser.
- [ ] Report the upstream-worthy findings: Laminar #1, Airstream #2, scalajs-env-jsdom-nodejs #7; kyo-ui #23, #24,
  kyo-i18n #27.
