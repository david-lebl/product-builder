import {
  type AsyncResult,
  BlobError,
  type BlobStorage,
  Bytes,
  type EventBus,
  err,
  Instant,
  MediaType,
  ok,
  Result,
  Sha256,
} from '@mpb/shared'
import type { DesignError } from './design-error.ts'
import { DesignDocument } from './document.ts'
import type { ProductionOutputId } from './ids.ts'
import { type PdfRenderer, type RenderedPdfFile, StubPdfRenderer } from './pdf-renderer.ts'
import type { DesignAssetRepository, DesignSnapshotRepository, ProductionOutputRepository } from './ports.ts'
import {
  ProductionArea,
  type ProductionFile,
  type ProductionOutput,
  ProductionOutputStatus,
  type ProductionProfile,
} from './production.ts'
import { ProductionProfiles } from './production-profiles.ts'
import type { DesignSnapshot } from './project.ts'
import type { DesignProductionService, GenerateProductionPdfCmd, ProductionPdfGenerated } from './services.ts'

export function createDesignProductionService(deps: {
  snapshots: DesignSnapshotRepository
  assets: DesignAssetRepository
  outputs: ProductionOutputRepository
  blobs: BlobStorage
  renderer?: PdfRenderer | undefined
  events?: EventBus | undefined
}): DesignProductionService {
  const { snapshots, assets, outputs, blobs, renderer = StubPdfRenderer, events } = deps

  /** Saves a new output of `cmd` with the given status. */
  const start = async (
    cmd: GenerateProductionPdfCmd,
    status: ProductionOutputStatus,
  ): AsyncResult<{ output: ProductionOutput; snapshot: DesignSnapshot; profile: ProductionProfile }, DesignError> => {
    const snapshot = await snapshots.findById(cmd.snapshotId)
    if (!snapshot) return err({ _tag: 'SnapshotNotFound', snapshotId: cmd.snapshotId })
    const profile = ProductionProfiles.find(cmd.profileId)
    if (!profile) return err({ _tag: 'ProfileNotFound', profileId: cmd.profileId })
    const output: ProductionOutput = {
      id: cmd.outputId,
      snapshotId: snapshot.id,
      orderId: snapshot.orderId,
      lineIndex: snapshot.lineIndex,
      componentKey: snapshot.componentKey,
      artworkId: snapshot.artworkId,
      profileId: profile.id,
      profileName: profile.name,
      ripProvider: profile.ripProvider,
      packaging: profile.packaging,
      status,
      files: [],
      requestedBy: cmd.requestedBy,
      createdAt: Instant.now(),
      includeWhiteUnderprint: cmd.includeWhiteUnderprint ?? false,
    }
    await outputs.save(output)
    return ok({ output, snapshot, profile })
  }

  const markFailed = async (output: ProductionOutput, reason: string): Promise<ProductionOutput> => {
    const failed = { ...output, status: ProductionOutputStatus.Failed(reason), completedAt: Instant.now() }
    await outputs.save(failed)
    return failed
  }

  /** Renders and stores the files of a `Generating` output; any failure ends as a `Failed` output. */
  const renderClaimed = async (
    output: ProductionOutput,
    snapshot: DesignSnapshot,
    profile: ProductionProfile,
  ): Promise<ProductionOutput> => {
    const rendered = await attempt(
      async () =>
        renderer.render({
          snapshot,
          profile,
          assets: await assets.findByIds(DesignDocument.usedAssetIds(snapshot.document)),
          includeWhiteUnderprint: output.includeWhiteUnderprint,
        }),
      reason => reason,
    )
    if (!rendered.ok) return markFailed(output, rendered.error)
    const stored = await attempt(() => storeFiles(output, rendered.value), BlobError.message)
    if (!stored.ok) return markFailed(output, `Failed to store generated PDF: ${stored.error}`)
    const completedAt = Instant.now()
    const ready = { ...output, status: ProductionOutputStatus.Ready, files: stored.value, completedAt }
    await outputs.save(ready)
    const event: ProductionPdfGenerated = {
      _tag: 'ProductionPdfGenerated',
      outputId: ready.id,
      orderId: ready.orderId,
      snapshotId: ready.snapshotId,
      profileId: ready.profileId,
      occurredAt: completedAt,
    }
    await events?.publish(event)
    return ready
  }

  const storeFiles = async (
    { orderId, id }: ProductionOutput,
    files: readonly RenderedPdfFile[],
  ): AsyncResult<ProductionFile[], BlobError> => {
    const stored: ProductionFile[] = []
    for (const { role, fileName, bytes } of files) {
      const key = Result.orThrow(ProductionArea.fileKey(orderId, id, role))
      const info = await blobs.put(key, MediaType.Pdf, Bytes.streamOf(bytes))
      if (!info.ok) return info
      stored.push({
        role,
        fileName,
        blobKey: info.value.key,
        format: 'pdf',
        size: info.value.size,
        sha256: Sha256.digest(bytes),
      })
    }
    return ok(stored)
  }

  const runJob = async (job: ProductionOutput): Promise<ProductionOutput> => {
    const snapshot = await snapshots.findById(job.snapshotId)
    if (!snapshot) return markFailed(job, `Design snapshot '${job.snapshotId}' not found`)
    const profile = ProductionProfiles.find(job.profileId)
    if (!profile) return markFailed(job, `Production profile '${job.profileId}' not found`)
    return renderClaimed(job, snapshot, profile)
  }

  const getOutput = async (outputId: ProductionOutputId): AsyncResult<ProductionOutput, DesignError> => {
    const output = await outputs.findById(outputId)
    return output ? ok(output) : err({ _tag: 'OutputNotFound', outputId })
  }

  return {
    listProfiles: () => [...ProductionProfiles.all],

    async recommendProfile(snapshotId) {
      const snapshot = await snapshots.findById(snapshotId)
      return snapshot
        ? ok(ProductionProfiles.recommendFor(snapshot.document))
        : err({ _tag: 'SnapshotNotFound', snapshotId })
    },

    async enqueue(cmd) {
      return Result.map(await start(cmd, ProductionOutputStatus.Queued), s => s.output)
    },

    async generate(cmd) {
      const started = await start(cmd, ProductionOutputStatus.Generating)
      if (!started.ok) return started
      const { output, snapshot, profile } = started.value
      return ok(await renderClaimed(output, snapshot, profile))
    },

    async processQueued(limit = 8) {
      const report = { processed: 0, ready: 0, failed: 0 }
      for (const job of await outputs.claimQueued(Math.max(1, limit))) {
        const { status } = await runJob(job)
        report.processed++
        if (status._tag === 'Ready') report.ready++
        else if (status._tag === 'Failed') report.failed++
      }
      return report
    },

    recoverStaleGenerating: olderThan => outputs.requeueStaleGenerating(olderThan),
    listByOrder: orderId => outputs.findByOrder(orderId),
    getOutput,

    async openFile(outputId, role) {
      const output = await getOutput(outputId)
      if (!output.ok) return output
      const missing = err({ _tag: 'OutputFileNotFound', outputId, role } as const)
      const file = output.value.files.find(f => f.role === role)
      if (!file) return missing
      const content = await blobs.open(file.blobKey)
      if (!content.ok) return err({ _tag: 'StorageUnavailable', detail: BlobError.message(content.error) })
      return content.value ? ok([file, content.value]) : missing
    },
  }
}

