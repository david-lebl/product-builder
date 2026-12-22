import type { UploadId } from '@mpb/artwork-core'
import { type Finish, InkConfiguration, PresetId } from '@mpb/catalog-core'
import { OrderLineId } from '@mpb/ordering-core'
import {
  CategoryId,
  ComponentKey,
  DesignId,
  Dimension2D,
  deepEqual,
  err,
  MaterialId,
  PrintingMethodId,
  Quantity,
} from '@mpb/shared'
import type { StorefrontFacade } from '@mpb/storefront-api'
import { BrowserPickedFile, FileSlicer, UploadTransport } from '@mpb/ui-files'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { ConfiguratorController, DesignArtwork, type DraftConfig } from '../src/index.ts'
import { configurator, ready } from './support.ts'

const Main = ComponentKey.Main
const flyers = CategoryId.unsafe('cat-flyers')
const cards = CategoryId.unsafe('cat-business-cards')
const booklets = CategoryId.unsafe('cat-booklets')
const main = (d: DraftConfig) => d.components.find(c => c.key === Main) ?? d.components[0]!

type Calls = { quotes: number; matrices: number }
const counting = (calls: Calls) => (client: StorefrontFacade) => ({
  configureAndQuote: (...args: Parameters<StorefrontFacade['configureAndQuote']>) => {
    calls.quotes++
    return client.configureAndQuote(...args)
  },
  quotePriceMatrix: (...args: Parameters<StorefrontFacade['quotePriceMatrix']>) => {
    calls.matrices++
    return client.quotePriceMatrix(...args)
  },
})
const noCalls = (): Calls => ({ quotes: 0, matrices: 0 })

afterEach(() => vi.useRealTimers())

describe('ConfiguratorController: draft', () => {
  it('starts with the requested preset, else the first category in showcase order', async () => {
    const { ctrl, catalog } = await configurator({
      initialCategoryId: cards,
      initialPresetId: PresetId.unsafe('preset-bc-premium'),
    })
    expect(ctrl.draft().activePresetId).toBe('preset-bc-premium')
    expect(ctrl.draft().specs.quantity).toBe(250)
    const { ctrl: other } = await configurator({ initialCategoryId: CategoryId.unsafe('cat-unknown') })
    const first = Object.values(catalog.showcases).sort((a, b) => a.sortOrder - b.sortOrder)[0]
    expect(other.draft().categoryId).toBe(first?.categoryId)
  })

  it('leaves the preset on a change of options, not on a change of speed', async () => {
    const { ctrl } = await configurator({ initialCategoryId: cards })
    ctrl.updateSpeed('Express')
    expect(ctrl.draft().activePresetId).toBeDefined()
    expect(ctrl.hasUserEdits()).toBe(true)
    ctrl.updateSpecs(s => ({ ...s, quantity: Quantity.unsafe(333) }))
    expect(ctrl.draft().activePresetId).toBeUndefined()
    ctrl.selectCategory(flyers)
    expect(ctrl.hasUserEdits()).toBe(false)
  })

  it('falls back to the category when a preset is unknown', async () => {
    const { ctrl } = await configurator({ initialCategoryId: cards })
    ctrl.applyPreset(flyers, PresetId.unsafe('preset-gone'))
    expect(ctrl.draft().categoryId).toBe(flyers)
    expect(ctrl.draft().activePresetId).toBe('preset-flyers-standard')
    ctrl.selectCategory(CategoryId.unsafe('cat-unknown'))
    expect(ctrl.draft().categoryId).toBe(flyers)
  })

  it('switches double-sided inks to one side for a single-sided printing method', async () => {
    const { ctrl } = await configurator({ initialCategoryId: cards })
    ctrl.updateInk(Main, InkConfiguration.cmyk4_4)
    ctrl.updatePrintingMethod(Main, PrintingMethodId.unsafe('pm-uv-inkjet'))
    expect(main(ctrl.draft()).inkConfiguration).toEqual(InkConfiguration.cmyk4_0)
    ctrl.updateInk(Main, InkConfiguration.mono1_1)
    ctrl.updatePrintingMethod(Main, PrintingMethodId.unsafe('pm-digital'))
    expect(main(ctrl.draft()).inkConfiguration).toEqual(InkConfiguration.mono1_1)
  })

  it('adds finishes with their default side and parameters, edits and removes them', async () => {
    const { ctrl, catalog } = await configurator({ initialCategoryId: cards })
    const lamination = catalog.finishes['fin-matte-lamination']!
    const corners = catalog.finishes['fin-round-corners']!
    const selection = (f: Finish) => main(ctrl.draft()).finishes.find(s => s.finishId === f.id)
    for (const f of [lamination, corners]) if (selection(f)) ctrl.toggleFinish(Main, f)
    ctrl.toggleFinish(Main, lamination)
    ctrl.toggleFinish(Main, corners)
    expect(selection(lamination)?.requestedSide).toBeDefined()
    expect(selection(corners)?.params).toEqual(ConfiguratorController.defaultParamsFor(corners.paramSchema))
    ctrl.updateFinishSide(Main, lamination.id, 'Front')
    ctrl.updateFinishParams(Main, corners.id, { _tag: 'RoundCorners', cornerCount: 2, radiusMm: 5 })
    expect(selection(lamination)?.requestedSide).toBe('Front')
    expect(selection(corners)?.params).toEqual({ _tag: 'RoundCorners', cornerCount: 2, radiusMm: 5 })
    ctrl.toggleFinish(Main, lamination)
    expect(selection(lamination)).toBeUndefined()
  })

  it('replaces what a catalog update disabled and stays unedited', async () => {
    const { ctrl, catalog } = await configurator({ initialCategoryId: cards })
    const material = main(ctrl.draft()).materialId
    const disabled = { ...catalog.materials[material]!, enabled: false }
    ctrl.updateCatalog({ ...catalog, materials: { ...catalog.materials, [material]: disabled } })
    expect(main(ctrl.draft()).materialId).not.toBe(material)
    expect(ctrl.hasUserEdits()).toBe(false)
    const category = { ...catalog.categories[cards]!, enabled: false }
    ctrl.updateCatalog({ ...catalog, categories: { ...catalog.categories, [cards]: category } })
    expect(ctrl.draft().categoryId).not.toBe(cards)
  })

  it('builds a default draft for a category without presets', async () => {
    const { catalog } = await configurator()
    const category = { ...catalog.categories[booklets]!, presets: [] }
    const draft = ConfiguratorController.initialDraftForCategory(category, catalog)
    expect(draft.activePresetId).toBeUndefined()
    expect(draft.components.map(c => c.key)).toEqual(category.components.map(c => c.key))
    expect(draft.specs.binding).toEqual({ method: 'SaddleStitch', totalPages: 16, selfCover: false })
    expect(draft.specs.quantity).toBe(100)
  })
})

