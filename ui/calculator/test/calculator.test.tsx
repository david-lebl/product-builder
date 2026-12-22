import { CategoryId, LocalizedString } from '@mpb/shared'
import { createShowcaseRuntime } from '@mpb/showcase'
import { ConfiguratorController } from '@mpb/ui-configurator'
import { KitTheme } from '@mpb/ui-kit'
import { mount } from '@mpb/ui-testkit'
import { describe, expect, it, onTestFinished, vi } from 'vitest'
import {
  CalculatorBoot,
  CalculatorState,
  CalculatorTheme,
  CalculatorView,
  calculatorI18n,
  formatEmailSummary,
} from '../src/index.ts'

async function calculator(options: Record<string, unknown> = {}) {
  const client = (await createShowcaseRuntime()).storefront
  const config = CalculatorBoot.parseConfig(options)
  const i18n = calculatorI18n(config.initialLanguage)
  const state = await CalculatorState.init(client, i18n, config)
  onTestFinished(() => state.configurator.loaders.close())
  await state.configurator.settled()
  const onCopyText = vi.fn()
  const onOpenMailto = vi.fn()
  const page = mount(() => <CalculatorView state={state} onCopyText={onCopyText} onOpenMailto={onOpenMailto} />)
  return { client, i18n, state, page, onCopyText, onOpenMailto }
}

describe('calculator widget', () => {
  it('stylesheet has the tablet (960px) and mobile (640px) media queries and the calculator card', () => {
    const css = CalculatorTheme.widgetCss
    expect(css).toContain('@media (max-width: 960px)')
    expect(css).toContain('@media (max-width: 640px)')
    expect(css).toContain('.mp-calc-root')
    expect(css).not.toContain(KitTheme.bodyCss.trim()) // embeds never reset the host page
  })

  it('renders EN/CS with the disclaimer and formats the e-mail quote summary', async () => {
    const { client, i18n, state, page } = await calculator()
    expect(page.html).toContain('mp-calc-root')
    expect(page.text).toContain('Print Price Calculator')
    expect(page.text).toContain('Prices and turnaround windows are indicative')
    expect(page.html).not.toMatch(/[‹›]/)
    i18n.setLanguage('Cs')
    expect(page.text).toContain('Online kalkulačka tisku')
    expect(page.html).not.toMatch(/[‹›]/)

    const catalog = await client.getCatalog()
    const category = Object.values(catalog.categories)[0]!
    state.configurator.selectCategory(category.id)
    await state.configurator.settled()
    const status = state.configurator.quoteStatus()
    if (status._tag !== 'Ready') throw new Error(status._tag)
    const draft = ConfiguratorController.initialDraftForCategory(category, catalog)
    const summary = formatEmailSummary(draft, status.result, 'CZK', 'En')
    expect(summary).toContain(LocalizedString.text(category.name, 'En'))
    expect(summary).toContain('CZK')
    expect(summary).toContain('Components:\n  - ')
  })

  it('requests a quote by e-mail', async () => {
    const { page, onCopyText, onOpenMailto } = await calculator({
      category: 'cat-business-cards',
      currency: 'eur',
      orderEmail: 'shop@example.com',
    })
    await page.clickText('button', 'Request Quote / Order by Email')
    const summary = page.get('pre').textContent
    expect(summary).toContain('€')
    await page.clickText('.mp-modal button', 'Copy Summary')
    expect(onCopyText).toHaveBeenCalledWith(summary)
    expect(page.text).toContain('Copied to clipboard!')

    const subject = 'Print Quote Request: Business Cards (100 pcs)'
    await page.clickText('.mp-modal button', 'Open in Email Client')
    expect(onOpenMailto).toHaveBeenLastCalledWith('shop@example.com', subject, summary)
    await page.fill('.mp-modal input[placeholder="Jan Novák"]', ' Jan ')
    await page.fill('.mp-modal textarea', 'Rush, please')
    await page.clickText('.mp-modal button', 'Open in Email Client')
    const body = `From: Jan\nNote: Rush, please\n\n${summary}`
    expect(onOpenMailto).toHaveBeenLastCalledWith('shop@example.com', subject, body)
    await page.clickText('.mp-modal button', 'Close')
    expect(page.find('.mp-modal')).toBeUndefined()
  })
})

describe('CalculatorBoot', () => {
  const placeholder = () => {
    const root = document.body.appendChild(document.createElement('div'))
    root.id = 'calculator-root'
    root.innerHTML = '<span>Loading…</span>'
    onTestFinished(() => root.remove())
    return root
  }

  it('reads the host options leniently', () => {
    expect(CalculatorBoot.parseConfig(undefined)).toMatchObject({ initialLanguage: 'En', initialCurrency: 'CZK' })
    expect(
      CalculatorBoot.parseConfig({ lang: 'CS', currency: ' eur ', category: 'cat-flyers', orderEmail: ' ' }),
    ).toEqual({
      initialLanguage: 'Cs',
      initialCurrency: 'EUR',
      initialCategoryId: CategoryId.unsafe('cat-flyers'),
      orderEmail: undefined,
    })
  })

  it('replaces the placeholder with the calculator and injects one stylesheet per page', async () => {
    const root = placeholder()
    const styles = () => document.head.querySelectorAll('style').length
    const before = styles()
    const client = async () => (await createShowcaseRuntime()).storefront
    await CalculatorBoot.mount('#calculator-root', { lang: 'cs' }, client)
    expect(root.textContent).toContain('Online kalkulačka tisku')
    expect(root.textContent).not.toContain('Loading…')
    await CalculatorBoot.mount('#calculator-root', {}, client)
    expect(styles()).toBe(before + 1)
  })

  it('says so when it cannot start', async () => {
    const root = placeholder()
    const logged = vi.spyOn(console, 'error').mockImplementation(() => {})
    onTestFinished(() => logged.mockRestore())
    await CalculatorBoot.mount('#calculator-root', { lang: 'cs' }, () => Promise.reject(new Error('unreachable')))
    expect(root.querySelector('[role=alert]')?.textContent).toContain('nepodařilo načíst')
    expect(logged).toHaveBeenCalledOnce()
  })
})
