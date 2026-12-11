package mpbuilder.artwork.memory

import mpbuilder.artwork.*
import mpbuilder.artwork.core.{ArtworkRepository, ArtworkServiceLive, ArtworkSubmission, StagedUploadRepository}
import mpbuilder.shared.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*

final class InMemoryArtworkRepository(
    ref: Ref[IO, Map[ArtworkId, ArtworkSubmission]]
) extends ArtworkRepository:

  override def findById(id: ArtworkId): IO[Option[ArtworkSubmission]] =
    ref.get.map(_.get(id))

  override def findByOwner(owner: ArtworkOwner): IO[List[ArtworkSubmission]] =
    ref.get.map(_.values.filter(_.owner == owner).toList)

  override def save(submission: ArtworkSubmission): IO[Unit] =
    ref.update(_ + (submission.id -> submission))

  override def delete(id: ArtworkId): IO[Unit] =
    ref.update(_ - id)

/** In-memory artwork adapter: the repository and the `ArtworkService` over it, starting from `initial`. */
object ArtworkMemory:

  def repository(initial: List[ArtworkSubmission] = Nil): IO[InMemoryArtworkRepository] =
    IO.ref(initial.map(a => a.id -> a).toMap).map(new InMemoryArtworkRepository(_))

  /** In-memory `ArtworkService` over `blobs` (the files `initial` references must already be stored there).
    * Bytes always travel through the API here (no direct uploads).
    */
  def service(
      eventBus: EventBus,
      blobs: BlobStorage,
      policy: ArtworkStoragePolicy,
      initial: List[ArtworkSubmission] = Nil
  ): IO[ArtworkService] =
    for
      repo    <- repository(initial)
      uploads <- StagedUploadRepository.inMemory
    yield ArtworkServiceLive.make(repo, uploads, eventBus, blobs, policy, directUploads = None)
