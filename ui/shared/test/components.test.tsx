import { ArtworkSubmissionView, UploadId } from '@mpb/artwork-core'
import { type CompanyLookupError, RegisteredCompany } from '@mpb/customers-core'
import { ByteSize, ComponentKey, Dimension2D, dec, err, Money, ok, Quantity, type Result } from '@mpb/shared'
import type { PriceMatrix, PriceMatrixCell, SpeedTierOption } from '@mpb/storefront-api'
import { BrowserPickedFile } from '@mpb/ui-files'
import { ref } from '@mpb/ui-kit'
import { mount } from '@mpb/ui-testkit'
import { describe, expect, it, vi } from 'vitest'
import {
  CompanyLookupController,
  CompanyLookupField,
  DropZone,
  demoDraftRgbFile,
  FileDropRegistry,
  Languages,
  PreviewModal,
  PreviewModalHandle,
  PriceMatrixModal,
  type PriceMatrixStatus,
  PriceMatrixView,
  ProductionNoteEditor,
  ProductionNoteHandle,
  toUploadPayload,
  type UploadState,
} from '../src/index.ts'

const i18n = () => Languages.init('En')

describe('PriceMatrixView', () => {
  const cell = (speed: PriceMatrixCell['speed'], unit: string, available = true): PriceMatrixCell => ({
    speed,
    available,
    unavailableReason: available ? undefined : 'Too many pieces',
    netTotal: Money.unsafe(unit),
    grossTotal: Money.unsafe(unit),
    unitNet: Money.unsafe(unit),
    unitGross: Money.unsafe(unit),
  })
  const matrix: PriceMatrix = {
    currency: 'CZK',
    speeds: ['Economy', 'Express'],
    rows: [
      { quantity: Quantity.unsafe(100), cells: [cell('Economy', '5'), cell('Express', '9')], volumeMultiplier: dec(1) },
      {
        quantity: Quantity.unsafe(1000),
        cells: [cell('Economy', '2'), cell('Express', '4', false)],
        volumeMultiplier: dec('0.8'),
        savingsVsSmallestPercent: dec(60),
      },
    ],
  }
  const ready: PriceMatrixStatus = { _tag: 'Ready', matrix }
  const economy: SpeedTierOption = {
    speed: 'Economy',
    available: true,
    baseMultiplier: dec('0.85'),
    effectiveMultiplier: dec('0.85'),
    surchargePercent: dec(-15),
  }
  const common = { lang: 'En' as const, subtitle: 'Compare', selectedSpeed: 'Economy' as const }

  it('marks the selected cell, shows savings and surcharges and applies a clicked cell', async () => {
    const onSelect = vi.fn()
    const quantity = ref(Quantity.unsafe(100))
    const page = mount(() => (
      <PriceMatrixView
        {...common}
        i18n={i18n()}
        status={ready}
        selectedQuantity={quantity()}
        speedOptions={[economy]}
        onSelect={onSelect}
      />
    ))
    const pressed = () => page.all('[aria-pressed=true]').map(b => b.textContent)
    expect(pressed()).toEqual(['5.00 CZK/pc5.00 CZK'])
    expect(page.text).toContain('-15%')
    expect(page.text).toContain('60')
    const [unavailable] = page.all('button:disabled')
    expect(unavailable?.dataset.tooltip).toBe('Too many pieces')
    await page.clickText('button', '2.00 CZK/pc')
    expect(onSelect).toHaveBeenCalledExactlyOnceWith(1000, 'Economy')
    quantity.set(Quantity.unsafe(1000))
    expect(pressed()).toEqual(['2.00 CZK/pc2.00 CZK'])
  })

  it('shows a skeleton while loading, and nothing when there is nothing to compare', () => {
    const status = ref<PriceMatrixStatus>({ _tag: 'Loading' })
    const page = mount(() => (
      <PriceMatrixView
        {...common}
        i18n={i18n()}
        status={status()}
        selectedQuantity={Quantity.one}
        onSelect={() => {}}
      />
    ))
    expect(page.find('[role=status]')).toBeDefined()
    status.set({ _tag: 'Ready', matrix: { ...matrix, rows: [] } })
    expect(page.container.children).toHaveLength(0)
  })

  it('the popup explains failures and closes by its button and backdrop, not by clicks inside', async () => {
    const onClose = vi.fn()
    const status = ref<PriceMatrixStatus>({ _tag: 'Failed', error: { _tag: 'NotACustomerSession' } })
    const page = mount(() => (
      <PriceMatrixModal
        {...common}
        i18n={i18n()}
        status={status()}
        selectedQuantity={Quantity.one}
        onSelect={() => {}}
        onClose={onClose}
      />
    ))
    expect(page.text).toContain('This requires signing in')
    status.set(ready)
    expect(page.find('[role=grid]')).toBeDefined()
    await page.click('[role=dialog]')
    expect(onClose).not.toHaveBeenCalled()
    await page.click('[aria-label=Close]')
    await page.click('.mp-modal-backdrop')
    expect(onClose).toHaveBeenCalledTimes(2)
  })
})

