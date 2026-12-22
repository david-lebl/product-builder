import { Quantity } from '@mpb/shared'
import { mount } from '@mpb/ui-testkit'
import { describe, expect, it, vi } from 'vitest'
import { AppRoute, type AssistantController, AssistantMessage, AssistantText, StorefrontApp } from '../../src/index.ts'
import { cardsId, eventually, expectTranslated, ready, signInJan, storefront, withAssistant } from '../support.ts'

const lastProposal = (chat: AssistantController) => {
  const proposal = chat.transcript().at(-1)?.proposal
  if (!proposal) throw new Error('the last message has no proposal')
  return proposal
}

describe('assistant chat', () => {
  it('launches only from the catalog, product and builder pages of a page with an assistant', async () => {
    const { state, client } = await withAssistant()
    const page = mount(() => <StorefrontApp state={state} />)
    const launcher = () => page.find('.mp-assistant-launcher')
    expect(launcher()?.textContent).toContain('Ask the assistant')
    await state.openBuilder()
    expect(launcher()).toBeDefined()
    await state.openAccount()
    expect(launcher()).toBeUndefined()
    await state.openProductDetail(cardsId)
    expect(launcher()).toBeDefined()

    // No assistant port (the production bundle) means no chat.
    const { state: plain } = await storefront({ client })
    expect(plain.assistant).toBeUndefined()
    expect(mount(() => <StorefrontApp state={plain} />).html).not.toContain('mp-assistant')
  })

  it('is open to guests by default and answers with an engine-priced proposal', async () => {
    const { state, chat } = await withAssistant()
    const page = mount(() => <StorefrontApp state={state} />)
    await page.click('.mp-assistant-launcher')
    expect(page.find('.mp-assistant-gate')).toBeUndefined()
    await page.fill('.mp-assistant-input', 'Shiny business cards, 250 pcs, double-sided, gloss lamination')
    await page.click('.mp-assistant-send')
    await state.settled()
    expect(state.authSession()).toBeUndefined()
    expect(chat.input()).toBe('')
    expect(page.get('.mp-assistant-proposal').textContent).toContain('Apply to configurator')
    expectTranslated(page.html)
  })

  it('that requires sign-in sends nothing for guests; signing in opens the chat', async () => {
    const { state, chat } = await withAssistant({ requiresSignIn: true })
    const page = mount(() => <StorefrontApp state={state} />)
    chat.toggle()
    expect(page.get('.mp-assistant-gate').textContent).toContain('Sign in to chat with the assistant')
    expect(page.text).toContain('AI assistant · demo')
    expect(page.find('.mp-assistant-compose')).toBeUndefined()
    const en = page.html
    state.setLanguage('Cs')
    expect(page.text).toContain('Pro chat s asistentem se přihlaste')
    expectTranslated(en, page.html)
    state.setLanguage('En')
    chat.send('I want nice shiny business cards')
    await state.settled()
    expect(chat.transcript()).toEqual([])
    expect(chat.status()).toBe('Idle')

    await signInJan(state)
    expect(page.find('.mp-assistant-gate')).toBeUndefined()
    expect(page.find('.mp-assistant-compose')).toBeDefined()
    expect(page.text).toContain('I want nice shiny business cards')
    expectTranslated(page.html)
  })

  it('applies a proposal: the builder opens with exactly the proposed, engine-priced configuration', async () => {
    const { state, chat } = await withAssistant()
    await signInJan(state)
    const page = mount(() => <StorefrontApp state={state} />)
    chat.toggle()
    chat.send('shiny business cards, 250, both sides, gold foil')
    await state.settled()
    expect(chat.transcript().map(m => m.role)).toEqual(['Shopper', 'Assistant'])
    const proposal = lastProposal(chat)
    expect(page.get('.mp-assistant-proposal').textContent).toContain('Hot Foil Stamping: Gold')

    await page.click('.mp-assistant-apply')
    await state.settled()
    expect(state.route()).toEqual(AppRoute.Builder(proposal.cmd.categoryId))
    const draft = state.configurator.draft()
    const cmd = state.configurator.buildConfigureCmd(draft)
    expect(cmd.categoryId).toBe(proposal.cmd.categoryId)
    expect(cmd.components).toEqual(proposal.cmd.components)
    expect(cmd.specs).toEqual(proposal.cmd.specs)
    expect(draft).toMatchObject({ speed: proposal.speed, artworks: {} })
    expect(draft.activePresetId).toBeUndefined()
    const { grossTotal } = ready(state.configurator.quoteStatus()).pricing.effectiveQuote
    expect(grossTotal.eq(proposal.quote.pricing.effectiveQuote.grossTotal)).toBe(true)
    // An unedited draft is replaced without asking, and the chat makes room for the configurator.
    expect(chat.confirm.config()).toBeUndefined()
    expect(chat.open()).toBe(false)
    expect(state.configurator.hasUserEdits()).toBe(false)
    expect(page.find('.mp-assistant-launcher')).toBeDefined()
  })

  it('asks before replacing an edited draft, and "make it 500" edits the draft on screen', async () => {
    const { state, chat } = await withAssistant({ initialRoute: AppRoute.Builder() })
    await signInJan(state)
    await state.settled()
    const { configurator } = state
    expect(configurator.hasUserEdits()).toBe(false)
    configurator.updateSpecs(s => ({ ...s, quantity: Quantity.unsafe(1000) }))
    expect(configurator.hasUserEdits()).toBe(true)
    chat.toggle()
    chat.send('make it 500')
    await state.settled()
    const proposal = lastProposal(chat)
    expect(proposal.cmd.specs.quantity).toBe(500)

    const page = mount(() => <StorefrontApp state={state} />)
    await page.click('.mp-assistant-apply')
    await state.settled()
    expect(chat.confirm.config()).toBeDefined()
    expect(configurator.draft().specs.quantity).toBe(1000)
    expect(page.text).toContain('Replace your configuration?')
    expect(page.text).toContain('Keep mine')
    expectTranslated(page.html)
    chat.confirm.confirm()
    await eventually(() => expect(configurator.draft().specs.quantity).toBe(500))
    await state.settled()
    expect(configurator.draft().components.map(c => c.materialId)).toEqual(
      proposal.cmd.components.map(c => c.materialId),
    )
    expect(configurator.hasUserEdits()).toBe(false)
  })

  it('keeps the conversation in memory only and forgets it on sign-out', async () => {
    const { state, chat } = await withAssistant()
    await signInJan(state)
    chat.send('I want nice shiny business cards')
    await state.settled()
    expect(chat.transcript()).toHaveLength(2)
    await state.signOut()
    await state.settled()
    expect(chat.transcript()).toEqual([])
    expect(chat.status()).toBe('Idle')
    // A guest starts from scratch: "250" no longer answers the signed-in customer's business-card question.
    chat.send('250')
    await state.settled()
    expect(chat.transcript()).toHaveLength(2)
    expect(chat.transcript()[0]?.role).toBe('Shopper')
    expect(chat.transcript().every(m => m.proposal === undefined)).toBe(true)
  })

  it('offers to retry a reply that failed', async () => {
    vi.spyOn(console, 'warn').mockImplementation(() => {})
    const send = vi.fn().mockRejectedValueOnce(new Error('offline'))
    send.mockResolvedValue({ message: AssistantMessage.assistant(AssistantText.Literal('Hello again')) })
    const { state } = await storefront({ assistant: { port: { send } } })
    const chat = state.assistant!
    const page = mount(() => <StorefrontApp state={state} />)
    chat.toggle()
    chat.send('hello')
    await state.settled()
    expect(chat.status()).toBe('Failed')
    expectTranslated(page.html)
    await page.click('.mp-assistant-failed button')
    await state.settled()
    expect(chat.status()).toBe('Idle')
    expect(page.text).toContain('Hello again')
    expect(send).toHaveBeenCalledTimes(2)
  })
})
