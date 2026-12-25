import {
  AssetId,
  AssetStorage,
  type CreateSnapshotCmd,
  DesignAssetArea,
  DesignAssetRecord,
  type DesignDocument,
  DesignOps,
  type DesignServices,
  DesignTemplates,
  type GenerateProductionPdfCmd,
  type ImageAsset,
  type PdfRenderer,
  ProductionArea,
  ProductionOutputId,
  ProductionPdfDispatcher,
  ProductionProfiles,
  StubPdfRenderer,
} from '@mpb/design-core'
import {
  ArtworkId,
  type BlobStorage,
  ByteSize,
  Bytes,
  ComponentKey,
  CustomerId,
  createEventBus,
  DesignId,
  DesignSnapshotId,
  EmployeeId,
  err,
  GuestId,
  inMemoryBlobStorage,
  MediaType,
  NonEmptyString,
  OrderId,
  ok,
  Result,
  Sha256,
  type Shopper,
} from '@mpb/shared'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createMemoryDesignServices } from '../src/index.ts'

const guest: Shopper = { _tag: 'Guest', guestId: GuestId.unsafe('guest-1') }
const customer: Shopper = { _tag: 'Customer', customerId: CustomerId.unsafe('cust-1') }
const ctx = { language: 'En', year: 2027 } as const
const template = (key: string) => DesignTemplates.instantiate(DesignTemplates.find(key)!, ctx)
const card = template('bc-classic')
const sticker = DesignTemplates.blank(ctx, 'Sticker')
const utf8 = (s: string) => new TextEncoder().encode(s)

const makeEnv = (renderer?: PdfRenderer) => {
  const blobs = inMemoryBlobStorage()
  const events = createEventBus()
  const published = events.subscribe()
  return { ...createMemoryDesignServices({ blobs, events, renderer }), blobs, published }
}

const snapshotCmd = (n: string, designId: DesignId): CreateSnapshotCmd => ({
  snapshotId: DesignSnapshotId.unsafe(`snap-${n}`),
  designId,
  requester: customer,
  orderId: OrderId.unsafe(`ord-${n}`),
  lineIndex: 0,
  componentKey: ComponentKey.Main,
  artworkId: ArtworkId.unsafe(`art-${n}`),
})

/** Creates a design of the customer and freezes it for an order. */
const freeze = async (designs: DesignServices['designs'], n: string, name: string, document: DesignDocument) => {
  const id = DesignId.unsafe(`d-${n}`)
  Result.orThrow(await designs.create({ id, owner: customer, name, document }))
  return Result.orThrow(await designs.createSnapshot(snapshotCmd(n, id)))
}

const read = async (blobs: BlobStorage, key: Parameters<BlobStorage['open']>[0]) => {
  const content = Result.orThrow(await blobs.open(key))!
  return Buffer.from(await Bytes.collect(content.body)).toString('latin1')
}

