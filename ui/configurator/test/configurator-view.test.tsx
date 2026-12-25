import { InkConfiguration } from '@mpb/catalog-core'
import { OrderLineId } from '@mpb/ordering-core'
import { CategoryId, ComponentKey, DesignId, Dimension2D, deepEqual } from '@mpb/shared'
import { BrowserPickedFile, FileSlicer, UploadTransport } from '@mpb/ui-files'
import { FileDropRegistry, FileUploads } from '@mpb/ui-shared'
import { mount } from '@mpb/ui-testkit'
import { describe, expect, it, vi } from 'vitest'
import {
  type ConfiguratorHost,
  type ConfiguratorOptions,
  ConfiguratorView,
  type DraftArtworkSlot,
} from '../src/index.ts'
import { configurator } from './support.ts'

const Main = ComponentKey.Main
const category = (id: string): Partial<ConfiguratorOptions> => ({ initialCategoryId: CategoryId.unsafe(id) })

async function storefrontPage(options: Partial<ConfiguratorOptions> = category('cat-business-cards')) {
  const cfg = await configurator(options)
  const { ctrl, client, token } = cfg
  const uploads = new FileUploads<ComponentKey, DraftArtworkSlot>(slot => slot.key)
  uploads.run(
    ctrl.loaders,
    UploadTransport.ofStorefront(client, FileSlicer.inMemory),
    () => ({ ok: true, value: token }),
    (job, upload, signal) => ctrl.claimDraftArtwork(job.target, job.file, upload, signal),
  )
  const calls = {
    onAddToCart: vi.fn(() => true),
    onQuickOrder: vi.fn(),
    onPreviewArtwork: vi.fn(),
    onArtworkRemoved: vi.fn(),
    onDesignOnline: vi.fn(),
  }
  const host: ConfiguratorHost = {
    _tag: 'Storefront',
    ...calls,
    artworkUpload: key => uploads.zone({ key }),
    blobLinks: { url: key => `https://files.example/${key}` },
  }
  const page = mount(() => <ConfiguratorView ctrl={ctrl} host={host} />)
  return { ...cfg, page, calls }
}

