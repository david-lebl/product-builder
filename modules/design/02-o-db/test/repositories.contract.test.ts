import {
  DesignAssetArea,
  DesignAssetRecord,
  type DesignProject,
  type DesignSnapshot,
  DesignStatus,
  DesignTemplates,
  type ProductionOutput,
  ProductionOutputId,
  ProductionOutputStatus,
  ProductionProfiles,
} from '@mpb/design-core'
import type { DesignRepositories } from '@mpb/design-core/ports'
import { createMemoryDesignRepositories } from '@mpb/design-memory'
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
  EmployeeId,
  GuestId,
  Instant,
  NonEmptyString,
  OrderId,
  Result,
  Sha256,
  type Shopper,
} from '@mpb/shared'
import { afterAll, beforeAll, describe, expect, it } from 'vitest'
import { createPostgresDesignRepositories, designMigrations } from '../src/index.ts'

let t: { db: Database; close(): Promise<void> }
beforeAll(async () => {
  t = await testDatabase([designMigrations])
})
afterAll(() => t?.close())

const t0 = Instant.unsafe('2026-12-08T10:00:00Z')
const later = (seconds: number) => Instant.plus(t0, seconds * 1000)
const guest: Shopper = { _tag: 'Guest', guestId: GuestId.unsafe('guest-1') }
const customer: Shopper = { _tag: 'Customer', customerId: CustomerId.unsafe('cust-1') }
const sticker = DesignTemplates.blank({ language: 'En', year: 2027 }, 'Sticker')
const sha = (s: string) => Sha256.digest(new TextEncoder().encode(s))

const project: DesignProject = {
  id: DesignId.unsafe('d-1'),
  name: 'Sticker 1',
  owner: guest,
  document: sticker,
  revision: 1,
  status: DesignStatus.Draft,
  createdAt: t0,
  updatedAt: t0,
}

const asset = (content: string): DesignAssetRecord => ({
  id: DesignAssetRecord.idForSha256(sha(content)),
  sha256: sha(content),
  storageKey: Result.orThrow(DesignAssetArea.assetKey(sha(content))),
  fileName: NonEmptyString.unsafe('logo.png'),
  format: 'png',
  pixelWidth: 1000,
  pixelHeight: 1000,
  size: ByteSize.bytes(2048),
  createdAt: t0,
})

const orderId = OrderId.unsafe('ord-99')
const snapshot: DesignSnapshot = {
  id: DesignSnapshotId.unsafe('snap-99'),
  designId: DesignId.unsafe('d-99'),
  sourceRevision: 4,
  name: 'Die-cut sticker',
  document: sticker,
  orderId,
  lineIndex: 0,
  componentKey: ComponentKey.Main,
  artworkId: ArtworkId.unsafe('art-99'),
  createdAt: t0,
}

const file = (role: 'Cut' | 'Print', size: number): ProductionOutput['files'][number] => ({
  role,
  fileName: NonEmptyString.unsafe(`sticker-${role.toLowerCase()}.pdf`),
  blobKey: BlobKey.unsafe(`production/ord-99/out-99/${role.toLowerCase()}.pdf`),
  format: 'pdf',
  size: ByteSize.bytes(size),
  sha256: sha(role),
})
const ready: ProductionOutput = {
  id: ProductionOutputId.unsafe('out-99'),
  snapshotId: snapshot.id,
  orderId,
  lineIndex: 0,
  componentKey: ComponentKey.Main,
  artworkId: snapshot.artworkId,
  profileId: ProductionProfiles.SummaGoSignSplit.id,
  profileName: ProductionProfiles.SummaGoSignSplit.name,
  ripProvider: 'GoSign',
  packaging: 'SeparatePrintAndCut',
  status: ProductionOutputStatus.Ready,
  files: [file('Cut', 512), file('Print', 1024)],
  requestedBy: EmployeeId.unsafe('emp-1'),
  createdAt: t0,
  completedAt: later(2),
  includeWhiteUnderprint: true,
}
const queued = (id: string, createdAt = t0): ProductionOutput => ({
  ...ready,
  id: ProductionOutputId.unsafe(id),
  status: ProductionOutputStatus.Queued,
  files: [],
  requestedBy: undefined,
  createdAt,
  completedAt: undefined,
})

