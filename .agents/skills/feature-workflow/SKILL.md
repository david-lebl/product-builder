---
name: feature-workflow
description: >
  Risk-tiered end-to-end development workflow for implementing features, refactors,
  and non-trivial changes. Covers S/M/L triage, spec-with-defaults confirmation,
  optional spike-then-rewrite, vertical slices, white-box & black-box review loops,
  selective advanced testing, and opportunistic backlog capture.
---

# Feature Development Workflow

Right-size process to the task: fast for small changes, structured and review-gated for multi-layer or high-risk work.

## 0. Triage First (S / M / L)

Before editing code, deduce the task tier and state it in one line so the user can override immediately (e.g. *"Treating this as **M (Standard)** — say **S** or **L** if you prefer."*):

| Tier | Typical scope | Pipeline |
|---|---|---|
| **S — Quick** | Bugfix, single-layer tweak, small refactor, translation/rule update | Skip Stage 1 pause → implement → targeted tests → quick self-check → Stage 4 checks |
| **M — Standard** | Multi-layer feature with clear requirements (core → DB → HTTP → UI) | Stage 1 (confirm) → Stage 2 (vertical slices + Slice-1 micro-review) → Stage 3 (holistic review) → Stage 4 |
| **L — Deep** | New bounded context, pricing/checkout/auth/state-machine/Studio geometry change, or ambiguous UX/architecture | Same as M, plus optional Stage 1.5 (Spike / A-B), cross-model black-box review when available, and selective advanced checks |

## 1. Analyze, Spec & Plan — Mandatory Pause (M / L)

Explore relevant files read-only, then present a concise spec & plan before writing code:

1. **Goal & non-goals** (explicit scope boundary).
2. **Open points with deduced defaults** — numbered list of reasonable assumptions so the user only confirms or overrides (*"go, except #2"*), rather than answering blank questions.
3. **Domain & layer sketch** — new/changed ADTs & invariants, ports, migrations, HTTP DTOs/routes, UI state/`Loaders`, and EN+CS translation impact.
4. **Executable acceptance criteria** — 2–5 concrete, testable outcomes (used later by the black-box reviewer).
5. **Vertical slices & verification picks** — planned implementation slices and whether any selective extra checks (Stage 3.5) apply.

**Always pause here for user confirmation on M and L tasks.** If major new requirements emerge mid-build, surface them and update the spec instead of improvising silently.

## 1.5. Optional: Spike-Then-Rewrite or A/B Compare (L / Uncertain Only)

Use only when domain ergonomics, UX feel, or library behavior (e.g. PDFBox, Studio canvas, Laminar reactivity) is genuinely uncertain:

- **Spike → Learn → Rewrite Clean:** Build the fastest working end-to-end prototype (skip polish, i18n, full tests) to expose hidden constraints and awkward types. Summarize *"What we learned"* in 3–5 bullets (confirm if it changes the spec), discard/reset the spike, and implement cleanly from scratch following `scala-ddd-style`.
- **A/B Compare:** For two genuinely competing designs or UX layouts, prototype both in isolation (e.g. parallel subagents/worktrees or side-by-side HTML previews), compare against concrete criteria, and keep only the winner.

## 2. Implement in Vertical Slices

Build in small, compiling, green-test slices:

1. **Slice 1 — Domain & Ports (`01-c-core`):** ADTs, opaque types, pure state transitions, unit tests (`CESpec`).
   - **White-box micro-review gate:** Run a fast fresh-context review of Slice 1 against `.agents/skills/scala-ddd-style/SKILL.md` and `.agents/skills/platform-and-adapters/SKILL.md` *before* building DB, HTTP, and UI layers on top.
2. **Slice 2 — Adapters (`02-o-memory`, `02-o-db`, `02-i-events`, `platform/*`):** Repos, registered `MigrationSet` SQL, Doobie contract tests.
3. **Slice 3 — BFF & HTTP (`01-c-api`, `01-c-core`, `01-i-http-api`, `02-i-http`):** Server-side validation/re-pricing, wiring in `AppAssembly`, `ui.http-client.jvm.test`, `apps.server.prod.test`.
4. **Slice 4 — UI (`ui/*`):** `ui/kit` components (`./scripts/check-ui-kit-use.sh`), `Run.handle`/`Loaders`, lowest-owner CSS & EN+CS translations, `ui.<lib>.test` + `ui.e2e.test`.

Run deterministic checks (`./mill verifyDeps` + targeted tests) after each slice.

## 3. Holistic Review Loop (M / L)

**Deterministic gate first:** Never invoke an LLM review until `./mill verifyDeps`, compile, and targeted tests pass.

Then run `.agents/skills/code-review/SKILL.md` in a **fresh context** (do not review your own work in the same bloated thread; pass only the confirmed spec, `git diff`, and relevant checklists):
- **White-box pass:** Diff inspection for architecture, DDD, cats-effect/Doobie/Tapir/Laminar pitfalls, security, and test strength.
- **Black-box pass:** Spec & acceptance-criteria verification from a caller/user perspective (prefer a cross-model delegate on L tasks when available; fresh native subagent otherwise).
- Fix **Blocker** and **Important** findings, re-run affected tests, and re-check (cap at **2 review loops** to avoid bikeshedding).

## 3.5. Selective Advanced Checks (Zero Extra Deps — Only When Triggered)

Do **not** run these by default; pull them in only when the changed area matches:

- **Seeded deterministic property/invariant tests** (plain `CESpec`, no extra libs) → pricing/rounding (`modules/pricing`), geometry/bleed/cut-paths (`modules/design`), complex state machines, JSON codec round-trips.
- **Diff-scoped mutation spot-check** → critical pricing math, auth/tenant/security guards, order state transitions. Temporarily flip 3–5 critical boundary/guard conditions in the diff, run the targeted test suite to confirm every mutant is killed, revert immediately, and add tests for any survivor.
- **Real-browser UI smoke check** → CSS/layout changes, modals/forms, Studio canvas, Scala.js interop. Boot the dev server and verify desktop + narrow viewport, EN + CS, loading/error states, and zero console errors.

## 4. Final Verification, Docs & Handoff

1. Run `.agents/skills/verify-and-pr/SKILL.md` (`verifyDeps`, compile/tests, `fastLinkJS`, `checkFormatAll`).
2. Update affected evergreen docs (`docs/`) and volatile dev memory (`.dev/`) per `.agents/skills/post-work-docs/SKILL.md`.
3. Write PR titles/descriptions per `.agents/skills/pr-description-style/SKILL.md`.

## Cross-Cutting Rules

- **Capture, don't derail (Opportunistic Backlog):** When you spot unrelated messy code, stale docs, or refactoring ideas outside the current task, **do not mix them into the current PR**. Add a short row to `.dev/backlog/README.md` (or a small `.dev/backlog/<slug>.md` linked from it for M/L items) and list newly logged items in your final handoff so the user can schedule them separately (as a clean final commit, stacked follow-up PR, or later cleanup).
- **Pass the baton (Multi-session L features):** If an L feature spans multiple sessions or approaches context saturation, write a short `.dev/wip/<slug>.md` with completed slices, confirmed decisions, and the exact next step — and delete or archive it once finished.