describe('DesignService', () => {
  it('saves with optimistic revisions, rejects stale writes and foreign owners', async () => {
    const { designs } = makeEnv()
    const id = DesignId.unsafe('d-1')
    const create = (name: string) => designs.create({ id, owner: guest, name, document: card })
    const save = (expectedRevision: number, name: string) =>
      designs.save({ id, requester: guest, expectedRevision, name, document: card })
    expect(await create('My card')).toMatchObject(ok({ revision: 1 }))
    expect(await save(1, 'My card v2')).toMatchObject(ok({ revision: 2, name: 'My card v2' }))
    expect(await save(1, 'Stale')).toEqual(err({ _tag: 'RevisionConflict', id, expected: 1, actual: 2 }))
    expect(await designs.get(id, customer)).toEqual(err({ _tag: 'AccessDenied', id }))
    expect(await create('x')).toEqual(err({ _tag: 'AlreadyExists', id }))
    expect(await save(2, '  ')).toEqual(err({ _tag: 'InvalidName', name: '  ' }))
  })

  it('invalid documents are rejected with all errors', async () => {
    const document = {
      ...card,
      pages: card.pages.map(p => ({ ...p, elements: p.elements.map(e => ({ ...e, opacity: 3 })) })),
    }
    const res = await makeEnv().designs.create({ id: DesignId.unsafe('d-x'), owner: guest, name: 'x', document })
    if (res.ok || res.error._tag !== 'InvalidDocument') throw new Error(`Unexpected ${JSON.stringify(res)}`)
    expect(res.error.errors.length).toBeGreaterThanOrEqual(2)
  })

  it('guest designs and assets transfer to customer on sign-in, submitted designs are frozen and archived on delete', async () => {
    const { designs, blobs } = makeEnv()
    const id = DesignId.unsafe('d-2')
    const bytes = utf8('sample-photo')
    const sha256 = Sha256.digest(bytes)
    const storageKey = Result.orThrow(DesignAssetArea.assetKey(sha256))
    Result.orThrow(await blobs.put(storageKey, MediaType.Png, Bytes.streamOf(bytes)))
    const record = Result.orThrow(
      await designs.registerAsset({
        owner: guest,
        fileName: NonEmptyString.unsafe('photo.png'),
        storageKey,
        format: 'png',
        size: ByteSize.bytes(12),
        sha256,
        pixelWidth: 1200,
        pixelHeight: 800,
      }),
    )
    Result.orThrow(await designs.create({ id, owner: guest, name: 'Calendar', document: card }))
    // Privacy: the customer cannot see the guest's asset before the transfer
    expect(await designs.checkAssets(customer, [sha256])).toEqual({})
    expect((await designs.openAsset(record.id, customer)).ok).toBe(false)
    expect(await designs.transferDesigns(guest, customer)).toBe(1)
    expect(await designs.checkAssets(customer, [sha256])).toEqual({ [sha256]: record })
    const [, content] = Result.orThrow(await designs.openAsset(record.id, customer))
    expect(await Bytes.collect(content.body)).toEqual(bytes)
    expect((await designs.listByOwner(customer)).map(d => d.id)).toEqual([id])
    expect(await designs.listByOwner(guest)).toEqual([])
    const submitted = Result.orThrow(await designs.markSubmitted(id, customer, ArtworkId.unsafe('art-9')))
    expect(
      await designs.save({
        id,
        requester: customer,
        expectedRevision: submitted.revision,
        name: 'edit',
        document: card,
      }),
    ).toEqual(err({ _tag: 'NotEditable', id }))
    Result.orThrow(await designs.delete(id, customer))
    expect(await designs.listByOwner(customer)).toEqual([])
    expect(await designs.getForProduction(id)).toMatchObject(ok({ status: { _tag: 'Archived' } }))
  })

  it('createSnapshot rejects pending DeviceOnly photos and freezes uploaded designs immutably', async () => {
    const { designs, published } = makeEnv()
    const id = DesignId.unsafe('d-snap')
    const poster = template('poster-photo')
    const page = poster.pages[0]!
    const slot = DesignOps.firstEmptySlot(page)!
    const sha256 = Sha256.digest(utf8('hi-res-image'))
    const assetId = DesignAssetRecord.idForSha256(sha256)
    const local: ImageAsset = {
      id: assetId,
      fileName: 'hero.jpg',
      mimeType: 'image/jpeg',
      pixelWidth: 3000,
      pixelHeight: 2000,
      sizeBytes: 1024,
      sha256,
      storage: AssetStorage.DeviceOnly,
    }
    const docLocal = DesignOps.placeImage(DesignOps.addAsset(poster, local), page.id, slot, assetId)
    const key = Result.orThrow(DesignAssetArea.assetKey(sha256))
    const docUp = DesignOps.updateAssetStorage(docLocal, assetId, AssetStorage.Uploaded(key))
    const cmd = snapshotCmd('1', id)
    const save = async (expectedRevision: number, name: string) =>
      Result.orThrow(await designs.save({ id, requester: customer, expectedRevision, name, document: docUp }))

    Result.orThrow(await designs.create({ id, owner: customer, name: 'Hero Poster', document: docLocal }))
    expect(await designs.createSnapshot(cmd)).toEqual(
      err({ _tag: 'PendingAssetUploads', designId: id, assetIds: [assetId] }),
    )
    await save(1, 'Hero Poster')
    const snapshot = Result.orThrow(await designs.createSnapshot(cmd))
    // Later edits of the draft don't change the frozen snapshot
    await save(2, 'Hero Poster v2')
    const stored = Result.orThrow(await designs.getSnapshot(snapshot.id))
    expect(snapshot.sourceRevision).toBe(2)
    expect(stored).toMatchObject({ name: 'Hero Poster', document: DesignOps.pruneAssets(docUp) })
    expect(published.drain()).toMatchObject([
      { _tag: 'DesignSnapshotCreated', snapshotId: snapshot.id, orderId: cmd.orderId },
    ])
    expect(await designs.getAsset(AssetId.unsafe('img-none'), customer)).toMatchObject(err({ _tag: 'AssetNotFound' }))
  })
})

