package mpbuilder.artwork.memory

import mpbuilder.artwork.*
import mpbuilder.artwork.core.{ArtworkRepository, ArtworkServiceLive, ArtworkSubmission, StagedUploadRepository}
import mpbuilder.shared.*
import kyo.*

final class InMemoryArtworkRepository(
    ref: AtomicRef[Map[ArtworkId, ArtworkSubmission]]
) extends ArtworkRepository:

  override def findById(id: ArtworkId): Option[ArtworkSubmission] < Async =
    ref.get.map(_.get(id))

  override def findByOwner(owner: ArtworkOwner): List[ArtworkSubmission] < Async =
    ref.get.map(_.values.filter(_.owner == owner).toList)

  override def save(submission: ArtworkSubmission): Unit < Async =
    ref.update(_ + (submission.id -> submission))

  override def delete(id: ArtworkId): Unit < Async =
    ref.update(_ - id)

/** In-memory artwork adapter: the repository and the `ArtworkService` over it, starting from `initial`. */
object ArtworkMemory:

  def repository(initial: List[ArtworkSubmission] = Nil): InMemoryArtworkRepository < Sync =
    AtomicRef.init(initial.map(a => a.id -> a).toMap).map(new InMemoryArtworkRepository(_))

  /** In-memory `ArtworkService` over `blobs` (the files `initial` references must already be stored there).
    * Bytes always travel through the API here (no direct uploads).
    */
  def service(
      eventBus: EventBus,
      blobs: BlobStorage,
      policy: ArtworkStoragePolicy,
      initial: List[ArtworkSubmission] = Nil
  )(using Frame): ArtworkService < Sync =
    for
      repo    <- repository(initial)
      uploads <- StagedUploadRepository.inMemory
    yield ArtworkServiceLive.make(repo, uploads, eventBus, blobs, policy, directUploads = None)
