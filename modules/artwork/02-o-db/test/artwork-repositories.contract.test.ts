import { ArtworkOwner, PartNumber, PreflightRequirement, UploadId, UploadOwner } from '@mpb/artwork-core'
import {
  type ArtworkRepository,
  ArtworkSubmission,
  type StagedUpload,
  type StagedUploadRepository,
  StagedUploadState,
  type UploadTransfer,
} from '@mpb/artwork-core/ports'
import { createMemoryArtworkRepository, createMemoryStagedUploadRepository } from '@mpb/artwork-memory'
import type { Database } from '@mpb/platform-db'
import { testDatabase } from '@mpb/platform-db/testing'
import {
  ArtworkId,
  BlobKey,
  ByteSize,
  ComponentKey,
  CustomerId,
  DesignId,
  DesignSnapshotId,
  Dimension2D,
  EmployeeId,
  type FileFormat,
  GuestId,
  Instant,
  NonEmptyString,
  NonNegativeMm,
  OrderId,
  Result,
  Sha256,
  Shopper,
  type VerifiedContent,
} from '@mpb/shared'
import { afterAll, beforeAll, describe, expect, it } from 'vitest'
import {
  artworkMigrations,
  createPostgresArtworkRepository,
  createPostgresStagedUploadRepository,
  seedArtworkIfEmpty,
} from '../src/index.ts'

let t: { db: Database; close(): Promise<void> }
beforeAll(async () => {
  t = await testDatabase([artworkMigrations])
})
afterAll(() => t?.close())

const clean = async () => {
  await t.db.run(sql => sql`TRUNCATE artwork.submissions, artwork.staged_uploads CASCADE`)
  return t.db
}

const t0 = Instant.unsafe('2026-04-01T08:00:00Z')
const after = (seconds: number) => Instant.plus(t0, seconds * 1000)
const text = NonEmptyString.unsafe
const id = ArtworkId.unsafe
const guest42 = ArtworkOwner.Draft(Shopper.Guest(GuestId.unsafe('guest-42')))
const orderLine = (line: number) => ArtworkOwner.OrderLineRef(OrderId.unsafe('ord-x'), line)

const stored = (key: string, format: FileFormat) => ({
  key: BlobKey.unsafe(key),
  format,
  size: ByteSize.bytes(733),
  sha256: Sha256.ofText(key),
})
const requirement = PreflightRequirement.make({
  expectedTrimSize: Dimension2D.unsafeMm(148.5, 210),
  requiredBleed: NonNegativeMm.unsafe(3),
  expectedPageCount: 2,
})
const seed = (name: string, change: Partial<Parameters<typeof ArtworkSubmission.create>[0]> = {}) =>
  Result.orThrow(
    ArtworkSubmission.create({
      id: id(name),
      owner: orderLine(0),
      componentKey: ComponentKey.Main,
      file: {
        fileName: text('Letáky A5.pdf'),
        original: stored(`artwork/${name}/r1-original.pdf`, 'pdf'),
        preview: stored(`artwork/${name}/r1-preview.svg`, 'svg'),
      },
      specs: {
        resolutionDpi: 180,
        trimSize: Dimension2D.unsafeMm(148.5, 210),
        bleed: NonNegativeMm.unsafe('1.25'),
        colorSpace: 'RGB',
        pageCount: 2,
        fontsEmbedded: true,
        hasUnflattenedTransparency: true,
      },
      requirement,
      now: t0,
      ...change,
    }),
  )
const seeds: ArtworkSubmission[] = [
  seed('art-1'),
  seed('art-2', {
    owner: guest42,
    requirement: undefined,
    versionIndex: 2,
    source: { _tag: 'DesignStudio', designId: DesignId.unsafe('design-1') },
  }),
  seed('art-3', {
    file: { fileName: text('x.png'), original: stored('artwork/art-3/r1-x', 'png') },
    source: {
      _tag: 'DesignStudio',
      designId: DesignId.unsafe('design-1'),
      snapshotId: DesignSnapshotId.unsafe('dsnap-1'),
    },
  }),
]

