# Storefront AI Assistant (Conversational Product Configuration)

> **Status:** Phase 1 implemented (2026-12-16). This is an analysis of adding an AI chat to the storefront: what it should offer, how it fits the modular monolith, and what has to be built. The scope is decided (§0). **Phase 1, the UI-only scripted demo chat, is live in the `apps.web.demo` bundle.** §11.1 covers what the demo can and cannot do and where the code differs from the original plan. The next step is Phase 2 (§11.2): backend and real model.

## 0. Decisions (2026-12-15)

| Topic | Decision |
|---|---|
| Delivery order | **Phase 1 is only the UI demo chat**, driven by a scripted assistant in the browser, to see how the experience works. The backend, the real model, limits and everything else come later. |
| GitHub Pages demo | A **scripted demo assistant** is enough. No real model is reachable from the public demo. |
| Placement | The chat is available **only on the catalog, product and builder pages** (`AppRoute.Catalog`, `AppRoute.ProductDetail`, `AppRoute.Builder`). |
| Conversation storage | **In memory** for now: kept in the page's state and lost on reload or sign-out. Not persisted server-side. |
| Who can use it | **Configurable per deployment** (`AssistantSetup.requiresSignIn`, default `false`). The Phase 1 demo is **open to guests** so anyone can try it. Once a real model answers (Phase 2), production turns on **signed-in (registered / corporate) customers only** to limit spend: guests then see the launcher with a sign-in prompt, and the server enforces it too. |
| Adding to basket | Always an **explicit button** click by the shopper in the configurator. The assistant only proposes a configuration. |

A shopper types *"I want nice shiny business cards"*. The assistant asks a few short questions (how many, one or two sides, any premium touch), checks the options against the real catalog, rules and price list, and then **fills in the product configurator**. The shopper reviews the result and adds it to the basket as usual.

---

## 1. Why this fits the platform well

Most of what an assistant needs already exists, and the parts that matter most (validation and prices) are deterministic:

| Existing capability | Where | What the assistant gets from it |
|---|---|---|
| Error-accumulating configuration validation (`ConfigurationEngine.configure` → *all* errors at once, plus non-blocking warnings) | `modules/catalog/01-c-core/.../core/ConfigurationEngine.scala` | A hard guardrail. The model *proposes* a configuration and the engine accepts or rejects it with every reason, so the model can repair it in one step. |
| Live quote with customer agreements, promo codes and speed tiers (`StorefrontFacade.configureAndQuote`) | `modules/storefront/01-c-api/.../StorefrontFacade.scala` | Prices always come from the pricing engine, never from the model, and B2B shoppers see their own agreement prices. |
| Quantity × speed price matrix (`quotePriceMatrix`) | same | Budget and deadline questions ("500 or 1000?", "by Friday?"). |
| Compatible finishes & parameter limits (`compatibleFinishes`, `finishParameterLimits`) | same | Ensures the model only offers finishes that are valid for the chosen stock and printing method. |
| Structured, attribute-rich catalog: `Material` (`family`, `surfaceCoating`, `properties`, `weight`), `Finish` (`finishType`, `sidePolicy`, `paramSchema`), `CategoryPreset`s, `ShowcaseListing` taglines & descriptions, all as EN/CS `LocalizedString` | `modules/catalog/01-c-core/.../CatalogModels.scala`, `apps/runtime/seed/.../SampleCatalog.scala` | Lets the model map vague words to real options: *shiny* → `SurfaceCoating.CoatedGloss`, gloss lamination, UV coating, foil stamping; *eco* → `MaterialProperty.Recyclable`, kraft. |
| Configurator draft that can be loaded programmatically (`ConfiguratorController.loadCartLine` sets a complete `DraftConfig`) | `ui/configurator/.../ConfiguratorState.scala` | A `applyProposal` method can follow the same pattern. |
| Pre-filled e-mail order for configurations the configurator cannot express | [email-order-option.md](email-order-option.md) | A natural handoff when a request is outside the catalog. |
| Rate limiting (`Throttles` / `RateLimiter`) | `apps/server/core/.../http/ApiHttpServer.scala` | Abuse and cost protection on the new endpoint. |
| SSE routes (`HttpRoute.ContentType.Sse`, `HttpSseEvent`) in kyo-http 1.0.0-RC7 and JSON Schema derivation (`Json.JsonSchema`) in kyo-schema-json | dependencies already on the classpath | Streaming replies, and tool input schemas derived from Scala case classes. |

**Gap found:** the seed catalog defines **no `description`** on any material or finish (`description = ` never appears in `SampleCatalog.scala`). That also means the configurator's `i` help button never appears today (see [help-information.md](help-information.md)). Short customer-facing EN/CS descriptions ("Soft-touch: velvety matte feel, premium look, hides fingerprints") would ground the assistant's explanations and improve the existing UI. This must be done before the real model is connected (Phase 2). The Phase 1 scripted demo does not need it.

---

## 2. Features worth offering

Ordered by value and how directly the existing engine supports each one. The Phase 1 demo shows a scripted subset of features 1 and 3 (see §11).