describe.each<[string, () => Promise<DesignRepositories>]>([
  ['in-memory', async () => createMemoryDesignRepositories()],
  [
    'PostgreSQL',
    async () => {
      await t.db.run(
        sql => sql`TRUNCATE design.projects, design.assets, design.snapshots, design.production_outputs CASCADE`,
      )
      return createPostgresDesignRepositories(t.db)
    },
  ],
])('%s design repositories', (_, fresh) => {
  it('projects round-trip across Draft, Submitted, Archived and owner queries', async () => {
    const { projects } = await fresh()
    await projects.save(project)
    expect(await projects.findById(project.id)).toEqual(project)
    expect(await projects.findByOwner(guest)).toEqual([project])

    const submitted: DesignProject = {
      ...project,
      owner: customer,
      revision: 2,
      status: DesignStatus.Submitted(ArtworkId.unsafe('art-1'), later(30)),
      updatedAt: later(30),
    }
    await projects.save(submitted)
    expect(await projects.findById(project.id)).toEqual(submitted)
    expect(await projects.findByOwner(guest)).toEqual([])
    expect(await projects.findByOwner(customer)).toEqual([submitted])

    const archived = { ...submitted, status: DesignStatus.Archived }
    await projects.save(archived)
    expect(await projects.findById(project.id)).toEqual(archived)

    const newer = { ...project, id: DesignId.unsafe('d-2'), owner: customer, updatedAt: later(60) }
    await projects.save(newer)
    expect((await projects.findByOwner(customer)).map(p => p.id)).toEqual(['d-2', 'd-1'])

    await projects.delete(project.id)
    expect(await projects.findById(project.id)).toBeUndefined()
  })

  it('assets enforce per-owner visibility and transfer cleanly from guest to customer', async () => {
    const { assets } = await fresh()
    const logo = asset('photo-bytes')
    await assets.save(logo, guest)
    expect(await assets.findOwnedById(guest, logo.id)).toEqual(logo)
    expect(await assets.findOwnedById(customer, logo.id)).toBeUndefined()
    expect(await assets.findOwnedBySha256s(guest, [logo.sha256])).toEqual([logo])
    expect(await assets.findOwnedBySha256s(guest, [])).toEqual([])
    expect(await assets.transferOwner(guest, customer)).toBe(1)
    expect(await assets.findOwnedById(guest, logo.id)).toBeUndefined()
    expect(await assets.findOwnedById(customer, logo.id)).toEqual(logo)
    expect(await assets.findByIds([logo.id])).toEqual({ [logo.id]: logo })
    expect(await assets.findByIds([])).toEqual({})
  })

  it('an asset keeps its first record, and transferring one both already own counts it', async () => {
    const { assets } = await fresh()
    const logo = asset('shared')
    await assets.save(logo, customer)
    await assets.save({ ...logo, fileName: NonEmptyString.unsafe('renamed.png') }, guest)
    expect(await assets.findOwnedById(guest, logo.id)).toEqual(logo)
    expect(await assets.transferOwner(guest, customer)).toBe(1)
    expect(await assets.transferOwner(guest, customer)).toBe(0)
    expect(await assets.findOwnedBySha256s(customer, [logo.sha256])).toEqual([logo])
  })

  it('snapshots and production outputs with multiple files round-trip by id and order', async () => {
    const { snapshots, outputs } = await fresh()
    await snapshots.insert(snapshot)
    expect(await snapshots.findById(snapshot.id)).toEqual(snapshot)
    expect(await snapshots.findByOrder(orderId)).toEqual([snapshot])

    await outputs.save(ready)
    expect(await outputs.findById(ready.id)).toEqual(ready)
    expect(await outputs.findByOrder(orderId)).toEqual([ready])

    await outputs.save(queued('out-queued'))
    const claimed = await outputs.claimQueued(10)
    expect(claimed).toEqual([{ ...queued('out-queued'), status: ProductionOutputStatus.Generating }])
    expect(await outputs.claimQueued(10)).toEqual([])
    expect(await outputs.requeueStaleGenerating(Instant.plus(Instant.now(), 60_000))).toBe(1)
    expect((await outputs.claimQueued(10)).map(o => o.id)).toEqual(['out-queued'])
  })

  it('queued jobs are claimed oldest first and only once by concurrent workers', async () => {
    const { snapshots, outputs } = await fresh()
    await snapshots.insert(snapshot)
    for (const o of [queued('c', later(3)), queued('b', later(1)), queued('a', later(1))]) await outputs.save(o)
    expect((await outputs.claimQueued(2)).map(o => o.id)).toEqual(['a', 'b'])
    // Started just now, so not stale although the job is old
    expect(await outputs.requeueStaleGenerating(Instant.plus(Instant.now(), -60_000))).toBe(0)
    const claims = await Promise.all([outputs.claimQueued(5), outputs.claimQueued(5), outputs.claimQueued(5)])
    expect(claims.flat().map(o => o.id)).toEqual(['c'])
  })

  it('a failed output keeps its reason and saving again replaces the files', async () => {
    const { snapshots, outputs } = await fresh()
    await snapshots.insert(snapshot)
    await outputs.save(ready)
    const failed = { ...ready, status: ProductionOutputStatus.Failed('No space left'), files: [] }
    await outputs.save(failed)
    expect(await outputs.findById(ready.id)).toEqual(failed)
  })
})
