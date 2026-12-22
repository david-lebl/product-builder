import {
  ArtworkOwner,
  type ArtworkService,
  ArtworkStoragePolicy,
  type ArtworkSubmissionView,
  AssetFileMetadata,
  type ExtractedFileSpecs,
  type FileUpload,
  PartNumber,
  PreflightRequirement,
  type UploadArtworkCmd,
  type Uploader,
  UploadId,
  UploadOwner,
  UploadParts,
  type UploadPurpose,
  type UploadTicket,
} from '@mpb/artwork-core'
import { createArtworkService, type StagedUploadRepository, StagedUploadState } from '@mpb/artwork-core/ports'
import {
  ArtworkId,
  BlobKey,
  type BlobStorage,
  ByteSize,
  Bytes,
  ComponentKey,
  CustomerId,
  createEventBus,
  DesignId,
  DesignSnapshotId,
  Dimension2D,
  type DirectUploads,
  EmployeeId,
  err,
  FileFormat,
  GuestId,
  Instant,
  inMemoryBlobStorage,
  MediaType,
  NonEmptyString,
  NonNegativeMm,
  OrderId,
  ok,
  Result,
  Sha256,
  Shopper,
} from '@mpb/shared'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createMemoryArtworkRepository, createMemoryStagedUploadRepository } from '../src/index.ts'

// ── Fixtures ─────────────────────────────────────────────────────────────────

const a5 = PreflightRequirement.make({
  expectedTrimSize: Dimension2D.A5,
  requiredBleed: NonNegativeMm.unsafe(3),
  expectedPageCount: 2,
})
const goodSpecs: ExtractedFileSpecs = {
  resolutionDpi: 300,
  trimSize: Dimension2D.rotated(Dimension2D.A5),
  bleed: NonNegativeMm.unsafe(3),
  colorSpace: 'CMYK',
  pageCount: 2,
  fontsEmbedded: true,
  hasUnflattenedTransparency: false,
}
const badSpecs: ExtractedFileSpecs = { ...goodSpecs, resolutionDpi: 120, pageCount: 1 }

const utf8 = (s: string) => new TextEncoder().encode(s)
const sizeOf = (bytes: Uint8Array) => ByteSize.bytes(bytes.length)
const key = BlobKey.unsafe
const stagingKey = (id: UploadId) => key(`staging/${id}`)
const partKey = (id: UploadId, n: number) => key(`staging/${id}.part${n}`)
const part = PartNumber.unsafe
const artId = ArtworkId.unsafe

const pdf = utf8(`%PDF-1.7\n${'x'.repeat(5000)}\n%%EOF`)
const png = Uint8Array.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, ...Array(200).fill(1)])
const html = utf8('<html><script>alert(1)</script></html>')
/** The HTML padded to exactly `size` bytes. */
const htmlOf = (size: number) => Bytes.concat([html, new Uint8Array(size - html.length).fill(32)])

const guestShopper = Shopper.Guest(GuestId.unsafe('guest-1'))
const guest = UploadOwner.Shopper(guestShopper)
const other = UploadOwner.Shopper(Shopper.Guest(GuestId.unsafe('guest-2')))
const operator = EmployeeId.unsafe('emp-prepress')
const orderLine = ArtworkOwner.OrderLineRef(OrderId.unsafe('ord-1'), 0)
const draft = ArtworkOwner.Draft(guestShopper)

/** Parts of 4 KiB (the least that still holds a whole format sniff). */
const partSize = FileFormat.SniffBytes
const smallParts: ArtworkStoragePolicy = { ...ArtworkStoragePolicy.default, uploadPartSize: ByteSize.bytes(partSize) }
/** A PDF of three parts (two full ones and a 1000-byte rest). */
const pdf3 = utf8(`%PDF-1.7\n${'y'.repeat(2 * partSize + 1000 - 15)}\n%%EOF`)

// ── Test adapters ────────────────────────────────────────────────────────────

/** Presigns fake URLs; the test then plays the client by writing the bytes straight into the store. */
const fakeDirectUploads: DirectUploads = {
  presignUpload: async (k, size, expiresAt) =>
    ok({ method: 'PUT', url: `https://store.example/${k}`, headers: { 'x-size': String(size) }, expiresAt }),
}

type Hook = (key: BlobKey, uploads: StagedUploadRepository, store: BlobStorage) => Promise<unknown>

/** `beforePut` / `afterOpen` run around the service's store calls, to interleave a "concurrent" request or client. */
function env(
  o: { policy?: ArtworkStoragePolicy; direct?: boolean; failSaves?: boolean; beforePut?: Hook; afterOpen?: Hook } = {},
) {
  const bus = createEventBus()
  const repo = createMemoryArtworkRepository()
  const uploads = createMemoryStagedUploadRepository()
  const store = inMemoryBlobStorage()
  const opened: BlobKey[] = []
  const hooked: BlobStorage = {
    ...store,
    put: async (k, type, body) => {
      await o.beforePut?.(k, uploads, store)
      return store.put(k, type, body)
    },
    open: async k => {
      opened.push(k)
      const content = await store.open(k)
      await o.afterOpen?.(k, uploads, store)
      return content
    },
  }
  const svc = createArtworkService({
    repo: o.failSaves
      ? {
          ...repo,
          save: async () => {
            throw new Error('database down')
          },
        }
      : repo,
    uploads,
    eventBus: bus,
    blobs: hooked,
    policy: o.policy ?? ArtworkStoragePolicy.default,
    directUploads: o.direct ? fakeDirectUploads : undefined,
  })
  const exists = async (...keys: BlobKey[]) =>
    Promise.all(keys.map(async k => Result.orThrow(await store.stat(k)) !== undefined))
  const read = async (k: BlobKey) => Bytes.collect(Result.orThrow(await store.open(k))!.body)
  const write = async (k: BlobKey, bytes: Uint8Array) =>
    Result.orThrow(await store.put(k, MediaType.OctetStream, Bytes.streamOf(bytes)))
  return { svc, bus, store, uploads, opened, exists, read, write }
}
type Env = ReturnType<typeof env>

