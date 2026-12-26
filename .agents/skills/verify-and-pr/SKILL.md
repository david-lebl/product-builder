---
name: verify-and-pr
description: >
  Pre-commit and pre-PR verification workflow for this Mill / Scala 3 / Scala.js
  repository (ZIO + Laminar branch). Use before finishing a task, opening a PR,
  or reporting work done to run dependency guards, tests, formatting, Scala.js
  linking, and doc checks.
---

# Verification & Pre-PR Workflow

Run the matching checks below in order before considering a code change done.

## 1. Module Dependency Guard (Always, Fast)

```bash
./mill verifyDeps
```

Runs without compilation and catches any illegal cross-context, UI, or web-bundle dependency immediately.

## 2. Targeted Tests (Fast Feedback Loop)

Ensure `npm ci` has been run once at repo root before running `ui.*.test` (Scala.js + jsdom):

- **Backend core / adapter:** `./mill 'modules.<ctx>.01-c-core.jvm.test'` and `./mill 'modules.<ctx>.02-o-db.test'`
- **Facade / showcase graph:** `./mill apps.runtime.showcase.jvm.test`
- **HTTP endpoint codecs (jsoniter vs Schema guard):** `./mill 'modules.storefront.02-i-http.test'` / `./mill 'modules.backoffice.02-i-http.test'`
- **UI library (jsdom):** `./mill ui.<lib>.test` (`kit`, `storefront`, `calculator`, `backoffice`, `studio`)
- **Cross-app & i18n parity:** `./mill ui.e2e.test` (required whenever any translation or storefront/backoffice flow changes)
- **Live HTTP E2E:** `./mill apps.server.prod.test` (and `apps.server.dev.test` if dev seeders/mains changed)

## 3. Full Compile, Test & Scala.js Link

Before finalizing non-trivial changes:

```bash
./mill __.compile
./mill __.test
./mill 'apps.web._.fastLinkJS'
```

**Mill 1.x & OOM rules:**
- `./mill a b` runs only the first task in Mill 1.x — use wildcards (`'apps.web._.fastLinkJS'`) or separate invocations.
- If testing production `fullLinkJS`, link **one** bundle per `./mill` invocation (and run `./mill shutdown` between bundles if linking several) to avoid JVM heap OOM.

## 4. Formatting Check

```bash
./mill mill.scalalib.scalafmt/checkFormatAll
```

To auto-format modified files: `./mill mill.scalalib.scalafmt/reformatAll`.

## 5. Documentation & Hygiene

- Check `git status` and `git diff --stat` to ensure no stray files, debug logs, or dead code remain.
- Follow `.agents/skills/post-work-docs/SKILL.md` for changelog entries (notable changes), troubleshooting / lessons-learned updates, and affected feature/architecture/module docs.
- Follow `.agents/skills/pr-description-style/SKILL.md` when writing the PR title and description, and explicitly call out any notable breaking changes.
