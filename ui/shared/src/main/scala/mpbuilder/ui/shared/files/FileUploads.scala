package mpbuilder.ui.shared.files

import com.raquo.laminar.api.L.Signal
import mpbuilder.artwork.{UploadId, UploadPurpose}
import mpbuilder.identity.SessionToken
import mpbuilder.shared.ByteSize
import mpbuilder.ui.files.*
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.task.Loaders

import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal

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

/** What a drop zone needs: its upload's state and file (for an instant local preview), how to start one and how to
  * cancel it.
  */
final case class UploadZone(
    state: Signal[UploadState],
    file: Signal[Option[BrowserPickedFile]],
    pick: BrowserPickedFile => Unit,
    cancel: () => Unit
)

/** The file uploads of one page, one per drop zone: zones (`K`, e.g. the components of a multi-component product)
  * upload independently and in parallel, while picking another file in the same zone — for any of its targets `T` —
  * or cancelling it supersedes that zone's running upload only.
  *
  * Event handlers only [[pick]] / cancel (set a signal); [[run]] observes it on the page's [[Loaders]] and, per job,
  * uploads the file through an [[UploadTransport]] (`Uploading` → `Verifying`), then `claim`s the finished upload
  * (`Done`), or records why it failed (`Failed`). Closing the page's [[UiScope]] stops them all.
  */
final class FileUploads[K, T] private (
    zoneOf: T => K,
    requested: VarRef[Map[K, UploadJob[T]]],
    states: VarRef[Map[K, (UploadJob[T], UploadState)]]
):
  private var seq: Long = 0L

  /** Starts uploading `file` for `target`, replacing (superseding) any running upload of the same zone. */
  def pick(target: T, file: BrowserPickedFile): Unit =
    seq += 1L
    requested.update(_.updated(zoneOf(target), UploadJob(seq, target, file)))

  /** Stops the upload of zone `zone` (nothing is claimed) and returns it to `Idle`. */
  def cancel(zone: K): Unit = requested.update(_ - zone)

  /** Stops every upload of the page (e.g. when the session changes). */
  def cancelAll: Unit = requested.set(Map.empty)

  /** The state of zone `zone`'s upload. */
  def state(zone: K): Signal[UploadState] = states.map(_.get(zone).fold(UploadState.Idle)(_._2))

  /** The file being uploaded (or last uploaded) in zone `zone`. */
  def file(zone: K): Signal[Option[BrowserPickedFile]] = states.map(_.get(zone).map(_._1.file))

  /** The state of the upload of `target`'s zone. */
  def stateOf(target: T): Signal[UploadState] = state(zoneOf(target))

  /** The drop zone `target` belongs to; a picked file is uploaded for `target`. */
  def zone(target: T): UploadZone =
    val key = zoneOf(target)
    UploadZone(state(key), file(key), f => pick(target, f), () => cancel(key))

  /** Runs every picked job in the background (see the class doc); start it once, under the page's [[UiScope]]. */
  def run(loaders: Loaders, transport: UploadTransport, purpose: UploadPurpose = UploadPurpose.Original)(
      token: => Future[Either[UploadIssue, SessionToken]]
  )(claim: (UploadJob[T], UploadId) => Future[Either[UploadIssue, Unit]])(using UiScope, ExecutionContext): Unit =
    // A zone cancelled (or never picked) shows nothing.
    loaders.latest(requested)(jobs => states.update(_.filter((zone, _) => jobs.contains(zone))))
    loaders.latestEach(requested)((zone, job) => process(zone, job, transport, purpose, token, claim))

  private def process(
      zone: K,
      job: UploadJob[T],
      transport: UploadTransport,
      purpose: UploadPurpose,
      token: => Future[Either[UploadIssue, SessionToken]],
      claim: (UploadJob[T], UploadId) => Future[Either[UploadIssue, Unit]]
  )(using scope: UiScope, ec: ExecutionContext): Future[Unit] =
    // Only while this job is still the zone's (a cancelled or replaced job's scope is closed).
    def show(s: UploadState): Unit =
      if !scope.isClosed && requested.get.get(zone).contains(job) then states.update(_.updated(zone, job -> s))

    val report: TransferProgress => Unit =
      p => show(if p.isComplete then UploadState.Verifying else UploadState.Uploading(p))

    report(TransferProgress(ByteSize.fromBytes(0L), job.file.size))

    val upload: Future[Either[UploadIssue, Unit]] =
      token.flatMap {
        case Left(err) => Future.successful(Left(err))
        case Right(t)  =>
          if scope.isClosed then Future.successful(Right(()))
          else
            transport.upload(t, purpose, job.file, report).flatMap {
              case Left(err) => Future.successful(Left(err))
              case Right(id) =>
                if scope.isClosed then Future.successful(Right(()))
                else
                  show(UploadState.Verifying)
                  claim(job, id)
            }
      }

    upload
      .map {
        case Left(issue) => show(UploadState.Failed(issue))
        case Right(())   => show(UploadState.Done)
      }
      .recover { case NonFatal(_) => show(UploadState.Failed(UploadIssue.Failed)) }

object FileUploads:
  /** Uploads whose targets are grouped into drop zones by `zoneOf` (one running upload per zone). */
  def make[K, T](zoneOf: T => K): FileUploads[K, T] =
    new FileUploads(zoneOf, VarRef(Map.empty), VarRef(Map.empty))
