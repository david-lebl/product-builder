import {
  type ArtworkId,
  type AsyncResult,
  absurd,
  BlobError,
  BlobFailure,
  BlobKey,
  type BlobStorage,
  type ByteSize,
  type ByteStream,
  blobResult,
  ContentIngest,
  type DirectUploads,
  deepEqual,
  type EventBus,
  err,
  FileFormat,
  Instant,
  MediaType,
  ok,
  Result,
  type VerifiedContent,
} from '@mpb/shared'
import { ArtworkOwner, type ArtworkSubmissionView, AssetFileMetadata, type StoredFile } from './artwork.ts'
import type { ArtworkError } from './artwork-error.ts'
import type { ArtworkEvent } from './events.ts'
import type { ArtworkRepository, StagedUploadRepository } from './ports.ts'
import type { ArtworkService } from './service.ts'
import { StagedUpload, StagedUploadState } from './staged-upload.ts'
import { ArtworkStoragePolicy } from './storage-policy.ts'
import { ArtworkSubmission } from './submission.ts'
import {
  type FileUpload,
  PartNumber,
  type ReceivedUpload,
  UploadId,
  UploadOwner,
  UploadParts,
  type UploadProgress,
  type UploadPurpose,
  type UploadTarget,
} from './uploads.ts'

export type ArtworkServiceDeps = {
  repo: ArtworkRepository
  uploads: StagedUploadRepository
  eventBus: EventBus
  blobs: BlobStorage
  policy: ArtworkStoragePolicy
  /** When the blob store lets clients upload straight to it. */
  directUploads?: DirectUploads | undefined
}

type Outcome<A> = AsyncResult<A, ArtworkError>
type Held = { source: BlobKey; content: VerifiedContent }
/** A staged upload being claimed: its verified bytes move from `source` to `target`. */
type Claim = Held & { upload: StagedUpload; target: BlobKey }

const storedFile = ({ target: key, content }: Claim): StoredFile => ({ key, ...content })
const received = (c: Claim) => StagedUploadState.Received(c.content)
const claiming = (c: Claim) => StagedUploadState.Claiming(c.content)

const uploadNotFound = (id: UploadId) => err({ _tag: 'UploadNotFound', id } as const)
const notFound = (id: ArtworkId) => err({ _tag: 'NotFound', id } as const)

const blobKey = (key: Result<BlobKey, string>): Result<BlobKey, ArtworkError> =>
  Result.mapError(key, detail => ({ _tag: 'StorageUnavailable', detail }))

/** `artwork/<artworkId>/r<revision>-<uploadId>`: one folder per artwork, unguessable and never derived from the client's
 * file name; the key never changes when a draft becomes an order's artwork.
 */
const fileKey = (artworkId: ArtworkId, revision: number, upload: UploadId) =>
  blobKey(BlobKey.of(`artwork/${artworkId}/r${revision}-${upload}`))

/** Rejected bytes are the client's fault; anything else the store's. */
async function storage<A>(effect: AsyncResult<A, BlobError>): Outcome<A> {
  return Result.mapError(await effect, e =>
    e._tag === 'Rejected'
      ? { _tag: 'FileRejected', reason: e.reason }
      : { _tag: 'StorageUnavailable', detail: BlobError.message(e) },
  )
}

/** Runs `effect`; when it fails or throws, runs `cleanup` before failing the same way. */
async function cleaningUp<A>(effect: () => Outcome<A>, cleanup: () => Promise<void>): Outcome<A> {
  let succeeded = false
  try {
    const result = await effect()
    succeeded = result.ok
    return result
  } finally {
    if (!succeeded) await cleanup()
  }
}

/** The artwork service over any `BlobStorage`. With `directUploads` the store's own presigned requests carry the bytes
 * and they are verified by reading them back when claimed; without it they travel through `receiveUpload` and are
 * verified on the way in. Everything else is the same in both modes.
 */