describe('DesignProductionService', () => {
  it('generates a combined PDF for RasterLink and split Print+Cut PDFs for Summa GoSign stored under production/', async () => {
    const { designs, production, blobs, published } = makeEnv()
    const snapshot = await freeze(designs, 'sticker', 'Logo Sticker', sticker)
    const generate = async (id: string, profileId: GenerateProductionPdfCmd['profileId']) =>
      Result.orThrow(
        await production.generate({
          outputId: ProductionOutputId.unsafe(id),
          snapshotId: snapshot.id,
          profileId,
          requestedBy: EmployeeId.unsafe('emp-1'),
        }),
      )
    const combined = await generate('out-rl', ProductionProfiles.MimakiRasterLink.id)
    const split = await generate('out-gs', ProductionProfiles.SummaGoSignSplit.id)
    expect(combined).toMatchObject({ status: { _tag: 'Ready' }, files: [{ role: 'Combined' }] })
    expect(ProductionArea.contains(combined.files[0]!.blobKey)).toBe(true)
    expect(split.status).toEqual({ _tag: 'Ready' })
    expect(split.files.map(f => f.role)).toEqual(['Print', 'Cut'])
    for (const role of ['Print', 'Cut'] as const) {
      const [file, content] = Result.orThrow(await production.openFile(split.id, role))
      expect(Buffer.from(await Bytes.collect(content.body)).toString('latin1')).toMatch(/^%PDF-1\.4/)
      expect(file.fileName).toMatch(new RegExp(`-${role.toLowerCase()}\\.pdf$`))
      expect(await read(blobs, file.blobKey)).toHaveLength(file.size)
    }
    expect(await production.openFile(split.id, 'Combined')).toMatchObject(err({ _tag: 'OutputFileNotFound' }))
    expect(await production.listByOrder(snapshot.orderId)).toHaveLength(2)
    expect(published.drain().filter(e => e._tag === 'ProductionPdfGenerated')).toHaveLength(2)
  })

  it.each<[string, PdfRenderer]>([
    ['fails', { render: async () => err('Ghostscript exited with code 1') }],
    ['throws', { render: () => Promise.reject(new Error('Ghostscript exited with code 1')) }],
  ])('marks the output Failed without losing the record when the renderer %s', async (_, renderer) => {
    const { designs, production } = makeEnv(renderer)
    const snapshot = await freeze(designs, 'fail', 'Card', card)
    const out = await production.generate({
      outputId: ProductionOutputId.unsafe('out-f'),
      snapshotId: snapshot.id,
      profileId: ProductionProfiles.GenericPressPdfX4.id,
    })
    expect(out).toMatchObject(ok({ status: { _tag: 'Failed', reason: 'Ghostscript exited with code 1' }, files: [] }))
  })

  it('enqueue persists Queued without rendering, and processQueued drains queued jobs', async () => {
    const whiteFlags: boolean[] = []
    const { designs, production } = makeEnv({
      render: req => {
        whiteFlags.push(req.includeWhiteUnderprint)
        return StubPdfRenderer.render(req)
      },
    })
    const snapshot = await freeze(designs, 'bg-q', 'Queued Sticker', sticker)
    const outputId = ProductionOutputId.unsafe('out-bg-q')
    const queued = await production.enqueue({
      outputId,
      snapshotId: snapshot.id,
      profileId: ProductionProfiles.MimakiRasterLink.id,
      includeWhiteUnderprint: true,
    })
    expect(queued).toMatchObject(ok({ status: { _tag: 'Queued' }, files: [], includeWhiteUnderprint: true }))
    expect(whiteFlags).toEqual([])
    expect(await production.processQueued()).toEqual({ processed: 1, ready: 1, failed: 0 })
    expect(whiteFlags).toEqual([true])
    expect(await production.processQueued()).toEqual({ processed: 0, ready: 0, failed: 0 })
    const ready = Result.orThrow(await production.getOutput(outputId))
    expect(ready.status).toEqual({ _tag: 'Ready' })
    expect(ready.files).toHaveLength(1)
    expect(ready.completedAt).toBeDefined()
  })
})

