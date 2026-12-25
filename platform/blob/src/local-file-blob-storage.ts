import { randomUUID } from 'node:crypto'
import { copyFile, mkdir, open, readFile, rename, rm, stat, writeFile } from 'node:fs/promises'
import { dirname, join, resolve, sep } from 'node:path'
import {
  BlobFailure,
  type BlobInfo,
  type BlobKey,
  type BlobStorage,
  ByteSize,
  type ByteStream,
  blobResult,
  MediaType,
} from '@mpb/shared'
import { readChunkSize, storageFailures } from './streams.ts'

const orMissing = async <A>(read: Promise<A>): Promise<A | undefined> => {
  try {
    return await read
  } catch (e) {
    if (['ENOENT', 'ENOTDIR'].includes((e as NodeJS.ErrnoException).code ?? '')) return undefined
    throw e
  }
}

/** Local-filesystem `BlobStorage` (default for development & single-node deployments).
 *
 * `<root>/<key>` holds the bytes, `<root>/<key>.meta` the content type (sizes come from the file). Writes stream into a
 * `.upload-*.tmp` file next to the target (no `BlobKey` segment may start with `.`, so a temp file can never be
 * addressed through a key) and are committed with an atomic rename; the temp file is removed whatever ends the write.
 */
export function createLocalFileBlobStorage(root: string): BlobStorage {
  const base = resolve(root)

  /** The file of `key`, strictly inside the root. */
  const pathOf = (key: BlobKey): string => {
    const path = resolve(base, key)
    if (!path.startsWith(base + sep)) throw new BlobFailure({ _tag: 'InvalidKey', raw: key })
    return path
  }
  const metaOf = (path: string) => `${path}.meta`

  /** Runs `write` against a fresh temp file beside `target`, then atomically renames it into place. Callers write the
   * `.meta` sidecar inside `write`, so the type is in place before the bytes become visible and nothing is written for
   * a failed body.
   */
  const staged = async (target: string, write: (tmp: string) => Promise<void>): Promise<void> => {
    await mkdir(dirname(target), { recursive: true })
    const tmp = join(dirname(target), `.upload-${randomUUID()}.tmp`)
    try {
      await write(tmp)
      await rename(tmp, target)
    } finally {
      await rm(tmp, { force: true })
    }
  }
  const writeMeta = (path: string, type: MediaType) => staged(metaOf(path), tmp => writeFile(tmp, type))

  const statPath = async (key: BlobKey, path: string): Promise<BlobInfo | undefined> => {
    const file = await orMissing(stat(path))
    if (!file?.isFile()) return undefined
    const raw = await orMissing(readFile(metaOf(path), 'utf8'))
    const type = MediaType.of(raw ?? MediaType.OctetStream)
    if (!type.ok)
      throw new BlobFailure({ _tag: 'StorageFailure', detail: `Corrupt metadata for '${key}': ${type.error}` })
    return { key, contentType: type.value, size: ByteSize.bytes(file.size) }
  }
  const existing = async (key: BlobKey): Promise<{ path: string; info: BlobInfo }> => {
    const path = pathOf(key)
    const info = await statPath(key, path)
    if (!info) throw new BlobFailure({ _tag: 'NotFound', key })
    return { path, info }
  }

  const readFrom = (path: string): ByteStream =>
    storageFailures(async function* () {
      await using file = await open(path, 'r')
      yield* file.createReadStream({ highWaterMark: readChunkSize, autoClose: false })
    })

  return {
    put: (key, contentType, body) =>
      blobResult(async () => {
        const path = pathOf(key)
        let size = 0
        await staged(path, async tmp => {
          await using file = await open(tmp, 'wx')
          for await (const chunk of body) {
            await file.writeFile(chunk)
            size += chunk.length
          }
          await writeMeta(path, contentType)
        })
        return { key, contentType, size: ByteSize.bytes(size) }
      }),

    stat: key => blobResult(async () => statPath(key, pathOf(key))),

    open: key =>
      blobResult(async () => {
        const path = pathOf(key)
        const info = await statPath(key, path)
        return info && { info, body: readFrom(path) }
      }),

    copy: (from, to) =>
      blobResult(async () => {
        const { path, info } = await existing(from)
        const target = pathOf(to)
        await staged(target, async tmp => {
          await copyFile(path, tmp)
          await writeMeta(target, info.contentType)
        })
        return { ...info, key: to }
      }),

    move: (from, to, contentType) =>
      blobResult(async () => {
        const { path, info } = await existing(from)
        const target = pathOf(to)
        await writeMeta(target, contentType)
        if (path !== target) {
          await rename(path, target)
          await rm(metaOf(path), { force: true })
        }
        return { key: to, contentType, size: info.size }
      }),

    delete: key =>
      blobResult(async () => {
        const path = pathOf(key)
        await rm(path, { force: true })
        await rm(metaOf(path), { force: true })
      }),
  }
}
