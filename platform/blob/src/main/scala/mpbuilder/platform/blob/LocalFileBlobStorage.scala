package mpbuilder.platform
package blob

import cats.data.EitherT
import cats.effect.IO
import cats.syntax.all.*
import fs2.Stream
import fs2.io.file.{CopyFlag, CopyFlags, Files as Fs2Files, Flags, Path as Fs2Path}
import mpbuilder.shared.*

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}

/** Local-filesystem [[BlobStorage]] adapter (cross-compiled JVM & Scala Native via `fs2-io`; default for dev &
  * single-node deployments).
  *
  * Layout: `<root>/<key>` holds the bytes, `<root>/<key>.meta` the content type (sizes come from the file). Keys are
  * resolved strictly inside `root`.
  *
  * Writes stream into a `.upload-*.tmp` file next to the target (no [[BlobKey]] segment may start with `.`, so a temp
  * file can never be addressed — not read, served, moved nor overwritten through a key) and are committed with an
  * atomic rename; the temp file is removed by a finaliser whatever ends the write — completion, a failure of the
  * body, a defect or cancellation.
  */
final class LocalFileBlobStorage(root: Path) extends BlobStorage:

  private val normalizedRoot = root.toAbsolutePath.normalize()

  private def toFs2(p: Path): Fs2Path = Fs2Path.fromNioPath(p)

  private def io[A](thunk: => A): EitherT[IO, BlobError, A] =
    EitherT(IO.blocking(thunk).attempt.flatMap {
      case Right(a)           => IO.pure(Right(a))
      case Left(e: Exception) => IO.pure(Left(LocalFileBlobStorage.toBlobError(e)))
      case Left(other)        => IO.raiseError(other)
    })

  private def liftFs2[A](fa: IO[A]): EitherT[IO, BlobError, A] =
    EitherT(fa.attempt.flatMap {
      case Right(a)           => IO.pure(Right(a))
      case Left(e: Exception) => IO.pure(Left(LocalFileBlobStorage.toBlobError(e)))
      case Left(other)        => IO.raiseError(other)
    })

  private def quietly(fa: IO[Any]): IO[Unit] = fa.attempt.void

  private def bracket[R, A](acquire: EitherT[IO, BlobError, R])(release: R => IO[Unit])(
      use: R => EitherT[IO, BlobError, A]
  ): EitherT[IO, BlobError, A] =
    EitherT(acquire.value.bracket {
      case Right(r) => use(r).value
      case Left(e)  => IO.pure(Left(e))
    } {
      case Right(r) => release(r)
      case Left(_)  => IO.unit
    })

  private def resolve(key: BlobKey): EitherT[IO, BlobError, Path] =
    val p = normalizedRoot.resolve(key.value).normalize()
    if p.startsWith(normalizedRoot) && p != normalizedRoot then Effects.pure(p)
    else Effects.fail(BlobError.InvalidKey(key.value))

  private def metaPath(p: Path): Path = p.resolveSibling(p.getFileName.toString + ".meta")

  /** Runs `write(tmp)` against a fresh temp file beside `target`, then atomically renames it into place. The temp
    * file is deleted on every exit path (a no-op once it has been renamed). Callers write the `.meta` sidecar inside
    * `write`, so the type is in place before the bytes become visible and nothing is written for a failed body.
    */
  private def staged[A](target: Path)(write: Path => EitherT[IO, BlobError, A]): EitherT[IO, BlobError, A] =
    val parent = toFs2(target.getParent)
    bracket(
      liftFs2(
        Fs2Files[IO].createDirectories(parent) *>
          Fs2Files[IO].createTempFile(Some(parent), ".upload-", ".tmp", None).map(_.toNioPath)
      )
    )(tmp => quietly(Fs2Files[IO].deleteIfExists(toFs2(tmp)))) { tmp =>
      write(tmp).flatMap(a =>
        liftFs2(
          Fs2Files[IO].move(toFs2(tmp), toFs2(target), CopyFlags(CopyFlag.ReplaceExisting, CopyFlag.AtomicMove))
        ).as(a)
      )
    }

  private def writeMeta(path: Path, contentType: MediaType): EitherT[IO, BlobError, Unit] =
    staged(metaPath(path)) { tmp =>
      liftFs2(
        Stream
          .emits(contentType.value.getBytes(UTF_8))
          .through(Fs2Files[IO].writeAll(toFs2(tmp)))
          .compile
          .drain
      )
    }

  /** Stats an existing file (`None` when absent). */
  private def statPath(key: BlobKey, path: Path): EitherT[IO, BlobError, Option[BlobInfo]] =
    io {
      if !Files.isRegularFile(path) then None
      else
        val mp  = metaPath(path)
        val raw = if Files.isRegularFile(mp) then Some(new String(Files.readAllBytes(mp), UTF_8)) else None
        Some((raw, Files.size(path)))
    }.flatMap {
      case None              => Effects.pure(None)
      case Some((raw, size)) =>
        raw.fold[Either[String, MediaType]](Right(MediaType.OctetStream))(MediaType(_)) match
          case Right(mt)    => Effects.pure(Some(BlobInfo(key, mt, ByteSize.fromBytes(size))))
          case Left(reason) => Effects.fail(BlobError.StorageFailure(s"Corrupt metadata for '${key.value}': $reason"))
    }

  private def existing(key: BlobKey): EitherT[IO, BlobError, (Path, BlobInfo)] =
    resolve(key).flatMap(path => statPath(key, path).someOrFail(BlobError.NotFound(key)).map(info => (path, info)))

  override def put(key: BlobKey, contentType: MediaType, body: ByteStream): EitherT[IO, BlobError, BlobInfo] =
    for
      path <- resolve(key)
      size <- staged(path) { tmp =>
        BlobStorage
          .attempt(
            IO.ref(0L).flatMap { count =>
              body.chunks
                .evalTap(c => count.update(_ + c.size))
                .unchunks
                .through(Fs2Files[IO].writeAll(toFs2(tmp)))
                .compile
                .drain
                .adaptError {
                  case e: BlobStreamError    => e
                  case e: java.io.IOException => BlobStreamError(LocalFileBlobStorage.toBlobError(e))
                } *> count.get
            }
          )
          .flatMap(n => writeMeta(path, contentType).as(n))
      }
    yield BlobInfo(key, contentType, ByteSize.fromBytes(size))

  override def stat(key: BlobKey): EitherT[IO, BlobError, Option[BlobInfo]] =
    resolve(key).flatMap(statPath(key, _))

  override def open(key: BlobKey): EitherT[IO, BlobError, Option[BlobContent]] =
    resolve(key).flatMap { path =>
      statPath(key, path).map(_.map { info =>
        val stream: ByteStream =
          Fs2Files[IO]
            .readAll(toFs2(path), LocalFileBlobStorage.ReadChunkSize, Flags.Read)
            .adaptError {
              case e: BlobStreamError    => e
              case e: java.io.IOException => BlobStreamError(LocalFileBlobStorage.toBlobError(e))
            }
        BlobContent(info, stream)
      })
    }

  override def copy(from: BlobKey, to: BlobKey): EitherT[IO, BlobError, BlobInfo] =
    for
      (src, info) <- existing(from)
      dst         <- resolve(to)
      _           <- staged(dst)(tmp =>
        liftFs2(Fs2Files[IO].copy(toFs2(src), toFs2(tmp), CopyFlags(CopyFlag.ReplaceExisting))) *>
          writeMeta(dst, info.contentType)
      )
    yield info.copy(key = to)

  override def move(from: BlobKey, to: BlobKey, contentType: MediaType): EitherT[IO, BlobError, BlobInfo] =
    for
      (src, info) <- existing(from)
      dst         <- resolve(to)
      _           <- writeMeta(dst, contentType)
      _           <- liftFs2 {
        if src != dst then
          Fs2Files[IO].move(toFs2(src), toFs2(dst), CopyFlags(CopyFlag.ReplaceExisting, CopyFlag.AtomicMove)) *>
            Fs2Files[IO].deleteIfExists(toFs2(metaPath(src))).void
        else IO.unit
      }
    yield BlobInfo(to, contentType, info.size)

  override def delete(key: BlobKey): EitherT[IO, BlobError, Unit] =
    resolve(key).flatMap { path =>
      liftFs2(
        Fs2Files[IO].deleteIfExists(toFs2(path)) *> Fs2Files[IO].deleteIfExists(toFs2(metaPath(path))).void
      )
    }

object LocalFileBlobStorage:
  val ReadChunkSize: Int = 64 * 1024

  private def toBlobError(e: Exception): BlobError =
    BlobError.StorageFailure(Option(e.getMessage).map(_.trim).filter(_.nonEmpty).getOrElse(e.getClass.getSimpleName))
