import { Readable } from 'node:stream'
import { pipeline } from 'node:stream/promises'
import { type File, type FileMetadata, Storage, type StorageOptions } from '@google-cloud/storage'
import {
  type AsyncResult,
  type BlobError,
  BlobFailure,
  type BlobInfo,
  type BlobKey,
  type BlobStorage,
  ByteSize,
  blobResult,
  MediaType,
  Result,
} from '@mpb/shared'
import { PassThroughClient } from 'google-auth-library'
import { storageFailures } from './streams.ts'

/** Authentication: `credentialsFile` (path to a service-account JSON key) or `credentialsJson` (its content), at most
 * one; without either, a custom `endpoint` (local emulators such as `fake-gcs-server`) is used unauthenticated and the
 * real service with Google Application Default Credentials.
 */
export type GcsBlobConfig = {
  bucket: string
  projectId?: string | undefined
  keyPrefix?: string | undefined
  credentialsFile?: string | undefined
  credentialsJson?: string | undefined
  endpoint?: string | undefined
}
export const GcsBlobConfig = {
  /** For logs: hides the inline key. */
  show: (c: GcsBlobConfig): string =>
    `GcsBlobConfig(bucket=${c.bucket}, projectId=${c.projectId ?? '-'}, prefix=${c.keyPrefix ?? '-'}, ` +
    `credentialsFile=${c.credentialsFile ?? '-'}, credentialsJson=${c.credentialsJson ? '***' : '-'}, ` +
    `endpoint=${c.endpoint ?? '-'})`,
}

/** Resumable upload chunk: bytes buffered in memory before each upload request. */
const uploadChunkSize = 8 * 1024 * 1024

const statusOf = (e: unknown): number | undefined => {
  const { status, code } = e as { status?: unknown; code?: unknown }
  return [status, code].map(Number).find(Number.isInteger)
}
const describe = (e: unknown): string => {
  const message = (e instanceof Error && e.message.trim()) || String(e)
  const status = statusOf(e)
  return status === undefined ? message : `GCS (${status}): ${message}`
}
const gcs = <A>(f: () => Promise<A>): AsyncResult<A, BlobError> =>
  blobResult(async () => {
    try {
      return await f()
    } catch (e) {
      throw e instanceof BlobFailure ? e : new BlobFailure({ _tag: 'StorageFailure', detail: describe(e) })
    }
  })
const orMissing = async <A>(request: Promise<A>): Promise<A | undefined> => {
  try {
    return await request
  } catch (e) {
    if (statusOf(e) === 404) return undefined
    throw e
  }
}

const toInfo = (key: BlobKey, m: FileMetadata): BlobInfo => ({
  key,
  contentType: Result.getOrElse(MediaType.of(m.contentType ?? ''), MediaType.OctetStream),
  size: ByteSize.bytes(Number(m.size ?? 0)),
})

/** Google Cloud Storage `BlobStorage` over a given client. Objects live under `keyPrefix` (if any) inside `bucket`; the
 * content type is the object's `Content-Type`.
 *
 *   - `put` streams into a resumable upload session, which only its last chunk — sent once the body completed — commits.
 *     When the body fails the session is abandoned, so the object never appears (GCS expires it).
 *   - `open` pins the generation it stat-ed.
 *   - `copy` / `move` are server-side rewrites (`move` = rewrite with the new `Content-Type`, then delete the source).
 */
export function createGcsBlobStorage(deps: {
  storage: Storage
  bucket: string
  keyPrefix?: string | undefined
}): BlobStorage {
  const bucket = deps.storage.bucket(deps.bucket)
  const prefix = (deps.keyPrefix ?? '').trim().replace(/^\/|\/$/g, '')
  const nameOf = (key: BlobKey) => (prefix ? `${prefix}/${key}` : key)
  const fileOf = (key: BlobKey): File => bucket.file(nameOf(key))

  const lookup = async (key: BlobKey): Promise<FileMetadata | undefined> =>
    (await orMissing(fileOf(key).getMetadata()))?.[0]

  /** Server-side rewrite, run to completion. */
  const rewrite = async (from: BlobKey, to: BlobKey, contentType?: MediaType): Promise<BlobInfo> => {
    const copied = await orMissing(fileOf(from).copy(fileOf(to), contentType ? { contentType } : {}))
    if (!copied) throw new BlobFailure({ _tag: 'NotFound', key: from })
    return toInfo(to, (copied[1] as { data: { resource: FileMetadata } }).data.resource)
  }
  const remove = (key: BlobKey) => fileOf(key).delete({ ignoreNotFound: true })

  return {
    put: (key, contentType, body) =>
      gcs(async () => {
        let size = 0
        const target = fileOf(key).createWriteStream({ contentType, resumable: true, chunkSize: uploadChunkSize })
        const counted = async function* () {
          for await (const chunk of body) {
            size += chunk.length
            yield chunk
          }
        }
        await pipeline(Readable.from(counted(), { objectMode: false }), target)
        return { key, contentType, size: ByteSize.bytes(size) }
      }),

    stat: key =>
      gcs(async () => {
        const found = await lookup(key)
        return found && toInfo(key, found)
      }),

    open: key =>
      gcs(async () => {
        const found = await lookup(key)
        if (!found) return undefined
        const pinned = bucket.file(nameOf(key), { generation: found.generation })
        return { info: toInfo(key, found), body: storageFailures(() => pinned.createReadStream(), describe) }
      }),

    copy: (from, to) => gcs(() => rewrite(from, to)),

    move: (from, to, contentType) =>
      gcs(async () => {
        const moved = await rewrite(from, to, contentType)
        if (from !== to) await remove(from)
        return moved
      }),

    delete: key =>
      gcs(async () => {
        await remove(key)
      }),
  }
}

/** [[createGcsBlobStorage]] with a client built from `config`; throws on invalid credentials. */
export function openGcsBlobStorage(config: GcsBlobConfig): BlobStorage {
  if (config.credentialsFile && config.credentialsJson)
    throw new Error('Specify at most one of credentialsFile or credentialsJson')
  const authenticated = config.credentialsFile !== undefined || config.credentialsJson !== undefined
  const options: StorageOptions = {
    ...(config.endpoint && { apiEndpoint: config.endpoint, useAuthWithCustomEndpoint: authenticated }),
    ...(config.endpoint && !authenticated && { authClient: new PassThroughClient() }),
    ...(config.projectId ? { projectId: config.projectId } : config.endpoint ? { projectId: 'local-emulator' } : {}),
    ...(config.credentialsFile && { keyFilename: config.credentialsFile }),
    ...(config.credentialsJson && { credentials: JSON.parse(config.credentialsJson) }),
  }
  return createGcsBlobStorage({
    storage: new Storage(options),
    bucket: config.bucket,
    keyPrefix: config.keyPrefix,
  })
}
