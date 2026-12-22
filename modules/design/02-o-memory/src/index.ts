import {
  type AssetId,
  type DesignAssetRecord,
  type DesignProject,
  type DesignServices,
  type DesignSnapshot,
  type PdfRenderer,
  type ProductionOutput,
  type ProductionOutputId,
  ProductionOutputStatus,
} from '@mpb/design-core'
import {
  createDesignProductionService,
  createDesignService,
  type DesignAssetRepository,
  type DesignRepositories,
  type DesignRepository,
  type DesignSnapshotRepository,
  type ProductionOutputRepository,
} from '@mpb/design-core/ports'
import { type BlobStorage, type DesignId, type DesignSnapshotId, type EventBus, Instant, Shopper } from '@mpb/shared'

/** Every write below completes without awaiting, so it is atomic. */

const newestFirst =
  <T>(at: (t: T) => Instant) =>
  (a: T, b: T): number =>
    Instant.compare(at(b), at(a))

function createMemoryDesignRepository(): DesignRepository {
  const projects = new Map<DesignId, DesignProject>()
  return {
    findById: async id => projects.get(id),
    findByOwner: async owner =>
      [...projects.values()].filter(p => Shopper.equals(p.owner, owner)).sort(newestFirst(p => p.updatedAt)),
    save: async p => {
      projects.set(p.id, p)
    },
    delete: async id => {
      projects.delete(id)
    },
  }
}

function createMemoryDesignAssetRepository(): DesignAssetRepository {
  const assets = new Map<AssetId, DesignAssetRecord>()
  const grants = new Map<string, Set<AssetId>>()
  const keyOf = (s: Shopper) => `${Shopper.kind(s)}:${Shopper.ref(s)}`
  const ownedBy = (s: Shopper) => grants.get(keyOf(s)) ?? new Set<AssetId>()
  const recordsOf = (ids: Iterable<AssetId>) => [...ids].flatMap(id => assets.get(id) ?? [])
  return {
    save: async (asset, owner) => {
      if (!assets.has(asset.id)) assets.set(asset.id, asset)
      grants.set(keyOf(owner), new Set([...ownedBy(owner), asset.id]))
    },
    findOwnedById: async (owner, id) => (ownedBy(owner).has(id) ? assets.get(id) : undefined),
    findOwnedBySha256s: async (owner, sha256s) => recordsOf(ownedBy(owner)).filter(a => sha256s.includes(a.sha256)),
    findByIds: async ids => Object.fromEntries(recordsOf(ids).map(a => [a.id, a])),
    transferOwner: async (from, to) => {
      const moving = ownedBy(from)
      grants.delete(keyOf(from))
      grants.set(keyOf(to), new Set([...ownedBy(to), ...moving]))
      return moving.size
    },
  }
}

function createMemoryDesignSnapshotRepository(): DesignSnapshotRepository {
  const snapshots = new Map<DesignSnapshotId, DesignSnapshot>()
  return {
    insert: async s => {
      snapshots.set(s.id, s)
    },
    findById: async id => snapshots.get(id),
    findByOrder: async orderId =>
      [...snapshots.values()]
        .filter(s => s.orderId === orderId)
        .sort((a, b) => a.lineIndex - b.lineIndex || Instant.compare(a.createdAt, b.createdAt)),
  }
}

function createMemoryProductionOutputRepository(): ProductionOutputRepository {
  const jobs = new Map<ProductionOutputId, { output: ProductionOutput; startedAt?: Instant | undefined }>()
  const outputs = () => [...jobs.values()].map(j => j.output)
  return {
    save: async output => {
      const before = jobs.get(output.id)?.startedAt
      const startedAt =
        output.status._tag === 'Generating'
          ? (before ?? Instant.now())
          : output.status._tag === 'Queued'
            ? undefined
            : before
      jobs.set(output.id, { output, startedAt })
    },
    findById: async id => jobs.get(id)?.output,
    findByOrder: async orderId =>
      outputs()
        .filter(o => o.orderId === orderId)
        .sort(newestFirst(o => o.createdAt)),
    claimQueued: async limit => {
      const claimed = outputs()
        .filter(o => o.status._tag === 'Queued')
        .sort((a, b) => Instant.compare(a.createdAt, b.createdAt) || (a.id < b.id ? -1 : 1))
        .slice(0, Math.max(1, limit))
        .map(o => ({ ...o, status: ProductionOutputStatus.Generating }))
      const startedAt = Instant.now()
      for (const output of claimed) jobs.set(output.id, { output, startedAt })
      return claimed
    },
    requeueStaleGenerating: async olderThan => {
      const stale = [...jobs.values()].filter(
        ({ output, startedAt }) =>
          output.status._tag === 'Generating' && Instant.isBefore(startedAt ?? output.createdAt, olderThan),
      )
      for (const { output } of stale)
        jobs.set(output.id, { output: { ...output, status: ProductionOutputStatus.Queued } })
      return stale.length
    },
  }
}

export const createMemoryDesignRepositories = (): DesignRepositories => ({
  projects: createMemoryDesignRepository(),
  assets: createMemoryDesignAssetRepository(),
  snapshots: createMemoryDesignSnapshotRepository(),
  outputs: createMemoryProductionOutputRepository(),
})

/** The design services over in-memory repositories; the stub PDF renderer unless `renderer` is given. */
export function createMemoryDesignServices(deps: {
  blobs: BlobStorage
  events?: EventBus | undefined
  renderer?: PdfRenderer | undefined
}): DesignServices {
  const repositories = createMemoryDesignRepositories()
  return {
    designs: createDesignService({ ...repositories, ...deps }),
    production: createDesignProductionService({ ...repositories, ...deps }),
  }
}
