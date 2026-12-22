import {
  type ArtworkId,
  type ComponentKey,
  type DesignSnapshotId,
  type EmployeeId,
  err,
  type Instant,
  type NonEmpty,
  type NonEmptyString,
  ok,
  Result,
} from '@mpb/shared'
import {
  type ArtworkOwner,
  type ArtworkRevision,
  type ArtworkSource,
  type ArtworkStatus,
  type ArtworkSubmissionView,
  type AssetFileMetadata,
  type ExtractedFileSpecs,
  PreflightReport,
  type PreflightRequirement,
} from './artwork.ts'
import type { ArtworkError } from './artwork-error.ts'
import { PreflightEvaluator } from './preflight.ts'

/** The artwork submission aggregate with its immutable revision history (oldest first). */
export type ArtworkSubmission = {
  id: ArtworkId
  owner: ArtworkOwner
  componentKey: ComponentKey
  versionIndex: number
  status: ArtworkStatus
  revisions: NonEmpty<ArtworkRevision>
  source: ArtworkSource
}

type Changed = Result<ArtworkSubmission, ArtworkError>

const finalized = (s: ArtworkSubmission) => err({ _tag: 'AlreadyFinalized', id: s.id, status: s.status } as const)

/** Status after a file is uploaded: the preflight result when a requirement was evaluated, else plain `Uploaded`. */
const statusAfter = (report: PreflightReport | undefined): ArtworkStatus => {
  if (!report) return { _tag: 'Uploaded' }
  return { _tag: PreflightReport.hasFailures(report) ? 'PreflightFailed' : 'PreflightPassed' }
}

const revision = (
  revisionNumber: number,
  file: AssetFileMetadata,
  extractedSpecs: ExtractedFileSpecs,
  requirement: PreflightRequirement | undefined,
  now: Instant,
): ArtworkRevision => {
  const preflight = requirement && PreflightEvaluator.evaluate(extractedSpecs, requirement, now)
  return { revisionNumber, file, extractedSpecs, uploadedAt: now, ...(preflight && { preflight }) }
}

export const ArtworkSubmission = {
  create: (s: {
    id: ArtworkId
    owner: ArtworkOwner
    componentKey: ComponentKey
    file: AssetFileMetadata
    specs: ExtractedFileSpecs
    requirement?: PreflightRequirement | undefined
    now: Instant
    versionIndex?: number | undefined
    source?: ArtworkSource | undefined
  }): Changed => {
    const versionIndex = s.versionIndex ?? 1
    if (versionIndex < 1) return err({ _tag: 'InvalidVersionIndex', versionIndex })
    const first = revision(1, s.file, s.specs, s.requirement, s.now)
    return ok({
      id: s.id,
      owner: s.owner,
      componentKey: s.componentKey,
      versionIndex,
      status: statusAfter(first.preflight),
      revisions: [first],
      source: s.source ?? { _tag: 'CustomerUpload' },
    })
  },

  latest: (s: ArtworkSubmission): ArtworkRevision => s.revisions.at(-1)!,
  nextRevisionNumber: (s: ArtworkSubmission): number => s.revisions.length + 1,

  /** Whether another revision may be added: not once approved, and not beyond `cap` revisions. */
  checkRevisable: (s: ArtworkSubmission, cap: number | undefined): Result<void, ArtworkError> => {
    if (s.status._tag === 'OperatorApproved') return finalized(s)
    return cap !== undefined && s.revisions.length >= cap ? err({ _tag: 'TooManyRevisions', id: s.id, max: cap }) : ok()
  },

  addRevision: (
    s: ArtworkSubmission,
    file: AssetFileMetadata,
    specs: ExtractedFileSpecs,
    requirement: PreflightRequirement | undefined,
    now: Instant,
    cap: number | undefined,
  ): Changed =>
    Result.map(ArtworkSubmission.checkRevisable(s, cap), () => {
      const added = revision(ArtworkSubmission.nextRevisionNumber(s), file, specs, requirement, now)
      return { ...s, status: statusAfter(added.preflight), revisions: [...s.revisions, added] }
    }),

  /** Re-evaluates the latest revision against `req`. */
  withPreflight: (s: ArtworkSubmission, req: PreflightRequirement, now: Instant): ArtworkSubmission => {
    const latest = ArtworkSubmission.latest(s)
    const preflight = PreflightEvaluator.evaluate(latest.extractedSpecs, req, now)
    const revisions = [...s.revisions.slice(0, -1), { ...latest, preflight }] as unknown as NonEmpty<ArtworkRevision>
    return { ...s, status: statusAfter(preflight), revisions }
  },

  approve: (s: ArtworkSubmission, operatorId: EmployeeId, overrideFailures: boolean, now: Instant): Changed => {
    if (s.status._tag === 'PreflightFailed' && !overrideFailures)
      return err({ _tag: 'CannotApproveFailedPreflight', id: s.id })
    if (s.status._tag === 'Rejected') return finalized(s)
    return ok({ ...s, status: { _tag: 'OperatorApproved', approvedBy: operatorId, approvedAt: now } })
  },

  requestChanges: (s: ArtworkSubmission, notes: NonEmptyString): Changed =>
    s.status._tag === 'OperatorApproved' ? finalized(s) : ok({ ...s, status: { _tag: 'ChangesRequested', notes } }),

  reject: (s: ArtworkSubmission, reason: NonEmptyString): Changed =>
    s.status._tag === 'OperatorApproved' ? finalized(s) : ok({ ...s, status: { _tag: 'Rejected', reason } }),

  withOwner: (s: ArtworkSubmission, owner: ArtworkOwner): ArtworkSubmission => ({ ...s, owner }),

  /** Only Design Studio artwork has a snapshot; anything else stays as it is. */
  withDesignSnapshot: (s: ArtworkSubmission, snapshotId: DesignSnapshotId): ArtworkSubmission =>
    s.source._tag === 'DesignStudio' ? { ...s, source: { ...s.source, snapshotId } } : s,

  toView: (s: ArtworkSubmission): ArtworkSubmissionView => ({
    id: s.id,
    owner: s.owner,
    componentKey: s.componentKey,
    versionIndex: s.versionIndex,
    status: s.status,
    latestRevision: ArtworkSubmission.latest(s),
    revisionCount: s.revisions.length,
    revisions: [...s.revisions],
    createdAt: s.revisions[0].uploadedAt,
    source: s.source,
  }),
}