describe('ConfiguratorController: live quote', () => {
  it('re-prices once per change and keeps the shown price meanwhile', async () => {
    const calls = noCalls()
    const { ctrl } = await configurator({ initialCategoryId: cards }, counting(calls))
    const before = ready(ctrl.quoteStatus()).pricing.effectiveQuote
    calls.quotes = 0
    ctrl.updateSpecs(s => ({ ...s, quantity: Quantity.unsafe(500) }))
    ctrl.updateSpeed('Express')
    expect(ctrl.quoteStatus()._tag).toBe('Ready')
    await ctrl.settled()
    expect(calls.quotes).toBe(1)
    const after = ready(ctrl.quoteStatus()).pricing.effectiveQuote
    expect(after.quantity).toBe(500)
    expect(after.grossTotal.gt(before.grossTotal)).toBe(true)
  })

  it('prices in the display currency', async () => {
    const { ctrl } = await configurator({ initialCategoryId: cards, currency: () => 'EUR' })
    expect(ready(ctrl.quoteStatus()).pricing.effectiveQuote.currency).toBe('EUR')
    ctrl.setDisplayCurrency('CZK')
    await ctrl.settled()
    expect(ready(ctrl.quoteStatus()).pricing.effectiveQuote.currency).toBe('CZK')
  })

  it('drops finishes the new material does not support, without counting as an edit', async () => {
    const { ctrl, catalog } = await configurator({ initialCategoryId: cards })
    ctrl.toggleFinish(Main, catalog.finishes['fin-grommets']!)
    await ctrl.settled()
    expect(main(ctrl.draft()).finishes.some(f => f.finishId === 'fin-grommets')).toBe(false)
    const compatible = ctrl.compatibleFinishesMap()[Main] ?? []
    expect(compatible.length).toBeGreaterThan(0)
    expect(main(ctrl.draft()).finishes.every(f => compatible.some(c => c.id === f.finishId))).toBe(true)
    expect(ctrl.quoteStatus()._tag).toBe('Ready')
  })

  it('keeps the picked finishes when the compatible ones cannot be loaded', async () => {
    let online = true
    const { ctrl, catalog } = await configurator({ initialCategoryId: cards }, client => ({
      compatibleFinishes: (...args) =>
        online ? client.compatibleFinishes(...args) : Promise.reject(new Error('offline')),
    }))
    const corners = catalog.finishes['fin-round-corners']!
    if (!main(ctrl.draft()).finishes.some(f => f.finishId === corners.id)) ctrl.toggleFinish(Main, corners)
    await ctrl.settled()
    online = false
    ctrl.updateSpeed('Economy')
    await ctrl.settled()
    expect(main(ctrl.draft()).finishes.some(f => f.finishId === corners.id)).toBe(true)
  })

  it('shows a crashed call as a failure', async () => {
    const logged = vi.spyOn(console, 'error').mockImplementation(() => {})
    const { ctrl } = await configurator({}, () => ({
      configureAndQuote: () => Promise.reject(new Error('connection lost')),
    }))
    logged.mockRestore()
    const status = ctrl.quoteStatus()
    expect(status).toMatchObject({
      _tag: 'Failed',
      error: { _tag: 'CatalogFailure', error: { ruleId: 'ui-runtime', reason: { En: 'connection lost' } } },
    })
  })
})

