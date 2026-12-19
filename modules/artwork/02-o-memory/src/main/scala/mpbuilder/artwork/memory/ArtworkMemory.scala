package mpbuilder.artwork.memory

import mpbuilder.artwork.*
import mpbuilder.artwork.core.{ArtworkRepository, ArtworkServiceLive, ArtworkSubmission, StagedUploadRepository}
import mpbuilder.shared.*

import java.util.concurrent.atomic.AtomicReference

final class InMemoryArtworkRepository(
    ref: AtomicReference[Map[ArtworkId, ArtworkSubmission]]
) extends ArtworkRepository:

  override def findById(id: ArtworkId): Option[ArtworkSubmission] =
    ref.get().get(id)

  override def findByOwner(owner: ArtworkOwner): List[ArtworkSubmission] =
    ref.get().values.filter(_.owner == owner).toList

  override def save(submission: ArtworkSubmission): Unit =
    ref.update(_ + (submission.id -> submission))

  override def delete(id: ArtworkId): Unit =
    ref.update(_ - id)

/** In-memory artwork adapter: the repository and the `ArtworkService` over it, starting from `initial`. */
object ArtworkMemory:

  def repository(initial: List[ArtworkSubmission] = Nil): InMemoryArtworkRepository =
    new InMemoryArtworkRepository(new AtomicReference(initial.map(a => a.id -> a).toMap))

  /** In-memory `ArtworkService` over `blobs` (the files `initial` references must already be stored there).
    * Bytes always travel through the API here (no direct uploads).
    */
  def service(
      eventBus: EventBus,
      blobs: BlobStorage,
      policy: ArtworkStoragePolicy,
      initial: List[ArtworkSubmission] = Nil
  ): ArtworkService =
    ArtworkServiceLive.make(repository(initial), StagedUploadRepository.inMemory, eventBus, blobs, policy, directUploads = None)
