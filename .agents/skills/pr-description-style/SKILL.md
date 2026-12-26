---
name: pr-description-style
description: >
  How to write pull request titles and descriptions. Use whenever creating,
  updating, or reviewing a PR, especially refactors, stacked PRs, and large diffs.
---

# PR Descriptions

Write for a reviewer who did not write the code. They have the diff open and can read the code, so the description gives them the map and the decisions, not an inventory.

## Principles

- **Don't restate the diff.** Skip field lists, renamed symbols, API tables, and anything a reviewer can find by reading the code. Name a concept once, in plain words.
- **Say why and how it is organised.** One short paragraph per commit or theme, in the order of the commits, so the PR can be reviewed one commit at a time.
- **Point to where to look.** Name the riskiest or largest change and where to start reading it. Call out shortcuts, trade-offs, and notable breaking changes you took on purpose.
- **Say what is out of scope, when it matters.** If reviewers would reasonably expect something that is left for later, say where it will be handled so they don't flag it. Skip this when nothing is expected.
- **Short.** If a section reads like a changelog, cut it. Avoid repeating one word (e.g. "types", "tags") many times.

## Template

```markdown
<One or two sentences: what this PR is, what it targets, what it builds on. Mention a stacked PR's base and what comes after.>

<Constraints that change how to review, e.g. pre-production breaking change (no compatibility shims).>

## What changed

<Numbered list, one short paragraph per commit or theme.>

## Where to look

<Largest or riskiest change and the file to start from. Deliberate shortcuts, trade-offs, and breaking changes. Generated or regenerated files and why.>

## Out of scope (optional)

<Only when reviewers might expect more: what is left for later and where it will be handled. Drop the section otherwise.>
```

Add other sections only when they help this PR (for example a migration reset note or deployment change). Do not add a Testing section: CI shows the results, and anything unusual about the tests goes under "Where to look".

## Other Rules

- **Title:** conventional commit style, e.g. `refactor(ordering): tighten intake state machine` or `feat(studio): add die-cut bleed preview`.
- **Base branch:** for a stacked PR, target the branch it builds on so the diff shows only this PR's change. Re-check this before editing the description.
- **Commits:** one small commit per theme, conventional message, tests green after each.
- **Cross-PR notes for the next author** (for example API changes a later PR must adapt to) go in the chat or issue, not in the description, unless the reviewer needs them to judge this PR.
- **Editing:** when the base branch, scope, or commit list changes, rewrite the description to match. Do not leave stale statements.
