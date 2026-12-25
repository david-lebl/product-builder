import { createHash } from 'node:crypto'
import { describe, expect, it } from 'vitest'
import {
  BlobKey,
  ByteSize,
  type ByteStream,
  Bytes,
  ContentIngest,
  type ContentRules,
  FileFormat,
  inMemoryBlobStorage,
  inMemoryIdSequence,
  MediaType,
  Result,
  Sha256,
} from '../src/index.ts'

const utf8 = (s: string) => new TextEncoder().encode(s)
const key = BlobKey.unsafe
async function* chunked(bytes: Uint8Array, size: number): ByteStream & AsyncGenerator<Uint8Array> {
  for (let i = 0; i < bytes.length; i += size) yield bytes.subarray(i, i + size)
}
const pdf = utf8(`%PDF-1.7\n${'x'.repeat(10_000)}`)
const pdfOnly: ContentRules = { allowedFormats: ['pdf', 'svg'], maxSize: ByteSize.kib(64) }

describe('SHA-256', () => {
  it('matches the FIPS 180-4 vectors', () => {
    expect(Sha256.ofText('')).toBe('e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855')
    expect(Sha256.ofText('abc')).toBe('ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad')
  })
  it('hashes incrementally for every split', () => {
    const data = Uint8Array.from({ length: 1000 }, (_, i) => i * 31 + 7)
    const expected = createHash('sha256').update(data).digest('hex')
    for (const at of [0, 1, 3, 55, 56, 63, 64, 65, 127, 999, 1000]) {
      const h = Sha256.portable()
      h.update(data.subarray(0, at))
      h.update(data.subarray(at))
      expect(h.digest(), `split at ${at}`).toBe(expected)
    }
  })
})

describe('blob storage', () => {
  it('rejects traversal, absolute paths and hidden segments in keys', () => {
    for (const good of ['uploads/ord-1/art-2-flyer.pdf', 'a/b.c.d']) expect(BlobKey.of(good).ok, good).toBe(true)
    for (const bad of ['../secret', '/etc/passwd', 'a//b', 'a/./b', 'staging/.upload', '.hidden', 'a/..b'])
      expect(BlobKey.of(bad).ok, bad).toBe(false)
    expect(BlobKey.child(key('staging'), '.tmp').ok).toBe(false)
    expect(BlobKey.fileName(key('a/b'))).toBe('b')
    expect(MediaType.of('Application/PDF; charset=x')).toEqual({ ok: true, value: 'application/pdf' })
    expect(MediaType.of('nonsense').ok).toBe(false)
  })

  it('puts, stats, opens, copies, moves (retyping) and deletes idempotently', async () => {
    const store = inMemoryBlobStorage()
    const info = Result.orThrow(await store.put(key('staging/u1'), MediaType.OctetStream, chunked(pdf, 100)))
    expect(info).toEqual({ key: 'staging/u1', contentType: 'application/octet-stream', size: pdf.length })
    const opened = Result.orThrow(await store.open(key('staging/u1')))
    expect(await Bytes.collect(opened!.body)).toEqual(pdf)
    expect(Result.orThrow(await store.copy(key('staging/u1'), key('copy'))).contentType).toBe(MediaType.OctetStream)
    expect(Result.orThrow(await store.move(key('staging/u1'), key('final'), MediaType.Pdf)).contentType).toBe(
      MediaType.Pdf,
    )
    expect(await store.stat(key('staging/u1'))).toEqual({ ok: true, value: undefined })
    expect(await store.move(key('staging/u1'), key('x'), MediaType.Pdf)).toEqual({
      ok: false,
      error: { _tag: 'NotFound', key: 'staging/u1' },
    })
    for (let i = 0; i < 2; i++) expect((await store.delete(key('final'))).ok).toBe(true)
  })
})

