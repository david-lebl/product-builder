import { FinishType, InkConfiguration } from '@mpb/catalog-core'
import type { SessionToken } from '@mpb/identity-core'
import { type Language, LocalizedString, Money, Result } from '@mpb/shared'
import { createShowcaseRuntime } from '@mpb/showcase'
import { ShopperSession } from '@mpb/storefront-api'
import { describe, expect, it } from 'vitest'
import {
  type AssistantDraft,
  AssistantMessage,
  type AssistantProposal,
  fold,
  quantityIn,
  ScriptedAssistant,
  storefrontI18n,
  textNow,
} from '../../src/index.ts'
import { demoPassword, expectTranslated, janEmail } from '../support.ts'

type Transcript = readonly AssistantMessage[]

/** The scripted assistant (no typing delay) in a signed-in demo customer's session, speaking `lang`. */
async function withChat(lang: Language) {
  const { storefront: facade } = await createShowcaseRuntime()
  const guest = ShopperSession.token(await facade.startSession())
  const { session } = Result.orThrow(await facade.loginWithPassword(guest, janEmail, demoPassword))
  const token: SessionToken = ShopperSession.token(session)
  const assistant = new ScriptedAssistant(facade, 0)
  const i18n = storefrontI18n(lang)

  /** Sends `texts` one after another, as the chat would, and returns the whole transcript. */
  const converse = async (
    texts: string[],
    context: { start?: Transcript; draft?: AssistantDraft; lang?: Language } = {},
  ): Promise<Transcript> => {
    let transcript = context.start ?? []
    for (const text of texts) {
      const { message } = await assistant.send({
        session: token,
        transcript,
        text,
        currentDraft: context.draft,
        currency: 'CZK',
        lang: context.lang ?? lang,
      })
      transcript = [...transcript, AssistantMessage.shopper(text), message]
    }
    return transcript
  }

  /** What clicking the last reply's chip `key` sends (its label in the UI language). */
  const chip = (transcript: Transcript, key: string): string => {
    const reply = last(transcript).quickReplies.find(({ label }) => label._tag === 'Localized' && label.key === key)
    if (!reply) throw new Error(`no chip ${key}`)
    return textNow(i18n, reply.label, lang)
  }

  /** The engine's own price of the proposed configuration. */
  const repriced = async (p: AssistantProposal) =>
    Result.orThrow(await facade.configureAndQuote(p.cmd, 'CZK', p.speed, token)).pricing.effectiveQuote.grossTotal

  return { facade, i18n, converse, chip, repriced }
}

const last = (t: Transcript): AssistantMessage => t.at(-1)!
const keyOf = ({ text }: AssistantMessage): string => (text._tag === 'Localized' ? text.key : JSON.stringify(text))
function proposalOf(m: AssistantMessage): AssistantProposal {
  if (!m.proposal) throw new Error(`expected a proposal, got ${keyOf(m)}`)
  return m.proposal
}
const mainPart = (p: AssistantProposal) => p.quote.configuration.product.components[0]!
const finishTypes = (p: AssistantProposal) => mainPart(p).finishes.map(f => f.finish.finishType)
const categoryName = (p: AssistantProposal) => LocalizedString.text(p.quote.configuration.product.categoryName, 'En')
const gross = (p: AssistantProposal) => p.quote.pricing.effectiveQuote.grossTotal

