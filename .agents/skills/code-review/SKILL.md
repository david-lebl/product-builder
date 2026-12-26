---
name: code-review
description: >
  Dual-axis (white-box & black-box) code review procedure for Scala 3 / Kyo /
  Kyo UI changes. Use for Slice-1 domain micro-reviews, Stage-3 holistic feature
  reviews, and PR reviews.
---

# Code Review

Review with an **adversarial, evidence-first mindset**: assume at least one subtle bug, illegal state, security gap, or missing edge case exists, and prove every finding with `file:line` evidence.

## Context Setup (Fresh Context Rule)

- Run holistic reviews in a **fresh context** (subagent or cross-model delegate) — never rely solely on the authoring context.
- **Deterministic checks run first:** verify `./mill verifyDeps`, compile, and targeted tests already pass before reviewing.
- **Package intent, not chat history:** give the reviewer only:
  1. The confirmed spec & executable acceptance criteria (or PR description).
  2. The `git diff` (and full files where surrounding context matters).
  3. The applicable checklist below.

## Review Modes

- **Slice-1 Micro-Review (fast, white-box):** Run immediately after `01-c-core` domain & ports are written. Focus strictly on Lenses 2 & 5 below so structural flaws are fixed before DB/HTTP/UI layers build on them.
- **Holistic Review (full diff, white-box + black-box):** Run after all slices pass tests. Cover all 5 lenses; on L tasks, prefer running Lens 1 (Black-box) in a separate fresh-context or cross-model pass.

---

## Lens 1 — Black-Box: Business Spec & Caller Behavior

Evaluate from the user / API-caller perspective without rationalizing implementation choices:

- Does every item in the confirmed spec and acceptance criteria actually work end-to-end?
- What happens on empty inputs, boundary values (`0`, negative, max size), duplicates, concurrent calls, and missing records?
- Are failure modes explicit and actionable (proper domain errors / HTTP status codes / UI error states) instead of silent fallbacks or swallowed errors?
- Are EN & CS UI strings complete, natural, and free of hardcoded English?

## Lens 2 — White-Box: Architecture, Layering & DDD

Check against `.agents/skills/scala-ddd-style/SKILL.md` and `.agents/skills/platform-and-adapters/SKILL.md`:

- **Layering:** Does `01-c-core` depend only on `modules/shared`? Are vendor SDKs isolated in `platform/*`? Are DB rows (`02-o-db`) and HTTP DTOs (`01-i-http-api`) kept out of domain types?
- **Illegal states unrepresentable:** Any status + nullable fields, flag booleans, or paired `Option`s that should be an ADT or single value object?
- **Types over primitives:** Any bare `String`, `UUID`, `Double`, or `BigDecimal` carrying a named domain concept (IDs, money, dimensions, rates)?
- **Purity & invariants:** Is time passed in (`now: Instant`)? Any hidden derived state? Any `.toOption` or wildcard fallback hiding corrupt state?
- **Pre-production cleanliness:** Any unnecessary shims, deprecated aliases, or dead code left behind instead of changing cleanly at the root?

## Lens 3 — White-Box: Stack Pitfalls (Kyo, SQL, HTTP, Kyo UI, Scala.js)

Check against `docs/guides/style-and-lessons-learned.md`, `kyo-backend-and-persistence`, and `kyo-ui-development`:

- **Kyo effects:** Any discarded effects (e.g. `ref.updateAndGet` in a `Unit < Async` body)? Mixed pure/effect `if`/`match` branches properly ascribed?
- **Persistence:** Every new `V<n>__*.sql` registered in `MigrationSet`? Transactional queries evaluated in SQL (not in-memory filtering over full table scans)? `02-o-memory` and `02-o-db` contract parity intact?
- **Kyo UI & Scala.js:** No network I/O awaited inside DOM event handlers (signals + `Loaders` only)? No ES2015-unsafe regexes (`\p{L}`, `\p{M}`, lookbehinds, named groups) in cross-compiled code? `<select>` marks `.selected(v == current)`? Lowest-owner CSS & i18n?

## Lens 4 — Security & Trust Boundaries

- **Never trust client calculations:** Checkout/order/pricing inputs re-validated and re-priced server-side in the BFF facade; no client-supplied price snapshots or totals trusted.
- **Authorization & tenant scoping:** Every mutating or private read endpoint checks actor/session/tenant ownership; no IDOR via guessed IDs.
- **Input & resource bounds:** Bounded sizes on uploads, strings, collections, pagination limits, and dimensions (finite, non-negative, sane upper bounds).
- **Injection & leakage:** Parameterized SQL only; no unescaped HTML/XSS; secrets/passwords redacted in config `toString` and logs; no credentials in CLI flags or URLs.

## Lens 5 — Test Strength (Adversarial)

- Do tests verify **behavior and invariants**, including invalid transitions and failure paths — not just happy-path mirrors of the code?
- Zero `sleep`-based synchronization (`state.settled`, latches/promises only).
- **Optional diff-mutation spot-check (critical guards/pricing/auth/state machines only):** Identify 3–5 highest-risk branches/operators in the diff (`<` vs `<=`, auth/validation guard, pricing branch). Temporarily mutate each, run the targeted test suite, confirm a test fails, and revert. Any surviving mutant is an **Important** finding.

---

## Output Format & Triage

Group findings strictly by severity, with exact `file:line`, impact, and concrete fix:

- **Blocker:** Correctness bug, security vulnerability, data corruption, illegal domain state, broken spec requirement, or architectural boundary violation. *Must fix before proceeding.*
- **Important:** Missing failure-path/edge-case test, subtle stack pitfall, missing translation, or maintainability hazard. *Fix before finishing.*
- **Nit:** Minor naming/clarity suggestion. *Do not trigger another review loop for Nits alone.*
- **Out-of-scope observations:** Pre-existing issues spotted nearby → record in `.dev/backlog/README.md`, never ask the author to expand the current PR scope.
