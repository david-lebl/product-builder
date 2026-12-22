import {
  CatalogError,
  type CategoryPreset,
  InkConfiguration,
  type ProductCatalog,
  type ProductCategory,
  RuleId,
} from '@mpb/catalog-core'
import { type AsyncResult, absurd, err, LocalizedString, Quantity } from '@mpb/shared'
import { type ProductBuilderQuoteResult, StorefrontError, type StorefrontFacade } from '@mpb/storefront-api'
import { ConfiguratorController } from '@mpb/ui-configurator'
import { sleep } from '@mpb/ui-kit'
import {
  AssistantConfigurationId,
  buildFromPreset,
  closestPreset,
  cornersFinish,
  findCategory,
  presetSides,
  resolveFinish,
  selectionFor,
  singleSidedOnly,
  withoutLook,
} from './catalog-matching.ts'
import {
  type AssistantDraft,
  AssistantMessage,
  type AssistantPort,
  type AssistantProposal,
  type AssistantReply,
  type AssistantRequest,
  AssistantText,
} from './models.ts'
import { demoProducts, type FinishChoice, type Look, Parsed, type Sides } from './parsed-message.ts'

const localized = (key: string, args: Readonly<Record<string, string>> = {}): AssistantText =>
  AssistantText.Localized(key, Object.fromEntries(Object.entries(args).map(([k, v]) => [k, LocalizedString.make(v)])))

const chipKeys: Record<FinishChoice, string> = {
  GlossLamination: 'assistant-chip-gloss-lamination',
  MatteLamination: 'assistant-chip-matte-lamination',
  SpotUv: 'assistant-chip-spot-uv',
  GoldFoil: 'assistant-chip-gold-foil',
  SoftTouch: 'assistant-chip-soft-touch',
  NoFinish: 'assistant-chip-no-finish',
}

function finishOptions(style: Look | undefined): FinishChoice[] {
  switch (style) {
    case 'Shiny':
      return ['GlossLamination', 'SpotUv', 'GoldFoil', 'NoFinish']
    case 'Matte':
      return ['MatteLamination', 'SoftTouch', 'NoFinish']
    default:
      return ['GlossLamination', 'MatteLamination', 'GoldFoil', 'NoFinish']
  }
}

function finishQuestion(style: Look | undefined): string {
  if (style === 'Shiny') return 'assistant-ask-finish-shiny'
  return style === 'Matte' ? 'assistant-ask-finish-matte' : 'assistant-ask-finish'
}

/** The finish a style alone asks for when it edits a configuration ("make it matte"). */
function finishOfStyle(style: Look | undefined): FinishChoice | undefined {
  switch (style) {
    case 'Shiny':
      return 'GlossLamination'
    case 'Matte':
      return 'MatteLamination'
    case 'Eco':
    case undefined:
      return undefined
    default:
      return absurd(style)
  }
}

function firstReason(e: StorefrontError): LocalizedString {
  if (e._tag !== 'CatalogFailure') return LocalizedString.make(StorefrontError.message(e))
  const first = e.error._tag === 'ConfigurationValidationFailed' ? e.error.errors[0]! : e.error
  return first._tag === 'RuleViolation' ? first.reason : LocalizedString.make(CatalogError.message(first))
}

/** The shopper's messages of the request still being filled in: those after the last proposal or "start over". */
function openRequest(transcript: readonly AssistantMessage[]): Parsed[] {
  const open: Parsed[] = []
  for (const m of transcript.toReversed()) {
    if (m.proposal) break
    if (m.role !== 'Shopper' || m.text._tag !== 'Literal') continue
    const parsed = Parsed.of(m.text.text)
    if (parsed.reset) break
    open.unshift(parsed)
  }
  return open
}

const fallback = (catalog: ProductCatalog, key: string): AssistantMessage =>
  AssistantMessage.assistant(
    localized(key),
    demoProducts.flatMap(p => findCategory(catalog, p.product) ?? []).map(c => AssistantText.Catalog(c.name)),
  )

function proposalMessage(
  catalog: ProductCatalog,
  cat: ProductCategory,
  text: AssistantText,
  draft: AssistantDraft,
  quote: ProductBuilderQuoteResult,
): AssistantMessage {
  const main = draft.cmd.components[0]!
  const corners = cornersFinish(catalog, cat, main.key)
  const hasRound = corners !== undefined && main.finishes.some(f => f.finishId === corners.id)
  const proposal: AssistantProposal = { ...draft, quote }
  return AssistantMessage.assistant(
    text,
    [
      localized('assistant-chip-make-quantity', { count: String(draft.cmd.specs.quantity * 2) }),
      ...(corners ? [localized(hasRound ? 'assistant-chip-corners-off' : 'assistant-chip-corners-on')] : []),
      localized('assistant-chip-something-else'),
    ],
    proposal,
  )
}