describe('ScriptedAssistant', () => {
  it('EN: shiny business cards ask quantity & sides, then a shiny finish, then propose a priced gold-foil card', async () => {
    const { converse, chip, repriced } = await withChat('En')
    const t1 = await converse(['I want nice shiny business cards'])
    expect(keyOf(last(t1))).toBe('assistant-ask-quantity-sides')
    expect(last(t1).quickReplies, 'four quantities and two side choices').toHaveLength(6)

    const t2 = await converse(['250, both sides'], { start: t1 })
    expect(keyOf(last(t2))).toBe('assistant-ask-finish-shiny')
    expect(last(t2).quickReplies.map(({ label }) => label._tag === 'Localized' && label.key)).toEqual([
      'assistant-chip-gloss-lamination',
      'assistant-chip-spot-uv',
      'assistant-chip-gold-foil',
      'assistant-chip-no-finish',
    ])
    const foil = chip(t2, 'assistant-chip-gold-foil')
    expect(foil).toBe('Gold foil')

    const t3 = await converse([foil], { start: t2 })
    expect(keyOf(last(t3))).toBe('assistant-proposal')
    const p = proposalOf(last(t3))
    expect(categoryName(p)).toBe('Business Cards')
    expect(p.cmd.specs.quantity).toBe(250)
    expect(mainPart(p).material.surfaceCoating).toBe('CoatedGloss')
    const component = p.cmd.components[0]!
    expect(InkConfiguration.isDoubleSided(component.inkConfiguration!)).toBe(true)
    expect(component.finishes.map(f => f.params)).toContainEqual({ _tag: 'FoilStamping', color: 'Gold' })
    expect(Money.isPositive(gross(p))).toBe(true)
    expect((await repriced(p)).eq(gross(p))).toBe(true)
  })

  it('CS: "chci lesklé vizitky" fills the slots from Czech answers and chips into a gloss-laminated card', async () => {
    const { converse, chip, i18n } = await withChat('Cs')
    const t1 = await converse(['chci lesklé vizitky'])
    const quantity = chip(t1, 'assistant-chip-quantity')
    expect(quantity).toBe('100 ks')
    const t2 = await converse([quantity], { start: t1 })
    expect(keyOf(last(t2))).toBe('assistant-ask-sides')
    const sides = chip(t2, 'assistant-chip-both-sides')
    expect(sides).toBe('Oboustranně')
    const t3 = await converse([sides], { start: t2 })
    expect(keyOf(last(t3))).toBe('assistant-ask-finish-shiny')
    const gloss = chip(t3, 'assistant-chip-gloss-lamination')
    expect(gloss).toMatch(/^Lesklá laminace/)
    const t4 = await converse([gloss], { start: t3 })
    const p = proposalOf(last(t4))
    expect(p.cmd.specs.quantity).toBe(100)
    const lamination = mainPart(p).finishes.find(f => f.finish.finishType === 'Lamination')!
    expect(LocalizedString.text(lamination.finish.name, 'En')).toContain('Gloss')
    expect(lamination.appliedSide).toBe('Both')
    const reply = textNow(i18n, last(t4).text, 'Cs')
    expect(reply).toContain('Vizitky')
    expectTranslated(reply)
  })

  it('matte maps to matte stock and a matte finish; eco to natural recyclable stock and no lamination', async () => {
    const { converse } = await withChat('En')
    const matte = await converse(['matte business cards', '100', 'one side', 'Soft-touch lamination'])
    expect(keyOf(matte.at(-5)!)).toBe('assistant-ask-sides')
    expect(keyOf(matte.at(-3)!)).toBe('assistant-ask-finish-matte')
    const m = proposalOf(last(matte))
    expect(['CoatedMatte', 'CoatedSilk']).toContain(mainPart(m).material.surfaceCoating)
    expect(finishTypes(m)).toContain('SoftTouchCoating')
    expect(InkConfiguration.isDoubleSided(m.cmd.components[0]!.inkConfiguration!)).toBe(false)

    const eco = await converse(['eco flyers, 500 pieces, both sides'])
    expect(eco, 'eco asks no finish question: everything was in one message').toHaveLength(2)
    const e = proposalOf(last(eco))
    expect(categoryName(e)).toBe('Flyers')
    expect(mainPart(e).material.properties).toContain('Recyclable')
    expect(mainPart(e).material.surfaceCoating).toBe('NaturalTextured')
    expect(finishTypes(e).map(FinishType.category)).not.toContain('Surface')
    expect(e.cmd.specs.quantity).toBe(500)
  })

  it('a combination the engine rejects falls back to the category preset, still priced by the engine', async () => {
    const { facade, converse, repriced } = await withChat('En')
    // Eco picks the textured cotton stock, and hot foil needs a smooth substrate: the rule engine rejects it.
    const reply = last(await converse(['eco business cards with gold foil, 250, both sides']))
    expect(keyOf(reply)).toBe('assistant-proposal-fallback')
    const p = proposalOf(reply)
    expect(finishTypes(p)).not.toContain('FoilStamping')
    const catalog = await facade.getCatalog()
    const cards = Object.values(catalog.categories).find(c => LocalizedString.text(c.name, 'En') === 'Business Cards')!
    expect(cards.presets.map(preset => preset.components[0]!.materialId)).toContain(p.cmd.components[0]!.materialId)
    expect(p.cmd.specs.quantity).toBe(250)
    const { text } = reply
    if (text._tag !== 'Localized') throw new Error(`unexpected ${text._tag}`)
    expect(LocalizedString.text(text.args.reason!, 'En')).not.toBe('')
    expect((await repriced(p)).eq(gross(p))).toBe(true)
  })

  it('edits: "make it 500" and corners change the configuration on screen, or else the last proposal', async () => {
    const { converse, chip } = await withChat('En')
    const t = await converse(['shiny business cards, 250, both sides, keep it simple'])
    const first = proposalOf(last(t))
    const draft = { cmd: first.cmd, speed: first.speed }

    const bigger = last(await converse(['make it 500'], { draft }))
    expect(keyOf(bigger)).toBe('assistant-edit-done')
    const b = proposalOf(bigger)
    expect(b.cmd.specs.quantity).toBe(500)
    expect(b.cmd.components[0]!.materialId).toBe(first.cmd.components[0]!.materialId)
    expect(b.cmd.components[0]!.finishes).toEqual(first.cmd.components[0]!.finishes)
    expect(b.quote.pricing.effectiveQuote.netTotal.gt(first.quote.pricing.effectiveQuote.netTotal)).toBe(true)

    expect(finishTypes(proposalOf(last(await converse(['add rounded corners'], { draft }))))).toContain('RoundCorners')

    // No draft (catalog page): the edit applies to the last proposal of the conversation.
    const offered = chip(t, 'assistant-chip-make-quantity')
    expect(offered).toBe('Make it 500 pcs')
    expect(proposalOf(last(await converse([offered], { start: t }))).cmd.specs.quantity).toBe(500)

    const czech = await converse(['udělat 1 000 ks'], { draft, lang: 'Cs' })
    expect(proposalOf(last(czech)).cmd.specs.quantity).toBe(1000)
  })

  it('anything else gets the fallback with the catalog\'s products; "something else" starts over', async () => {
    const { converse } = await withChat('En')
    const reply = last(await converse(['what is the weather like?']))
    expect(keyOf(reply)).toBe('assistant-fallback')
    expect(reply.proposal).toBeUndefined()
    expect(
      reply.quickReplies.flatMap(({ label }) =>
        label._tag === 'Catalog' ? LocalizedString.text(label.name, 'En') : [],
      ),
    ).toEqual(['Business Cards', 'Flyers', 'Stickers & Labels'])

    const again = await converse(['shiny business cards', 'something else', '100'])
    expect(keyOf(again[3]!)).toBe('assistant-start-over')
    // After starting over, a bare number is no longer an answer about business cards.
    expect(keyOf(last(again))).toBe('assistant-fallback')
  })

  it.each([
    ['250', 250],
    ['250 ks', 250],
    ['make it 500', 500],
    ['Udělat 1 000 ks', 1000],
    ['1,000 pcs', 1000],
    ['250, both sides', 250],
    ['A5 flyers', undefined],
    ['85×55 mm', undefined],
    ['350 g paper', undefined],
    ['4/4', undefined],
    ['2 sides', undefined],
  ])('reads piece counts, not sizes, grammages, ink notations or side counts: %s', (text, quantity) => {
    expect(quantityIn(fold(text))).toBe(quantity)
  })
})