### MVP (real model from Phase 2)

| # | Feature | Example | Backed by |
|---|---|---|---|
| 1 | **Guided product finder → fills the configurator** | "I want nice shiny business cards" → 2–4 questions → a valid configuration with a price, applied with one click | catalog digest, `configureAndQuote` |
| 2 | **Option explainer** (answers grounded in catalog data) | "What's the difference between soft-touch and matte lamination?" / "Is 350 g too thick for a flyer?" | catalog descriptions, material attributes |
| 3 | **Edit what is on screen** (the assistant sees the current draft) | "Make it cheaper", "add rounded corners", "what about 500 pieces?" | current `DraftConfig` sent with every message, `configureAndQuote` |
| 4 | **Explain and repair invalid configurations** | The engine rejects foil on uncoated paper; the assistant explains why in plain EN/CS and proposes the closest valid option | `CatalogError` list + `RuleSeverity.Warning`s |

### Later (Phase 3)

| # | Feature | Example | Backed by |
|---|---|---|---|
| 5 | **Budget and deadline optimisation** | "Under 2 000 Kč, I need them by Friday" | `quotePriceMatrix`, speed tiers |
| 6 | **Human handoff** for out-of-catalog requests | "Gold-painted edges" (`EdgePainting` is not allowed for business cards) → pre-filled e-mail order with a summary of the conversation | email-order modal |
| 7 | **Artwork readiness tips** | "What file do I need?" → trim size, bleed, DPI, or a link to open Design Studio for that component | `ProductSpecs`, Design Studio iframe |

### Extensions (Phase 4)

| # | Feature | Example | Backed by |
|---|---|---|---|
| 8 | **Order status & re-order** (signed-in shoppers) | "Where is my order?", "Same cards as last time, but 500" | `listMyOrders`, `getOrder`, `getCartLineConfiguration`, all scoped to the session |
| 9 | **Unmet-demand insights** for staff | Backoffice report of what people asked for that the catalog could not make | stored transcripts + "unsatisfiable" tags |

### Explicit non-goals

- The assistant **never places orders, pays, applies promo codes, adds to the basket or changes data**. It can only *propose* a configuration. The shopper applies it and adds it to the basket with the configurator's own button (decided, §0).
- **No prices from the model.** Every price shown comes from a tool result and is rendered by the UI from engine data, not from the model's text.
- No artwork generation, no price negotiation, and no general-purpose chat outside printing and the shop.

---

## 3. The target conversation

```text
Shopper:   I want nice shiny business cards
Assistant: [reads the catalog digest: Business Cards → glossy stocks, gloss lamination, UV coating, foil]
           Happy to help. Two quick questions:
           • How many do you need? [100] [250] [500] [1000]
           • Printed on one side or both? [Front only] [Both sides]
Shopper:   250, both sides
Assistant: Would you like an extra premium touch?
           [Gloss lamination, all-over shine] [Spot UV, shiny highlights] [Gold foil] [Keep it simple]
Shopper:   gold foil
Assistant: → check_configuration(cat-business-cards, coated glossy 350 g, digital, 4/4,
                                 foil stamping (Gold), 85×55 mm, 250 pcs)
           ← valid, price from pricing engine, 1 warning
           → proposal card:
           ┌──────────────────────────────────────────────┐
           │ Business Cards · 85 × 55 mm · 250 pcs        │
           │ Coated Art Paper Glossy 350gsm · 4/4 digital │
           │ Foil stamping: Gold                          │
           │ <price & delivery from configureAndQuote>    │
           │ [Apply to configurator]  [Change something]  │
           └──────────────────────────────────────────────┘
Shopper:   [Apply to configurator]  → builder opens with everything filled in
```

Design rules for the conversation:

- **Ask few questions, and offer choices.** Ask at most 2 questions per turn and offer quick-reply chips. Defaults come from the closest `CategoryPreset`, so the shopper only answers what changes the result.
- **Propose early.** Once the configuration is valid, the shopper should see a priced proposal within 2–3 turns. Refinement happens afterwards.
- **Reply in the shopper's UI language** (EN/CS), using the catalog's `LocalizedString` names so the labels match the configurator exactly.

---

## 4. Core principle: the model proposes, the engine decides

The model is good at language: understanding "shiny", "eco", "classy", "something for a wedding", and asking good follow-up questions. It is not a reliable source of truth for compatibility or prices. So:

1. The model only **selects IDs** that exist in the catalog digest it was given (categories, materials, finishes, printing methods, presets).
2. Every candidate goes through `ConfigurationEngine` + pricing via a tool. Invalid → the model receives **every** error (localized) and repairs. The loop is capped (see §8).
3. The UI shows a proposal only after the server has validated it again. The final `ConfigureProductCmd` is **built and validated server-side**, not trusted from the model's JSON.
4. Applying a proposal loads it into the normal configurator, which re-quotes it through its usual loaders. The add-to-basket path does not change at all.

This keeps the risk small. The worst case is a poor *suggestion*, never a wrong price or an unmanufacturable order.

