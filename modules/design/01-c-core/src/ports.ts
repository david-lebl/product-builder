import type { DesignId, DesignSnapshotId, Instant, OrderId, Sha256Digest, Shopper } from '@mpb/shared'
import type { AssetId, ProductionOutputId } from './ids.ts'
import type { ProductionOutput } from './production.ts'
import type { DesignAssetRecord, DesignProject, DesignSnapshot } from './project.ts'

export { createDesignProductionService } from './design-production-service.ts'
export { createDesignService } from './design-service.ts'

/** Editable design projects. */
export type DesignRepository = {
  findById(id: DesignId): Promise<DesignProject | undefined>
  /** Most recently updated first. */
  findByOwner(owner: Shopper): Promise<DesignProject[]>
  /** Inserts or replaces the project (revision checks happen in the service). */
  save(project: DesignProject): Promise<void>
  delete(id: DesignId): Promise<void>
}

/** Content-addressed photo originals and per-shopper access grants. */
export type DesignAssetRepository = {
  /** Keeps the first record of an id; always grants `owner` access. */
  save(asset: DesignAssetRecord, owner: Shopper): Promise<void>
  findOwnedById(owner: Shopper, id: AssetId): Promise<DesignAssetRecord | undefined>
  findOwnedBySha256s(owner: Shopper, sha256s: readonly Sha256Digest[]): Promise<DesignAssetRecord[]>
  findByIds(ids: readonly AssetId[]): Promise<Record<AssetId, DesignAssetRecord>>
  /** Moves every grant; returns how many `from` had. */
  transferOwner(from: Shopper, to: Shopper): Promise<number>
}

/** Immutable checkout snapshots. */
export type DesignSnapshotRepository = {
  insert(snapshot: DesignSnapshot): Promise<void>
  findById(id: DesignSnapshotId): Promise<DesignSnapshot | undefined>
  /** By line, then oldest first. */
  findByOrder(orderId: OrderId): Promise<DesignSnapshot[]>
}

/** Backoffice-only manufacturing PDF outputs. */
export type ProductionOutputRepository = {
  save(output: ProductionOutput): Promise<void>
  findById(id: ProductionOutputId): Promise<ProductionOutput | undefined>
  /** Newest first. */
  findByOrder(orderId: OrderId): Promise<ProductionOutput[]>
  /** Atomically claims up to `limit` oldest `Queued` jobs, transitioning them to `Generating`. */
  claimQueued(limit: number): Promise<ProductionOutput[]>
  /** Resets `Generating` jobs started before `olderThan` back to `Queued` (crash recovery). */
  requeueStaleGenerating(olderThan: Instant): Promise<number>
}

export type DesignRepositories = {
  projects: DesignRepository
  assets: DesignAssetRepository
  snapshots: DesignSnapshotRepository
  outputs: ProductionOutputRepository
}
