import { UploadReceipt } from '@mpb/api-kernel'
import { installParsers } from '@mpb/api-kernel/server'
import { BackofficeError, type BackofficeFacade } from '@mpb/backoffice-api'
import { registerBackofficeRoutes } from '@mpb/backoffice-http'
import { type HttpExchange, httpExchanges, normalize } from '@mpb/golden'
import { SessionToken } from '@mpb/identity-core'
import { type BlobContent, ByteSize, Bytes, err, NonEmptyString, ok, Result } from '@mpb/shared'
import { StorefrontError, type StorefrontFacade } from '@mpb/storefront-api'
import { registerStorefrontRoutes } from '@mpb/storefront-http'
import Fastify, { type FastifyInstance } from 'fastify'
import { afterAll, describe, expect, it } from 'vitest'
import { HttpClients, trackedFetch } from '../src/index.ts'

type Call = { method: string; args: unknown[] }
type AnyFacade = Record<string, (...args: unknown[]) => Promise<unknown>>

const base = 'http://api.test'
const plain = new Set(['getCatalog', 'listShowcaseListings', 'startSession', 'logout'])
const cart = (body: unknown) => (body as { cart?: unknown }).cart

/** The facade value of a recorded answer. */
function facadeValue(method: string, body: unknown): unknown {
  switch (method) {
    case 'getCart':
    case 'removeCartLine':
    case 'removeCartPromo':
      return cart(body)
    case 'beginUpload': {
      const { uploadId, partSize, expiresAt } = body as Record<string, unknown>
      return { id: uploadId, target: { _tag: 'ThroughApi', partSize }, size: 1, expiresAt }
    }
    case 'receiveUpload':
      return UploadReceipt.progress(UploadReceipt.parse(body))
    case 'checkDesignAssets':
      return Object.fromEntries((body as { assets: { sha256: string }[] }).assets.map(a => [a.sha256, a]))
    default:
      return body ?? undefined
  }
}

const download = (x: HttpExchange) => [
  { fileName: 'file.bin', format: 'png' },
  {
    info: { contentType: x.responseHeaders['content-type'], size: 3 },
    body: Bytes.streamOf(Uint8Array.of(1, 2, 3)),
  },
]
const downloads = new Set(['openDesignAsset', 'downloadProductionFile'])

const isStream = (a: unknown): a is AsyncIterable<Uint8Array> =>
  typeof a === 'object' && a !== null && Symbol.asyncIterator in a

/** JSON of a call's arguments, trailing absent ones dropped. */
function comparable(args: unknown[]): unknown {
  const out = args.map(a => (a instanceof Uint8Array ? [...a] : a))
  while (out.length && out.at(-1) === undefined) out.pop()
  return normalize(JSON.parse(JSON.stringify(out)))
}

/** Replays every recorded exchange: the routes turn the recorded request into a facade call; the HTTP client facade given
 * the same call must reach the same operation with the same arguments, and return the recorded outcome.
 */
function replay(
  bff: 'storefront' | 'backoffice',
  register: (app: FastifyInstance, facade: AnyFacade) => void,
  client: (fetchImpl: typeof fetch) => AnyFacade,
  parseError: (raw: unknown) => unknown,
) {
  let current: HttpExchange
  let calls: Call[] = []
  const answerOf = (method: string): unknown => {
    if (method === 'logoutStaff') return undefined
    const body = current.responseBody as { error?: unknown } | null
    if (current.status >= 400) return err(parseError(body?.error))
    if (downloads.has(method)) return ok(download(current))
    const value = facadeValue(method, body)
    return plain.has(method) && bff === 'storefront' ? value : ok(value)
  }
  const recorder = new Proxy({} as AnyFacade, {
    get:
      (_, method: string) =>
      async (...args: unknown[]) => {
        calls.push({ method, args: await Promise.all(args.map(a => (isStream(a) ? Bytes.collect(a) : a))) })
        return answerOf(method)
      },
  })
  const app = Fastify({ routerOptions: { maxParamLength: 500 } })
  installParsers(app)
  register(app, recorder)
  afterAll(() => app.close())

  const facade = client(async (input, init) => {
    const { method = 'GET', headers, body } = init ?? {}
    const payload = body instanceof Blob ? Buffer.from(await body.arrayBuffer()) : (body as string | undefined)
    const res = await app.inject({
      method: method as 'GET',
      url: String(input).slice(base.length),
      headers: headers as Record<string, string>,
      ...(payload !== undefined && { payload }),
    })
    return new Response(res.statusCode === 204 ? null : new Uint8Array(res.rawPayload), {
      status: res.statusCode,
      headers: res.headers as Record<string, string>,
    })
  })
  const covered = new Set<string>()
  const exchanges = httpExchanges(bff).filter(
    x => x.method !== 'OPTIONS' && x.status !== 429 && !(x.status === 413 && !x.responseBody),
  )

  it.each(exchanges.map(x => [`${x.name}: ${x.method} ${x.path} → ${x.status}`, x] as const))('%s', async (_, x) => {
    current = x
    calls = []
    const payload = x.requestBodyBytes
      ? Buffer.from(x.requestBodyBytes.base64 ?? '', 'base64')
      : (x.requestBody ?? undefined) && JSON.stringify(x.requestBody)
    await app.inject({
      method: x.method as 'GET',
      url: x.path,
      headers: x.requestHeaders,
      ...(payload !== undefined && { payload }),
    })
    const call = calls[0]
    if (!call) return // refused before reaching the facade: a typed client cannot send it
    covered.add(call.method)

    const result = await facade[call.method]!(...call.args.map(a => (a instanceof Uint8Array ? Bytes.streamOf(a) : a)))
    expect(calls).toHaveLength(2)
    expect(calls[1]!.method).toBe(call.method)
    expect(comparable(calls[1]!.args)).toEqual(comparable(call.args))
    if (downloads.has(call.method) && x.status < 400) {
      const [, blob] = Result.orThrow(result as Result<[unknown, BlobContent], unknown>)
      expect([...(await Bytes.collect(blob.body))]).toEqual([1, 2, 3])
      return
    }
    // A ticket's size is the announced one, not part of the answer.
    if (call.method === 'beginUpload' && x.status < 400)
      expect(result).toMatchObject({ ok: true, value: { size: call.args[3] } })
    const outcome = (v: unknown) =>
      v &&
      normalize(
        JSON.parse(
          JSON.stringify(v, (k, field) => (k === 'size' && call.method === 'beginUpload' ? undefined : field)),
        ),
      )
    expect(outcome(result)).toEqual(outcome(answerOf(call.method)))
  })

  it('covers the facade', () => {
    expect(Object.keys(facade).filter(m => !covered.has(m))).toEqual([])
  })
}