---

## 5. Architecture

### 5.1 Module placement (target architecture, Phase 2+)

Follows [module-layout.md](../architecture/module-layout.md) and `.claude/skills/platform-and-adapters/SKILL.md`. Phase 1 builds none of the backend modules below. It touches only `ui/storefront`, `ui/configurator` and `apps/web/demo` (see §11.1).

| Module | Platforms | Contents |
|---|---|---|
| **`platform/llm`** *(new)* | JVM | Domain-agnostic Kyo wrapper over the official Anthropic Java SDK (`com.anthropic:anthropic-java`): `LlmClient` (`messages(request): LlmResponse < (Async & Abort[LlmError])`), `LlmRequest` / `LlmMessage` / `LlmTool` (JSON Schema) / `LlmToolUse` / `LlmUsage`, `LlmError(message, permanent)`, `LlmConfig` (model, effort, max tokens, API key with redacted `toString`). Only this module sees the SDK. Includes a `ScriptedLlmClient` for local development. |
| **`modules/assistant/01-c-core`** *(new context)* | JVM + JS | `Conversation` aggregate (turns, status, last proposal, token usage), `ShoppingAssistant` inbound port (`start`, `send`), `AssistantLoop` (tool loop, turn and tool-call caps, error → repair), the `ProductProposal` DTO (IDs from `modules/shared`: `CategoryId`, `MaterialId`, `FinishId`, …), outbound ports `LanguageModel`, `AssistantToolbox` and `private[assistant] ConversationRepository`. Depends on `modules/shared` only. |
| **`modules/assistant/02-o-claude`** *(new)* | JVM | `ClaudeLanguageModel`: implements `LanguageModel` over `platform.llm`. Holds the system prompt, tool definitions (schemas derived with `Json.JsonSchema`), cache breakpoints, and mapping of refusal / `max_tokens` / transport errors to domain errors. |
| **`modules/assistant/02-o-memory`** *(new)* | JVM + JS | In-memory `ConversationRepository` + `ScriptedLanguageModel` (deterministic, for tests and the GitHub Pages demo; see §6.3). |
| `modules/assistant/02-o-db` *(phase 2)* | JVM | `assistant` schema: `conversations`, `turns` (relational; proposal as a JSONB snapshot). Needed for staff review and insights. |
| `modules/storefront/01-c-api` | JVM + JS | `StorefrontFacade.startAssistantConversation(session, lang)` / `sendAssistantMessage(session, conversationId, text, currentDraft: Option[ConfigureProductCmd])` → `AssistantReply(text, quickReplies, proposal: Option[AssistantProposalView])`. `AssistantProposalView` carries the validated `ConfigureProductCmd`, speed and the `ProductBuilderQuoteResult`. |
| `modules/storefront/01-c-core` | JVM + JS | `StorefrontFacadeLive` implements **`AssistantToolbox`**, **bound to the shopper's session**, over the catalog / pricing / customer services it already orchestrates. Tool prices therefore include B2B agreements, the toolbox only exposes what that session may see, and there is no circular dependency. |
| `modules/storefront/01-i-http-api` + `02-i-http` | JVM + JS / JVM | `POST /api/v1/assistant/conversations`, `POST /api/v1/assistant/conversations/{id}/messages` (JSON in the MVP, SSE in phase 2). Rate limited per session. |
| `ui/http-client` | JVM + JS | `HttpStorefrontFacade` gains the two methods. |
| `ui/storefront` | JVM + JS | `AssistantController` (signals: transcript, pending message, status) + `AssistantPanel` view (launcher bubble, chat window, quick-reply chips, proposal card) + EN/CS keys in `StorefrontTranslations`. This could move to its own `ui/assistant` library later if the calculator widget embeds it. |
| `ui/configurator` | JVM + JS | `ConfiguratorController.applyProposal(cmd, speed)`: builds a `DraftConfig` the same way `loadCartLine` does (preset cleared, no artworks), and asks for confirmation via the kit's `ConfirmDialog` before replacing an edited draft. |
| `apps/runtime/wiring` | JVM + JS | `ContextAdapters` gains the assistant constructors (`MemoryAdapters`: scripted model; `PostgresAdapters`: Claude + DB). `AppAssembly` wires `ShoppingAssistant` into `StorefrontFacadeLive.make`. |
| `apps/server/prod` | JVM | `AssistantConfig` read in `ConfigReaders` (`ANTHROPIC_API_KEY`, `ASSISTANT_MODEL`, `ASSISTANT_EFFORT`, limits, daily budget), modeled as `AssistantMode.Disabled \| Claude(config)`, like `ProdMailMode`. |

`verifyDeps` consequences: `modules/assistant/01-c-core` is a normal context core. The BFF `01-c-api` / `01-c-core` already depend on context cores, so adding it there is allowed. `02-o-claude` is a normal adapter depending on `platform/llm`. No new cross-context adapter edge is needed.

### 5.2 Request flow (one shopper message)