const beginning = (
  svc: ArtworkService,
  bytes: Uint8Array,
  owner = guest,
  purpose: UploadPurpose = 'Original',
  uploader: Uploader = 'Standard',
) => svc.beginUpload({ owner, purpose, fileName: NonEmptyString.unsafe('flyer.pdf'), size: sizeOf(bytes), uploader })
const begin = async (e: Env, bytes: Uint8Array, owner?: UploadOwner, purpose?: UploadPurpose) =>
  Result.orThrow(await beginning(e.svc, bytes, owner, purpose))

const partsOf = (ticket: UploadTicket): UploadParts => {
  if (ticket.target._tag !== 'ThroughApi') throw new Error('not a through-API upload')
  return UploadParts.make(ticket.size, ticket.target.partSize)
}
const send = (e: Env, id: UploadId, bytes: Uint8Array, n = 0, owner = guest) =>
  e.svc.receiveUpload(id, owner, part(n), Bytes.streamOf(bytes))
/** Sends part `n` of `bytes` as `ticket`'s parts slice it. */
const sendPart = (e: Env, ticket: UploadTicket, bytes: Uint8Array, n: number, owner = guest) => {
  const parts = partsOf(ticket)
  const offset = UploadParts.offsetOf(parts, part(n))
  return send(e, ticket.id, bytes.subarray(offset, offset + parts.partSize), n, owner)
}
/** Sends every part through the API, in order. */
const sendAll = async (e: Env, ticket: UploadTicket, bytes: Uint8Array, owner = guest) => {
  for (const n of UploadParts.all(partsOf(ticket))) {
    const progress = Result.orThrow(await sendPart(e, ticket, bytes, n, owner))
    if (progress._tag === 'Complete') return progress.upload
  }
  throw new Error('incomplete upload')
}
/** Begins an upload and sends its bytes through the API. */
const stage = async (e: Env, bytes: Uint8Array = pdf, purpose: UploadPurpose = 'Original') => {
  const ticket = await begin(e, bytes, guest, purpose)
  await sendAll(e, ticket, bytes)
  return ticket.id
}

const uploading = (e: Env, id: string, file: FileUpload, change: Partial<UploadArtworkCmd> = {}) =>
  e.svc.upload({
    artworkId: artId(id),
    owner: draft,
    componentKey: ComponentKey.Main,
    file,
    extractedSpecs: goodSpecs,
    requirement: a5,
    uploader: 'Standard',
    uploadedBy: guest,
    ...change,
  })
const upload = async (e: Env, id: string, file: FileUpload, change?: Partial<UploadArtworkCmd>) =>
  Result.orThrow(await uploading(e, id, file, change))
/** Stages a PDF and uploads it as a new artwork. */
const uploadPdf = async (e: Env, id: string, owner: ArtworkOwner, extractedSpecs = goodSpecs) =>
  upload(e, id, { original: await stage(e) }, { owner, extractedSpecs })
const revise = (e: Env, id: string, original: UploadId, uploader: Uploader = 'Standard') =>
  e.svc.uploadRevision({
    artworkId: artId(id),
    file: { original },
    extractedSpecs: goodSpecs,
    requirement: a5,
    uploader,
    uploadedBy: guest,
  })

const filesOf = (v: ArtworkSubmissionView) => AssetFileMetadata.storedFiles(v.latestRevision.file).map(f => f.key)
const rejected = (reason: string) => ({ ok: false, error: { _tag: 'FileRejected', reason: { _tag: reason } } })
const uploadNotFound = (id: UploadId) => err({ _tag: 'UploadNotFound', id })
const partStored = (id: UploadId, next: number) => ok({ _tag: 'PartStored', id, next })

afterEach(() => {
  vi.useRealTimers()
})

// ── Specs ────────────────────────────────────────────────────────────────────

