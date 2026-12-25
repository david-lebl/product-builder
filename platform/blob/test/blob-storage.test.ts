import { mkdtemp, readdir, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join, relative } from 'node:path'
import { Storage } from '@google-cloud/storage'
import {
  BlobFailure,
  BlobKey,
  type BlobStorage,
  ByteSize,
  type ByteStream,
  Bytes,
  ContentIngest,
  type ContentRules,
  err,
  inMemoryBlobStorage,
  MediaType,
  ok,
  Result,
  Sha256,
} from '@mpb/shared'
import { afterAll, beforeAll, describe, expect, it } from 'vitest'
import { createGcsBlobStorage, createLocalFileBlobStorage, GcsBlobConfig, openGcsBlobStorage } from '../src/index.ts'
import { startFakeGcs } from './fake-gcs.ts'

/** A store under test plus, for adapters with a physical footprint, every file it currently holds, so the contract can
 * prove failed writes leave neither objects nor temp files behind.
 */
type Fixture = { store: BlobStorage; files: () => Promise<string[]> }

const key = BlobKey.unsafe
const { Pdf, OctetStream } = MediaType

/** Deterministic bytes starting with a PDF header (so `ContentIngest` detects them as PDF). */
const pdfBytes = (size: number): Uint8Array => {
  const head = new TextEncoder().encode('%PDF-1.7\n')
  return Uint8Array.from({ length: size }, (_, i) => head[i] ?? (i * 31 + 7) & 0xff)
}
/** `bytes` as a stream of `size`-byte chunks, optionally failing after the last one. */
async function* chunked(bytes: Uint8Array, size: number, failure?: Error): ByteStream & AsyncGenerator<Uint8Array> {
  for (let at = 0; at < bytes.length; at += size) yield bytes.subarray(at, at + size)
  if (failure) throw failure
}

const tempRoot = () => mkdtemp(join(tmpdir(), 'blobs-'))
/** Every regular file under `root` (objects, sidecars and temp files alike). */
const filesUnder = async (root: string) =>
  (await readdir(root, { recursive: true, withFileTypes: true }))
    .filter(e => e.isFile())
    .map(e => relative(root, join(e.parentPath, e.name)))
    .sort()

let gcs: Awaited<ReturnType<typeof startFakeGcs>>
beforeAll(async () => {
  gcs = await startFakeGcs()
})
afterAll(() => gcs?.close())