describe.each<[string, () => Promise<ArtworkRepository>]>([
  ['in-memory', async () => createMemoryArtworkRepository()],
  ['postgres', async () => createPostgresArtworkRepository(await clean())],
])('artwork repository: %s', (_, fresh) => {
  it('submissions (with revisions & preflight reports) round-trip', async () => {
    const repo = await fresh()
    for (const s of seeds) await repo.save(s)
    for (const s of seeds) expect(await repo.findById(s.id)).toEqual(s)
    expect(await repo.findById(id('art-missing'))).toBeUndefined()
  })

  it('status changes, new revisions and re-evaluated preflight round-trip', async () => {
    const repo = await fresh()
    const base = seeds[0]!
    const { file, extractedSpecs } = ArtworkSubmission.latest(base)
    const changes = Result.orThrow(ArtworkSubmission.requestChanges(base, text('Bleed missing')))
    const added = Result.orThrow(ArtworkSubmission.addRevision(changes, file, extractedSpecs, undefined, t0, undefined))
    const revised = ArtworkSubmission.withPreflight(added, requirement, after(5))
    const approved = Result.orThrow(ArtworkSubmission.approve(revised, EmployeeId.unsafe('emp-3'), true, after(10)))
    const rejected = Result.orThrow(ArtworkSubmission.reject({ ...base, id: id('art-rej') }, text('Wrong product')))
    for (const s of [changes, added, revised, approved, rejected]) {
      await repo.save(s)
      expect(await repo.findById(s.id)).toEqual(s)
    }
  })

  it('find by owner distinguishes guest drafts, customer drafts and order lines', async () => {
    const repo = await fresh()
    const base = seeds[0]!
    const customer = ArtworkOwner.Draft(Shopper.Customer(CustomerId.unsafe('guest-42')))
    const owned: [string, ArtworkOwner][] = [
      ['art-draft-x', guest42],
      ['art-draft-c', customer],
      ['art-l0', orderLine(0)],
      ['art-l1', orderLine(1)],
      ['art-draft-a', guest42],
    ]
    for (const [name, owner] of owned) await repo.save({ ...base, id: id(name), owner })
    const ids = async (owner: ArtworkOwner) => (await repo.findByOwner(owner)).map(s => s.id)
    expect(await ids(guest42)).toEqual(['art-draft-a', 'art-draft-x'])
    expect(await ids(customer)).toEqual(['art-draft-c'])
    expect(await ids(orderLine(1))).toEqual(['art-l1'])
    await repo.delete(id('art-draft-x'))
    await repo.delete(id('art-draft-a'))
    expect(await ids(guest42)).toEqual([])
  })
})