describe('review workflow', () => {
  it('approval is blocked on failed preflight unless overridden; revisions keep an immutable history', async () => {
    const e = env()
    const events = e.bus.subscribe()
    const id = artId('art-1')
    const v1 = await uploadPdf(e, id, orderLine, badSpecs)
    const blocked = await e.svc.approve(id, operator, false)
    const changes = Result.orThrow(await e.svc.requestChanges(id, NonEmptyString.unsafe('Please add 3mm bleed')))
    const v2 = Result.orThrow(await revise(e, id, await stage(e)))
    const approved = Result.orThrow(await e.svc.approve(id, operator))
    const noMore = await revise(e, id, await stage(e))

    expect(v1.status._tag).toBe('PreflightFailed')
    expect(blocked).toEqual(err({ _tag: 'CannotApproveFailedPreflight', id }))
    expect(changes.status._tag).toBe('ChangesRequested')
    expect(v2.status._tag).toBe('PreflightPassed')
    expect(v2.revisionCount).toBe(2)
    expect(v2.revisions.map(r => r.revisionNumber)).toEqual([1, 2])
    expect(v2.createdAt).toBe(v1.latestRevision.uploadedAt)
    expect(approved.status._tag).toBe('OperatorApproved')
    expect(noMore).toMatchObject({ ok: false, error: { _tag: 'AlreadyFinalized' } })
    expect(events.drain().map(x => x._tag)).toEqual([
      'ArtworkUploaded',
      'ArtworkChangesRequested',
      'ArtworkUploaded',
      'ArtworkApproved',
    ])
  })

  it('a failed preflight can be overridden, a rejected artwork cannot be approved', async () => {
    const e = env()
    await uploadPdf(e, 'art-o', orderLine, badSpecs)
    expect(await e.svc.approve(artId('art-o'), operator, true)).toMatchObject({ ok: true })
    await uploadPdf(e, 'art-r', orderLine)
    await e.svc.reject(artId('art-r'), operator, NonEmptyString.unsafe('Wrong product'))
    expect(await e.svc.approve(artId('art-r'), operator, true)).toMatchObject({
      error: { _tag: 'AlreadyFinalized', status: { _tag: 'Rejected' } },
    })
  })

  it('runPreflight re-evaluates the latest revision', async () => {
    const e = env()
    await uploadPdf(e, 'art-p', orderLine)
    const strict = { ...a5, minResolutionDpi: 1000 }
    const view = Result.orThrow(await e.svc.runPreflight(artId('art-p'), strict))
    expect(view.status._tag).toBe('PreflightFailed')
    expect(view.latestRevision.preflight?.checks[0]?.outcome._tag).toBe('Failed')
  })

  it('requestChanges and reject announce distinct events carrying the component', async () => {
    const e = env()
    const events = e.bus.subscribe()
    await uploadPdf(e, 'art-review-1', orderLine)
    await uploadPdf(e, 'art-review-2', orderLine)
    await e.svc.requestChanges(artId('art-review-1'), NonEmptyString.unsafe('Add bleed'))
    await e.svc.reject(artId('art-review-2'), operator, NonEmptyString.unsafe('Wrong product'))
    expect(events.drain().slice(2)).toMatchObject([
      { _tag: 'ArtworkChangesRequested', artworkId: 'art-review-1', componentKey: 'main', notes: 'Add bleed' },
      { _tag: 'ArtworkRejected', artworkId: 'art-review-2', rejectedBy: operator, reason: 'Wrong product' },
    ])
  })

  it('uploadRevision caps revisions per uploader tier (not for staff); a capped revision claims nothing', async () => {
    const base = ArtworkStoragePolicy.default
    const e = env({ policy: { ...base, standard: { ...base.standard, maxRevisionsPerArtwork: 2 } } })
    const id = artId('art-capped')
    await uploadPdf(e, id, orderLine)
    const second = Result.orThrow(await revise(e, id, await stage(e)))
    const u3 = await stage(e)
    const third = await revise(e, id, u3)
    expect(second.revisionCount).toBe(2)
    expect(third).toEqual(err({ _tag: 'TooManyRevisions', id, max: 2 }))
    expect(await e.exists(stagingKey(u3))).toEqual([true])
    expect(await e.uploads.find(u3)).toBeDefined()
    const byStaff = Result.orThrow(await revise(e, id, u3, 'Staff'))
    expect(byStaff.revisionCount).toBe(3)
    expect(filesOf(byStaff)).toEqual([`artwork/art-capped/r3-${u3}`])
  })
})