export function createArtworkService(deps: ArtworkServiceDeps): ArtworkService {
  const { repo, uploads, blobs, policy, directUploads } = deps

  const publish = (event: ArtworkEvent) => deps.eventBus.publish(event)

  /** Best effort: a missing file is not an error, and a failing delete only leaves an orphan behind. */
  const deleteFiles = async (keys: readonly BlobKey[]): Promise<void> => {
    for (const key of keys) await blobs.delete(key)
  }

  // ── Receiving bytes ─────────────────────────────────────────────────────────

  /** Stores one part atomically, held to its exact `size`. The first part is also verified against the format allowlist
   * (its head is all the sniffing needs), so a wrong file type is refused before the rest is sent; its verified content
   * is returned (for a one-part upload, that of the whole file).
   */
  const storePart = async (
    staged: StagedUpload,
    part: PartNumber,
    size: ByteSize,
    key: BlobKey,
    body: ByteStream,
  ): AsyncResult<VerifiedContent | undefined, BlobError> => {
    const put = (bytes: ByteStream) => blobs.put(key, MediaType.OctetStream, bytes)
    if (part === PartNumber.First) {
      const rules = ArtworkStoragePolicy.contentRules(policy, staged.purpose, size)
      return Result.map(await ContentIngest.verify(body, rules, put), r => r.content)
    }
    return Result.map(await put(ContentIngest.exactly(body, size)), () => undefined)
  }

  /** Moves `staged` from `from` to `to` after `part`'s bytes were written to `written`. Losing the race is fine when a
   * concurrent request already got the upload to `to` (a retried part); otherwise it is a conflict. The bytes just
   * written are deleted when they can no longer be used: always once the upload is gone (purged or claimed meanwhile),
   * and — unless `written` is the upload's own file, which the winner may hold — once it is past receiving parts.
   */
  const advance = async (
    staged: StagedUpload,
    part: PartNumber,
    from: StagedUploadState,
    to: StagedUploadState,
    written: BlobKey,
    ownedByUpload: boolean,
  ): Outcome<void> => {
    if (await uploads.transition(staged.id, from, to)) return ok()
    const current = await uploads.find(staged.id)
    if (!current) {
      await deleteFiles([written])
      return uploadNotFound(staged.id)
    }
    if (deepEqual(current.state, to)) return ok()
    if (!ownedByUpload && current.state._tag !== 'Receiving') await deleteFiles([written])
    return err(StagedUpload.conflict(current, part))
  }

  /** The objects under `keys` read back to back, each opened only when the previous one is done. */
  async function* concatenated(keys: readonly BlobKey[]): AsyncGenerator<Uint8Array> {
    for (const key of keys) {
      const opened = await blobs.open(key)
      if (!opened.ok) throw new BlobFailure(opened.error)
      if (!opened.value) throw new BlobFailure({ _tag: 'NotFound', key })
      yield* opened.value.body
    }
  }

  /** Every part is stored (the upload is at `from`): puts the whole verified file under `staging/<id>` and records it. A
   * one-part upload was fully verified as its part was stored, so its part is simply moved there; otherwise the parts
   * are concatenated and verified on their way into the store. A refused file discards its parts and restarts the
   * upload; a storage failure keeps them, so sending the last part again retries.
   */
  const complete = async (
    staged: StagedUpload,
    parts: UploadParts,
    from: StagedUploadState,
    verified: VerifiedContent | undefined,
  ): Outcome<ReceivedUpload> => {
    const all = UploadParts.all(parts)
    const partKeys = all.map(p => StagedUpload.partKey(staged.id, p))
    const whole = StagedUpload.stagingKey(staged.id)
    const assemble = async (): AsyncResult<VerifiedContent, BlobError> => {
      if (partKeys.length === 1 && verified)
        return Result.map(await blobs.move(partKeys[0]!, whole, MediaType.OctetStream), () => verified)
      const rules = ArtworkStoragePolicy.contentRules(policy, staged.purpose, staged.declaredSize)
      const put = (bytes: ByteStream) => blobs.put(whole, MediaType.OctetStream, bytes)
      return Result.map(await ContentIngest.verify(concatenated(partKeys), rules, put), r => r.content)
    }
    const assembled = await storage(assemble())
    if (!assembled.ok) {
      if (assembled.error._tag === 'FileRejected') {
        await uploads.transition(staged.id, from, StagedUploadState.Receiving(PartNumber.First))
        await deleteFiles(partKeys)
      }
      return assembled
    }
    const content = assembled.value
    const recorded = await advance(staged, all.at(-1)!, from, StagedUploadState.Received(content), whole, true)
    if (!recorded.ok) return recorded
    await deleteFiles(partKeys)
    return ok({ id: staged.id, fileName: staged.fileName, content })
  }

  // ── Claiming uploads ────────────────────────────────────────────────────────

  const locate = async (
    id: UploadId,
    purpose: UploadPurpose,
    claimant: UploadOwner,
    now: Instant,
  ): Outcome<StagedUpload> => {
    const staged = await uploads.find(id)
    if (!staged) return uploadNotFound(id)
    return Result.map(StagedUpload.checkClaim(staged, claimant, purpose, now), () => staged)
  }

  /** Verifies the bytes a client uploaded straight to `staging/<id>`. They are first moved to the quarantine key, which
   * no presigned request names, and verified there — so what is verified is exactly what gets promoted, whatever the
   * client sends to its URL afterwards. A refused file is deleted (the client may upload it again until the upload
   * expires); an accepted one is recorded as `Received`.
   */
  const verifyDirect = async (staged: StagedUpload): Outcome<Held> => {
    const quarantine = StagedUpload.quarantineKey(staged.id)
    const moved = await blobs.move(StagedUpload.stagingKey(staged.id), quarantine, MediaType.OctetStream)
    // Nothing to move: never uploaded, or moved by an earlier attempt that did not finish (then verified below).
    if (!moved.ok && moved.error._tag !== 'NotFound') return storage(Promise.resolve(moved))
    const stored = await storage(blobs.open(quarantine))
    if (!stored.ok) return stored
    if (!stored.value) return err({ _tag: 'UploadNotReceived', id: staged.id })
    const rules = ArtworkStoragePolicy.contentRules(policy, staged.purpose, staged.declaredSize)
    const content = await storage(ContentIngest.inspect(stored.value.body, rules))
    if (!content.ok) {
      await deleteFiles([quarantine])
      return content
    }
    const recorded = await uploads.transition(staged.id, staged.state, StagedUploadState.Received(content.value))
    return recorded ? ok({ source: quarantine, content: content.value }) : uploadNotFound(staged.id)
  }

  /** The upload's verified content and where its bytes are: recorded once a through-API upload was received;
   * established now for a direct upload. An upload another claim is reserving is reported as missing.
   */
  const held = async (staged: StagedUpload): Outcome<Held> => {
    switch (staged.state._tag) {
      case 'Received':
        return ok({ source: StagedUpload.receivedKey(staged), content: staged.state.content })
      case 'Claiming':
        return uploadNotFound(staged.id)
      case 'Receiving':
        return staged.transfer._tag === 'Direct'
          ? verifyDirect(staged)
          : err({ _tag: 'UploadNotReceived', id: staged.id })
      default:
        return absurd(staged.state)
    }
  }

  const claimFor = async (upload: StagedUpload, artworkId: ArtworkId, revision: number): Outcome<Claim> => {
    const target = fileKey(artworkId, revision, upload.id)
    if (!target.ok) return target
    return Result.map(await held(upload), h => ({ ...h, upload, target: target.value }))
  }

  /** Reserves every claimed upload; if another claim got one first, releases the others and fails like a missing
   * upload.
   */
  const reserve = async (claims: readonly Claim[]): Outcome<void> => {
    const reserved: Claim[] = []
    for (const c of claims) {
      if (await uploads.transition(c.upload.id, received(c), claiming(c))) {
        reserved.push(c)
        continue
      }
      for (const r of reserved) await uploads.transition(r.upload.id, claiming(r), received(r))
      return uploadNotFound(c.upload.id)
    }
    return ok()
  }

  /** Undoes a failed claim (best effort): moves bytes already at their target back and releases the uploads. An upload
   * whose bytes cannot be moved back stays `Claiming` until it is purged.
   */
  const release = async (claims: readonly Claim[]): Promise<void> => {
    for (const c of claims) {
      const at = await blobs.stat(c.target)
      const back = at.ok && at.value ? await blobs.move(c.target, c.source, MediaType.OctetStream) : at
      if (back.ok) await uploads.transition(c.upload.id, claiming(c), received(c))
      else console.warn(`Releasing upload '${c.upload.id}' failed: ${BlobError.message(back.error)}`)
    }
  }

  /** Deletes a claimed upload's record and whatever is left under its staging keys (late parts, bytes a client sent to
   * its direct-upload URL again).
   */
  const discard = async (upload: StagedUpload): Promise<void> => {
    await uploads.remove(upload.id)
    await deleteFiles(StagedUpload.allKeys(upload))
  }

  /** Claims `file`'s uploads for revision `revision` of artwork `artworkId`:
   *   1. checks every referenced upload (owner, expiry, purpose) and establishes its verified content;
   *   2. builds the aggregate with `build` (pure — any refusal leaves the uploads claimable);
   *   3. reserves the uploads (`Received` → `Claiming`, so of two concurrent claims only one wins);
   *   4. moves the bytes to the artwork's keys and saves the aggregate — when either fails, the bytes are moved back and
   *      the uploads released, so the claim may be retried;
   *   5. discards the uploads.
   */
  const claimFiles = async (
    artworkId: ArtworkId,
    revision: number,
    file: FileUpload,
    claimant: UploadOwner,
    now: Instant,
    build: (file: AssetFileMetadata) => Result<ArtworkSubmission, ArtworkError>,
  ): Outcome<ArtworkSubmission> => {
    const original = await locate(file.original, 'Original', claimant, now)
    if (!original.ok) return original
    const preview = file.preview ? await locate(file.preview, 'Preview', claimant, now) : ok(undefined)
    if (!preview.ok) return preview
    const originalClaim = await claimFor(original.value, artworkId, revision)
    if (!originalClaim.ok) return originalClaim
    const previewClaim = preview.value ? await claimFor(preview.value, artworkId, revision) : ok(undefined)
    if (!previewClaim.ok) return previewClaim

    const built = build({
      fileName: original.value.fileName,
      original: storedFile(originalClaim.value),
      ...(previewClaim.value && { preview: storedFile(previewClaim.value) }),
    })
    if (!built.ok) return built

    const claims = previewClaim.value ? [originalClaim.value, previewClaim.value] : [originalClaim.value]
    const reserved = await reserve(claims)
    if (!reserved.ok) return reserved
    const promoted = await cleaningUp(
      async () => {
        for (const c of claims) {
          const moved = await storage(blobs.move(c.source, c.target, FileFormat.info(c.content.format).mediaType))
          if (!moved.ok) return moved
        }
        await repo.save(built.value)
        return ok()
      },
      () => release(claims),
    )
    if (!promoted.ok) return promoted
    for (const c of claims) await discard(c.upload)
    return built
  }

  const publishUploaded = (s: ArtworkSubmission, now: Instant) =>
    publish({
      _tag: 'ArtworkUploaded',
      artworkId: s.id,
      owner: s.owner,
      componentKey: s.componentKey,
      revisionNumber: ArtworkSubmission.latest(s).revisionNumber,
      occurredAt: now,
    })

  // ── Submissions ─────────────────────────────────────────────────────────────

  /** Loads artwork `id`, applies `change` and saves the result. */
  const update = async (
    id: ArtworkId,
    change: (s: ArtworkSubmission, now: Instant) => Result<ArtworkSubmission, ArtworkError>,
    event?: (s: ArtworkSubmission, now: Instant) => ArtworkEvent,
  ): Outcome<ArtworkSubmissionView> => {
    const now = Instant.now()
    const submission = await repo.findById(id)
    if (!submission) return notFound(id)
    const changed = change(submission, now)
    if (!changed.ok) return changed
    await repo.save(changed.value)
    if (event) await publish(event(changed.value, now))
    return ok(ArtworkSubmission.toView(changed.value))
  }

  /** Server-side copies of `file`'s objects into `newId`'s folder (same file names). */
  const copyFiles = async (file: AssetFileMetadata, newId: ArtworkId): Outcome<AssetFileMetadata> => {
    const copyOne = async (stored: StoredFile): Outcome<StoredFile> => {
      const to = blobKey(BlobKey.of(`artwork/${newId}/${BlobKey.fileName(stored.key)}`))
      if (!to.ok) return to
      return Result.map(await storage(blobs.copy(stored.key, to.value)), () => ({ ...stored, key: to.value }))
    }
    const original = await copyOne(file.original)
    if (!original.ok) return original
    const { preview } = file
    if (!preview) return ok({ ...file, original: original.value })
    const copied = await cleaningUp(
      () => copyOne(preview),
      () => deleteFiles([original.value.key]),
    )
    return Result.map(copied, p => ({ ...file, original: original.value, preview: p }))
  }

  return {
    async beginUpload(cmd) {
      const max = ArtworkStoragePolicy.maxFileBytes(policy, cmd.purpose, cmd.uploader)
      if (cmd.size === 0) return err({ _tag: 'FileRejected', reason: { _tag: 'Empty' } })
      if (cmd.size > max) return err({ _tag: 'FileTooLarge', size: cmd.size, max })
      const now = Instant.now()
      if ((await uploads.countOpen(cmd.owner, now)) >= policy.maxOpenUploads)
        return err({ _tag: 'TooManyOpenUploads', max: policy.maxOpenUploads })

      const id = UploadId.random()
      const expiresAt = Instant.plus(now, policy.uploadTtl)
      let target: UploadTarget = { _tag: 'ThroughApi', partSize: policy.uploadPartSize }
      if (directUploads) {
        const request = await storage(directUploads.presignUpload(StagedUpload.stagingKey(id), cmd.size, expiresAt))
        if (!request.ok) return request
        target = { _tag: 'Direct', request: request.value }
      }
      const transfer = target._tag === 'Direct' ? { _tag: target._tag } : target
      await uploads.insert(StagedUpload.begin(id, cmd, transfer, now, expiresAt))
      return ok({ id, target, size: cmd.size, expiresAt })
    },

    async receiveUpload(id, owner, part, body): Outcome<UploadProgress> {
      const now = Instant.now()
      const staged = await uploads.find(id)
      if (!staged) return uploadNotFound(id)
      const intake = StagedUpload.acceptPart(staged, owner, part, now)
      if (!intake.ok) return intake
      if (intake.value._tag === 'Replay') {
        // The answer to the last part was lost and the client sent it again: same answer, nothing stored.
        const drained = await storage(
          blobResult(async () => {
            for await (const _ of body);
          }),
        )
        const { content } = intake.value
        return Result.map(drained, () => ({ _tag: 'Complete', upload: { id, fileName: staged.fileName, content } }))
      }

      const { parts, size, next: expected } = intake.value
      const key = StagedUpload.partKey(id, part)
      const verified = await storage(storePart(staged, part, size, key, body))
      if (!verified.ok) return verified
      const next = PartNumber.next(part)
      const stored = StagedUploadState.Receiving(next)
      const advanced = await advance(staged, part, StagedUploadState.Receiving(expected), stored, key, false)
      if (!advanced.ok) return advanced
      if (!UploadParts.isLast(parts, part)) return ok({ _tag: 'PartStored', id, next })
      const completed = await complete(staged, parts, stored, verified.value)
      return Result.map(completed, upload => ({ _tag: 'Complete', upload }))
    },

    async purgeExpiredUploads() {
      let purged = 0
      for (const staged of await uploads.expired(Instant.now()))
        if (await uploads.remove(staged.id)) {
          await deleteFiles(StagedUpload.allKeys(staged))
          purged++
        }
      return purged
    },

    async upload(cmd) {
      const now = Instant.now()
      const claimed = await claimFiles(cmd.artworkId, 1, cmd.file, cmd.uploadedBy, now, file =>
        ArtworkSubmission.create({
          id: cmd.artworkId,
          owner: cmd.owner,
          componentKey: cmd.componentKey,
          file,
          specs: cmd.extractedSpecs,
          requirement: cmd.requirement,
          now,
          versionIndex: cmd.versionIndex,
          source: cmd.source,
        }),
      )
      if (!claimed.ok) return claimed
      await publishUploaded(claimed.value, now)
      return ok(ArtworkSubmission.toView(claimed.value))
    },

    async uploadRevision(cmd) {
      const cap = ArtworkStoragePolicy.revisionCap(policy, cmd.uploader)
      const now = Instant.now()
      const submission = await repo.findById(cmd.artworkId)
      if (!submission) return notFound(cmd.artworkId)
      // Refused before any upload is inspected or claimed.
      const revisable = ArtworkSubmission.checkRevisable(submission, cap)
      if (!revisable.ok) return revisable
      const number = ArtworkSubmission.nextRevisionNumber(submission)
      const claimed = await claimFiles(submission.id, number, cmd.file, cmd.uploadedBy, now, file =>
        ArtworkSubmission.addRevision(submission, file, cmd.extractedSpecs, cmd.requirement, now, cap),
      )
      if (!claimed.ok) return claimed
      await publishUploaded(claimed.value, now)
      return ok(ArtworkSubmission.toView(claimed.value))
    },

    runPreflight: (artworkId, requirement) =>
      update(artworkId, (s, now) => ok(ArtworkSubmission.withPreflight(s, requirement, now))),

    approve: (artworkId, operatorId, overrideWarningsOrFailures = false) =>
      update(
        artworkId,
        (s, now) => ArtworkSubmission.approve(s, operatorId, overrideWarningsOrFailures, now),
        (s, now) => ({
          _tag: 'ArtworkApproved',
          artworkId: s.id,
          owner: s.owner,
          approvedBy: operatorId,
          occurredAt: now,
        }),
      ),

    requestChanges: (artworkId, notes) =>
      update(
        artworkId,
        s => ArtworkSubmission.requestChanges(s, notes),
        (s, now) => ({
          _tag: 'ArtworkChangesRequested',
          artworkId: s.id,
          owner: s.owner,
          componentKey: s.componentKey,
          notes,
          occurredAt: now,
        }),
      ),

    reject: (artworkId, operatorId, reason) =>
      update(
        artworkId,
        s => ArtworkSubmission.reject(s, reason),
        (s, now) => ({
          _tag: 'ArtworkRejected',
          artworkId: s.id,
          owner: s.owner,
          componentKey: s.componentKey,
          rejectedBy: operatorId,
          reason,
          occurredAt: now,
        }),
      ),

    reassignOwner: (artworkId, newOwner) =>
      update(artworkId, s =>
        // Only drafts are claimable: an artwork already attached to an order line can never be moved elsewhere.
        ArtworkOwner.isDraft(s.owner)
          ? ok(ArtworkSubmission.withOwner(s, newOwner))
          : err({ _tag: 'NotADraft', id: artworkId, owner: s.owner }),
      ),

    async copyDraft(sourceId, newId) {
      const now = Instant.now()
      const source = await repo.findById(sourceId)
      if (!source) return notFound(sourceId)
      if (!ArtworkOwner.isDraft(source.owner)) return err({ _tag: 'NotADraft', id: sourceId, owner: source.owner })
      const latest = ArtworkSubmission.latest(source)
      const file = await copyFiles(latest.file, newId)
      if (!file.ok) return file
      const copied: ArtworkSubmission = {
        ...source,
        id: newId,
        revisions: [{ ...latest, revisionNumber: 1, file: file.value, uploadedAt: now }],
      }
      await cleaningUp(
        async () => ok(await repo.save(copied)),
        () => deleteFiles(AssetFileMetadata.storedFiles(file.value).map(f => f.key)),
      )
      await publishUploaded(copied, now)
      return ok(ArtworkSubmission.toView(copied))
    },

    async deleteDraft(artworkId) {
      const submission = await repo.findById(artworkId)
      if (!submission) return notFound(artworkId)
      if (!ArtworkOwner.isDraft(submission.owner))
        return err({ _tag: 'CannotDeleteNonDraft', id: artworkId, owner: submission.owner })
      await repo.delete(artworkId)
      await deleteFiles(submission.revisions.flatMap(r => AssetFileMetadata.storedFiles(r.file).map(f => f.key)))
      return ok()
    },

    async transferDrafts(from, to) {
      const drafts = await repo.findByOwner(ArtworkOwner.Draft(from))
      for (const d of drafts) await repo.save(ArtworkSubmission.withOwner(d, ArtworkOwner.Draft(to)))
      await uploads.transferOwner(UploadOwner.Shopper(from), UploadOwner.Shopper(to))
      return drafts.length
    },

    async claimDesignAssetUpload(uploadId, owner, destinationKey) {
      const staged = await locate(uploadId, 'DesignAsset', owner, Instant.now())
      if (!staged.ok) return staged
      const verified = await held(staged.value)
      if (!verified.ok) return verified
      const { source, content } = verified.value
      const target = blobKey(destinationKey(content.sha256))
      if (!target.ok) return target
      const claim: Claim = { upload: staged.value, source, target: target.value, content }
      const reserved = await reserve([claim])
      if (!reserved.ok) return reserved
      const existing = await cleaningUp(
        () => storage(blobs.stat(claim.target)),
        async () => {
          await uploads.transition(uploadId, claiming(claim), received(claim))
        },
      )
      if (!existing.ok) return existing
      // Destination keys are content-addressed: an object already there holds the same bytes.
      if (!existing.value) {
        const moved = await cleaningUp(
          () => storage(blobs.move(source, claim.target, FileFormat.info(content.format).mediaType)),
          () => release([claim]),
        )
        if (!moved.ok) return moved
      }
      await discard(staged.value)
      return ok([staged.value.fileName, storedFile(claim)])
    },

    attachDesignSnapshot: (artworkId, snapshotId) =>
      update(artworkId, s => ok(ArtworkSubmission.withDesignSnapshot(s, snapshotId))),

    async getById(artworkId) {
      const submission = await repo.findById(artworkId)
      return submission ? ok(ArtworkSubmission.toView(submission)) : notFound(artworkId)
    },

    listByOwner: async owner => (await repo.findByOwner(owner)).map(ArtworkSubmission.toView),
  }
}
