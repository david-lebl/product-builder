import type { ConfigureProductCmd } from '@mpb/catalog-core'
import type { SessionToken } from '@mpb/identity-core'
import type { Currency, Language, LocalizedString, ManufacturingSpeed } from '@mpb/shared'
import type { ProductBuilderQuoteResult } from '@mpb/storefront-api'

/** Text in the assistant chat, rendered in the UI's current language. A scripted reply is a Fluent key of the
 * storefront bundle whose arguments are catalog names or numbers; a catalog entry's name is shown as the catalog spells
 * it; what the shopper typed (and, from Phase 2, what the model wrote) is literal.
 */
export type AssistantText =
  | { _tag: 'Localized'; key: string; args: Readonly<Record<string, LocalizedString>> }
  | { _tag: 'Catalog'; name: LocalizedString }
  | { _tag: 'Literal'; text: string }
export const AssistantText = {
  Localized: (key: string, args: Readonly<Record<string, LocalizedString>> = {}): AssistantText => ({
    _tag: 'Localized',
    key,
    args,
  }),
  Catalog: (name: LocalizedString): AssistantText => ({ _tag: 'Catalog', name }),
  Literal: (text: string): AssistantText => ({ _tag: 'Literal', text }),
}

export type AssistantRole = 'Shopper' | 'Assistant'

/** A quick-reply chip. Clicking it sends its label, as the shopper would have typed it. */
export type QuickReply = { label: AssistantText }

/** A configuration the assistant validated and priced through the storefront facade. `quote` is the engine's result,
 * never a number the assistant made up; the card renders from it.
 */
export type AssistantProposal = {
  cmd: ConfigureProductCmd
  speed: ManufacturingSpeed
  quote: ProductBuilderQuoteResult
}

/** One chat message. Only the UI holds the conversation (in memory); the port is stateless. */
export type AssistantMessage = {
  role: AssistantRole
  text: AssistantText
  quickReplies: readonly QuickReply[]
  proposal?: AssistantProposal | undefined
}
export const AssistantMessage = {
  shopper: (text: string): AssistantMessage => ({
    role: 'Shopper',
    text: AssistantText.Literal(text),
    quickReplies: [],
  }),
  assistant: (
    text: AssistantText,
    chips: readonly AssistantText[] = [],
    proposal?: AssistantProposal,
  ): AssistantMessage => ({
    role: 'Assistant',
    text,
    quickReplies: chips.map(label => ({ label })),
    proposal,
  }),
}

/** The configurator's current configuration, sent with every message on the builder page so the assistant can edit it
 * ("make it 500").
 */
export type AssistantDraft = { cmd: ConfigureProductCmd; speed: ManufacturingSpeed }

/** One shopper message and its context. */
export type AssistantRequest = {
  /** The shopper's session: proposals are validated and priced in it (B2B agreements apply). */
  session: SessionToken
  /** The conversation before `text`. */
  transcript: readonly AssistantMessage[]
  text: string
  currentDraft?: AssistantDraft | undefined
  currency: Currency
  lang: Language
}

/** The assistant's answer to one shopper message. */
export type AssistantReply = { message: AssistantMessage }

/** What the storefront chat talks to. Stateless: the UI holds the transcript. Phase 1 has only the in-browser
 * `ScriptedAssistant`; Phase 2 replaces this port with `StorefrontFacade.sendAssistantMessage` (see
 * `docs/features/storefront-ai-assistant.md` §11.2). A rejected promise shows the chat's "try again".
 */
export type AssistantPort = { send(request: AssistantRequest): Promise<AssistantReply> }

/** An assistant for the storefront page: who answers, and whether only signed-in customers may chat. */
export type AssistantSetup = {
  port: AssistantPort
  /** `true` shows guests a sign-in prompt instead of the chat (to limit model spend once a real model answers); the
   * static demo leaves it out, so anyone can try the scripted assistant.
   */
  requiresSignIn?: boolean
}