describe('claiming uploads', () => {
  it('begin → receive → upload: the verified file moves from staging to an unguessable artwork key', async () => {
    const e = env()
    const ticket = await begin(e, pdf)
    const received = await sendAll(e, ticket, pdf)
    const staged = Result.orThrow(await e.store.stat(stagingKey(ticket.id)))
    const view = await upload(e, 'art-happy', { original: ticket.id })
    const { file } = view.latestRevision

    expect(ticket.target).toEqual({ _tag: 'ThroughApi', partSize: ArtworkStoragePolicy.default.uploadPartSize })
    expect(ticket.size).toBe(pdf.length)
    expect(UploadId.of(ticket.id).ok).toBe(true)
    expect(ticket.id).toHaveLength(36)
    expect(ticket.expiresAt > Instant.plus(Instant.now(), 23 * 3600_000)).toBe(true)
    expect(received.content).toEqual({ format: 'pdf', size: pdf.length, sha256: Sha256.digest(pdf) })
    expect(staged?.contentType).toBe(MediaType.OctetStream)
    const target = key(`artwork/art-happy/r1-${ticket.id}`)
    expect(file).toEqual({ fileName: 'flyer.pdf', original: { key: target, ...received.content } })
    expect(AssetFileMetadata.previewOrOriginal(file)).toEqual(file.original)
    expect(Result.orThrow(await e.store.stat(target))?.contentType).toBe(MediaType.Pdf)
    expect(await e.read(target)).toEqual(pdf)
    expect(await e.exists(stagingKey(ticket.id))).toEqual([false])
    expect(await e.uploads.find(ticket.id)).toBeUndefined()
    expect(await uploading(e, 'art-again', { original: ticket.id })).toEqual(uploadNotFound(ticket.id))
  })

  it('a preview upload is claimed alongside the original; purposes cannot be swapped', async () => {
    const e = env()
    const original = await stage(e)
    const preview = await stage(e, png, 'Preview')
    expect(await uploading(e, 'art-swap', { original: preview, preview: original })).toEqual(
      err({ _tag: 'UploadPurposeMismatch', id: preview, expected: 'Original' }),
    )
    expect(await uploading(e, 'art-swap', { original, preview: original })).toEqual(
      err({ _tag: 'UploadPurposeMismatch', id: original, expected: 'Preview' }),
    )
    const view = await upload(e, 'art-prev', { original, preview })
    const { file } = view.latestRevision
    expect(file.preview?.format).toBe('png')
    expect(AssetFileMetadata.previewOrOriginal(file).key).toBe(`artwork/art-prev/r1-${preview}`)
    expect(await e.exists(...filesOf(view))).toEqual([true, true])
  })

  it('only the owner may claim; a claim refused by the aggregate leaves the upload claimable', async () => {
    const e = env()
    const original = await stage(e)
    const target = `artwork/art-x/r1-${original}`
    expect(await uploading(e, 'art-x', { original }, { uploadedBy: other })).toEqual(uploadNotFound(original))
    expect(await uploading(e, 'art-x', { original }, { versionIndex: 0 })).toEqual(
      err({ _tag: 'InvalidVersionIndex', versionIndex: 0 }),
    )
    expect(await e.exists(stagingKey(original), key(target))).toEqual([true, false])
    expect(filesOf(await upload(e, 'art-x', { original }))).toEqual([target])
  })

  it('when recording the submission fails, the bytes move back and the upload stays claimable', async () => {
    const e = env({ failSaves: true })
    const original = await stage(e)
    await expect(uploading(e, 'art-fail', { original })).rejects.toThrow('database down')
    expect(await e.exists(key(`artwork/art-fail/r1-${original}`), stagingKey(original))).toEqual([false, true])
    expect((await e.uploads.find(original))?.state._tag).toBe('Received')
  })

  it("an upload reserved by another claim cannot be claimed; the claim's other uploads are released", async () => {
    const e = env()
    const original = await stage(e)
    const preview = await stage(e, png, 'Preview')
    const busy = (await e.uploads.find(preview))!.state
    if (busy._tag !== 'Received') throw new Error(`not received: ${busy._tag}`)
    await e.uploads.transition(preview, busy, StagedUploadState.Claiming(busy.content))
    expect(await uploading(e, 'art-race', { original, preview })).toEqual(uploadNotFound(preview))
    expect((await e.uploads.find(original))?.state._tag).toBe('Received')
    expect((await upload(e, 'art-race', { original })).latestRevision.file.preview).toBeUndefined()
  })

  it('of two concurrent claims of one upload only one wins', async () => {
    const e = env()
    const original = await stage(e)
    const results = await Promise.all(['art-a', 'art-b'].map(id => uploading(e, id, { original })))
    expect(results.filter(r => r.ok)).toHaveLength(1)
    expect(results.find(r => !r.ok)).toEqual(uploadNotFound(original))
  })

  it('a through-API upload that never completed is never verified from the store at claim time', async () => {
    const e = env({ policy: smallParts })
    const { id } = await begin(e, pdf3)
    await send(e, id, pdf3.subarray(0, partSize))
    // Bytes appear under the staging key without the parts having been received.
    await e.write(stagingKey(id), pdf3)
    expect(await uploading(e, 'art-early', { original: id })).toEqual(err({ _tag: 'UploadNotReceived', id }))
  })
})

describe('direct uploads', () => {
  it('bytes go straight to the store and are verified when claimed; parts are refused', async () => {
    const e = env({ direct: true })
    const ticket = await begin(e, pdf)
    const original = ticket.id
    expect(ticket.target).toMatchObject({
      _tag: 'Direct',
      request: { url: `https://store.example/staging/${original}`, expiresAt: ticket.expiresAt },
    })
    expect(await send(e, original, pdf)).toEqual(err({ _tag: 'UploadTransferMismatch', id: original }))
    expect(await uploading(e, 'art-direct', { original })).toEqual(err({ _tag: 'UploadNotReceived', id: original }))
    // The client PUTs the bytes to the presigned URL:
    await e.write(stagingKey(original), pdf)
    expect((await upload(e, 'art-direct', { original })).latestRevision.file.original).toEqual({
      key: `artwork/art-direct/r1-${original}`,
      format: 'pdf',
      size: pdf.length,
      sha256: Sha256.digest(pdf),
    })

    const bad = (await begin(e, pdf)).id
    await e.write(stagingKey(bad), htmlOf(pdf.length))
    expect(await uploading(e, 'art-bad', { original: bad })).toMatchObject(rejected('UnsupportedFormat'))
    const leftovers = [key(`artwork/art-bad/r1-${bad}`), stagingKey(bad), key(`staging/${bad}.claimed`)]
    expect(await e.exists(...leftovers)).toEqual([false, false, false])
    // The client may upload a corrected file to its URL and claim again.
    await e.write(stagingKey(bad), pdf)
    expect((await upload(e, 'art-bad', { original: bad })).latestRevision.file.original.sha256).toBe(Sha256.digest(pdf))
  })

  it('bytes swapped at the upload URL after verification are never promoted', async () => {
    const e = env({
      direct: true,
      // The client re-uploads to its (now empty) URL right after the server read the quarantined copy.
      afterOpen: async (opened, _, store) => {
        if (opened.endsWith('.claimed'))
          await store.put(
            key(opened.replace('.claimed', '')),
            MediaType.OctetStream,
            Bytes.streamOf(htmlOf(pdf.length)),
          )
      },
    })
    const { id } = await begin(e, pdf)
    await e.write(stagingKey(id), pdf)
    const { original } = (await upload(e, 'art-swap', { original: id })).latestRevision.file
    expect(await e.read(original.key)).toEqual(pdf)
    expect(original.sha256).toBe(Sha256.digest(pdf))
    // The swapped object was never used, and is deleted with the claimed upload's leftovers.
    expect(await e.exists(stagingKey(id))).toEqual([false])
  })
})

