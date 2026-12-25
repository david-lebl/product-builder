import { AgreementTarget } from '@mpb/pricing-core'
import type { Currency } from '@mpb/shared'
import { mount } from '@mpb/ui-testkit'
import { describe, expect, it, vi } from 'vitest'
import { AgreementDraft } from '../src/pricing/agreement-draft.ts'
import { AgreementJson } from '../src/pricing/agreement-json.ts'
import { AdminRoute } from '../src/state/index.ts'
import { AgreementSession } from '../src/views/agreement/agreement-session.ts'
import { AgreementEditorView } from '../src/views/agreement-editor-view.tsx'
import { expectNoMissingCopy, setupBackoffice } from './harness.ts'

async function openEditor() {
  const { state } = await setupBackoffice()
  await state.navigate(AdminRoute.Pricing)
  const original = state.agreements.peek().find(a => a.customVolumeCurves)!
  const session = new AgreementSession(AgreementDraft.from(original))
  const onDone = vi.fn()
  const page = mount(() => <AgreementEditorView state={state} session={session} original={original} onDone={onDone} />)
  return { state, original, session, onDone, page }
}
const selected = (value: string) => `value="${value}" selected`

describe('agreement editor', () => {
  it('renders EN & CS forms and JSON, and a save replaces the edited agreement', async () => {
    const { state, original, session, onDone, page } = await openEditor()
    const formEn = page.html
    state.setLanguage('Cs')
    const formCs = page.html
    state.setLanguage('En')
    session.loadJson(original)
    const jsonEn = page.html

    for (const text of ['Product category discounts', 'Fixed material rates', 'Custom volume curves'])
      expect(formEn).toContain(text)
    // Every select shows the draft's value, not its first option
    expect(formEn).toContain(selected('Customer'))
    expect(formEn).not.toContain(selected('Tier'))
    const customerId = original.target._tag === 'SpecificCustomer' ? original.target.customerId : ''
    const chosen = [original.categoryDiscounts, original.fixedMaterialRates].flatMap(rules => Object.keys(rules))
    for (const value of [customerId, original.currency, ...chosen]) expect(formEn).toContain(selected(value))
    expect(formCs).toContain('Slevy na kategorie produktů')
    expect(jsonEn).toContain('<textarea')
    for (const html of [formEn, formCs, jsonEn]) expectNoMissingCopy(html)

    // Re-target to GBP through the form and save: the old agreement is replaced
    session.load({ ...AgreementDraft.from(original), currency: 'GBP', globalDiscount: '22' })
    await page.click('button.mp-btn-primary')
    expect(onDone).toHaveBeenCalledOnce()
    const of = (currency: Currency) =>
      state.agreements.peek().find(a => a.currency === currency && AgreementTarget.equals(a.target, original.target))
    expect(of(original.currency)).toBeUndefined()
    expect(`${of('GBP')?.globalDiscount}`).toBe('22')
  })

  it('stays open and explains invalid JSON', async () => {
    const { page, original, session, onDone, state } = await openEditor()
    session.loadJson(original)
    await page.fill('textarea', '{ nope')
    await page.click('button.mp-btn-primary')
    expect(page.text).toContain('Invalid JSON: ')
    expect(onDone).not.toHaveBeenCalled()
    expect(state.agreements.peek()).toContainEqual(original)
    await page.fill('textarea', AgreementJson.encode({ ...original, currency: 'USD' }))
    await page.click('button.mp-btn-primary')
    expect(onDone).toHaveBeenCalledOnce()
  })
})
