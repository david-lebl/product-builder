# 2026-12-12 — CI: Skip Builds for Docs-Only Changes, Opt-In PR Previews

**PR:** N/A (branch `ci/skip-build-docs-manual-pages`)
**Author:** Claude (agent session)
**Type:** chore / CI

## Summary

Changes that only touch documentation no longer compile, test or link anything. PR previews on GitHub Pages
are no longer built for every PR push: they are opt-in through the `preview` label.

## Changes Made

- `ci.yml`: new `changes` job (`dorny/paths-filter@v3`). `format` and `build` run only when a changed file
  falls outside `**/*.md`, `docs/**`, `alternatives/**` and `.claude/**`; `workflow_dispatch` always runs them.
  The jobs are skipped (they count as passed) rather than the workflow being filtered with `paths-ignore`, so
  making `Compile, test & link` a required status check later still works for docs-only PRs.
- `deploy-pages.yml`: `paths-ignore` for the same docs patterns, so a docs-only push to `main` doesn't rebuild the site.
- `deploy-preview.yml`: runs only for PRs labelled `preview`. Adding the label builds and deploys, pushes
  while it is present redeploy, removing the label or closing the PR removes the preview. The
  `pr-preview-action` `action` is set explicitly: with `auto`, `reopened` and `unlabeled` events did nothing.

## Follow-ups

- The `preview` label must exist in the repository (`gh label create preview`).