describe('receiving uploads', () => {
  it("beginUpload refuses empty files and sizes over the uploader's limit for the purpose", async () => {
    const { svc } = env()
    const p = ArtworkStoragePolicy.default
    const begin = (size: ByteSize, purpose: UploadPurpose, uploader: Uploader) =>
      svc.beginUpload({ owner: guest, purpose, fileName: NonEmptyString.unsafe('f.pdf'), size, uploader })
    const [mib3, mib51] = [ByteSize.mib(3), ByteSize.mib(51)]
    expect(await begin(ByteSize.zero, 'Original', 'Standard')).toEqual(
      err({ _tag: 'FileRejected', reason: { _tag: 'Empty' } }),
    )
    expect(await begin(mib51, 'Original', 'Standard')).toEqual(
      err({ _tag: 'FileTooLarge', size: mib51, max: p.standard.maxFileBytes }),
    )
    expect((await begin(mib51, 'Original', 'B2b')).ok).toBe(true)
    expect(await begin(mib3, 'Preview', 'Staff')).toEqual(
      err({ _tag: 'FileTooLarge', size: mib3, max: p.maxPreviewBytes }),
    )
  })

  it('refuses other owners, wrong formats and size mismatches — and keeps nothing it refused', async () => {
    const e = env()
    const { id } = await begin(e, pdf)
    const unknown = UploadId.unsafe(`upl_${'0'.repeat(32)}`)
    expect(await send(e, id, pdf, 0, other)).toEqual(uploadNotFound(id))
    expect(await send(e, unknown, pdf)).toEqual(uploadNotFound(unknown))
    expect(await send(e, id, pdf.subarray(0, 100))).toEqual(
      err({ _tag: 'FileRejected', reason: { _tag: 'SizeMismatch', declared: pdf.length, received: 100 } }),
    )
    const htmlId = (await begin(e, html)).id
    expect(await send(e, htmlId, html)).toMatchObject(rejected('UnsupportedFormat'))
    for (const u of [id, htmlId]) expect(await e.exists(stagingKey(u), partKey(u, 0))).toEqual([false, false])
    expect(await send(e, id, pdf)).toMatchObject({ value: { _tag: 'Complete', upload: { id } } })
    expect(await send(e, id, pdf, 0, other)).toEqual(uploadNotFound(id))
    const early = (await begin(e, pdf)).id
    expect(await uploading(e, 'art-early', { original: early })).toEqual(err({ _tag: 'UploadNotReceived', id: early }))
  })

  it('expired uploads can be neither received nor claimed, and are purged with their bytes', async () => {
    const e = env({ policy: { ...ArtworkStoragePolicy.default, uploadTtl: 0 }, direct: true })
    const { id } = await begin(e, pdf)
    expect(await send(e, id, pdf)).toEqual(err({ _tag: 'UploadExpired', id }))
    await e.write(stagingKey(id), pdf)
    expect(await uploading(e, 'art-late', { original: id })).toEqual(err({ _tag: 'UploadExpired', id }))
    expect(await e.svc.purgeExpiredUploads()).toBe(1)
    expect(await e.exists(stagingKey(id))).toEqual([false])
    expect(await e.uploads.find(id)).toBeUndefined()

    const fresh = env()
    const live = await stage(fresh)
    expect(await fresh.svc.purgeExpiredUploads()).toBe(0)
    expect(await fresh.uploads.find(live)).toBeDefined()
  })

  it("an owner may have only so many open uploads; expired and other owners' uploads do not count", async () => {
    const two = { ...ArtworkStoragePolicy.default, maxOpenUploads: 2 }
    const e = env({ policy: two })
    await begin(e, pdf)
    await begin(e, pdf)
    expect(await beginning(e.svc, pdf)).toEqual(err({ _tag: 'TooManyOpenUploads', max: 2 }))
    expect((await beginning(e.svc, pdf, other)).ok).toBe(true)
    const lapsed = env({ policy: { ...two, uploadTtl: 0 } })
    await begin(lapsed, pdf)
    await begin(lapsed, pdf)
    expect((await beginning(lapsed.svc, pdf)).ok).toBe(true)
  })

  it('a one-part upload is promoted by moving its verified part, without reading it back', async () => {
    const e = env()
    const ticket = await begin(e, pdf)
    const { id } = ticket
    const content = { format: 'pdf', size: pdf.length, sha256: Sha256.digest(pdf) }
    expect(UploadParts.count(partsOf(ticket))).toBe(1)
    expect(await sendPart(e, ticket, pdf, 0)).toEqual(
      ok({ _tag: 'Complete', upload: { id, fileName: 'flyer.pdf', content } }),
    )
    expect(e.opened).toEqual([])
    expect(await e.exists(partKey(id, 0))).toEqual([false])
    expect(await e.read(stagingKey(id))).toEqual(pdf)
  })
})