describe('content ingest', () => {
  const attempt = async (bytes: Uint8Array, rules: ContentRules) => {
    const store = inMemoryBlobStorage()
    const r = await ContentIngest.verify(chunked(bytes, 512), rules, b => store.put(key('u'), MediaType.OctetStream, b))
    const left = Result.orThrow(await store.stat(key('u')))
    return { outcome: r.ok ? r.value.content.format : r.error, stored: left !== undefined }
  }
  const rejected = (reason: object) => ({ outcome: { _tag: 'Rejected', reason }, stored: false })

  it('verifies format, size and checksum while streaming into the sink', async () => {
    const r = Result.orThrow(
      await ContentIngest.inspect(chunked(pdf, 7), { ...pdfOnly, declaredSize: ByteSize.bytes(pdf.length) }),
    )
    expect(r).toEqual({ format: 'pdf', size: pdf.length, sha256: Sha256.digest(pdf) })
  })

  it('refuses bad content mid-transfer, and an atomic sink stores nothing', async () => {
    const evil = utf8('<svg xmlns="http://www.w3.org/2000/svg" onload="alert(1)"/>')
    const safe = utf8('<svg xmlns="http://www.w3.org/2000/svg"><rect width="1" height="1"/></svg>')
    expect(await attempt(utf8(`<html>${' '.repeat(5000)}`), pdfOnly)).toEqual(
      rejected({ _tag: 'UnsupportedFormat', detected: undefined, allowed: ['pdf', 'svg'] }),
    )
    expect(await attempt(pdf, { ...pdfOnly, maxSize: ByteSize.kib(2) })).toEqual(
      rejected({ _tag: 'TooLarge', max: 2048 }),
    )
    expect(await attempt(pdf, { ...pdfOnly, declaredSize: ByteSize.bytes(100) })).toEqual(
      rejected({ _tag: 'SizeMismatch', declared: 100, received: 512 }),
    )
    const limit = ByteSize.bytes(1000)
    expect(await attempt(pdf, { ...pdfOnly, maxSize: limit, declaredSize: limit })).toEqual(
      rejected({ _tag: 'SizeMismatch', declared: 1000, received: 1024 }),
    )
    expect(await attempt(pdf, { ...pdfOnly, declaredSize: ByteSize.bytes(pdf.length + 1) })).toEqual(
      rejected({ _tag: 'SizeMismatch', declared: pdf.length + 1, received: pdf.length }),
    )
    expect(await attempt(evil, pdfOnly)).toMatchObject(rejected({ _tag: 'UnsafeContent' }))
    expect(await attempt(safe, { ...pdfOnly, maxSvgSize: ByteSize.bytes(10) })).toEqual(
      rejected({ _tag: 'TooLarge', max: 10 }),
    )
    expect(await attempt(safe, pdfOnly)).toEqual({ outcome: 'svg', stored: true })
    expect(await attempt(new Uint8Array(), pdfOnly)).toEqual(rejected({ _tag: 'Empty' }))
    expect(await attempt(pdf, { ...pdfOnly, declaredSize: ByteSize.mib(1) })).toEqual(
      rejected({ _tag: 'TooLarge', max: 65536 }),
    )
  })

  it('holds a stream to an exact size', async () => {
    const bytes = new Uint8Array(3000)
    const put = (size: number) =>
      inMemoryBlobStorage().put(
        key('p'),
        MediaType.OctetStream,
        ContentIngest.exactly(chunked(bytes, 512), ByteSize.bytes(size)),
      )
    expect((await put(3000)).ok).toBe(true)
    expect(await put(2000)).toMatchObject({ error: { reason: { _tag: 'SizeMismatch', received: 2048 } } })
    expect(await put(3001)).toMatchObject({ error: { reason: { _tag: 'SizeMismatch', received: 3000 } } })
  })

  it('sniffs formats from content', () => {
    const cases: [Uint8Array, FileFormat | undefined][] = [
      [utf8('garbage\n%PDF-1.4'), 'pdf'],
      [Uint8Array.of(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0), 'png'],
      [Uint8Array.of(0xff, 0xd8, 0xff, 0xe0), 'jpeg'],
      [utf8('II*\0rest'), 'tiff'],
      [utf8('RIFF\0\0\0\0WEBPVP8 '), 'webp'],
      [utf8('8BPS..'), 'psd'],
      [utf8('%!PS-Adobe-3.0 EPSF-3.0'), 'eps'],
      [utf8('\uFEFF<?xml version="1.0"?>\n<svg xmlns="http://www.w3.org/2000/svg"/>'), 'svg'],
      [utf8('<!doctype html><html><script>alert(1)</script>'), undefined],
      [Uint8Array.of(0x50, 0x4b, 0x03, 0x04), undefined],
    ]
    for (const [bytes, format] of cases) expect(FileFormat.sniff(bytes)).toBe(format)
    expect(FileFormat.fromId('JPG')).toBe('jpeg')
  })

  it('refuses scriptable SVG but allows escaped text and data images', () => {
    const safe = (s: string) => FileFormat.checkSvgSafety(utf8(s)).ok
    expect(
      safe('<svg><text>&lt;script&gt; one=1 javascript: tips</text><image href="data:image/png;base64,AA"/></svg>'),
    ).toBe(true)
    for (const bad of [
      '<svg><script>alert(1)</script></svg>',
      '<svg onload="alert(1)"/>',
      "<svg><rect\n\tonclick='x()'/></svg>",
      '<svg><a href="JavaScript:alert(1)">x</a></svg>',
      '<!DOCTYPE svg [<!ENTITY x "y">]><svg/>',
      '<svg><iframe src="x"/></svg>',
      '<svg><image href="data:text/html;base64,AA"/></svg>',
    ])
      expect(safe(bad), bad).toBe(false)
  })
})

it('the in-memory id sequence is monotonic', async () => {
  const seq = inMemoryIdSequence(41)
  expect([await seq.next(), await seq.next()]).toEqual([42, 43])
})