const fixtures: Record<string, () => Promise<Fixture>> = {
  'in-memory (reference)': async () => ({ store: inMemoryBlobStorage(), files: async () => [] }),
  'local files': async () => {
    const root = await tempRoot()
    return { store: createLocalFileBlobStorage(root), files: () => filesUnder(root) }
  },
  'Google Cloud Storage': async () => {
    gcs.objects.clear()
    const store = openGcsBlobStorage({ bucket: 'bucket', keyPrefix: '/prod/', endpoint: gcs.endpoint })
    return { store, files: async () => [...gcs.objects.keys()].map(k => k.replace(/^prod\//, '')).sort() }
  },
}

describe.each(Object.entries(fixtures))('blob storage: %s', (_, fresh) => {
  const read = async (store: BlobStorage, k: string) => Bytes.collect(Result.orThrow(await store.open(key(k)))!.body)

  it('put, stat and open round-trip a body larger than one read chunk', async () => {
    const { store } = await fresh()
    const data = pdfBytes(200_000)
    const k = key('orders/ord-1/art.pdf')
    const info = { key: k, contentType: Pdf, size: data.length }
    expect(await store.put(k, Pdf, chunked(data, 10_000))).toEqual(ok(info))
    expect(await store.stat(k)).toEqual(ok(info))
    const opened = Result.orThrow(await store.open(k))!
    expect(opened.info).toEqual(info)
    expect(Buffer.compare(await Bytes.collect(opened.body), data)).toBe(0)
    // The body can be read again.
    expect(Buffer.compare(await Bytes.collect(opened.body), data)).toBe(0)
  })

  it('put replaces an existing object; missing objects stat and open as undefined', async () => {
    const { store } = await fresh()
    await store.put(key('a/b'), Pdf, chunked(pdfBytes(5_000), 1_000))
    const three = Uint8Array.of(1, 2, 3)
    expect(await store.put(key('a/b'), OctetStream, Bytes.streamOf(three))).toEqual(
      ok({ key: 'a/b', contentType: OctetStream, size: 3 }),
    )
    expect(await read(store, 'a/b')).toEqual(three)
    expect(await store.stat(key('a/missing'))).toEqual(ok(undefined))
    expect(await store.open(key('a/missing'))).toEqual(ok(undefined))
  })

  it('a body failing mid-stream propagates its own error and leaves nothing behind', async () => {
    const { store, files } = await fresh()
    const rejection = { _tag: 'Rejected', reason: { _tag: 'TooLarge', max: ByteSize.kib(1) } } as const
    const failing = () => chunked(pdfBytes(150_000), 10_000, new BlobFailure(rejection))
    await store.put(key('keep/x'), Pdf, chunked(pdfBytes(2_000), 500))
    const before = await files()
    expect(await store.put(key('new/y'), Pdf, failing())).toEqual(err(rejection))
    expect(await store.put(key('keep/x'), OctetStream, failing())).toEqual(err(rejection))
    expect(await store.stat(key('new/y'))).toEqual(ok(undefined))
    // A failed replace keeps the previous object.
    expect(await store.stat(key('keep/x'))).toEqual(ok({ key: 'keep/x', contentType: Pdf, size: 2_000 }))
    expect(await files()).toEqual(before)
  })

  it.each([
    ['throws', new Error('boom')],
    ['is aborted by its client', new DOMException('aborted', 'AbortError')],
  ])('a body that %s leaves nothing behind', async (_, failure) => {
    const { store, files } = await fresh()
    expect(await store.put(key('p/z'), Pdf, chunked(pdfBytes(100_000), 10_000, failure))).toEqual(
      err({ _tag: 'StorageFailure', detail: expect.stringContaining(failure.message) }),
    )
    expect(await store.stat(key('p/z'))).toEqual(ok(undefined))
    expect(await files()).toEqual([])
  })

  it('copy keeps the type; move retypes and removes the source', async () => {
    const { store } = await fresh()
    const data = pdfBytes(70_000)
    const info = (k: string, contentType: MediaType) => ok({ key: k, contentType, size: data.length })
    await store.put(key('staging/u1'), OctetStream, chunked(data, 7_000))
    expect(await store.copy(key('staging/u1'), key('copies/u1'))).toEqual(info('copies/u1', OctetStream))
    expect(await store.move(key('staging/u1'), key('final/u1.pdf'), Pdf)).toEqual(info('final/u1.pdf', Pdf))
    expect(await store.stat(key('staging/u1'))).toEqual(ok(undefined))
    expect(await store.stat(key('copies/u1'))).toEqual(info('copies/u1', OctetStream))
    expect(await store.stat(key('final/u1.pdf'))).toEqual(info('final/u1.pdf', Pdf))
    expect(Buffer.compare(await read(store, 'final/u1.pdf'), data)).toBe(0)
  })

  it('moving an object onto itself only retypes it', async () => {
    const { store } = await fresh()
    await store.put(key('a/b'), OctetStream, chunked(pdfBytes(100), 100))
    const retyped = ok({ key: 'a/b', contentType: Pdf, size: 100 })
    expect(await store.move(key('a/b'), key('a/b'), Pdf)).toEqual(retyped)
    expect(await store.stat(key('a/b'))).toEqual(retyped)
  })

  it('copy and move of a missing source fail with NotFound; delete is idempotent', async () => {
    const { store, files } = await fresh()
    const notFound = err({ _tag: 'NotFound', key: 'nope' })
    expect(await store.copy(key('nope'), key('x'))).toEqual(notFound)
    expect(await store.move(key('nope'), key('x'), Pdf)).toEqual(notFound)
    await store.put(key('d/1'), Pdf, chunked(pdfBytes(1_000), 100))
    for (const k of ['d/1', 'd/1', 'never/existed']) expect(await store.delete(key(k))).toEqual(ok())
    expect(await store.stat(key('d/1'))).toEqual(ok(undefined))
    expect(await files()).toEqual([])
  })

  it('ContentIngest piped into put stores verified bytes and commits nothing it rejects mid-stream', async () => {
    const { store, files } = await fresh()
    const rules: ContentRules = { allowedFormats: ['pdf'], maxSize: ByteSize.kib(64) }
    const good = pdfBytes(40_000)
    const accepted = await ContentIngest.verify(chunked(good, 4_096), rules, s => store.put(key('in/ok'), Pdf, s))
    expect(Result.orThrow(accepted)).toMatchObject({
      result: { size: good.length },
      content: { format: 'pdf', size: good.length, sha256: Sha256.digest(good) },
    })
    const refused = await ContentIngest.verify(chunked(pdfBytes(200_000), 4_096), rules, s =>
      store.put(key('in/big'), Pdf, s),
    )
    expect(refused).toEqual(err({ _tag: 'Rejected', reason: { _tag: 'TooLarge', max: ByteSize.kib(64) } }))
    expect(await store.stat(key('in/big'))).toEqual(ok(undefined))
    expect((await files()).filter(f => f.startsWith('in/big') || f.includes('.upload-'))).toEqual([])
  })
})

describe('local files', () => {
  it('reads back in 64 KiB chunks and keeps the content type in a sidecar', async () => {
    const root = await tempRoot()
    const store = createLocalFileBlobStorage(root)
    await store.put(key('a/b.pdf'), Pdf, chunked(pdfBytes(150_000), 1_000))
    const sizes: number[] = []
    for await (const chunk of Result.orThrow(await store.open(key('a/b.pdf')))!.body) sizes.push(chunk.length)
    expect(sizes).toEqual([65_536, 65_536, 150_000 - 2 * 65_536])
    expect(await filesUnder(root)).toEqual(['a/b.pdf', 'a/b.pdf.meta'])
    await writeFile(join(root, 'a/b.pdf.meta'), 'nonsense')
    expect(await store.stat(key('a/b.pdf'))).toMatchObject({
      error: { _tag: 'StorageFailure', detail: expect.stringContaining("Corrupt metadata for 'a/b.pdf'") },
    })
  })

  it('rejects keys escaping the root', async () => {
    const root = await tempRoot()
    const store = createLocalFileBlobStorage(join(root, 'store'))
    const invalid = (raw: string) => err({ _tag: 'InvalidKey', raw })
    expect(await store.put(key('../escape'), OctetStream, Bytes.streamOf(Uint8Array.of(1)))).toEqual(
      invalid('../escape'),
    )
    expect(await store.stat(key('a/../../b'))).toEqual(invalid('a/../../b'))
    expect(await store.copy(key('../x'), key('y'))).toEqual(invalid('../x'))
    expect(await filesUnder(root)).toEqual([])
  })
})

describe('Google Cloud Storage', () => {
  it('uploads in 8 MiB chunks; a body failing after the first one never appears', async () => {
    const store = openGcsBlobStorage({ bucket: 'bucket', endpoint: gcs.endpoint })
    const big = new Uint8Array(9 * 1024 * 1024).fill(7)
    gcs.requests.length = 0
    expect(await store.put(key('big'), Pdf, chunked(big, 1024 * 1024))).toMatchObject({ ok: true })
    expect(gcs.requests.filter(r => r.startsWith('PUT /session/'))).toHaveLength(2)
    expect(gcs.objects.get('big')?.bytes.length).toBe(big.length)
    expect((await store.put(key('half'), Pdf, chunked(big, 1024 * 1024, new Error('gone')))).ok).toBe(false)
    expect(gcs.objects.has('half')).toBe(false)
  })

  it('reports the status and message of a failing store', async () => {
    const storage = new Storage({ projectId: 'p', apiEndpoint: gcs.endpoint })
    const failure = Object.assign(new Error('quota exceeded'), { status: 429 })
    storage.bucket = () => ({ file: () => ({ getMetadata: () => Promise.reject(failure) }) }) as never
    const store = createGcsBlobStorage({ storage, bucket: 'bucket' })
    expect(await store.stat(key('x'))).toEqual(err({ _tag: 'StorageFailure', detail: 'GCS (429): quota exceeded' }))
  })

  it('takes one kind of credentials and never prints the inline key', () => {
    const config = { bucket: 'b', credentialsJson: '{"private_key":"secret"}' }
    expect(GcsBlobConfig.show(config)).toContain('credentialsJson=***')
    expect(GcsBlobConfig.show(config)).not.toContain('secret')
    expect(() => openGcsBlobStorage({ ...config, credentialsFile: '/key.json' })).toThrow('at most one')
  })
})