describe('multi-part uploads', () => {
  const allParts = (id: UploadId) => [0, 1, 2].map(n => partKey(id, n))

  it('stores parts one by one; the last assembles and verifies the whole file, and the parts go', async () => {
    const e = env({ policy: smallParts })
    const ticket = await begin(e, pdf3)
    const { id } = ticket
    expect(UploadParts.count(partsOf(ticket))).toBe(3)
    expect(await sendPart(e, ticket, pdf3, 0)).toEqual(partStored(id, 1))
    expect(await sendPart(e, ticket, pdf3, 1)).toEqual(partStored(id, 2))
    for (const n of [0, 1]) expect(Result.orThrow(await e.store.stat(partKey(id, n)))?.size).toBe(partSize)
    const content = { format: 'pdf', size: pdf3.length, sha256: Sha256.digest(pdf3) }
    expect(await sendPart(e, ticket, pdf3, 2)).toEqual(
      ok({ _tag: 'Complete', upload: { id, fileName: 'flyer.pdf', content } }),
    )
    expect(await e.exists(...allParts(id))).toEqual([false, false, false])
    expect(await e.read(stagingKey(id))).toEqual(pdf3)
    const view = await upload(e, 'art-parts', { original: id })
    expect(view.latestRevision.file.original.sha256).toBe(content.sha256)
  })

  it('parts arrive in order; the previous part may be sent again', async () => {
    const e = env({ policy: smallParts })
    const ticket = await begin(e, pdf3)
    const { id } = ticket
    const unexpected = (n: number, expected: number) => err({ _tag: 'UnexpectedPart', id, part: n, expected })
    expect(await sendPart(e, ticket, pdf3, 1)).toEqual(unexpected(1, 0))
    await sendPart(e, ticket, pdf3, 0)
    expect(await sendPart(e, ticket, pdf3, 2)).toEqual(unexpected(2, 1))
    expect(await sendPart(e, ticket, pdf3, 0)).toEqual(partStored(id, 1))
    await sendPart(e, ticket, pdf3, 1)
    expect(await sendPart(e, ticket, pdf3, 1)).toEqual(partStored(id, 2))
    expect(await send(e, id, pdf3.subarray(0, 10), 3)).toEqual(unexpected(3, 2))
    expect(await sendPart(e, ticket, pdf3, 2)).toMatchObject({ value: { _tag: 'Complete' } })
    expect(await sendPart(e, ticket, pdf3, 1)).toEqual(err({ _tag: 'UploadAlreadyReceived', id }))
  })

  it('a part of the wrong size is refused and not kept', async () => {
    const e = env({ policy: smallParts })
    const ticket = await begin(e, pdf3)
    const { id } = ticket
    const mismatch = (declared: number, received: number) =>
      err({ _tag: 'FileRejected', reason: { _tag: 'SizeMismatch', declared, received } })
    expect(await send(e, id, pdf3.subarray(0, partSize - 1))).toEqual(mismatch(partSize, partSize - 1))
    expect(await e.exists(partKey(id, 0))).toEqual([false])
    await sendPart(e, ticket, pdf3, 0)
    expect(await send(e, id, pdf3.subarray(partSize, 2 * partSize + 1), 1)).toEqual(mismatch(partSize, partSize + 1))
    expect(await e.exists(partKey(id, 1))).toEqual([false])
    expect(await sendPart(e, ticket, pdf3, 1)).toEqual(partStored(id, 2))
    expect(await send(e, id, pdf3.subarray(2 * partSize + 1), 2)).toEqual(mismatch(1000, 999))
    expect((await e.uploads.find(id))?.state).toEqual(StagedUploadState.Receiving(part(2)))
  })

  it('a wrong file type is refused with the first part', async () => {
    const e = env({ policy: smallParts })
    const fake = htmlOf(html.length + 2 * partSize)
    const ticket = await begin(e, fake)
    expect(await sendPart(e, ticket, fake, 0)).toMatchObject(rejected('UnsupportedFormat'))
    expect(await e.exists(partKey(ticket.id, 0))).toEqual([false])
    expect(await sendPart(e, ticket, fake, 1)).toEqual(
      err({ _tag: 'UnexpectedPart', id: ticket.id, part: 1, expected: 0 }),
    )
  })

  it('a file refused once assembled discards its parts and starts over', async () => {
    const e = env({ policy: smallParts })
    const svg = utf8(
      `<svg xmlns="http://www.w3.org/2000/svg">${' '.repeat(2 * partSize)}<script>alert(1)</script></svg>`,
    )
    const ticket = await begin(e, svg)
    const { id } = ticket
    await sendPart(e, ticket, svg, 0)
    await sendPart(e, ticket, svg, 1)
    expect(await sendPart(e, ticket, svg, 2)).toMatchObject(rejected('UnsafeContent'))
    expect(await e.exists(stagingKey(id), ...allParts(id))).toEqual([false, false, false, false])
    expect((await e.uploads.find(id))?.state).toEqual(StagedUploadState.Receiving(PartNumber.First))
    expect(await sendPart(e, ticket, svg, 0)).toEqual(partStored(id, 1))
  })

  it('purging an expired upload deletes the parts it received', async () => {
    const e = env({ policy: smallParts })
    const ticket = await begin(e, pdf3)
    await sendPart(e, ticket, pdf3, 0)
    await sendPart(e, ticket, pdf3, 1)
    // A part that landed without being recorded (e.g. its request lost a race) is deleted too.
    await e.write(partKey(ticket.id, 2), pdf3.subarray(0, 10))
    vi.useFakeTimers({ toFake: ['Date'], now: Instant.toMillis(ticket.expiresAt) })
    expect(await e.svc.purgeExpiredUploads()).toBe(1)
    expect(await e.exists(...allParts(ticket.id))).toEqual([false, false, false])
  })

  it('the last part sent again after completion (its answer was lost) answers Complete again, storing nothing', async () => {
    const one = env()
    const single = await begin(one, pdf)
    const first = await sendPart(one, single, pdf, 0)
    expect(first).toMatchObject({ value: { _tag: 'Complete' } })
    expect(await sendPart(one, single, pdf, 0)).toEqual(first)
    expect(await sendPart(one, single, pdf, 0, other)).toEqual(uploadNotFound(single.id))

    const e = env({ policy: smallParts })
    const multi = await begin(e, pdf3)
    await sendPart(e, multi, pdf3, 0)
    await sendPart(e, multi, pdf3, 1)
    const done = await sendPart(e, multi, pdf3, 2)
    const opens = e.opened.length
    expect(done).toMatchObject({ value: { _tag: 'Complete' } })
    expect(await sendPart(e, multi, pdf3, 2)).toEqual(done)
    expect(e.opened).toHaveLength(opens)
    expect(await sendPart(e, multi, pdf3, 1)).toEqual(err({ _tag: 'UploadAlreadyReceived', id: multi.id }))
    expect(await e.exists(...allParts(multi.id))).toEqual([false, false, false])
    const claimed = await upload(e, 'art-replayed', { original: multi.id })
    expect(claimed.latestRevision.file.original.sha256).toBe(Sha256.digest(pdf3))
  })

  const uploadOfPart1 = (k: BlobKey) => /^staging\/(upl_\w+)\.part1$/.exec(k)?.[1] as UploadId | undefined

  it('a part whose upload is purged while its bytes are stored is not recorded, and its bytes are deleted', async () => {
    const e = env({
      policy: smallParts,
      beforePut: async (k, uploads) => {
        const id = uploadOfPart1(k)
        if (id) await uploads.remove(id)
      },
    })
    const ticket = await begin(e, pdf3)
    await sendPart(e, ticket, pdf3, 0)
    expect(await sendPart(e, ticket, pdf3, 1)).toEqual(uploadNotFound(ticket.id))
    expect(await e.uploads.find(ticket.id)).toBeUndefined()
    expect(await e.exists(partKey(ticket.id, 1))).toEqual([false])
  })

  it('losing the race to a concurrent request is fine when it got the upload there too, a conflict otherwise', async () => {
    const racing = (to: number) =>
      env({
        policy: smallParts,
        beforePut: async (k, uploads) => {
          const id = uploadOfPart1(k)
          if (id)
            await uploads.transition(id, StagedUploadState.Receiving(part(1)), StagedUploadState.Receiving(part(to)))
        },
      })
    const retried = racing(2)
    const t1 = await begin(retried, pdf3)
    await sendPart(retried, t1, pdf3, 0)
    expect(await sendPart(retried, t1, pdf3, 1)).toEqual(partStored(t1.id, 2))

    const restarted = racing(0)
    const t2 = await begin(restarted, pdf3)
    await sendPart(restarted, t2, pdf3, 0)
    expect(await sendPart(restarted, t2, pdf3, 1)).toEqual(
      err({ _tag: 'UnexpectedPart', id: t2.id, part: 1, expected: 0 }),
    )
    expect((await restarted.uploads.find(t2.id))?.state).toEqual(StagedUploadState.Receiving(PartNumber.First))
  })
})

