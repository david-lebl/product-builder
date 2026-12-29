package mpbuilder.ui.shared.files

import com.raquo.laminar.api.L.Signal
import zio.*
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.files.*

import mpbuilder.shared.ByteSize
import mpbuilder.artwork.{UploadId, UploadPurpose}
import mpbuilder.identity.SessionToken
import mpbuilder.shared.Effects
import mpbuilder.ui.kit.task.Loaders

/** Where the upload of one drop zone stands. */
enum UploadState derives CanEqual:
  case Idle
  case Uploading(progress: TransferProgress)

  /** Every byte is out; the server verifies the file and it is being attached. */
  case Verifying
  case Done
  case Failed(issue: UploadIssue)

/** One upload started by the user: what it is for (`target`) and the picked file. `seq` makes every pick distinct, so
  * picking the same file again restarts the upload.
  */
final case class UploadJob[T](seq: Long, target: T, file: BrowserPickedFile) derives CanEqual

/** What a drop zone needs: its upload's state and file (for an instant local preview), how to start one, how to repeat
  * a failed one and how to cancel it.
  */
final case class UploadZone(
    state: Signal[UploadState],
    file: Signal[Option[BrowserPickedFile]],
    pick: BrowserPickedFile => UIO[Unit],
    retry: UIO[Unit],
    cancel: UIO[Unit]
)

/** The file uploads of one page, one per drop zone: zones (`K`, e.g. the components of a multi-component product)
  * upload independently and in parallel, while picking another file in the same zone — for any of its targets `T` —
  * or cancelling it interrupts that zone's running upload only.
  *
  * Event handlers only [[pick]] / cancel (set a signal); [[run]] observes it on the page's [[Loaders]] and, per job,
  * uploads the file through an [[UploadTransport]] (`Uploading` → `Verifying`), then `claim`s the finished upload
  * (`Done`), or records why it failed (`Failed`). Closing the page's `Scope` interrupts them all.
  */
final class FileUploads[K, T] private (
    zoneOf: T => K,
    seqs: Ref[Long],
    requested: VarRef[Map[K, UploadJob[T]]],
    states: VarRef[Map[K, (UploadJob[T], UploadState)]]
):

  /** Starts uploading `file` for `target`, replacing (interrupting) any running upload of the same zone. */
  def pick(target: T, file: BrowserPickedFile): UIO[Unit] =
    seqs
      .updateAndGet(_ + 1)
      .flatMap(n => requested.updateAndGet(_.updated(zoneOf(target), UploadJob(n, target, file))).unit)

  /** Uploads the file of zone `zone` once more, for the target it was picked for; nothing unless its upload failed. */
  def retry(zone: K): UIO[Unit] =
    states.get.map(_.get(zone)).flatMap {
      case Some((job, UploadState.Failed(_))) => pick(job.target, job.file)
      case _                                  => ZIO.unit
    }

  /** Stops the upload of zone `zone` (nothing is claimed) and returns it to `Idle`. */
  def cancel(zone: K): UIO[Unit] = requested.updateAndGet(_ - zone).unit

  /** Stops every upload of the page (e.g. when the session changes). */
  def cancelAll: UIO[Unit] = requested.set(Map.empty)

  /** The state of zone `zone`'s upload. */
  def state(zone: K): Signal[UploadState] = states.map(_.get(zone).fold(UploadState.Idle)(_._2))

  /** The file being uploaded (or last uploaded) in zone `zone`. */
  def file(zone: K): Signal[Option[BrowserPickedFile]] = states.map(_.get(zone).map(_._1.file))

  /** The state of the upload of `target`'s zone. */
  def stateOf(target: T): Signal[UploadState] = state(zoneOf(target))

  /** The drop zone `target` belongs to; a picked file is uploaded for `target`. */
  def zone(target: T): UploadZone =
    val key = zoneOf(target)
    UploadZone(state(key), file(key), f => pick(target, f), retry(key), cancel(key))

  /** Runs every picked job in the background (see the class doc); start it once, under the page's `Scope`. */
  def run(loaders: Loaders, transport: UploadTransport, purpose: UploadPurpose = UploadPurpose.Original)(
      token: => IO[UploadIssue, SessionToken]
  )(claim: (UploadJob[T], UploadId) => IO[UploadIssue, Unit]): URIO[Scope, Unit] =
    for
      // A zone cancelled (or never picked) shows nothing.
      _ <- loaders.latest(requested)(jobs => states.updateAndGet(_.filter((zone, _) => jobs.contains(zone))).unit)
      _ <- loaders.latestEach(requested)((zone, job) => process(zone, job, transport, purpose, token, claim))
    yield ()

  private def process(
      zone: K,
      job: UploadJob[T],
      transport: UploadTransport,
      purpose: UploadPurpose,
      token: => IO[UploadIssue, SessionToken],
      claim: (UploadJob[T], UploadId) => IO[UploadIssue, Unit]
  ): UIO[Unit] =
    // Only while this job is still the zone's (a cancelled or replaced job is being interrupted).
    def show(s: UploadState): UIO[Unit] =
      requested.get.flatMap(jobs =>
        (if jobs.get(zone).contains(job) then states.updateAndGet(_.updated(zone, job -> s)).unit else ZIO.unit)
      )
    val report: TransferProgress => UIO[Unit] =
      p => show(if p.isComplete then UploadState.Verifying else UploadState.Uploading(p))
    val upload =
      for
        _  <- report(TransferProgress(ByteSize.fromBytes(0L), job.file.size))
        t  <- token
        id <- transport.upload(t, purpose, job.file, report)
        _  <- show(UploadState.Verifying)
        _  <- claim(job, id)
      yield ()
    upload.foldZIO(issue => show(UploadState.Failed(issue)), _ => show(UploadState.Done))

object FileUploads:
  /** Uploads whose targets are grouped into drop zones by `zoneOf` (one running upload per zone). */
  def make[K, T](zoneOf: T => K): UIO[FileUploads[K, T]] =
    for
      seqs      <- Ref.make(0L)
      requested <- VarRef.make(Map.empty[K, UploadJob[T]])
      states    <- VarRef.make(Map.empty[K, (UploadJob[T], UploadState)])
    yield new FileUploads(zoneOf, seqs, requested, states)