describe('company lookup', () => {
  const company = RegisteredCompany.parse({
    registrationNumber: '27074358',
    legalName: 'Asseco Central Europe, a.s.',
    active: true,
  })
  const setup = (answer: Result<RegisteredCompany, CompanyLookupError> = ok(company)) => {
    const lookup = vi.fn(async () => answer)
    const onFound = vi.fn()
    const controller = new CompanyLookupController(lookup, onFound)
    const page = mount(() => <CompanyLookupField controller={controller} i18n={i18n()} label="IČO" />)
    return { lookup, onFound, controller, page }
  }

  it('looks a complete number up by itself and fills the form once', async () => {
    const { lookup, onFound, page } = setup()
    const type = async (value: string) => {
      const input = page.get('input') as HTMLInputElement
      input.value = value
      input.dispatchEvent(new Event('input', { bubbles: true }))
      await new Promise(resolve => setTimeout(resolve, 0))
    }
    await type('2707')
    expect(lookup).not.toHaveBeenCalled()
    await type('27074358')
    expect(onFound).toHaveBeenCalledExactlyOnceWith(company)
    expect(page.text).toContain('Asseco Central Europe, a.s. — filled in from ARES')
    await type('270 74 358')
    expect(lookup).toHaveBeenCalledOnce()
    await type('270')
    expect(page.text).toContain('Enter the IČO')
  })

  it('reports a wrong check digit without asking the registry', async () => {
    const { lookup, controller, page } = setup()
    await controller.input('27074359')
    expect(lookup).not.toHaveBeenCalled()
    expect(page.text).toContain('not a valid IČO')
    controller.reset('1')
    expect(controller.status()._tag).toBe('Idle')
    expect((page.get('input') as HTMLInputElement).value).toBe('1')
  })

  it('leaves the form alone when the registry is down', async () => {
    const { onFound, controller, page } = setup(err({ _tag: 'RegistryUnavailable', detail: 'timeout' }))
    controller.query.set('27074358')
    await page.click('button')
    expect(onFound).not.toHaveBeenCalled()
    expect(page.text).toContain('ARES is not available right now')
  })
})

describe('ProductionNoteEditor', () => {
  it('adds, saves trimmed and keeps the editor open when saving failed', async () => {
    const handle = new ProductionNoteHandle()
    const onSave = vi.fn(async (_note: string | undefined) => false)
    const page = mount(() => (
      <ProductionNoteEditor
        handle={handle}
        noteKey="line-1"
        current={undefined}
        editable
        i18n={i18n()}
        onSave={onSave}
      />
    ))
    await page.click('.mp-production-note-add')
    await page.fill('textarea', '  Cut to size ')
    await page.clickText('button', 'Save')
    expect(onSave).toHaveBeenLastCalledWith('Cut to size')
    expect((page.get('textarea') as HTMLTextAreaElement).value).toBe('  Cut to size ')
    onSave.mockResolvedValue(true)
    await page.fill('textarea', '   ')
    await page.clickText('button', 'Save')
    expect(onSave).toHaveBeenLastCalledWith(undefined)
    expect(page.find('textarea')).toBeUndefined()
  })

  it('only shows a note that can no longer be edited', () => {
    const page = mount(() => (
      <ProductionNoteEditor
        handle={new ProductionNoteHandle()}
        noteKey="line-1"
        current="Fold"
        editable={false}
        i18n={i18n()}
        onSave={() => true}
      />
    ))
    expect(page.text).toContain('Fold')
    expect(page.find('button')).toBeUndefined()
  })
})

