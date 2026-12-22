import { BlobPaths, UploadReceipt } from '@mpb/api-kernel'
import { RateLimiter, RateLimits } from '@mpb/api-kernel/server'
import { ArtworkStoragePolicy, ArtworkSubmissionView, UploadId } from '@mpb/artwork-core'
import { type BlobKey, ByteSize, FileFormat, Sha256 } from '@mpb/shared'
import { StorefrontApi } from '@mpb/storefront-http-api'
import { describe, expect, it } from 'vitest'
import { maxRequestBytes } from '../src/index.ts'
import { begin, guestSession, partsOf, putPart, serveShowcase, storefront } from './support.ts'

/** Small parts, so that the server's body limit (one part + 1 MiB) is far below the files sent. */
const artworkPolicy = { ...ArtworkStoragePolicy.default, uploadPartSize: ByteSize.kib(256) }
const { uploadPartSize: partSize } = artworkPolicy
const bodyLimit = maxRequestBytes(artworkPolicy)
/** A PDF of 12 parts, more than twice the body limit. */
const bigPdf = Buffer.from(`%PDF-1.7\n${'x'.repeat(11 * partSize + 1000)}\n%%EOF`)
const smallPdf = Buffer.from(`%PDF-1.7\n${'x'.repeat(2000)}\n%%EOF`)
const noUpload = UploadId.unsafe(`upl_${'0'.repeat(32)}`)
const blob = (key: string) => BlobPaths.download(key as BlobKey)
const draft = (original: string) => ({
  componentKey: 'main',
  expectedTrimSize: { width: '148', height: '210' },
  expectedPageCount: 2,
  payload: { file: { original }, resolutionDpi: 300, bleedMm: 3, colorSpace: 'CMYK', fontsEmbedded: true },
})