describe.each<[string, () => Promise<StagedUploadRepository>]>([
  ['in-memory', async () => createMemoryStagedUploadRepository()],
  ['postgres', async () => createPostgresStagedUploadRepository(await clean())],
])('staged uploads: %s', (_, fresh) => {
  const through: UploadTransfer = { _tag: 'ThroughApi', partSize: ByteSize.bytes(512) }
  const shopper = (s: Shopper) => UploadOwner.Shopper(s)
  const receiving = (n: number) => StagedUploadState.Receiving(PartNumber.unsafe(n))
  const { Received, Claiming } = StagedUploadState
  const staged = (
    n: number,
    owner: UploadOwner,
    expiresAt: Instant,
    transfer: UploadTransfer = through,
  ): StagedUpload => ({
    id: UploadId.unsafe(`upl_${n.toString(16).padStart(32, '0')}`),
    owner,
    purpose: n % 2 === 0 ? 'Original' : 'Preview',
    fileName: text(`file-${n}.pdf`),
    declaredSize: ByteSize.bytes(1000 + n),
    transfer,
    state: receiving(0),
    createdAt: t0,
    expiresAt,
  })
  const guest = staged(1, shopper(Shopper.Guest(GuestId.unsafe('guest-1'))), after(60))
  const customer = staged(2, shopper(Shopper.Customer(CustomerId.unsafe('cust-1'))), after(120))
  const staff = staged(3, UploadOwner.Staff(EmployeeId.unsafe('emp-1')), after(180), { _tag: 'Direct' })
  const content: VerifiedContent = { format: 'pdf', size: ByteSize.bytes(1002), sha256: Sha256.ofText('x') }
  const other: VerifiedContent = { format: 'png', size: ByteSize.bytes(1002), sha256: Sha256.ofText('y') }
  const holding = async (...uploads: StagedUpload[]) => {
    const repo = await fresh()
    for (const u of uploads) await repo.insert(u)
    return repo
  }

  it('round-trip in every state and transfer mode, for every owner kind', async () => {
    const repo = await holding(guest, customer, staff)
    for (const u of [guest, customer, staff]) expect(await repo.find(u.id)).toEqual(u)
    const targets: [StagedUpload, StagedUploadState][] = [
      [guest, receiving(2)],
      [customer, Received(content)],
      [staff, Claiming(content)],
    ]
    for (const [u, state] of targets) {
      expect(await repo.transition(u.id, receiving(0), state)).toBe(true)
      expect(await repo.find(u.id)).toEqual({ ...u, state })
    }
    expect(await repo.find(UploadId.unsafe(`upl_${'f'.repeat(32)}`))).toBeUndefined()
  })

  it('transition is a compare-and-set on the whole state that never rewrites anything else', async () => {
    const repo = await holding(guest)
    const steps: [StagedUploadState, StagedUploadState, boolean][] = [
      [receiving(0), receiving(1), true],
      [receiving(0), receiving(5), false],
      [receiving(1), receiving(1), true],
      [receiving(1), Received(content), true],
      [Received(other), Claiming(other), false],
      [Received(content), Claiming(content), true],
      [Received(content), Claiming(content), false],
      [Claiming(content), Received(content), true],
      [Received(content), receiving(0), true],
    ]
    for (const [from, to, moved] of steps) expect(await repo.transition(guest.id, from, to)).toBe(moved)
    expect(await repo.find(guest.id)).toEqual(guest)
  })

  it('of concurrent transitions from the same state only one wins', async () => {
    const repo = await holding(guest)
    const won = await Promise.all([1, 2, 3, 4].map(n => repo.transition(guest.id, receiving(0), receiving(n))))
    expect(won.filter(Boolean)).toHaveLength(1)
  })

  it('a removed upload is never resurrected by a transition', async () => {
    const repo = await holding(guest)
    expect(await repo.remove(guest.id)).toBe(true)
    expect(await repo.transition(guest.id, receiving(0), receiving(1))).toBe(false)
    expect(await repo.find(guest.id)).toBeUndefined()
    expect(await repo.transition(UploadId.unsafe(`upl_${'e'.repeat(32)}`), receiving(0), receiving(1))).toBe(false)
  })

  it("countOpen counts an owner's unexpired uploads", async () => {
    const repo = await holding(guest, staged(4, guest.owner, after(30)), customer, staff)
    expect(await repo.countOpen(guest.owner, t0)).toBe(2)
    expect(await repo.countOpen(guest.owner, after(30))).toBe(1)
    expect(await repo.countOpen(guest.owner, after(60))).toBe(0)
    expect(await repo.countOpen(staff.owner, t0)).toBe(1)
    expect(await repo.countOpen(UploadOwner.Staff(EmployeeId.unsafe('emp-9')), t0)).toBe(0)
  })

  it("transferOwner moves only the given owner's uploads", async () => {
    const guest2 = staged(4, guest.owner, after(60))
    const stranger = staged(5, shopper(Shopper.Guest(GuestId.unsafe('guest-9'))), after(60))
    const to = shopper(Shopper.Customer(CustomerId.unsafe('cust-7')))
    const uploads = [guest, guest2, stranger, staff]
    const repo = await holding(...uploads)
    expect(await repo.transferOwner(guest.owner, to)).toBe(2)
    const owners = await Promise.all(uploads.map(async u => (await repo.find(u.id))?.owner))
    expect(owners).toEqual([to, to, stranger.owner, staff.owner])
  })

  it('remove succeeds once; expired lists uploads at or past their expiry, soonest first', async () => {
    const repo = await holding(guest, customer, staff)
    expect((await repo.expired(after(120))).map(u => u.id)).toEqual([guest.id, customer.id])
    expect(await repo.remove(guest.id)).toBe(true)
    expect(await repo.remove(guest.id)).toBe(false)
    expect(await repo.find(guest.id)).toBeUndefined()
    expect((await repo.expired(after(120))).map(u => u.id)).toEqual([customer.id])
  })
})

it('seeds an empty database only', async () => {
  const db = await clean()
  expect(await seedArtworkIfEmpty(db, seeds)).toBe(true)
  expect(await seedArtworkIfEmpty(db, seeds)).toBe(false)
  expect(await createPostgresArtworkRepository(db).findById(seeds[0]!.id)).toEqual(seeds[0])
})
