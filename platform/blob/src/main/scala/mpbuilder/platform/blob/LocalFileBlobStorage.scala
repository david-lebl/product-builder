package mpbuilder.platform
package blob

import mpbuilder.shared.*

import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path, StandardCopyOption, StandardOpenOption}

/** JVM local-filesystem [[BlobStorage]] adapter (default for dev & single-node deployments).
  *
  * Layout: `<root>/<key>` holds the bytes, `<root>/<key>.meta` the content type (sizes come from the file). Keys are
  * resolved strictly inside `root`.
  *
  * Writes stream into a `.upload-*.tmp` file next to the target (no [[BlobKey]] segment may start with `.`, so a temp
  * file can never be addressed — not read, served, moved nor overwritten through a key) and are committed with an
  * atomic rename; the temp file is removed by a finaliser whatever ends the write — completion, a typed failure, an
  * exception, or thread interruption.
  */
final class LocalFileBlobStorage(root: Path) extends BlobStorage:
  import ByteChannels.{blocking, quietly}

  private val normalizedRoot = root.toAbsolutePath.normalize()

  private def io[A](thunk: => A): Either[BlobError, A] =
    blocking(LocalFileBlobStorage.toBlobError)(thunk)

  private def resolve(key: BlobKey): Either[BlobError, Path] =
    val p = normalizedRoot.resolve(key.value).normalize()
    if p.startsWith(normalizedRoot) && p != normalizedRoot then Right(p)
    else Left(BlobError.InvalidKey(key.value))

  private def metaPath(p: Path): Path = p.resolveSibling(p.getFileName.toString + ".meta")

  /** Runs `write(tmp)` against a fresh temp file beside `target`, then atomically renames it into place. The temp
    * file is deleted on every exit path (a no-op once it has been renamed). Callers write the `.meta` sidecar inside
    * `write`, so the type is in place before the bytes become visible and nothing is written for a failed body.
    */
  private def staged[A](
      target: Path
  )(write: Path => Either[BlobError, A]): Either[BlobError, A] =
    io {
      val _ = Files.createDirectories(target.getParent)
      Files.createTempFile(target.getParent, ".upload-", ".tmp")
    }.flatMap { tmp =>
      try
        write(tmp).flatMap { a =>
          io(Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)).map(_ => a)
        }
      finally quietly(Files.deleteIfExists(tmp))
    }

  private def writeMeta(path: Path, contentType: MediaType): Either[BlobError, Unit] =
    staged(metaPath(path))(tmp => io { val _ = Files.writeString(tmp, contentType.value, UTF_8) })

  /** Stats an existing file (`None` when absent). */
  private def statPath(key: BlobKey, path: Path): Either[BlobError, Option[BlobInfo]] =
    io {
      if !Files.isRegularFile(path) then None
      else
        val mp  = metaPath(path)
        val raw = if Files.isRegularFile(mp) then Some(Files.readString(mp, UTF_8)) else None
        Some((raw, Files.size(path)))
    }.flatMap {
      case None              => Right(None)
      case Some((raw, size)) =>
        raw.fold[Either[String, MediaType]](Right(MediaType.OctetStream))(MediaType(_)) match
          case Right(mt)    => Right(Some(BlobInfo(key, mt, ByteSize.fromBytes(size))))
          case Left(reason) => Left(BlobError.StorageFailure(s"Corrupt metadata for '${key.value}': $reason"))
    }

  private def existing(key: BlobKey): Either[BlobError, (Path, BlobInfo)] =
    either {
      val path = resolve(key).ok
      val info = statPath(key, path).ok.orFail(BlobError.NotFound(key))
      (path, info)
    }

  override def put(key: BlobKey, contentType: MediaType, body: ByteStream): Either[BlobError, BlobInfo] =
    either {
      val path = resolve(key).ok
      val size = staged(path) { tmp =>
        either {
          val ch = io(FileChannel.open(tmp, StandardOpenOption.WRITE)).ok
          val n  =
            try ByteChannels.drainInto(body, ch, LocalFileBlobStorage.toBlobError).ok
            finally quietly(ch.close())
          writeMeta(path, contentType).ok
          n
        }
      }.ok
      BlobInfo(key, contentType, ByteSize.fromBytes(size))
    }

  override def stat(key: BlobKey): Either[BlobError, Option[BlobInfo]] =
    resolve(key).flatMap(statPath(key, _))

  override def open(key: BlobKey): Either[BlobError, Option[BlobContent]] =
    resolve(key).flatMap { path =>
      statPath(key, path).map(_.map { info =>
        BlobContent(
          info,
          ByteChannels.readStream(io(FileChannel.open(path, StandardOpenOption.READ)), LocalFileBlobStorage.toBlobError)
        )
      })
    }

  override def copy(from: BlobKey, to: BlobKey): Either[BlobError, BlobInfo] =
    either {
      val (src, info) = existing(from).ok
      val dst         = resolve(to).ok
      staged(dst) { tmp =>
        either {
          val _ = io(Files.copy(src, tmp, StandardCopyOption.REPLACE_EXISTING)).ok
          writeMeta(dst, info.contentType).ok
        }
      }.ok
      info.copy(key = to)
    }

  override def move(from: BlobKey, to: BlobKey, contentType: MediaType): Either[BlobError, BlobInfo] =
    either {
      val (src, info) = existing(from).ok
      val dst         = resolve(to).ok
      writeMeta(dst, contentType).ok
      io {
        if src != dst then
          val _ = Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
          val _ = Files.deleteIfExists(metaPath(src))
      }.ok
      BlobInfo(to, contentType, info.size)
    }

  override def delete(key: BlobKey): Either[BlobError, Unit] =
    resolve(key).flatMap { path =>
      io {
        val _ = Files.deleteIfExists(path)
        val _ = Files.deleteIfExists(metaPath(path))
      }
    }

object LocalFileBlobStorage:
  private def toBlobError(e: Exception): BlobError =
    ByteChannels.defaultError(e)