describe('ConfiguratorController: price matrix', () => {
  it('loads only while the popup is open and is kept across quantity, speed and re-opening', async () => {
    const calls = noCalls()
    const { ctrl } = await configurator({ initialCategoryId: cards }, counting(calls))
    expect(calls.matrices).toBe(0)
    ctrl.openPriceMatrix()
    await ctrl.settled()
    expect(calls.matrices).toBe(1)
    const status = ctrl.priceMatrix()
    expect(status._tag === 'Ready' && status.matrix.rows.map(r => r.quantity)).toEqual([100, 250, 500, 1000, 2500])

    ctrl.selectQuantityAndSpeed(Quantity.unsafe(1000), 'Economy')
    expect(ctrl.priceMatrixOpen()).toBe(false)
    expect(ctrl.draft()).toMatchObject({ speed: 'Economy', activePresetId: undefined, specs: { quantity: 1000 } })
    ctrl.openPriceMatrix()
    await ctrl.settled()
    expect(calls.matrices).toBe(1)
  })

  it('reloads for other options, when opened again after they changed', async () => {
    const calls = noCalls()
    const { ctrl } = await configurator({ initialCategoryId: cards }, counting(calls))
    ctrl.openPriceMatrix()
    await ctrl.settled()
    ctrl.closePriceMatrix()
    ctrl.updateMaterial(Main, MaterialId.unsafe('mat-coated-silk-250gsm'))
    await ctrl.settled()
    expect(calls.matrices).toBe(1)
    ctrl.openPriceMatrix()
    await ctrl.settled()
    expect(calls.matrices).toBe(2)
  })

  it('reloads a matrix whose load was interrupted by closing the popup', async () => {
    const calls = noCalls()
    const { ctrl } = await configurator({ initialCategoryId: cards }, counting(calls))
    ctrl.openPriceMatrix()
    await Promise.resolve()
    ctrl.closePriceMatrix()
    await ctrl.settled()
    expect(ctrl.priceMatrix()._tag).toBe('Loading')
    ctrl.openPriceMatrix()
    await ctrl.settled()
    expect(ctrl.priceMatrix()._tag).toBe('Ready')
  })
})