describe('recorded storefront exchanges through the HTTP facade', () => {
  replay(
    'storefront',
    (app, facade) => registerStorefrontRoutes(app, facade as unknown as StorefrontFacade),
    f => HttpClients.storefront(base, { fetch: f }) as unknown as AnyFacade,
    raw => StorefrontError.parse(raw),
  )
})

describe('recorded backoffice exchanges through the HTTP facade', () => {
  replay(
    'backoffice',
    (app, facade) => registerBackofficeRoutes(app, facade as unknown as BackofficeFacade),
    f => HttpClients.backoffice(base, { fetch: f }) as unknown as AnyFacade,
    raw => BackofficeError.parse(raw),
  )
})

describe('HTTP clients', () => {
  const token = SessionToken.unsafe('t')

  it('reads the file name of a download', async () => {
    const fetchImpl: typeof fetch = async () =>
      new Response(Uint8Array.of(1, 2), {
        headers: { 'content-type': 'image/jpeg', 'content-disposition': 'inline; filename="my photo.jpg"' },
      })
    const facade = HttpClients.storefront(base, { fetch: fetchImpl })
    const [record, blob] = Result.orThrow(await facade.openDesignAsset(token, 'img-1' as never))
    expect(record).toMatchObject({ id: 'img-1', fileName: 'my photo.jpg', format: 'jpeg', size: 2 })
    expect(blob.info).toMatchObject({ key: record.storageKey, contentType: 'image/jpeg' })
  })

  it('a direct ticket carries the presigned request', async () => {
    const request = {
      method: 'PUT',
      url: 'https://store/x',
      headers: { a: '1' },
      expiresAt: '2030-01-01T00:00:00.000Z',
    }
    const uploadId = `upl_${'a'.repeat(32)}`
    const fetchImpl: typeof fetch = async () =>
      new Response(JSON.stringify({ kind: 'single', uploadId, ...request }), { status: 201 })
    const facade = HttpClients.storefront(base, { fetch: fetchImpl })
    const ticket = await facade.beginUpload(token, 'Original', NonEmptyString.unsafe('a.pdf'), ByteSize.bytes(7))
    expect(ticket).toEqual(
      ok({ id: uploadId, target: { _tag: 'Direct', request }, size: 7, expiresAt: request.expiresAt }),
    )
  })

  it('a refused sign-out still yields a fresh guest session', async () => {
    const guest = httpExchanges('storefront').find(
      x => x.method === 'POST' && x.path.endsWith('/session') && x.status < 300,
    )!.responseBody
    const error = { _tag: 'IdentityFailure', error: { _tag: 'SessionNotFound' } }
    const fetchImpl: typeof fetch = async input =>
      String(input).endsWith('/logout')
        ? new Response(JSON.stringify({ message: 'x', error }), { status: 401 })
        : new Response(JSON.stringify(guest))
    const session = await HttpClients.storefront(base, { fetch: fetchImpl }).logout(token)
    expect(normalize(session)).toEqual(normalize(guest))
  })

  it('trackedFetch holds the activity until the answer was read', async () => {
    const log: string[] = []
    const body = new ReadableStream(
      {
        pull(c) {
          log.push('body')
          c.enqueue(new TextEncoder().encode('hi'))
          c.close()
        },
      },
      { highWaterMark: 0 },
    )
    const tracked = trackedFetch(
      async work => {
        log.push('started')
        try {
          return await work()
        } finally {
          log.push('finished')
        }
      },
      async () => new Response(body, { status: 201 }),
    )
    const res = await tracked('/x')
    expect(log).toEqual(['started', 'body', 'finished'])
    expect([res.status, await res.text()]).toEqual([201, 'hi'])
  })

  it('links blobs on the API origin', () => {
    expect(HttpClients.blobLinks('https://api.test/').url('artwork/a b.pdf' as never)).toBe(
      'https://api.test/api/v1/blobs/artwork/a%20b.pdf',
    )
  })
})
