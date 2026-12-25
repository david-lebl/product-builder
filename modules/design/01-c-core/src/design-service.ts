import {
  type AsyncResult,
  BlobError,
  type BlobStorage,
  type DesignId,
  type EventBus,
  err,
  Instant,
  ok,
  type Result,
  Shopper,
} from '@mpb/shared'
import type { DesignError } from './design-error.ts'
import { pruneAssets } from './design-ops.ts'
import { validate } from './design-validation.ts'
import { DesignDocument } from './document.ts'
import type { AssetId } from './ids.ts'
import type { DesignAssetRepository, DesignRepository, DesignSnapshotRepository } from './ports.ts'
import { DesignAssetRecord, DesignProject, type DesignSnapshot, DesignStatus } from './project.ts'
import type { DesignEvent, DesignService } from './services.ts'

const validName = (name: string): Result<string, DesignError> => {
  const t = name.trim()
  return t && t.length <= 120 ? ok(t) : err({ _tag: 'InvalidName', name })
}

const validDocument = (doc: DesignDocument): Result<DesignDocument, DesignError> => {
  const r = validate(pruneAssets(doc))
  return r.ok ? r : err({ _tag: 'InvalidDocument', errors: [...r.error] })
}

export function createDesignService(deps: {
  projects: DesignRepository
  assets: DesignAssetRepository
  snapshots: DesignSnapshotRepository
  blobs: BlobStorage
  events?: EventBus | undefined
}): DesignService {
  const { projects, assets, snapshots, blobs } = deps
  const publish = async (event: DesignEvent) => deps.events?.publish(event)

  const owned = async (id: DesignId, requester: Shopper): AsyncResult<DesignProject, DesignError> => {
    const project = await projects.findById(id)
    if (!project) return err({ _tag: 'NotFound', id })
    return Shopper.equals(project.owner, requester) ? ok(project) : err({ _tag: 'AccessDenied', id })
  }

  const getAsset = async (assetId: AssetId, requester: Shopper): AsyncResult<DesignAssetRecord, DesignError> => {
    const record = await assets.findOwnedById(requester, assetId)
    return record ? ok(record) : err({ _tag: 'AssetNotFound', assetId })
  }

  const service: DesignService = {
    async create({ id, owner, name: rawName, document: rawDocument }) {
      if (await projects.findById(id)) return err({ _tag: 'AlreadyExists', id })
      const name = validName(rawName)
      if (!name.ok) return name
      const document = validDocument(rawDocument)
      if (!document.ok) return document
      const now = Instant.now()
      const project: DesignProject = {
        id,
        name: name.value,
        owner,
        document: document.value,
        revision: 1,
        status: DesignStatus.Draft,
        createdAt: now,
        updatedAt: now,
      }
      await projects.save(project)
      return ok(project)
    },

    async save({ id, requester, expectedRevision, name: rawName, document: rawDocument }) {
      const current = await owned(id, requester)
      if (!current.ok) return current
      const { revision } = current.value
      if (!DesignProject.isEditable(current.value)) return err({ _tag: 'NotEditable', id })
      if (revision !== expectedRevision)
        return err({ _tag: 'RevisionConflict', id, expected: expectedRevision, actual: revision })
      const name = validName(rawName)
      if (!name.ok) return name
      const document = validDocument(rawDocument)
      if (!document.ok) return document
      const next = {
        ...current.value,
        name: name.value,
        document: document.value,
        revision: revision + 1,
        updatedAt: Instant.now(),
      }
      await projects.save(next)
      return ok(next)
    },

    get: owned,

    async listByOwner(owner) {
      const designs = await projects.findByOwner(owner)
      return designs.filter(p => p.status._tag !== 'Archived').map(DesignProject.summary)
    },

    async rename(id, requester, rawName) {
      const current = await owned(id, requester)
      if (!current.ok) return current
      const name = validName(rawName)
      if (!name.ok) return name
      const next = {
        ...current.value,
        name: name.value,
        revision: current.value.revision + 1,
        updatedAt: Instant.now(),
      }
      await projects.save(next)
      return ok(next)
    },

    async duplicate(id, newId, requester, name) {
      const source = await owned(id, requester)
      if (!source.ok) return source
      return service.create({ id: newId, owner: requester, name, document: source.value.document })
    },

    async delete(id, requester) {
      const current = await owned(id, requester)
      if (!current.ok) return current
      // Submitted designs are kept for production, only hidden from the owner.
      if (current.value.status._tag === 'Submitted')
        await projects.save({ ...current.value, status: DesignStatus.Archived, updatedAt: Instant.now() })
      else await projects.delete(id)
      return ok()
    },

    async markSubmitted(id, requester, artworkId) {
      const current = await owned(id, requester)
      if (!current.ok) return current
      const now = Instant.now()
      const next = { ...current.value, status: DesignStatus.Submitted(artworkId, now), updatedAt: now }
      await projects.save(next)
      await publish({ _tag: 'DesignSubmitted', designId: id, artworkId, revision: next.revision, occurredAt: now })
      return ok(next)
    },

    async transferDesigns(from, to) {
      const designs = await projects.findByOwner(from)
      const now = Instant.now()
      for (const p of designs) await projects.save({ ...p, owner: to, revision: p.revision + 1, updatedAt: now })
      await assets.transferOwner(from, to)
      return designs.length
    },

    async getForProduction(id) {
      const project = await projects.findById(id)
      return project ? ok(project) : err({ _tag: 'NotFound', id })
    },

    async checkAssets(owner, sha256s) {
      if (sha256s.length === 0) return {}
      const known = await assets.findOwnedBySha256s(owner, [...new Set(sha256s)])
      return Object.fromEntries(known.map(a => [a.sha256, a]))
    },

    async registerAsset({ owner, ...file }) {
      const record: DesignAssetRecord = {
        ...file,
        id: DesignAssetRecord.idForSha256(file.sha256),
        pixelWidth: Math.max(1, file.pixelWidth),
        pixelHeight: Math.max(1, file.pixelHeight),
        createdAt: Instant.now(),
      }
      await assets.save(record, owner)
      return ok(record)
    },

    getAsset,

    async openAsset(assetId, requester) {
      const record = await getAsset(assetId, requester)
      if (!record.ok) return record
      const content = await blobs.open(record.value.storageKey)
      if (!content.ok) return err({ _tag: 'StorageUnavailable', detail: BlobError.message(content.error) })
      return content.value ? ok([record.value, content.value]) : err({ _tag: 'AssetNotFound', assetId })
    },

    async createSnapshot({ snapshotId, designId, requester, ...line }) {
      const project = await owned(designId, requester)
      if (!project.ok) return project
      const document = pruneAssets(project.value.document)
      const pending = DesignDocument.pendingUploads(document)
      if (pending.length > 0) return err({ _tag: 'PendingAssetUploads', designId, assetIds: pending.map(a => a.id) })
      const snapshot: DesignSnapshot = {
        ...line,
        id: snapshotId,
        designId,
        sourceRevision: project.value.revision,
        name: project.value.name,
        document,
        createdAt: Instant.now(),
      }
      await snapshots.insert(snapshot)
      await publish({
        _tag: 'DesignSnapshotCreated',
        ...line,
        snapshotId,
        designId,
        occurredAt: snapshot.createdAt,
      })
      return ok(snapshot)
    },

    async getSnapshot(snapshotId) {
      const snapshot = await snapshots.findById(snapshotId)
      return snapshot ? ok(snapshot) : err({ _tag: 'SnapshotNotFound', snapshotId })
    },

    listSnapshotsByOrder: orderId => snapshots.findByOrder(orderId),
  }
  return service
}