describe('StubPdfRenderer', () => {
  it('writes one page per design page with the format boxes and a consistent xref table', async () => {
    const { designs } = makeEnv()
    const snapshot = await freeze(designs, 'pdf', 'Vizitka (č. 1)', card)
    const [file] = Result.orThrow(
      await StubPdfRenderer.render({
        snapshot,
        profile: ProductionProfiles.GenericPressPdfX4,
        assets: {},
        includeWhiteUnderprint: false,
      }),
    )
    const pdf = Buffer.from(file!.bytes).toString('latin1')
    expect(pdf).toContain(`/Count ${card.pages.length}`)
    expect(pdf.match(/\/Type \/Page /g)).toHaveLength(card.pages.length)
    const pt = (mm: number) => ((mm * 72) / 25.4).toFixed(2)
    const { trimWidthMm: w, trimHeightMm: h, bleedMm: b } = card.format
    expect(pdf).toContain(`/MediaBox [0 0 ${pt(w + 2 * b)} ${pt(h + 2 * b)}]`)
    expect(pdf).toContain(`/TrimBox [${pt(b)} ${pt(b)} ${pt(b + w)} ${pt(b + h)}]`)
    const xref = Number(/startxref\n(\d+)/.exec(pdf)![1])
    expect(pdf.startsWith('xref', xref)).toBe(true)
    const offsets = [...pdf.slice(xref).matchAll(/^(\d{10}) 00000 n/gm)].map(m => Number(m[1]))
    for (const [i, offset] of offsets.entries()) expect(pdf.startsWith(`${i + 1} 0 obj`, offset)).toBe(true)
  })
})

describe('ProductionPdfDispatcher', () => {
  afterEach(() => vi.restoreAllMocks())

  it('recovers stale jobs, keeps draining after a round that throws and stops on abort', async () => {
    vi.spyOn(console, 'warn').mockImplementation(() => {})
    const errors = vi.spyOn(console, 'error').mockImplementation(() => {})
    const { production } = makeEnv()
    const abort = new AbortController()
    let rounds = 0
    const recoverStaleGenerating = vi.fn(async () => 1)
    await ProductionPdfDispatcher.loop(
      {
        ...production,
        recoverStaleGenerating,
        processQueued: async () => {
          rounds++
          if (rounds === 1) throw new Error('database is down')
          if (rounds === 3) abort.abort()
          return { processed: 0, ready: 0, failed: 0 }
        },
      },
      abort.signal,
      1,
    )
    expect(rounds).toBe(3)
    expect(recoverStaleGenerating).toHaveBeenCalledOnce()
    expect(errors).toHaveBeenCalledOnce()
  })
})
