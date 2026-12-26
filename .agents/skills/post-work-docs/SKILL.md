---
name: post-work-docs
description: >
  Post-work documentation procedure. Use after completing any task
  (feature, bugfix, refactoring, analysis) to update changelog,
  troubleshooting, feature specs, module READMEs, and subsection indexes.
---

# Post-Work Documentation Steps

After completing any task (feature, bugfix, refactoring, analysis), perform the relevant documentation steps. Keep **evergreen product/architecture docs** in `docs/` and **volatile dev memory** in `.dev/`.

## 1. Work Changelog Entry (Optional / For Notable Changes)

For notable features, architectural changes, or refactors, add a concise entry at `.dev/changelog/YYYY-MM-DD-short-description.md` covering:
- Summary of what was accomplished
- Key files changed
- Decisions & rationale
- Follow-up items

Do **not** list individual changelog files in `docs/README.md`.

## 2. Troubleshooting, Backlog & Lessons Learned

- If you encountered and resolved a non-obvious issue during the session, add an entry to the matching topic file under `.dev/troubleshooting/` (or create a new topic file if a section grows large) and add a searchable row to `.dev/troubleshooting/README.md`.
- If you spotted unrelated tech debt, stale docs, or refactoring opportunities outside the current task scope, add a row to `.dev/backlog/README.md` (with a linked `.dev/backlog/<slug>.md` for larger items) and report newly added items at handoff.
- If a bugfix or review uncovered a **repeatable mistake or style rule** that future sessions should avoid, add a concise row to `docs/guides/style-and-lessons-learned.md` (and to the relevant `.agents/skills/*/SKILL.md` if area-specific).

## 3. Feature, Architecture & Module Docs

Place documentation in the right home:
- **Business / feature behavior** (*what* the system does for print-shop users): create or update a spec in `docs/features/` and add it to `docs/features/README.md`.
- **Cross-cutting system architecture** (*how* layers, persistence, HTTP, or UI systems fit together): create or update a doc in `docs/architecture/` and add it to `docs/architecture/README.md`.
- **Component / module technical details** (capabilities, boundaries, ports, adapters of a specific context or UI library): put it in that component's own `README.md` (e.g. `modules/<ctx>/README.md`, `ui/<lib>/README.md`).
- **Developer how-tos**: `docs/guides/` (and list in `docs/guides/README.md`) or `HOW_TO_RUN.md`.
- **Stack alternatives & library findings**: `alternatives/` and `alternatives/findings/`.
- **Completed plans / superseded analyses**: move to `.dev/archive/` (and list in `.dev/archive/README.md`) or delete if completely obsolete.