describe('ConfiguratorView', () => {
  it('renders every category completely in EN and CS', async () => {
    const { ctrl, catalog, i18n, page } = await storefrontPage()
    for (const { id } of Object.values(catalog.categories)) {
      ctrl.selectCategory(id)
      for (const lang of ['En', 'Cs'] as const) {
        i18n.setLanguage(lang)
        for (const { key } of ctrl.draft().components) {
          ctrl.selectComponentTab(key)
          await ctrl.settled()
          expect(page.text, id).not.toMatch(/[‹›]/)
          expect(page.text).not.toContain('undefined')
          expect(page.text).not.toContain('[object')
        }
      }
      expect(ctrl.quoteStatus()._tag, id).toBe('Ready')
    }
  })

  it('keeps the edited field while typing and applies only acceptable values', async () => {
    const { ctrl, page } = await storefrontPage()
    const fields = () => page.all('.mp-field-row input') as HTMLInputElement[]
    const [width] = fields()
    const type = (text: string) => {
      width!.value = text
      width!.dispatchEvent(new Event('input', { bubbles: true }))
    }
    type('90,')
    expect(width!.value).toBe('90,')
    type('90,5')
    expect(width!.value).toBe('90,5')
    const { dimensions } = ctrl.draft().specs
    expect(dimensions._tag === 'Flat2D' && deepEqual(dimensions.size, Dimension2D.unsafeMm(90.5, 55))).toBe(true)
    type('')
    type('0')
    expect(ctrl.draft().specs.dimensions).toEqual(dimensions)
    await ctrl.settled()
    expect(fields()[0]).toBe(width)
    await page.clickText('button', 'A5')
    expect(width!.value).toBe('148')
  })

  it('offers only inks the printing method prints', async () => {
    const { ctrl, page } = await storefrontPage(category('cat-banners'))
    expect(page.text).toContain('4/0 (Full Color 1-sided)')
    expect(page.text).not.toContain('4/4 (Full Color 2-sided)')
    await page.clickText('button', '1/0 (Black & White 1-sided)')
    expect(ctrl.draft().components[0]?.inkConfiguration).toEqual(InkConfiguration.mono1_0)
  })

  it('picks a material by search and a weight variant by click', async () => {
    const { ctrl, page } = await storefrontPage(category('cat-flyers'))
    await page.click('.mp-combo-trigger')
    await page.fill('.mp-combo-input', 'gloss 200-200')
    const options = page.all('[role=option]')
    expect(options.length).toBeGreaterThan(0)
    await page.press('.mp-combo-input', 'Enter')
    const picked = ctrl.draft().components[0]!.materialId
    expect(picked).toContain('200gsm')
    await page.clickText('.mp-weight-variants button', '130')
    expect(ctrl.draft().components[0]?.materialId).not.toBe(picked)
    expect(page.get('.mp-weight-variants [aria-pressed=true]').textContent).toContain('130')
  })

  it('edits finishes and their parameters in place', async () => {
    const { ctrl, catalog, page } = await storefrontPage()
    const name = catalog.finishes['fin-round-corners']!.name.En!
    const selected = () => ctrl.draft().components[0]!.finishes.find(f => f.finishId === 'fin-round-corners')
    const card = page.all('.mp-option-card').find(el => el.textContent?.includes(name))!
    ;(card.firstElementChild as HTMLElement).click()
    await ctrl.settled()
    expect(selected()?.params).toMatchObject({ _tag: 'RoundCorners' })
    const radius = card.querySelector('input')!
    radius.value = '6'
    radius.dispatchEvent(new Event('input', { bubbles: true }))
    expect(selected()?.params).toMatchObject({ radiusMm: 6 })
    await ctrl.settled()
    expect(card.isConnected).toBe(true)
  })

  it('applies a cell of the price matrix popup', async () => {
    const { ctrl, page } = await storefrontPage()
    await page.click('.mp-matrix-trigger')
    await ctrl.settled()
    expect(page.find('[role=dialog]')).toBeDefined()
    const cells = page.all('[role=dialog] button.mp-matrix-cell-btn:not([disabled])')
    cells.at(-1)?.click()
    await ctrl.settled()
    expect(page.find('[role=dialog]')).toBeUndefined()
    expect(ctrl.draft().specs.quantity).toBe(2500)
  })

  it('adds to the cart from sidebar and dock, and offers quick order for new products only', async () => {
    const { ctrl, page, calls } = await storefrontPage()
    await page.clickText('.mp-split-aside button', 'Add to Cart')
    expect(calls.onAddToCart).toHaveBeenCalledWith(
      ctrl.draft(),
      expect.objectContaining({ speedOptions: expect.anything() }),
    )
    expect(page.get('.mp-dock-cta').textContent).toContain('Added to cart')
    await page.click('.mp-dock-toggle')
    expect(page.get('.mp-dock-sheet').textContent).toContain('Your Configuration')
    await page.clickText('.mp-dock-sheet button', 'Quick Order')
    expect(calls.onQuickOrder).toHaveBeenCalledOnce()
    expect(page.find('.mp-dock-sheet')).toBeUndefined()

    ctrl.cartFeedback.set('Idle')
    ctrl.lineMode.set({ _tag: 'Edit', editedLineId: OrderLineId.unsafe('line-1'), returnTo: 'CartDrawer' })
    expect(page.get('.mp-cfg-line-banner').textContent).toContain('Editing an item in your cart')
    expect(page.get('.mp-split-aside').textContent).toContain('Save Changes')
    expect(page.text).not.toContain('Quick Order')
    await page.click('.mp-cfg-line-banner button')
    expect(page.find('.mp-cfg-line-banner')).toBeUndefined()
  })

  it('lists validation problems instead of a price', async () => {
    const { ctrl, page } = await storefrontPage()
    ctrl.updateSpecs(s => ({ ...s, dimensions: { _tag: 'Flat2D', size: Dimension2D.unsafeMm(5000, 5000) } }))
    await ctrl.settled()
    expect(ctrl.quoteStatus()._tag).toBe('Failed')
    expect(page.get('.mp-split-aside').textContent).toContain('•')
    expect(page.get('.mp-dock-price').textContent).toMatch(/Check configuration \(\d+\)/)
    expect((page.get('.mp-dock-cta') as HTMLButtonElement).disabled).toBe(true)
  })

  it('uploads a dropped file, shows it and removes it', async () => {
    const { ctrl, page, calls } = await storefrontPage()
    expect(page.text).toContain('Optional')
    const zone = page.get('[data-mp-dropzone]')
    const file = BrowserPickedFile.inMemory(
      'card.pdf',
      new TextEncoder().encode('%PDF-1.4\n%%EOF\n'),
      'application/pdf',
    )
    FileDropRegistry.lookup(zone.dataset.mpDropzone!)!(file)
    await ctrl.settled()
    expect(ctrl.draft().artworks[Main]).toBeDefined()
    expect(page.text).toContain('card.pdf')
    expect(page.text).toContain('1 artwork attached')
    expect(page.get('[data-mp-dropzone]')).toBe(zone)
    expect(zone.className).toContain('mp-dropzone-compact')
    await page.clickText('button', 'Preview')
    expect(calls.onPreviewArtwork.mock.calls[0]?.[1]).toContain('Business Cards · ')
    await page.clickText('button', 'Remove')
    expect(calls.onArtworkRemoved).toHaveBeenCalledOnce()
    expect(page.text).not.toContain('card.pdf')
  })

  it('opens the Visual Editor for a component', async () => {
    const { ctrl, page, calls } = await storefrontPage()
    await page.clickText('.mp-design-online button', 'Design online')
    expect(calls.onDesignOnline).toHaveBeenCalledWith(
      expect.objectContaining({ componentKey: Main, categoryId: 'cat-business-cards', designId: undefined }),
    )
    ctrl.draft.update(d => ({ ...d, designs: { [Main]: DesignId.unsafe('dsg-1') } }))
    expect(page.get('.mp-design-online').textContent).toContain('Edit design')
  })

  it('has no artwork step, no cart and indicative turnarounds in the calculator', async () => {
    const { ctrl } = await configurator(category('cat-business-cards'))
    const onRequestEmailOrder = vi.fn()
    const page = mount(() => (
      <ConfiguratorView ctrl={ctrl} host={{ _tag: 'Calculator', onRequestEmailOrder }} showHeader={false} />
    ))
    expect(page.find('h1')).toBeUndefined()
    expect(page.find('[data-mp-dropzone]')).toBeUndefined()
    expect(page.text).toContain('business days (indicative)')
    expect(page.text).not.toContain('Add to Cart')
    await page.click('.mp-dock-cta')
    expect(onRequestEmailOrder).toHaveBeenCalledOnce()
  })

  it('says so when no product can be ordered', async () => {
    const { ctrl, catalog, page } = await storefrontPage()
    const categories = Object.fromEntries(
      Object.entries(catalog.categories).map(([id, c]) => [id, { ...c, enabled: false }]),
    )
    ctrl.updateCatalog({ ...catalog, categories })
    await ctrl.settled()
    expect(page.get('.mp-split-main').textContent).toContain('Product Unavailable')
  })
})
