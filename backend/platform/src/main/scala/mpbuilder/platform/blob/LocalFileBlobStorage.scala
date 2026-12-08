package mpbuilder.platform
package blob

import kyo.*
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
  * file can never be addressed — not read, served, moved nor overwritten through a key) and are committed with an atomic rename; the temp file is removed by a finaliser whatever ends the
  * write — completion, the body's own `Abort`, a panic or fiber interruption.
  */
final class LocalFileBlobStorage(root: Path) extends BlobStorage:
  import ByteChannels.{blocking, quietly}

  private val normalizedRoot = root.toAbsolutePath.normalize()

  private def io[A](thunk: => A)(using Frame): A < (Sync & Abort[BlobError]) =
    blocking(LocalFileBlobStorage.toBlobError)(thunk)

  private def resolve(key: BlobKey)(using Frame): Path < Abort[BlobError] =
    val p = normalizedRoot.resolve(key.value).normalize()
    if p.startsWith(normalizedRoot) && p != normalizedRoot then p else Abort.fail(BlobError.InvalidKey(key.value))

  private def metaPath(p: Path): Path = p.resolveSibling(p.getFileName.toString + ".meta")

  /** Runs `write(tmp)` against a fresh temp file beside `target`, then atomically renames it into place. The temp
    * file is deleted on every exit path (a no-op once it has been renamed). Callers write the `.meta` sidecar inside
    * `write`, so the type is in place before the bytes become visible and nothing is written for a failed body.
    */
  private def staged[A](target: Path)(write: Path => A < (Async & Abort[BlobError]))(using Frame): A < (Async & Abort[BlobError]) =
    Sync.acquireReleaseWith(io {
      Files.createDirectories(target.getParent)
      Files.createTempFile(target.getParent, ".upload-", ".tmp")
    })(tmp => quietly(Files.deleteIfExists(tmp))) { tmp =>
      write(tmp).map(a => io(Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)).as(a))
    }

  private def writeMeta(path: Path, contentType: MediaType)(using Frame): Unit < (Async & Abort[BlobError]) =
    staged(metaPath(path))(tmp => io(Files.writeString(tmp, contentType.value, UTF_8)).unit)

  /** Stats an existing file (`None` when absent). */
  private def statPath(key: BlobKey, path: Path)(using Frame): Option[BlobInfo] < (Sync & Abort[BlobError]) =
    io {
      if !Files.isRegularFile(path) then None
      else
        val mp  = metaPath(path)
        val raw = if Files.isRegularFile(mp) then Some(Files.readString(mp, UTF_8)) else None
        Some((raw, Files.size(path)))
    }.map {
      case None => None
      case Some((raw, size)) =>
        raw.fold[Either[String, MediaType]](Right(MediaType.OctetStream))(MediaType(_)) match
          case Right(mt)    => Some(BlobInfo(key, mt, ByteSize.fromBytes(size)))
          case Left(reason) => Abort.fail(BlobError.StorageFailure(s"Corrupt metadata for '${key.value}': $reason"))
    }

  private def existing(key: BlobKey)(using Frame): (Path, BlobInfo) < (Sync & Abort[BlobError]) =
    resolve(key).map(path => statPath(key, path).someOrFail(BlobError.NotFound(key)).map(info => (path, info)))

  override def put(key: BlobKey, contentType: MediaType, body: ByteStream)(using Frame): BlobInfo < (Async & Abort[BlobError]) =
    for
      path <- resolve(key)
      size <- staged(path) { tmp =>
                Sync
                  .acquireReleaseWith(io(FileChannel.open(tmp, StandardOpenOption.WRITE)))(ch => quietly(ch.close())) { ch =>
                    ByteChannels.drainInto(body, ch, LocalFileBlobStorage.toBlobError)
                  }
                  .map(n => writeMeta(path, contentType).as(n))
              }
    yield BlobInfo(key, contentType, ByteSize.fromBytes(size))

  override def stat(key: BlobKey)(using Frame): Option[BlobInfo] < (Async & Abort[BlobError]) =
    resolve(key).map(statPath(key, _))

  override def open(key: BlobKey)(using Frame): Option[BlobContent] < (Async & Abort[BlobError]) =
    resolve(key).map { path =>
      statPath(key, path).map(_.map { info =>
        BlobContent(info, ByteChannels.readStream(io(FileChannel.open(path, StandardOpenOption.READ)), LocalFileBlobStorage.toBlobError))
      })
    }

  override def copy(from: BlobKey, to: BlobKey)(using Frame): BlobInfo < (Async & Abort[BlobError]) =
    for
      (src, info) <- existing(from)
      dst         <- resolve(to)
      _           <- staged(dst)(tmp => io(Files.copy(src, tmp, StandardCopyOption.REPLACE_EXISTING)).andThen(writeMeta(dst, info.contentType)))
    yield info.copy(key = to)

  override def move(from: BlobKey, to: BlobKey, contentType: MediaType)(using Frame): BlobInfo < (Async & Abort[BlobError]) =
    for
      (src, info) <- existing(from)
      dst         <- resolve(to)
      _           <- writeMeta(dst, contentType)
      _           <- io {
                       if src != dst then
                         Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                         val _ = Files.deleteIfExists(metaPath(src))
                     }
    yield BlobInfo(to, contentType, info.size)

  override def delete(key: BlobKey)(using Frame): Unit < (Async & Abort[BlobError]) =
    resolve(key).map { path =>
      io {
        Files.deleteIfExists(path)
        Files.deleteIfExists(metaPath(path))
      }.unit
    }

object LocalFileBlobStorage:
  private def toBlobError(e: Exception): BlobError =
    BlobError.StorageFailure(Option(e.getMessage).map(_.trim).filter(_.nonEmpty).getOrElse(e.getClass.getSimpleName))