describe('ConfiguratorController: cart lines & add to cart', () => {
  const lineId = OrderLineId.unsafe('line-1')
  const line = (ctrl: ConfiguratorController) => ({
    lineId,
    cmd: ctrl.buildConfigureCmd({ ...ctrl.draft(), specs: { ...ctrl.draft().specs, quantity: Quantity.unsafe(77) } }),
    speed: 'Express' as const,
    copies: Quantity.one,
    artworks: {},
    productionNote: 'Fold gently',
  })

  it('re-opens a cart line with its note and lets go of it on cancel', async () => {
    const { ctrl } = await configurator({ initialCategoryId: cards })
    ctrl.loadCartLine(line(ctrl), { _tag: 'Edit', editedLineId: lineId, returnTo: 'CartDrawer' })
    expect(ctrl.draft()).toMatchObject({ speed: 'Express', specs: { quantity: 77 } })
    expect(ctrl.currentProductionNote()).toBe('Fold gently')
    expect(ctrl.hasUserEdits()).toBe(true)
    ctrl.leaveLineMode()
    expect(ctrl.lineMode()).toBeUndefined()
    expect(ctrl.currentProductionNote()).toBeUndefined()
    expect(ctrl.draft().specs.quantity).toBe(77)
  })

  it('continues as a new product when the line is removed from the cart', async () => {
    const { ctrl } = await configurator({ initialCategoryId: cards })
    ctrl.loadCartLine(line(ctrl), { _tag: 'Copy', sourceLineId: lineId })
    ctrl.onCartLineRemoved(OrderLineId.unsafe('line-2'))
    expect(ctrl.lineMode()?._tag).toBe('Copy')
    ctrl.onCartLineRemoved(lineId)
    expect(ctrl.lineMode()).toBeUndefined()
    expect(ctrl.currentProductionNote()).toBe('Fold gently')
  })

  it('an applied proposal is a fresh, unedited product', async () => {
    const { ctrl } = await configurator({ initialCategoryId: cards })
    const { cmd } = line(ctrl)
    ctrl.productionNote.set('note')
    ctrl.applyProposal(cmd, 'Economy')
    expect(ctrl.hasUserEdits()).toBe(false)
    expect(ctrl.draft().activePresetId).toBeUndefined()
  })

  it('shows "Added" for a moment, ignores clicks while adding and recovers from failures', async () => {
    const { ctrl } = await configurator()
    vi.useFakeTimers()
    ctrl.toggleDock()
    let finish!: (added: boolean) => void
    const adding = ctrl.runAddToCart(() => new Promise(resolve => (finish = resolve)))
    expect(ctrl.cartFeedback()).toBe('Adding')
    const second = vi.fn(() => true)
    await ctrl.runAddToCart(second)
    expect(second).not.toHaveBeenCalled()
    finish(true)
    await adding
    expect(ctrl.cartFeedback()).toBe('Added')
    expect(ctrl.dockExpanded()).toBe(false)
    vi.advanceTimersByTime(1800)
    expect(ctrl.cartFeedback()).toBe('Idle')

    await ctrl.runAddToCart(() => false)
    expect(ctrl.cartFeedback()).toBe('Idle')
    await expect(ctrl.runAddToCart(() => Promise.reject(new Error('crash')))).rejects.toThrow('crash')
    expect(ctrl.cartFeedback()).toBe('Idle')
  })
})

