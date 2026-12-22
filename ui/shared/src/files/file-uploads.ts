import type { UploadId, UploadPurpose } from '@mpb/artwork-core'
import type { SessionToken } from '@mpb/identity-core'
import { type AsyncResult, ByteSize, type Result } from '@mpb/shared'
import { type BrowserPickedFile, TransferProgress, type UploadIssue, type UploadTransport } from '@mpb/ui-files'
import { type Loaders, ref } from '@mpb/ui-kit'
import { batch } from 'solid-js'

/** Where the upload of one drop zone stands. */
export type UploadState =
  | { _tag: 'Idle' }
  | { _tag: 'Uploading'; progress: TransferProgress }
  /** Every byte is out; the server verifies the file and it is being attached. */
  | { _tag: 'Verifying' }
  | { _tag: 'Done' }
  | { _tag: 'Failed'; issue: UploadIssue }

/** One upload started by the user: what it is for (`target`) and the picked file. `seq` makes every pick distinct, so
 * picking the same file again restarts the upload.
 */
export type UploadJob<T> = { seq: number; target: T; file: BrowserPickedFile }

/** What a drop zone needs: its upload's state and file (for an instant local preview), how to start one and how to
 * cancel it. The accessors are tracked.
 */
export type UploadZone = {
  state(): UploadState
  file(): BrowserPickedFile | undefined
  pick(file: BrowserPickedFile): void
  cancel(): void
}

/** Attaches a finished upload. `signal` aborts when the zone's upload is cancelled or replaced. */
export type ClaimUpload<T> = (
  job: UploadJob<T>,
  upload: UploadId,
  signal: AbortSignal,
) => AsyncResult<void, UploadIssue>

type Token = Result<SessionToken, UploadIssue>

/** The file uploads of one page, one per drop zone: zones (`K`, e.g. the components of a multi-component product) upload
 * independently and in parallel, while picking another file in the same zone (for any of its targets `T`) or cancelling
 * it interrupts that zone's running upload only.
 *
 * Event handlers only `pick` / `cancel` (they set state); `run` observes it on the page's [[Loaders]] and, per job,
 * uploads the file through an [[UploadTransport]] (`Uploading` → `Verifying`), then `claim`s the finished upload
 * (`Done`), or records why it failed (`Failed`).
 */
export class FileUploads<K, T = K> {
  readonly #zoneOf: (target: T) => K
  readonly #requested = ref<Readonly<Record<string, UploadJob<T>>>>({})
  readonly #states = ref<Readonly<Record<string, { job: UploadJob<T>; state: UploadState }>>>({})
  #seq = 0

  /** `zoneOf` groups the targets into drop zones (one running upload per zone); zones are plain JSON-able values. */
  constructor(zoneOf: (target: T) => K) {
    this.#zoneOf = zoneOf
  }

  /** Starts uploading `file` for `target`, replacing (interrupting) any running upload of the same zone. */
  pick(target: T, file: BrowserPickedFile): void {
    const job = { seq: ++this.#seq, target, file }
    this.#requested.update(jobs => ({ ...jobs, [keyOf(this.#zoneOf(target))]: job }))
  }

  /** Stops the upload of `zone` (nothing is claimed) and returns it to `Idle`. */
  cancel(zone: K): void {
    this.#keep(key => key !== keyOf(zone))
  }

  /** Stops every upload of the page (e.g. when the session changes). */
  cancelAll(): void {
    this.#keep(() => false)
  }

  /** The state of `zone`'s upload. */
  state(zone: K): UploadState {
    return this.#states()[keyOf(zone)]?.state ?? { _tag: 'Idle' }
  }

  /** The file being uploaded (or last uploaded) in `zone`. */
  file(zone: K): BrowserPickedFile | undefined {
    return this.#states()[keyOf(zone)]?.job.file
  }

  /** The state of the upload of `target`'s zone. */
  stateOf(target: T): UploadState {
    return this.state(this.#zoneOf(target))
  }

  /** The drop zone `target` belongs to; a picked file is uploaded for `target`. */
  zone(target: T): UploadZone {
    const zone = this.#zoneOf(target)
    return {
      state: () => this.state(zone),
      file: () => this.file(zone),
      pick: file => this.pick(target, file),
      cancel: () => this.cancel(zone),
    }
  }

  /** Runs every picked job in the background (see the class doc); start it once. */
  run(
    loaders: Loaders,
    transport: UploadTransport,
    token: () => Token | Promise<Token>,
    claim: ClaimUpload<T>,
    purpose: UploadPurpose = 'Original',
  ): void {
    loaders.latestEach(this.#requested, async (key, job, { signal, wait }) => {
      const show = (state: UploadState) => {
        // Not once the job is cancelled or replaced.
        if (this.#requested.peek()[key]?.seq === job.seq)
          this.#states.update(states => ({ ...states, [key]: { job, state } }))
      }
      const report = (progress: TransferProgress) =>
        show(TransferProgress.isComplete(progress) ? { _tag: 'Verifying' } : { _tag: 'Uploading', progress })

      const upload = async (): AsyncResult<void, UploadIssue> => {
        report({ sent: ByteSize.zero, total: job.file.size })
        const session = await wait(token())
        if (!session.ok) return session
        const sent = await wait(transport.upload(session.value, purpose, job.file, report, signal))
        if (!sent.ok) return sent
        show({ _tag: 'Verifying' })
        return wait(claim(job, sent.value, signal))
      }
      const result = await upload()
      show(result.ok ? { _tag: 'Done' } : { _tag: 'Failed', issue: result.error })
    })
  }

  /** Forgets the jobs and shown states of every other zone. */
  #keep(kept: (key: string) => boolean): void {
    const filter = <A>(all: Readonly<Record<string, A>>) =>
      Object.fromEntries(Object.entries(all).filter(([key]) => kept(key)))
    batch(() => {
      this.#requested.update(filter)
      this.#states.update(filter)
    })
  }
}

const keyOf = (zone: unknown): string => (typeof zone === 'string' ? zone : JSON.stringify(zone))