1. The UI click handler **only sets a signal** (`pendingMessage`), as required by the project rule "event handlers never await network I/O". A `Loaders.latest` loader observes it and calls `sendAssistantMessage`.
2. `StorefrontFacadeLive` resolves the session, builds a session-bound `AssistantToolbox`, and calls `ShoppingAssistant.send`.
3. `AssistantLoop` appends the user turn plus a compact rendering of the **current draft and its validation state**, and calls `LanguageModel`.
4. If the model asks for a tool, the toolbox runs it, the result is appended, and the loop repeats (cap: ~6 tool calls per turn).
5. A `propose_configuration` call is validated again. Only a valid proposal becomes `AssistantReply.proposal`, together with the engine's quote.
6. The UI renders the reply. **Apply** → `applyProposal` → `AppRoute.Builder(Some(categoryId))`, and the configurator's own loaders re-quote as usual.

### 5.3 Tools (the model's whole interface to the shop)

All tools are read-only except the final proposal, which only produces a suggestion for the UI.

| Tool | Input | Output | Notes |
|---|---|---|---|
| `get_category_details` | `categoryId` | components, allowed materials (name, family, coating, properties, weight, description), printing methods, allowed finishes (type, side policy, parameter schema), presets, spec requirements | Only needed if the digest in the system prompt is kept short (see §5.4). |
| `compatible_finishes` | category, component, material, printing method, selected finishes | finish list + parameter limits | Wraps the existing facade methods. |
| `check_configuration` | `ProductProposal` | `valid` + quote + warnings **or** the list of localized errors | `configureAndQuote` with the session's currency, language and agreements. |
| `compare_quantities` | `ProductProposal`, quantities | price matrix (quantity × speed) | `quotePriceMatrix`. Phase 2. |
| `propose_configuration` | `ProductProposal`, short summary, quick replies | — (ends the turn) | Server re-validates, then the UI shows the proposal card. |
| `offer_email_order` | summary | — | Phase 2 handoff: opens the pre-filled e-mail order. |

`ProductProposal` is a **flat, assistant-specific DTO** (category, optional preset, per-component material / method / ink as `"4/4"` / finishes with side and parameters, width × height mm, quantity, fold / binding / orientation when the category requires them). A small ACL in the storefront BFF translates it into `ConfigureProductCmd`. A flat schema with `strict: true` is easier for the model than the full ADT wire encoding of `ProductDimensions` / `FinishParams`, and translation failures come back as ordinary tool errors that the model can repair.

### 5.4 Prompt & context

- **The catalog digest goes in the system prompt, with prompt caching.** The catalog is small (15 categories, a few dozen materials and finishes, about two dozen presets), so a compact digest (IDs, localized names, key attributes, allowed sets per category, presets) fits easily. Putting it in the cached prefix saves most of the "look up the catalog" tool round trips. Fewer round trips means lower latency and lower cost.
- **Cache key = `catalog.version` + `ruleset.version` + language.** The digest is rebuilt only when an admin changes the catalog (`CatalogServiceLive` already bumps `version` on every mutation). Volatile content (the current draft, the user message) always goes *after* the cache breakpoint.
- The system prompt contains: shop persona and scope; "only use IDs from the digest"; "never state a price that did not come from a tool"; "ask ≤ 2 questions per turn, offer choices"; "prefer the closest preset"; "reply in {language}"; and how to hand off.
- **No personal data in the prompt.** The toolbox applies agreement prices server-side. The model never sees the shopper's name, e-mail, company or addresses.

---

## 6. Runtimes

### 6.1 Production / staging (`apps/server/prod`)

Claude through `platform/llm`, with the API key from the environment (never in the browser). `AssistantMode.Disabled` when no key is configured, so the launcher is hidden. Requires the provider's data-processing terms to be in place (see §9).

### 6.2 Local development (`apps/server/dev`)

`MemoryMain` / `DevPostgresMain` use Claude when `ANTHROPIC_API_KEY` is set, and the scripted model otherwise.

### 6.3 GitHub Pages demo (`apps.web.demo`, in-memory, no server)

A static site cannot hold a secret API key, and calling the API directly from the browser would expose it. Options:

| Option | Verdict |
|---|---|
| **Scripted demo assistant**: follows a handful of guided flows (shiny / matte / eco business cards, flyers, stickers) with keyword matching and quick replies over `ShowcaseRuntime`, labelled "demo assistant". In Phase 1 this is `ScriptedAssistant` in `ui/storefront`. From Phase 2 it becomes `ScriptedLanguageModel`, running the same cross-compiled `AssistantLoop` as production. | **Decided** (§0). Shows the full UX and the configurator hand-off end to end, costs nothing, and is also the deterministic test double. |
| Point the demo at a hosted assistant endpoint with tight quotas | Possible later. It needs a public server, abuse protection and a spending cap. |
| Bring-your-own-key in the browser | No. The key would leak, and this is not a pattern for real users. |

The calculator widget (`apps.web.calculator` / `demo-calculator`) stays without the assistant at first.

---

## 7. Model, latency & cost