describe('drafts', () => {
  it('only drafts are reassigned or deleted; deleting a draft removes its files', async () => {
    const e = env()
    const [id1, id2] = [artId('art-draft-1'), artId('art-draft-2')]
    await uploadPdf(e, id1, draft)
    const u2 = await upload(e, id2, { original: await stage(e), preview: await stage(e, png, 'Preview') })
    expect(await e.svc.deleteDraft(id2)).toEqual(ok())
    expect(await e.svc.getById(id2)).toEqual(err({ _tag: 'NotFound', id: id2 }))
    expect(await e.exists(...filesOf(u2))).toEqual([false, false])
    expect(Result.orThrow(await e.svc.reassignOwner(id1, orderLine)).owner).toEqual(orderLine)
    expect(await e.svc.deleteDraft(id1)).toEqual(err({ _tag: 'CannotDeleteNonDraft', id: id1, owner: orderLine }))
    expect(await e.svc.reassignOwner(id1, ArtworkOwner.OrderLineRef(OrderId.unsafe('ord-evil'), 0))).toEqual(
      err({ _tag: 'NotADraft', id: id1, owner: orderLine }),
    )
  })

  it("transferDrafts moves only the guest's drafts to the customer", async () => {
    const e = env()
    const otherShopper = Shopper.Guest(GuestId.unsafe('guest-2'))
    const customer = Shopper.Customer(CustomerId.unsafe('cust-1'))
    await uploadPdf(e, 'art-g1', draft)
    await uploadPdf(e, 'art-g2', draft)
    await uploadPdf(e, 'art-o1', ArtworkOwner.Draft(otherShopper))
    await uploadPdf(e, 'art-ord', orderLine)
    const ids = async (s: Shopper) => (await e.svc.listByOwner(ArtworkOwner.Draft(s))).map(v => v.id)
    expect(await e.svc.transferDrafts(guestShopper, customer)).toBe(2)
    expect(await ids(customer)).toEqual(['art-g1', 'art-g2'])
    expect(await ids(guestShopper)).toEqual([])
    expect(await ids(otherShopper)).toEqual(['art-o1'])
  })

  it("signing in hands the guest's unclaimed uploads to the customer", async () => {
    const e = env({ policy: smallParts })
    const shopper = Shopper.Customer(CustomerId.unsafe('cust-1'))
    const customer = UploadOwner.Shopper(shopper)
    const received = await stage(e)
    const ticket = await begin(e, pdf3)
    await sendPart(e, ticket, pdf3, 0)
    await e.svc.transferDrafts(guestShopper, shopper)
    expect(await sendPart(e, ticket, pdf3, 1)).toEqual(uploadNotFound(ticket.id))
    await sendPart(e, ticket, pdf3, 1, customer)
    await sendPart(e, ticket, pdf3, 2, customer)
    const claimed = await upload(
      e,
      'art-signed-in',
      { original: ticket.id },
      { owner: ArtworkOwner.Draft(shopper), uploadedBy: customer },
    )
    expect(claimed.latestRevision.file.original.sha256).toBe(Sha256.digest(pdf3))
    expect(await uploading(e, 'art-guest', { original: received })).toEqual(uploadNotFound(received))
  })

  it("copyDraft copies the latest revision's files server-side into an independent draft", async () => {
    const e = env()
    const original = await stage(e)
    const preview = await stage(e, png, 'Preview')
    const source = await upload(e, 'art-src', { original, preview })
    const copy = Result.orThrow(await e.svc.copyDraft(source.id, artId('art-copy')))
    await e.svc.deleteDraft(source.id)
    const [src, cp] = [source.latestRevision, copy.latestRevision]
    expect(copy).toMatchObject({ owner: draft, componentKey: 'main', status: source.status, revisionCount: 1 })
    expect(cp.preflight).toEqual(src.preflight)
    expect(cp.file.original).toEqual({ ...src.file.original, key: `artwork/art-copy/r1-${original}` })
    expect(cp.file.preview).toEqual({ ...src.file.preview, key: `artwork/art-copy/r1-${preview}` })
    expect(await e.exists(...filesOf(source))).toEqual([false, false])
    expect(await e.exists(...filesOf(copy))).toEqual([true, true])
    await e.svc.reassignOwner(copy.id, orderLine)
    expect(await e.svc.copyDraft(copy.id, artId('art-late'))).toMatchObject({ error: { _tag: 'NotADraft' } })
  })
})