describe('staged upload routes', () => {
  it('begin → parts, the file far beyond the body limit → claim → streamed download', async () => {
    const server = await serveShowcase({ artworkPolicy })
    const token = await guestSession(server)
    const parts = partsOf(await begin(server, token, bigPdf, { fileName: 'big flyer.pdf' }))
    const { uploadId } = parts
    expect(bigPdf.length).toBeGreaterThan(2 * bodyLimit)
    expect(parts).toMatchObject({
      url: StorefrontApi.uploadParts(uploadId),
      partSize,
      headers: { 'Content-Type': 'application/octet-stream' },
    })
    expect(parts.url.endsWith(`/uploads/${uploadId}/parts/`)).toBe(true)

    const receipts: UploadReceipt[] = []
    for (let n = 0; n < 12; n++) {
      const reply = await putPart(server, token, parts, bigPdf, n)
      expect(reply.status, reply.text).toBe(200)
      receipts.push(UploadReceipt.parse(reply.json()))
    }
    const complete = {
      kind: 'complete',
      uploadId,
      fileName: 'big flyer.pdf',
      sizeBytes: bigPdf.length,
      sha256: Sha256.digest(bigPdf),
      format: 'pdf',
    }
    expect(receipts).toEqual([
      ...Array.from({ length: 11 }, (_, i) => ({ kind: 'partStored', uploadId, nextPart: i + 1 })),
      complete,
    ])
    // The last part sent again (its answer lost): the same receipt.
    const resent = await putPart(server, token, parts, bigPdf, 11)
    expect([resent.status, resent.json()]).toEqual([200, complete])

    const claimed = await server.call(storefront('/artwork/drafts'), { token, body: draft(uploadId) })
    expect(claimed.status, claimed.text).toBe(200)
    const { file } = ArtworkSubmissionView.parse(claimed.json()).revisions.at(-1)!
    expect(file).toMatchObject({ fileName: 'big flyer.pdf', original: { sha256: complete.sha256 } })

    const download = await server.call(blob(file.original.key))
    expect(download.status).toBe(200)
    expect(download.body.equals(bigPdf)).toBe(true)
    expect(download.headers).toMatchObject({
      'content-type': 'application/pdf',
      'content-length': String(bigPdf.length),
      'content-disposition': expect.stringMatching(/^inline;/),
      'x-content-type-options': 'nosniff',
    })
    const svg = await server.call(blob('artwork/art-seed-0901/r1-preview.svg'))
    expect([svg.status, FileFormat.sniff(svg.body)]).toEqual([200, 'svg'])
    expect(svg.headers).toMatchObject({
      'content-type': 'image/svg+xml',
      'content-disposition': expect.stringMatching(/^attachment;/),
      'content-security-policy': expect.stringContaining('sandbox'),
    })
    expect((await server.call(blob('artwork/nope/r1-x'))).status).toBe(404)
  })

  it('staged bytes are never downloadable: neither parts nor an unclaimed whole file', async () => {
    const server = await serveShowcase({ artworkPolicy })
    const token = await guestSession(server)
    const partial = partsOf(await begin(server, token, bigPdf))
    await putPart(server, token, partial, bigPdf, 0)
    const whole = partsOf(await begin(server, token, smallPdf))
    expect((await putPart(server, token, whole, smallPdf, 0)).json()).toMatchObject({ kind: 'complete' })
    const { uploadId } = whole
    // Not even spelled differently: a case-insensitive filesystem would find the same file.
    for (const key of [
      `staging/${partial.uploadId}.part0`,
      `staging/${uploadId}`,
      `STAGING/${uploadId}`,
      `Staging/${uploadId}`,
      `artwork/../staging/${uploadId}`,
    ])
      expect((await server.call(blob(key))).status, key).toBe(404)
  })

  it('typed refusals, all on one connection: over-limit 413, unknown upload 404, wrong format 415 with the first part, out of order 409', async () => {
    const server = await serveShowcase({ artworkPolicy })
    const token = await guestSession(server)
    const put = (path: string, body: Uint8Array) => server.call(path, { method: 'PUT', token, body })
    const tooBig = await server.call(storefront('/uploads'), {
      token,
      body: { purpose: 'Original', fileName: 'a.pdf', sizeBytes: artworkPolicy.standard.maxFileBytes + 1 },
    })
    expect(tooBig.status, tooBig.text).toBe(413)
    expect((await put(`${StorefrontApi.uploadParts(noUpload)}0`, smallPdf)).status).toBe(404)
    expect((await put(`${StorefrontApi.uploadParts(noUpload)}-1`, smallPdf)).status).toBe(400)

    const html = Buffer.concat([Buffer.from('<html><script>alert(1)</script></html>'), Buffer.alloc(3 * partSize, ' ')])
    const htmlUp = partsOf(await begin(server, token, html))
    expect((await putPart(server, undefined, htmlUp, html, 0)).status).toBe(401)
    expect((await putPart(server, token, htmlUp, html, 0)).status).toBe(415)
    // Refused after its first KiB while the client is still sending: the rest of the part is read and dropped, so the
    // client gets to read the answer.
    expect((await putPart(server, token, htmlUp, html, 0, true)).status).toBe(415)

    const pdfUp = partsOf(await begin(server, token, bigPdf))
    const skipped = await putPart(server, token, pdfUp, bigPdf, 1)
    expect([skipped.status, skipped.text]).toEqual([409, expect.stringContaining('UnexpectedPart')])
    const short = await putPart(server, token, pdfUp, bigPdf.subarray(0, partSize - 1), 0)
    expect([short.status, short.text]).toEqual([400, expect.stringContaining('SizeMismatch')])
  })

  it('too many open uploads per owner: 429 with a typed error', async () => {
    const server = await serveShowcase({ artworkPolicy: { ...artworkPolicy, maxOpenUploads: 2 } })
    const token = await guestSession(server)
    partsOf(await begin(server, token, smallPdf))
    partsOf(await begin(server, token, smallPdf))
    const third = await begin(server, token, smallPdf)
    expect([third.status, third.text]).toEqual([429, expect.stringContaining('TooManyOpenUploads')])
    partsOf(await begin(server, await guestSession(server), smallPdf))
  })

  it('announcing a file counts against the uploads throttle', async () => {
    const uploads = new RateLimiter({ ...RateLimits.uploads, globalMaxRequests: 1 })
    const server = await serveShowcase({ artworkPolicy, throttles: { uploads } })
    const token = await guestSession(server)
    partsOf(await begin(server, token, smallPdf))
    expect((await begin(server, token, smallPdf)).status).toBe(429)
  })
})

describe('the body limit', () => {
  it('is one upload part plus headroom, far below the largest file', () => {
    const policy = ArtworkStoragePolicy.default
    expect(maxRequestBytes(policy)).toBe(policy.uploadPartSize + ByteSize.mib(1))
    expect(maxRequestBytes(policy)).toBeLessThan(policy.b2b.maxFileBytes / 5)
  })

  it('refuses larger bodies, JSON and parts alike, before the client sent them if it waits for the go-ahead', async () => {
    const server = await serveShowcase({ artworkPolicy })
    const part = { method: 'PUT', body: bigPdf, headers: { 'Content-Type': 'application/octet-stream' } }
    const json = { body: { text: 'x'.repeat(2 * bodyLimit) } }
    for (const [path, call] of [
      [`${StorefrontApi.uploadParts(noUpload)}0`, part],
      [storefront('/artwork/drafts'), json],
    ] as const)
      for (const expectContinue of [true, false]) {
        const refused = await server.call(path, { ...call, token: 't', expectContinue })
        expect([refused.status, refused.text]).toEqual([413, ''])
      }
    // Bodies of unknown length are cut off at the limit.
    expect((await server.call(storefront('/artwork/drafts'), { ...json, token: 't', chunked: true })).status).toBe(413)
    // A small body goes through after the go-ahead.
    const token = await guestSession(server)
    const body = { purpose: 'Original', fileName: 'a.pdf', sizeBytes: 42 }
    expect((await server.call(storefront('/uploads'), { token, body, expectContinue: true })).status).toBe(201)
  })
})