- **Model:** `claude-opus-5-5` (current default) with adaptive thinking and **`effort: "low"`** for this chat route. Chat-style routes usually hold quality at low effort, and its default is `medium`, so set it explicitly. Whether a cheaper tier (`claude-sonnet-5-5`, `claude-haiku-5-5`) holds quality is a later decision to make **with the eval set** (§10), not up front.
- **Use only tool calling** (`tool_choice: auto` + `strict: true` tools). Forced `tool_choice` is rejected by this model. Handle `stop_reason: "refusal"` with a polite fallback message, and enable the server-side `fallbacks` option.
- **Latency:** expect roughly 2–6 s per turn including one tool round trip. The MVP shows a typing indicator and returns JSON. Phase 2 streams over SSE (kyo-http supports `ContentType.Sse`; the browser client must read a `fetch` `ReadableStream`, because `EventSource` only supports `GET`) with status events ("checking prices…") and then text deltas.
- **Cost (order of magnitude, verify by measuring):** Opus 5.5 is $4 / $20 per million input / output tokens, and cache reads are $0.20 / M. A request with a ~12 k-token cached digest, ~3 k fresh input and ~600 output tokens costs about **$0.03**. A typical configuration conversation (~5 shopper turns, ~10 model requests) comes to roughly **$0.25–0.35 (≈ 6–8 Kč)**, small compared to a basket. The budget must still be enforced, because cost scales with abuse, not with sales.

---

## 8. Safety, abuse & limits

- **Small blast radius:** tools are read-only and session-scoped. Nothing can order, pay, or read another customer's data, and every proposal is re-validated server-side. Prompt injection can at most produce a bad suggestion.
- **Eligibility (decided, §0):** in production, only signed-in customers (`ShopperSession.isSignedIn`); the UI gate is `AssistantSetup.requiresSignIn` (off in the Phase 1 demo). From Phase 2, `StorefrontFacadeLive` rejects guest sessions with a `StorefrontError`, not just the UI. An `AssistantEligibility` setting (`AnyCustomer | BusinessOnly`, where `BusinessOnly` means `CustomerView.company` is defined) allows narrowing it to corporate accounts if spend requires.
- **Limits** (configurable in `AssistantConfig`): message length (~1 000 chars), ≤ 20 turns per conversation, ≤ 6 tool calls per turn, conversations per session per hour (via `RateLimiter`), and a **daily token / spending cap**. When the cap is reached, the assistant disables itself gracefully and shows the e-mail-order fallback.
- **Topic scope:** the system prompt keeps the assistant to the shop's products and printing questions, and it politely declines anything else.
- **Prices:** the proposal card and quick quotes are rendered from `ProductBuilderQuoteResult`. The model is told not to quote numbers itself. A cheap server-side check can strip currency amounts that do not match a tool result.

---

## 9. Privacy & compliance

- **Disclose that it is an AI.** Label the panel clearly ("AI assistant · answers can be imperfect, prices come from our price list"), in line with the EU AI Act transparency duty for systems that interact with people (Art. 50).
- **GDPR:** shoppers may type personal data into the chat. This requires a data-processing agreement with the LLM provider, a retention period for stored transcripts (e.g. 90 days, then anonymised aggregates), a privacy-policy entry, and no personal data added by the system (§5.4).
- **Storage (decided, §0): in memory only.** Phase 1 keeps the transcript in the page's UI state. Phase 2 keeps it server-side in memory per session with a TTL. Persisting it (`02-o-db`) is a separate later decision, driven by staff review and the insights feature.

---

## 10. Quality & testing

| Level | What | How |
|---|---|---|
| Unit (`modules/assistant/01-c-core`) | Loop caps, repair after an invalid proposal, refusal handling, turn bookkeeping | kyo-test with `ScriptedLanguageModel` replaying canned tool calls |
| Facade (`apps.runtime.showcase.jvm.test`) | `sendAssistantMessage` → validated proposal with an engine quote, B2B agreement price applied, invalid proposal never reaches the UI | full-graph `StorefrontFacadeSpec` over the scripted model |
| HTTP (`apps.server.*.test`) | Routes, rate limit, disabled mode | existing live HTTP E2E pattern |
| UI (`ui.storefront.test`, `ui.e2e.test`) | Panel, quick replies, **Apply → configurator draft equals the proposal**, confirm-before-replace, EN/CS key parity | `StorefrontUiSpec`, `TranslationBundlesSpec` |
| **Model eval (billed, not in CI)** | ~50–100 real-style requests in EN and CS ("lesklé vizitky", "cheap flyers for a party", "eco stickers", out-of-catalog requests) graded on: valid proposal reached, attributes match intent (e.g. *shiny* → gloss / UV / foil), ≤ 3 questions asked, correct language, handoff when needed | scripted harness against the real model, run before changing the prompt or model |

---

## 11. Phased plan