describe('design studio', () => {
  it('claims a design asset once per content: an existing destination is reused', async () => {
    const e = env()
    const destination = (sha: string) => BlobKey.of(`designs/assets/${sha}`)
    const expected = { key: `designs/assets/${Sha256.digest(png)}`, format: 'png', size: png.length }
    for (let i = 0; i < 2; i++) {
      const id = await stage(e, png, 'DesignAsset')
      const claimed = Result.orThrow(await e.svc.claimDesignAssetUpload(id, guest, destination))
      expect(claimed).toMatchObject(['flyer.pdf', expected])
      expect(await e.exists(stagingKey(id), claimed[1].key)).toEqual([false, true])
      expect(await e.uploads.find(id)).toBeUndefined()
      expect(await e.svc.claimDesignAssetUpload(id, guest, destination)).toEqual(uploadNotFound(id))
    }
    const original = await stage(e)
    expect(await e.svc.claimDesignAssetUpload(original, guest, destination)).toEqual(
      err({ _tag: 'UploadPurposeMismatch', id: original, expected: 'DesignAsset' }),
    )
  })

  it('attaches a snapshot to Design Studio artwork only', async () => {
    const e = env()
    const designId = DesignId.unsafe('design-1')
    const snapshotId = DesignSnapshotId.unsafe('dsnap-1')
    const source = { _tag: 'DesignStudio', designId } as const
    await upload(e, 'art-d', { original: await stage(e) }, { source })
    await uploadPdf(e, 'art-u', draft)
    const designed = Result.orThrow(await e.svc.attachDesignSnapshot(artId('art-d'), snapshotId))
    const uploaded = Result.orThrow(await e.svc.attachDesignSnapshot(artId('art-u'), snapshotId))
    expect(designed.source).toEqual({ ...source, snapshotId })
    expect(uploaded.source).toEqual({ _tag: 'CustomerUpload' })
  })
})
