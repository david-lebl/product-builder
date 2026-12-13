package mpbuilder.artwork.memory

import mpbuilder.artwork.*
import mpbuilder.artwork.core.{ArtworkRepository, ArtworkServiceLive, ArtworkSubmission, StagedUploadRepository}
import mpbuilder.shared.*
import zio.*

final class InMemoryArtworkRepository(
    ref: Ref[Map[ArtworkId, ArtworkSubmission]]
) extends ArtworkRepository:

  override def findById(id: ArtworkId): UIO[Option[ArtworkSubmission]] =
    ref.get.map(_.get(id))

  override def findByOwner(owner: ArtworkOwner): UIO[List[ArtworkSubmission]] =
    ref.get.map(_.values.filter(_.owner == owner).toList)

  override def save(submission: ArtworkSubmission): UIO[Unit] =
    ref.update(_ + (submission.id -> submission))

  override def delete(id: ArtworkId): UIO[Unit] =
    ref.update(_ - id)

/** In-memory artwork adapter: the repository and the `ArtworkService` over it, starting from `initial`. */
object ArtworkMemory:

  def repository(initial: List[ArtworkSubmission] = Nil): UIO[InMemoryArtworkRepository] =
    Ref.make(initial.map(a => a.id -> a).toMap).map(new InMemoryArtworkRepository(_))

  /** In-memory `ArtworkService` over `blobs` (the files `initial` references must already be stored there).
    * Bytes always travel through the API here (no direct uploads).
    */
  def service(
      eventBus: EventBus,
      blobs: BlobStorage,
      policy: ArtworkStoragePolicy,
      initial: List[ArtworkSubmission] = Nil
  ): UIO[ArtworkService] =
    for
      repo    <- repository(initial)
      uploads <- StagedUploadRepository.inMemory
    yield ArtworkServiceLive.make(repo, uploads, eventBus, blobs, policy, directUploads = None)
