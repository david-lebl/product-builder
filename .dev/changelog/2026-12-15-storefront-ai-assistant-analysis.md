# 2026-12-15 — Analysis: Storefront AI Assistant

**PR:** N/A (branch `docs/storefront-ai-chat-analysis`)
**Author:** Claude (agent session)
**Type:** docs / analysis

## Summary

An analysis of adding a conversational AI assistant to the storefront. The assistant asks clarifying questions and
fills in the product configurator with a configuration that has been validated and priced by the engine. The
analysis covers the feature set (MVP → phase 3), architecture, runtimes, cost, safety, privacy and testing.

## Changes Made

- `docs/features/storefront-ai-assistant.md`: new proposal (status *Proposed*).
- `docs/features/README.md`: listed the new document.

## Key Decisions & Rationale

- **The model proposes, the engine decides:** the model only selects catalog IDs. Every proposal goes through
  `ConfigurationEngine` + pricing and is re-validated server-side. Prices never come from model text.
- **New `assistant` bounded context** (`01-c-core` cross-compiled, with `02-o-claude` and `02-o-memory`) plus a
  `platform/llm` wrapper over the Anthropic Java SDK. `StorefrontFacadeLive` implements the session-bound
  `AssistantToolbox`, so B2B agreement prices apply and there is no circular dependency.
- **Catalog digest in a cached system prompt** keyed by catalog / ruleset version, which avoids most lookup
  tool round trips.
- **GitHub Pages demo uses a scripted model** running the same assistant loop in the browser, because a static
  site cannot hold an API key.

## Findings

- The seed catalog has no `description` on any material or finish, so the configurator's `i` help button never
  appears. Adding EN/CS descriptions is part of Phase 2 (needed before the real model).
- kyo-http 1.0.0-RC7 supports SSE routes (`HttpRoute.ContentType.Sse`), and kyo-schema-json provides
  `Json.JsonSchema`, which can derive tool input schemas.

## Decisions Recorded (same day)

- A scripted demo assistant is enough for GitHub Pages.
- The chat appears only on the catalog and builder pages.
- Conversations are kept in memory.
- Only signed-in (registered / corporate) customers can use it, to limit spend.
- Adding to the basket is always the shopper's explicit button click.
- **Phase 1 is a UI-only demo chat** (scripted, in `apps.web.demo`). The backend, Claude and limits follow in Phase 2.
- The document is now *Planned*, with a detailed Phase 1 work breakdown and acceptance script (§11.1). `PLAN.md` lists the assistant as next up.

## Follow-ups

- Implement Phase 1 (§11.1).
- Before Phase 2: decide all-registered vs corporate-only eligibility and the spending cap, and add EN/CS catalog descriptions.