describe('DropZone', () => {
  const zoneOf = (state: () => UploadState = () => ({ _tag: 'Idle' })) => ({
    state,
    file: () => BrowserPickedFile.inMemory('card.pdf', new Uint8Array(1)),
    pick: vi.fn(),
    cancel: vi.fn(),
  })
  const common = { expectedTrim: Dimension2D.A6, componentKey: ComponentKey.Main, lang: 'En' as const }

  it('receives files while mounted and enabled only', () => {
    const disabled = ref(false)
    const upload = zoneOf()
    const page = mount(() => <DropZone {...common} zoneId="dz" upload={upload} i18n={i18n()} disabled={disabled()} />)
    const file = BrowserPickedFile.inMemory('a.pdf', new Uint8Array(1))
    FileDropRegistry.lookup('dz')?.(file)
    expect(upload.pick).toHaveBeenCalledWith(file)
    disabled.set(true)
    expect(FileDropRegistry.lookup('dz')).toBeUndefined()
    expect(page.get('[data-mp-dropzone]').dataset.mpDropzoneDisabled).toBe('true')
    disabled.set(false)
    expect(FileDropRegistry.lookup('dz')).toBeDefined()
    page.unmount()
    expect(FileDropRegistry.lookup('dz')).toBeUndefined()
  })

  it('shows progress with cancel, verification and why an upload failed', async () => {
    const state = ref<UploadState>({
      _tag: 'Uploading',
      progress: { sent: ByteSize.bytes(25), total: ByteSize.bytes(100) },
    })
    const upload = zoneOf(() => state())
    const page = mount(() => <DropZone {...common} zoneId="dz" upload={upload} i18n={i18n()} />)
    expect(page.get('[role=progressbar]').getAttribute('aria-valuenow')).toBe('25')
    await page.click('.mp-upload-cancel')
    expect(upload.cancel).toHaveBeenCalledOnce()
    state.set({ _tag: 'Verifying' })
    expect(page.text).toContain('Checking file…')
    state.set({ _tag: 'Failed', issue: { _tag: 'Unsafe' } })
    expect(page.get('[role=alert]').textContent).toContain('active content')
  })

  it('infers print specs from the file name and pixels', () => {
    const id = UploadId.random()
    const draft = toUploadPayload(demoDraftRgbFile(ComponentKey.Main, Dimension2D.A6), id, Dimension2D.A6)
    expect(draft).toMatchObject({ resolutionDpi: 150, bleedMm: 0, colorSpace: 'RGB', hasUnflattenedTransparency: true })
    const photo = {
      ...BrowserPickedFile.inMemory('photo.jpg', new Uint8Array(1), 'image/jpeg'),
      pixels: { width: 1748, height: 1240 },
    }
    // A landscape image of a portrait A6 at 300 DPI.
    expect(toUploadPayload(photo, id, Dimension2D.A6)).toMatchObject({ resolutionDpi: 300, bleedMm: 3 })
  })
})

describe('PreviewModal', () => {
  const revision = (n: number, format: string) => ({
    revisionNumber: n,
    file: {
      fileName: `v${n}.${format}`,
      original: { key: `art/${n}`, format, size: 2048, sha256: 'a'.repeat(64) },
    },
    extractedSpecs: {
      resolutionDpi: 300,
      trimSize: { width: '105', height: '148' },
      bleed: '3',
      colorSpace: 'CMYK',
      pageCount: 1,
      fontsEmbedded: true,
      hasUnflattenedTransparency: false,
    },
    preflight: {
      checks: [
        { kind: 'Bleed', outcome: { _tag: 'Passed' } },
        { kind: 'ColorSpace', outcome: { _tag: 'Warning', detail: 'RGB images' } },
      ],
      evaluatedAt: '2026-01-01T00:00:00Z',
    },
    uploadedAt: '2026-01-01T09:30:00Z',
  })
  const revisions = [revision(1, 'pdf'), revision(2, 'png')]
  const artwork = ArtworkSubmissionView.parse({
    id: 'art-1',
    owner: { _tag: 'Draft', shopper: { _tag: 'Guest', guestId: 'guest-1' } },
    componentKey: 'Main',
    versionIndex: 1,
    status: { _tag: 'PreflightPassed' },
    latestRevision: revisions[1],
    revisionCount: 2,
    revisions,
  })

  it('shows the latest revision, switches to older ones and closes', async () => {
    const handle = new PreviewModalHandle({ url: key => `https://files.example/${key}` })
    const onCopiedLink = vi.fn()
    const page = mount(() => <PreviewModal handle={handle} lang="En" onCopiedLink={onCopiedLink} />)
    expect(page.container.children).toHaveLength(0)
    handle.open(artwork, undefined, 'Business Cards')
    expect(page.get('h2').textContent).toBe('v2.png')
    expect(page.get('img').getAttribute('src')).toBe('https://files.example/art/2')
    expect(page.text).toContain('Business Cards · Main · 2')
    expect(page.text).toContain('RGB images')
    await page.clickText('button', 'v1 · v1.pdf')
    expect(page.get('h2').textContent).toBe('v1.pdf')
    expect(page.find('iframe')).toBeDefined()
    await page.clickText('button', 'Copy Link')
    expect(onCopiedLink).toHaveBeenCalledWith('https://files.example/art/1')
    await page.click('.mp-backdrop')
    expect(handle.state()).toBeUndefined()
  })
})