describe('ConfiguratorController: draft artwork', () => {
  const pdf = (name: string) =>
    BrowserPickedFile.inMemory(name, new TextEncoder().encode(`%PDF-1.4\n% ${name}\n%%EOF\n`), 'application/pdf')

  async function withUploads(wrap?: (client: StorefrontFacade) => Partial<StorefrontFacade>) {
    const cfg = await configurator({ initialCategoryId: cards }, wrap)
    const transport = UploadTransport.ofStorefront(cfg.client, FileSlicer.inMemory)
    const upload = async (file: BrowserPickedFile): Promise<UploadId> => {
      const sent = await transport.upload(cfg.token, 'Original', file, () => {})
      if (!sent.ok) throw new Error(JSON.stringify(sent.error))
      return sent.value
    }
    return { ...cfg, upload }
  }

  it('attaches a finished upload, replaces it by the next one and removes it', async () => {
    const deleteDraft = vi.fn()
    const { ctrl, upload } = await withUploads(client => ({
      deleteDraftArtwork: (token, id) => {
        deleteDraft(id)
        return client.deleteDraftArtwork(token, id)
      },
    }))
    const attach = async (file: BrowserPickedFile) =>
      expect(await ctrl.claimDraftArtwork({ key: Main }, file, await upload(file))).toMatchObject({ ok: true })
    await attach(pdf('first.pdf'))
    const first = ctrl.draft().artworks[Main]!
    expect(first.latestRevision.file.fileName).toBe('first.pdf')
    expect(ctrl.hasUserEdits()).toBe(true)
    await attach(pdf('second.pdf'))
    expect(ctrl.draft().artworks[Main]?.latestRevision.file.fileName).toBe('second.pdf')
    expect(deleteDraft).toHaveBeenCalledExactlyOnceWith(first.id)
    await ctrl.removeDraftArtwork(Main)
    expect(ctrl.draft().artworks).toEqual({})
    expect(deleteDraft).toHaveBeenCalledTimes(2)
  })

  it('keeps the attached artwork when its replacement is refused', async () => {
    const { ctrl, client, token, upload } = await withUploads()
    const file = pdf('kept.pdf')
    await ctrl.claimDraftArtwork({ key: Main }, file, await upload(file))
    const kept = ctrl.draft().artworks[Main]!
    const refused = await ctrl.claimDraftArtwork({ key: Main }, file, 'no-such-upload' as UploadId)
    expect(refused.ok).toBe(false)
    expect(ctrl.draft().artworks[Main]).toEqual(kept)
    expect((await client.deleteDraftArtwork(token, kept.id)).ok).toBe(true)
  })

  it('leaves the draft alone once cancelled, and needs a session', async () => {
    const { ctrl, upload } = await withUploads()
    const file = pdf('cancelled.pdf')
    const id = await upload(file)
    await expect(ctrl.claimDraftArtwork({ key: Main }, file, id, AbortSignal.abort())).rejects.toThrow()
    expect(ctrl.draft().artworks).toEqual({})
    const { ctrl: guest } = await configurator({ sessionToken: () => undefined })
    expect(await guest.claimDraftArtwork({ key: Main }, file, id)).toEqual(err({ _tag: 'SignInRequired' }))
  })

  it('keeps artworks of components the next product still has', async () => {
    const { ctrl, upload } = await withUploads()
    const file = pdf('kept.pdf')
    await ctrl.claimDraftArtwork({ key: Main }, file, await upload(file))
    ctrl.applyPreset(cards, PresetId.unsafe('preset-bc-premium'))
    expect(Object.keys(ctrl.draft().artworks)).toEqual([Main])
    ctrl.selectCategory(booklets)
    expect(Object.keys(ctrl.draft().artworks)).toEqual(
      ctrl
        .draft()
        .components.map(c => c.key)
        .filter(k => k === Main),
    )
  })

  it('uploads a Visual Editor design as its proof and remembers the design', async () => {
    const { ctrl, upload } = await withUploads()
    const svg = '<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"/>'
    const design: DesignArtwork = {
      designId: DesignId.unsafe('dsg-1'),
      name: 'Vizitka / Nová!',
      proofSvg: DesignArtwork.decodeProof(`data:image/svg+xml;base64,${btoa(svg)}`)!,
      minimumDpi: 40,
      bleedMm: 2.6,
      pageCount: 1,
      trimSize: Dimension2D.A6,
      syncedToServer: false,
    }
    const proof = DesignArtwork.proofFile(design)
    expect(proof.fileName).toBe('Vizitka  Nová.design.svg')
    const claimed = await ctrl.claimDraftArtwork({ key: Main, design }, proof, await upload(proof))
    expect(claimed.ok).toBe(true)
    expect(ctrl.draft().designs).toEqual({ [Main]: design.designId })
    const specs = ctrl.draft().artworks[Main]!.latestRevision.extractedSpecs
    expect(specs).toMatchObject({ resolutionDpi: 72, colorSpace: 'RGB' })
    expect(specs.bleed.toString()).toBe('3')
    expect(deepEqual(specs.trimSize, Dimension2D.A6)).toBe(true)
    // A picked file replaces the design.
    const file = pdf('plain.pdf')
    await ctrl.claimDraftArtwork({ key: Main }, file, await upload(file))
    expect(ctrl.draft().designs).toEqual({})
  })
})

describe('DesignArtwork', () => {
  it('names PNG previews apart and rejects anything but base64 data URLs', () => {
    const png = Uint8Array.from([0x89, 0x50, 0x4e, 0x47, 1])
    const design = { name: '***', proofSvg: png } as DesignArtwork
    expect(DesignArtwork.proofFile(design)).toMatchObject({
      fileName: 'design.preview.png',
      mediaTypeHint: 'image/png',
    })
    expect(DesignArtwork.decodeProof('https://example.com/x;base64,AAAA')).toBeUndefined()
    expect(DesignArtwork.decodeProof('data:image/png,plain')).toBeUndefined()
    expect(DesignArtwork.decodeProof('data:image/png;base64,***')).toBeUndefined()
  })
})