/** The Phase 1 demo assistant: a keyword and slot-filling state machine over the transcript, running in the browser
 * against the (in-memory) storefront facade. It understands a handful of guided flows (business cards, flyers and
 * stickers that are shiny, matte or eco) in English and Czech, and small edits of the configuration on screen ("make it
 * 500", "add rounded corners").
 *
 * It never makes up a price: every proposal is built from the closest catalog preset, with materials and finishes
 * picked by catalog attributes, then validated and priced by `StorefrontFacade.configureAndQuote` in the shopper's
 * session. A combination the engine rejects falls back to the preset.
 */
export class ScriptedAssistant implements AssistantPort {
  static readonly TypingDelay = 700

  readonly #facade: StorefrontFacade
  readonly #typingDelay: number

  /** `typingDelay`: an artificial pause (ms) before each reply, so the demo reads like a chat (zero in tests). */
  constructor(facade: StorefrontFacade, typingDelay: number = ScriptedAssistant.TypingDelay) {
    this.#facade = facade
    this.#typingDelay = typingDelay
  }

  async send(request: AssistantRequest): Promise<AssistantReply> {
    if (this.#typingDelay > 0) await sleep(this.#typingDelay)
    return { message: await this.#respond(request, await this.#facade.getCatalog()) }
  }

  async #respond(req: AssistantRequest, catalog: ProductCatalog): Promise<AssistantMessage> {
    const now = Parsed.of(req.text)
    if (now.reset) return fallback(catalog, 'assistant-start-over')
    const merged = [...openRequest(req.transcript), now].reduce(Parsed.andThen)
    const cat = merged.product && findCategory(catalog, merged.product)
    if (cat) return this.#fillSlots(req, catalog, cat, merged)
    const base = req.currentDraft ?? req.transcript.findLast(m => m.proposal)?.proposal
    if (base && merged.product === undefined && Parsed.isEdit(now)) return this.#edit(req, catalog, base, now)
    return fallback(catalog, 'assistant-fallback')
  }

  /** Slot filling: product → quantity & sides → finish → proposal. */
  async #fillSlots(
    req: AssistantRequest,
    catalog: ProductCatalog,
    cat: ProductCategory,
    slots: Parsed,
  ): Promise<AssistantMessage> {
    const presets = cat.presets.filter(p => ConfiguratorController.isPresetAvailable(p, catalog))
    if (presets.length === 0) return fallback(catalog, 'assistant-fallback')

    const preset = closestPreset(catalog, presets, slots)
    const { quantity } = slots
    const sides = singleSidedOnly(catalog, preset) ? 'One' : slots.sides
    const product = { product: cat.name }
    // Quantities offered as quick replies, around the preset's default.
    const amounts = preset.defaultSpecs.quantity <= 250 ? [100, 250, 500, 1000] : [250, 500, 1000, 2500]
    const quantityChips = amounts.map(q => localized('assistant-chip-quantity', { count: String(q) }))
    const sideChips = [localized('assistant-chip-front-only'), localized('assistant-chip-both-sides')]
    if (quantity === undefined)
      return sides === undefined
        ? AssistantMessage.assistant(AssistantText.Localized('assistant-ask-quantity-sides', product), [
            ...quantityChips,
            ...sideChips,
          ])
        : AssistantMessage.assistant(AssistantText.Localized('assistant-ask-quantity', product), quantityChips)
    if (sides === undefined) return AssistantMessage.assistant(localized('assistant-ask-sides'), sideChips)

    const options = finishOptions(slots.style).filter(
      c => c === 'NoFinish' || resolveFinish(catalog, cat, c) !== undefined,
    )
    const finish = slots.finish ?? (slots.style === 'Eco' || options.length <= 1 ? 'NoFinish' : undefined)
    if (finish === undefined)
      return AssistantMessage.assistant(
        localized(finishQuestion(slots.style)),
        options.map(c => localized(chipKeys[c])),
      )
    return this.#propose(req, catalog, cat, { preset, style: slots.style, quantity, sides, choice: finish })
  }