/** Runs `f` with its typed failure described by `describe` and anything it throws by the exception's message. */
const attempt = async <A, E>(f: () => AsyncResult<A, E>, describe: (e: E) => string): AsyncResult<A, string> => {
  try {
    return Result.mapError(await f(), describe)
  } catch (e) {
    return err(e instanceof Error ? e.message : String(e))
  }
}

/** Background worker draining queued manufacturing PDF jobs outside the checkout request path. */
export const ProductionPdfDispatcher = {
  /** Requeues stale `Generating` jobs an unclean crash left behind, then renders queued jobs every `intervalMs` until
   * `signal` aborts (resolving once the running round is done). Job failures are persisted as `Failed(reason)`; a round
   * that throws is logged and the next one runs as usual.
   */
  async loop(
    service: DesignProductionService,
    signal: AbortSignal,
    intervalMs = 2000,
    staleAfterMs = 10 * 60_000,
  ): Promise<void> {
    try {
      const n = await service.recoverStaleGenerating(Instant.plus(Instant.now(), -staleAfterMs))
      if (n > 0) console.warn(`Production PDF worker: requeued ${n} stale Generating job(s) after startup`)
    } catch (e) {
      console.error('Production PDF worker: stale job recovery failed', e)
    }
    while (!signal.aborted) {
      try {
        const { processed, ready, failed } = await service.processQueued()
        if (failed > 0) console.warn(`Production PDF worker: processed=${processed} ready=${ready} failed=${failed}`)
        else if (ready > 0) console.info(`Production PDF worker: generated ${ready} manufacturing PDF output(s)`)
      } catch (e) {
        console.error('Production PDF worker cycle failed', e)
      }
      await sleep(intervalMs, signal)
    }
  },
}

const sleep = (ms: number, signal: AbortSignal): Promise<void> =>
  new Promise(resolve => {
    if (signal.aborted) return resolve()
    const done = () => {
      clearTimeout(timer)
      signal.removeEventListener('abort', done)
      resolve()
    }
    const timer = setTimeout(done, ms)
    signal.addEventListener('abort', done)
  })
