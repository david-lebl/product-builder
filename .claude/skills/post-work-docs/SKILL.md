---
name: post-work-docs
description: >
  Post-work documentation procedure. Use after completing any task
  (feature, bugfix, refactoring, analysis) to update changelog,
  troubleshooting, feature specs, module READMEs, and subsection indexes.
---

# Post-Work Documentation Steps

After completing any task (feature, bugfix, refactoring, analysis), perform the relevant documentation steps:

## 1. Work Changelog Entry (Optional / For Notable Changes)

For notable features, architectural changes, or refactors, add a concise entry at `docs/changelog/YYYY-MM-DD-short-description.md` covering:
- Summary of what was accomplished
- Key files changed
- Decisions & rationale
- Follow-up items

Do **not** list individual changelog files in `docs/README.md`.

## 2. Troubleshooting Updates

If you encountered and resolved a non-obvious issue during the session, add it to `docs/guides/troubleshooting.md`.

## 3. Feature, Architecture & Module Docs

Place documentation in the right home:
- **Business / feature behavior** (*what* the system does for print-shop users): create or update a spec in `docs/features/` and add it to `docs/features/README.md`.
- **Cross-cutting system architecture** (*how* layers, persistence, HTTP, or UI systems fit together): create or update a doc in `docs/architecture/` and add it to `docs/architecture/README.md`.
- **Component / module technical details** (capabilities, boundaries, ports, adapters of a specific context or UI library): put it in that component's own `README.md` (e.g. `modules/<ctx>/README.md`, `ui/<lib>/README.md`).
- **Commands, stack & coding conventions**: `AGENTS.md`.
- **Developer how-tos**: `docs/guides/` (and list in `docs/guides/README.md`) or `HOW_TO_RUN.md`.
- **Stack comparison & library findings**: maintained on the `develop` branch (`alternatives/`), not here.
- **Completed plans / superseded analyses**: move to `docs/archive/` (and list in `docs/archive/README.md`) or delete if completely obsolete.