| Phase | Scope | Backend | Size |
|---|---|---|---|
| **1 · UI demo chat** | Chat panel on catalog, product & builder pages, scripted assistant in the browser, proposal card → **Apply to configurator**, optional sign-in gate, EN/CS. Only in the `apps.web.demo` bundle. | none | M |
| **2 · Backend & real model** | EN/CS catalog descriptions for materials & finishes (§1), `platform/llm`, `modules/assistant` (core, Claude, memory), facade + HTTP, server-side gating, rate limits, daily spend cap, `ScriptedAssistant` → `ScriptedLanguageModel`, the production storefront bundle gets the panel | yes | L |
| **3 · Polish** | SSE streaming with status events, budget / deadline (`compare_quantities`), e-mail handoff, artwork tips, eval harness | yes | M |
| **4 · Extend** | Signed-in order status & re-order tools, optional transcript persistence (`02-o-db`), staff transcript review & unmet-demand report, optional calculator embedding | yes | M |

### 11.1 Phase 1: UI demo chat (implemented 2026-12-16)

**Goal:** see and feel the conversation → configurator hand-off in the real storefront, with no backend, no model and no cost. Success means a demo shopper (guest or signed in) can type *"I want nice shiny business cards"* (or *"chci lesklé vizitky"*), answer two or three quick-reply questions, receive a priced proposal and apply it to the builder with one click.

**Scope boundaries**

- Only the demo bundle (`apps.web.demo`: GitHub Pages and `./scripts/dev.scala frontend`). The production storefront (`apps.web.storefront`) passes no assistant port, so no launcher appears there.
- No new `modules/*` or `platform/*` code, no HTTP endpoints, no LLM, and no limits or spend controls (nothing costs money yet).
- Even in the demo, validation and prices are real: the scripted assistant calls the in-memory `StorefrontFacade` (`configureAndQuote`), exactly as Phase 2 tools will.

**Work items**