  /** Builds the configuration, validates and prices it; falls back to the preset (at the asked quantity) when the
   * engine rejects it.
   */
  async #propose(
    req: AssistantRequest,
    catalog: ProductCatalog,
    cat: ProductCategory,
    wanted: { preset: CategoryPreset; style: Look | undefined; quantity: number; sides: Sides; choice: FinishChoice },
  ): Promise<AssistantMessage> {
    const { preset, style, quantity, sides, choice } = wanted
    const finish = resolveFinish(catalog, cat, choice)
    const draft = buildFromPreset(catalog, cat, preset, {
      style,
      quantity,
      sides,
      look: finish ? { choice, finish } : 'None',
    })
    const quoted = await this.#quote(req, draft)
    if (quoted.ok) {
      const key = choice !== 'NoFinish' && !finish ? 'assistant-proposal-finish-unavailable' : 'assistant-proposal'
      return proposalMessage(catalog, cat, AssistantText.Localized(key, { product: cat.name }), draft, quoted.value)
    }
    const plain = buildFromPreset(catalog, cat, preset, { quantity, sides: presetSides(preset) })
    const requoted = await this.#quote(req, plain)
    if (!requoted.ok)
      return AssistantMessage.assistant(
        AssistantText.Localized('assistant-cannot-price', { reason: firstReason(requoted.error) }),
      )
    const text = AssistantText.Localized('assistant-proposal-fallback', {
      product: cat.name,
      reason: firstReason(quoted.error),
    })
    return proposalMessage(catalog, cat, text, plain, requoted.value)
  }

  /** Edits the configuration on screen (or the last proposal). */
  async #edit(
    req: AssistantRequest,
    catalog: ProductCatalog,
    base: AssistantDraft,
    change: Parsed,
  ): Promise<AssistantMessage> {
    const cat = catalog.categories[base.cmd.categoryId]
    if (!cat?.enabled) return fallback(catalog, 'assistant-fallback')

    const [main, ...others] = base.cmd.components as [
      (typeof base.cmd.components)[number],
      ...typeof base.cmd.components,
    ]
    const twoSided = main.inkConfiguration !== undefined && InkConfiguration.isDoubleSided(main.inkConfiguration)
    let finishes = main.finishes
    const choice = change.finish ?? finishOfStyle(change.style)
    if (choice !== undefined) {
      finishes = withoutLook(catalog, finishes)
      if (choice !== 'NoFinish') {
        const finish = resolveFinish(catalog, cat, choice)
        if (!finish)
          return AssistantMessage.assistant(
            AssistantText.Localized('assistant-edit-unavailable', { product: cat.name }),
          )
        finishes = [...finishes, selectionFor(finish, choice, twoSided)]
      }
    }
    const corners = cornersFinish(catalog, cat, main.key)
    if (change.corners && corners && !finishes.some(f => f.finishId === corners.id))
      finishes = [...finishes, selectionFor(corners, 'NoFinish', twoSided)]
    if (change.corners === false)
      finishes = finishes.filter(s => catalog.finishes[s.finishId]?.finishType !== 'RoundCorners')

    const quantity = change.quantity === undefined ? base.cmd.specs.quantity : Quantity.unsafe(change.quantity)
    const draft: AssistantDraft = {
      cmd: {
        ...base.cmd,
        configurationId: AssistantConfigurationId,
        components: [{ ...main, finishes }, ...others],
        specs: { ...base.cmd.specs, quantity },
      },
      speed: base.speed,
    }
    const quoted = await this.#quote(req, draft)
    return quoted.ok
      ? proposalMessage(catalog, cat, localized('assistant-edit-done'), draft, quoted.value)
      : AssistantMessage.assistant(
          AssistantText.Localized('assistant-edit-invalid', { reason: firstReason(quoted.error) }),
        )
  }

  /** A crash of the engine reads like a rejected configuration: the chat answers with its reason. */
  async #quote(req: AssistantRequest, draft: AssistantDraft): AsyncResult<ProductBuilderQuoteResult, StorefrontError> {
    try {
      return await this.#facade.configureAndQuote(
        draft.cmd,
        req.currency,
        draft.speed,
        req.session,
        undefined,
        req.lang,
      )
    } catch (e) {
      const reason = LocalizedString.make((e instanceof Error && e.message) || 'Error')
      return err({
        _tag: 'CatalogFailure',
        error: { _tag: 'RuleViolation', ruleId: RuleId.unsafe('assistant'), reason },
      })
    }
  }
}
