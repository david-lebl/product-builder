# 2026-12-16 — Storefront AI Assistant, Phase 1: scripted demo chat

**PR:** see branch `feat/storefront-ai-assistant-demo` (follows #327)
**Author:** Claude (agent session)
**Type:** feat (UI only)

## Summary

Phase 1 of [storefront-ai-assistant.md](../features/storefront-ai-assistant.md) is implemented. The static demo
(`apps.web.demo`) has an assistant chat on the catalog, product and builder pages. A shopper (guest or signed in) types "I want nice shiny
business cards" (or "chci lesklé vizitky") and answers two or three quick-reply questions. The assistant then shows a
proposal that the in-memory pricing engine validated and priced, and **Apply to configurator** fills the builder. Adding
to the basket stays the configurator's own button. Sign-in is optional (`AssistantSetup.requiresSignIn`, off in the demo; when on, guests see a sign-in prompt). The conversation is kept in memory and
cleared on sign-out. The production storefront bundle passes no assistant and shows no chat.

## Changes Made

- `ui/storefront/.../assistant/`: new package.
  - `AssistantModels` (`AssistantPort`, `AssistantRequest`, `AssistantMessage`, `AssistantText`, `QuickReply`, `AssistantProposal`)
  - `ScriptedAssistant`, a slot-filling, EN/CS keyword state machine over `StorefrontFacade.configureAndQuote`
  - `AssistantController`, with signals and a `Loaders.latest` reply load
  - `AssistantPanel`, with the launcher bubble, the floating chat window (a full-screen sheet on phones), sign-in gate, chips and proposal card
- `ui/storefront`:
  - `StorefrontPorts.assistant: Option[AssistantPort] = None`
  - `StorefrontState.assistant`, `applyAssistantProposal`, and clearing the chat on `signOut`
  - `StorefrontApp` renders the panel
  - `StorefrontTheme` gets the `mp-assistant-*` rules
  - `StorefrontTranslations` gets about 50 `assistant-*` EN/CS keys, including every scripted reply
- `ui/configurator`: `ConfiguratorController.applyProposal`, `hasUserEdits` (baseline draft) and `draftFromCmd`.
- `apps/web/demo/.../Main.scala`: passes `Some(ScriptedAssistant(rt.storefront))`.
- Tests: `ScriptedAssistantSpec` (7) and 5 new `StorefrontUiSpec` cases.

## Key Decisions & Rationale

- Differences from the plan are recorded in §11.1 of the feature doc. The main ones:
  - the port takes the session and currency, so proposals are priced as the shopper would see them
  - message text is a Fluent key, a catalog name or literal text, so the transcript follows the language switch
  - quick replies send their label
  - "edited draft" is measured against a baseline draft
  - edit chips replace the *Change something* button

## Follow-ups

- Phase 2 (§11.2): `modules/assistant`, a real model, server-side gating and limits, and the panel in the production bundle.
- Catalog descriptions for materials and finishes, which also remove the gloss/matte lamination name heuristic.
- Kyo UI two-way input binding drops characters under machine-speed typing (pre-existing, see troubleshooting).