| # | Item | Where | Notes |
|---|---|---|---|
| 1 ✅ | **Assistant port & models** | `ui/storefront/src/main/scala/mpbuilder/ui/storefront/assistant/` (new package) | `AssistantPort.send(transcript, text, currentDraft: Option[ConfigureProductCmd], lang): AssistantReply < Async` is stateless: the UI holds the conversation. Models: `AssistantMessage` (role, text, quick replies, optional proposal), `QuickReply(label, value)`, `AssistantProposal(cmd, speed, quote: ProductBuilderQuoteResult)`. The shape mirrors the planned `StorefrontFacade.sendAssistantMessage`, so Phase 2 is a mechanical swap (breaking changes are fine). |
| 2 ✅ | **`ScriptedAssistant`** | same package, shared sources (JVM + JS, no DOM) | A slot-filling state machine over the transcript:<br>• **Intent:** EN/CS keywords select a category: business cards / *vizitky*, flyers / *letáky*, stickers / *samolepky*.<br>• **Slots:** quantity (`250`, `250 ks`, quick replies), sides (one / both), finish preference. *shiny / lesklé* → gloss lamination, UV or foil; *matte / matné* → matte lamination or soft-touch; *eco* → kraft or recyclable stock.<br>• **Choosing options:** starts from the closest `CategoryPreset` and picks materials and finishes **by catalog attributes** (`surfaceCoating`, `properties`, `finishType`) rather than hard-coded IDs, so it follows admin catalog edits.<br>• **Validation:** validates and prices through `StorefrontFacade.configureAndQuote` with the shopper's session. If the result is invalid, it falls back to the preset.<br>• **Edits** on the builder page, applied to the current draft: change the quantity, add or remove rounded corners or lamination.<br>• **Anything else** gets a friendly "the demo can help with…" reply with category quick replies. |
| 3 ✅ | **`AssistantController`** | `ui/storefront` | Signals: `open`, `transcript`, `pendingMessage`, `status` (`Idle \| Thinking \| Failed`). Send and quick-reply handlers **only set signals**. A `Loaders.latest` loader under the page `Scope` calls the port, as the event-handler rule in AGENTS.md requires. A short artificial "typing" delay makes the demo feel like a chat. The transcript is cleared on sign-out (in memory only, §0). |
| 4 ✅ | **`AssistantPanel` view** | `ui/storefront` (styles in `StorefrontTheme`) | Floating launcher bubble, rendered only for `AppRoute.Catalog`, `AppRoute.ProductDetail` and `AppRoute.Builder`. It opens a chat window anchored above it (a full-screen sheet on phones), which contains the transcript, quick-reply chips, the input and the proposal card. A permanent label reads "AI assistant · demo". **Guests** see a sign-in prompt that opens the existing `AuthModal`, and nothing is sent. Remember to set `flex-direction: row` on chip and row layouts (the kit's base CSS makes divs flex columns). |
| 5 ✅ | **Proposal card → configurator** | `ui/storefront` + `ui/configurator` | The card shows the summary and the engine's price and delivery. **Apply to configurator** calls the new `ConfiguratorController.applyProposal(cmd, speed)`, which builds a `DraftConfig` the same way `loadCartLine` does (no preset, no artworks). It asks for confirmation with the kit's `ConfirmDialog` when the current draft has been edited, then navigates to `AppRoute.Builder(Some(categoryId))`. The shopper then uses the normal **Add to basket** button. |
| 6 ✅ | **Draft context** | `ui/storefront` | On the builder page, every message sends the current draft (`buildConfigureCmd`), so "make it 500 pieces" or "add rounded corners" changes what is on screen. |
| 7 ✅ | **i18n** | `StorefrontTranslations` (EN + CS) | All panel labels **and** the scripted replies go in the Fluent bundle (`assistant-*` keys), so `ui.e2e`'s `TranslationBundlesSpec` checks EN/CS parity. Catalog names come from `LocalizedString`. |
| 8 ✅ | **Wiring** | `StorefrontPorts` + `apps/web/demo/.../Main.scala` | `StorefrontPorts.assistant: Option[AssistantSetup] = None`. The demo entrypoint passes `Some(AssistantSetup(ScriptedAssistant(rt.storefront)))`. `apps/web/storefront` is unchanged. |
| 9 ✅ | **Tests** | `ui.storefront.test` | A `ScriptedAssistantSpec` covering:<br>• *"I want nice shiny business cards"* and *"chci lesklé vizitky"* each reach a valid proposal with a glossy option.<br>• Quantity parsing.<br>• An invalid combination falls back to the preset.<br>• Unknown input gets the fallback reply.<br>`StorefrontUiSpec` additions covering:<br>• The launcher appears only on catalog, product and builder pages.<br>• Guests chat by default; with `requiresSignIn` they get the sign-in gate.<br>• Apply produces a draft equal to the proposal.<br>• Confirm-before-replace works.<br>• The transcript clears on sign-out. |
| 10 ✅ | **Docs** | this file, `docs/features/README.md`, changelog | Mark Phase 1 as implemented and record what the demo can and cannot do. |

**What changed against this plan while implementing it** (all inside Phase 1's scope; Phase 2 should start from this shape):

- **Port signature (item 1).** `AssistantPort.send(request: AssistantRequest): AssistantReply < Async`, where `AssistantRequest(session, transcript, text, currentDraft: Option[AssistantDraft], currency, lang)`. The session and currency were missing from the plan's signature, but the proposal has to be priced *in the shopper's session and currency* (B2B agreements apply), exactly like Phase 2's `sendAssistantMessage`. `AssistantDraft(cmd, speed)` carries the production speed with the configuration, so an edit keeps it.
- **Message text (items 1 and 7).** `AssistantMessage.text` is an `AssistantText`: `Localized(key, args)` (a storefront Fluent key whose arguments are `LocalizedString`s), `Catalog(name)` (a catalog entry's `LocalizedString`) or `Literal(text)` (what the shopper typed, and from Phase 2 what the model wrote). The transcript therefore switches language together with the UI, and the scripted assistant needs no i18n runtime. A `QuickReply` holds only its `label: AssistantText`; clicking it sends the label in the current language, as the shopper would have typed it. The scripted parser recognises every chip label in EN and CS, and from Phase 2 the model receives the same natural text.
- **Typing delay (item 3).** The artificial delay lives in `ScriptedAssistant(facade, typingDelay = 700.millis)`, not in the controller, because only the demo needs it (zero in tests). The controller's signals are `open`, `transcript`, `status` (`Idle | Thinking | Failed`, with *Try again*), `input` and a private `outgoing` request that a `Loaders.latest` load answers. Sign-out (`StorefrontState.signOut`) calls `clear`, which also interrupts a reply still on its way.
- **"Edited" draft (item 5).** `ConfiguratorController.hasUserEdits` compares the draft with a *baseline*: the draft as last loaded by a category, preset, cart line or `applyProposal`. Catalog updates and pruned finishes rebase it. The draft also counts as edited when it has an artwork, a production note or a cart line being edited. `loadCartLine` and `applyProposal` share `ConfiguratorController.draftFromCmd`.
- **Proposal card (§3, item 5).** Instead of a *Change something* button, the card is followed by quick replies for the edits the demo supports (*Make it 2× pcs*, *Add / Without rounded corners*, *Something else*). *Apply to configurator* closes the chat window and shows a toast, so the shopper sees the filled-in builder (on phones the window is a full-screen sheet).
- **Product page and guests (§0 changed after review).** The launcher also shows on the product detail page, where shoppers often want help. Sign-in is no longer required by default: `StorefrontPorts.assistant` takes an `AssistantSetup(port, requiresSignIn = false)`, and the demo leaves it off, so guests chat and get guest prices. `requiresSignIn = true` restores the sign-in gate (still implemented and tested) for when a real model's spend must be limited. Sign-out still clears the conversation.
- **Chat window, not a drawer (item 4).** The plan said "drawer"; the chat is instead the usual support-chat bubble: a 380 × 600 px window (at most 78 % of the viewport height) floating above the launcher in the bottom-right corner, with no backdrop, so the page behind stays usable. While it is open the launcher turns into a round close button. On tablets both sit above the configurator's price dock; on phones (≤ 640 px) the window becomes a full-screen sheet.
- **Choosing options (item 2).** Categories are found by their EN/CS catalog *name* and materials by `surfaceCoating` / `properties`. Gloss and matte lamination share `FinishType.Lamination`, though, so they are told apart by the finish's English name (*gloss* / *matt*). This is a demo heuristic; Phase 2's catalog descriptions (§1) remove the need. *Eco* asks no finish question (no plastic lamination), and a self-adhesive stock or a single-sided printing method skips the sides question. The closest preset is scored by stock style, sides and existing finishes. The proposal keeps the preset's structural finishes (rounded corners, kiss-cut) and replaces its surface and decorative ones with the chosen look.
- **Input (item 4).** The message field is a `form` submitted by Enter (no per-keystroke `onKeyDown`), bound to the controller's `input` `Ref` (`bindValue`); the send button follows `status` reactively.
- **This branch (cats-effect + Laminar).** The same Phase 1 as on `develop` (Kyo UI), over Laminar: state is the kit's `Ref`s (an Airstream `Var` with an `IO` API) instead of `SignalRef`s, the port is `AssistantPort.send(request): IO[AssistantReply]`, the scripted assistant turns an engine failure or defect into an `Either` instead of a Kyo `Result`, and the view uses the kit's Laminar DSL (`signal.render`, `onClick.run`). The tests are munit `CESpec`s on Scala.js + jsdom (`./mill ui.storefront.test`, needs Node.js and `npm ci`) instead of JVM `kyo-test`. Behaviour, Fluent keys, CSS classes and test cases are the same on all three branches.
- **Production bundle.** `apps.web.storefront` passes no port, so `ScriptedAssistant` is dead-code eliminated from its bundle (0 references in `main.js`). The generic `AssistantPanel` / `AssistantController` code stays linked for Phase 2.
- **Tests (item 9).** `ui.configurator` has no test module, so `applyProposal` / `hasUserEdits` are covered by `StorefrontUiSpec` (apply, confirm-before-replace, "make it 500" from the draft on screen).

**What the Phase 1 demo can and cannot do**

- *Can:* business cards, flyers and stickers in EN and CS. It handles shiny (gloss lamination, spot UV, gold foil), matte (matte lamination, soft-touch) and eco (natural recyclable stock) looks, quantities ("250", "1 000 ks", "make it 500"), one or both sides, and rounded corners on or off. It edits the configuration on the builder page (or the last proposal on the catalog page) and falls back to the closest preset when the engine rejects a combination, quoting the rule's reason. Every price comes from `configureAndQuote` in the signed-in customer's session (B2B prices apply).
- *Cannot:* other products, sizes, paper weights, printing methods, delivery dates, budgets, comparisons, artwork questions, or anything outside printing (it answers with the "the demo can help with…" reply). It has no memory beyond the page (lost on reload or sign-out) and no real language understanding: it is keyword matching over EN/CS stems.

**Demo script (acceptance)**

1. Open the demo and go to the catalog. The assistant launcher is visible (also on a product page and the builder). It is not visible on cart, checkout or account pages.
2. As a guest, open the launcher: the chat works without signing in (guest prices). Optionally sign in with a demo customer to get their B2B prices.
3. Type *"I want nice shiny business cards"*. Two questions follow with quick replies (quantity, sides), then a finish choice (gloss lamination / spot UV / gold foil / simple).
4. A proposal card shows a price computed by the in-memory pricing engine.
5. Click **Apply to configurator**. The builder opens with the exact category, stock, ink, finishes and quantity.
6. On the builder, type *"make it 500"*. A new proposal appears with the updated price. Apply it, then add it to the basket with the configurator's own button.
7. Switch the language to Czech and repeat with *"chci lesklé vizitky"*.

### 11.2 Phase 2: what changes

- The `AssistantPort` in `ui/storefront` (`AssistantRequest` → `AssistantReply`, see the notes in §11.1) is replaced by `StorefrontFacade.startAssistantConversation` / `sendAssistantMessage` (§5.1). The demo keeps working because the scripted logic moves into `modules/assistant/02-o-memory` as `ScriptedLanguageModel`, which `MemoryAdapters` selects.
- The server enforces eligibility (signed-in only, optionally `BusinessOnly`) and adds limits, rate limiting and a daily spend cap (§8). Conversations are kept in memory per session with a TTL.
- `apps.web.storefront` gets the panel through `HttpStorefrontFacade`, hidden when the server reports `AssistantMode.Disabled`.

---

## 12. Open questions

Resolved on 2026-12-15 (see §0): demo approach, placement, retention, eligibility, and add-to-basket.

Still open, to settle before Phase 2:

1. **Eligibility scope:** all registered customers, or corporate (company) accounts only? Phase 1 gates on sign-in. Phase 2 makes it configurable (`AnyCustomer | BusinessOnly`).
2. **Cost ceiling:** what daily or monthly spend should switch the assistant off automatically?
3. **Model tier:** start on `claude-opus-5-5` at low effort, and revisit cheaper tiers once the eval set exists (§7, §10)?
