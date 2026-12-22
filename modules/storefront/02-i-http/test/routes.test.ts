import { UploadReceipt } from '@mpb/api-kernel'
import { installParsers, RateLimiter } from '@mpb/api-kernel/server'
import { type HttpExchange, httpExchanges, normalize } from '@mpb/golden'
import { err, ok } from '@mpb/shared'
import { StorefrontError, type StorefrontFacade } from '@mpb/storefront-api'
import Fastify from 'fastify'
import { afterAll, describe, expect, it } from 'vitest'
import { registerStorefrontRoutes } from '../src/index.ts'

const plain = new Set(['getCatalog', 'listShowcaseListings', 'startSession', 'logout'])
const cart = ({ responseBody }: HttpExchange) => (responseBody as { cart?: unknown }).cart
/** Facade values that are not the JSON answer itself. */
const answers: Record<string, (x: HttpExchange) => unknown> = {
  getCart: cart,
  removeCartLine: cart,
  removeCartPromo: cart,
  beginUpload: ({ responseBody }) => {
    const { uploadId, partSize, expiresAt } = responseBody as Record<string, unknown>
    return { id: uploadId, target: { _tag: 'ThroughApi', partSize }, size: 1, expiresAt }
  },
  receiveUpload: x => UploadReceipt.progress(UploadReceipt.parse(x.responseBody)),
  checkDesignAssets: x =>
    Object.fromEntries((x.responseBody as { assets: { sha256: string }[] }).assets.map(a => [a.sha256, a])),
  openDesignAsset: x => [
    { fileName: 'logo.png', format: 'png' },
    {
      info: { contentType: x.responseHeaders['content-type'], size: 3 },
      body: (async function* () {
        yield new Uint8Array(3)
      })(),
    },
  ],
}

/** What the facade must have answered for a recorded exchange, whatever method was called. */
function outcome(method: string, x: HttpExchange): unknown {
  const body = x.responseBody as Record<string, unknown> | null
  if (x.status >= 400) return err(StorefrontError.parse((body as { error: unknown }).error))
  const value = method in answers ? answers[method]!(x) : (body ?? undefined)
  return plain.has(method) ? value : ok(value)
}

describe('recorded storefront exchanges through the routes', () => {
  let current: HttpExchange
  let calls: string[] = []
  const facade = new Proxy({} as StorefrontFacade, {
    get: (_, method: string) => async () => {
      calls.push(method)
      return outcome(method, current)
    },
  })
  const app = Fastify({ routerOptions: { maxParamLength: 500 } })
  installParsers(app)
  registerStorefrontRoutes(app, facade)
  afterAll(() => app.close())

  // Preflights, the body limit and the rate limits belong to the server.
  const exchanges = httpExchanges('storefront').filter(
    x => x.method !== 'OPTIONS' && x.status !== 429 && !(x.status === 413 && !x.responseBody),
  )

  it.each(exchanges.map(x => [x.name, x] as const))('%s', async (_name, x) => {
    current = x
    calls = []
    const res = await app.inject({
      method: x.method as 'GET',
      url: x.path,
      headers: Object.fromEntries(
        Object.entries(x.requestHeaders).map(([k, v]) => [k, v.replace('<token>', 'sess-token-1')]),
      ),
      ...(x.requestBody !== null && {
        payload: typeof x.requestBody === 'string' ? x.requestBody : JSON.stringify(x.requestBody),
      }),
    })
    expect(res.statusCode).toBe(x.status)
    const refused = x.responseBody as { name?: string; error?: unknown } | null
    if (x.status === 404 && !refused) return // no such route
    if (x.status === 400 && refused && !('error' in refused)) {
      expect(res.json()).toMatchObject({ name: refused.name })
      expect(calls).toEqual([])
      return
    }
    if (x.responseBody !== null) expect(normalize(res.json())).toEqual(normalize(x.responseBody))
    if (x.status < 400) expect(calls).toHaveLength(1)
    const { 'content-length': _length, 'content-type': contentType, ...headers } = x.responseHeaders
    expect(res.headers).toMatchObject(
      Object.fromEntries(Object.entries(headers).filter(([name]) => !name.startsWith('access-control-'))),
    )
    if (contentType && x.status !== 204) expect(res.headers['content-type']).toMatch(contentType)
  })
})

describe('storefront routes', () => {
  const called: unknown[][] = []
  const facade = new Proxy({} as StorefrontFacade, {
    get:
      (_, method: string) =>
      async (...args: unknown[]) => {
        called.push([method, ...args])
        return err({ _tag: 'NotACustomerSession' })
      },
  })
  const limit = (max: number) =>
    new RateLimiter({ perClientMaxRequests: max, globalMaxRequests: max, windowSeconds: 60, trustProxyHeaders: true })
  const app = Fastify({ routerOptions: { maxParamLength: 500 } })
  installParsers(app)
  registerStorefrontRoutes(app, facade, { throttles: { uploads: limit(1), guestSessions: limit(0) } })
  afterAll(() => app.close())
  const authorization = 'Bearer sess-token-1'

  it('opens my orders by id and guest orders by the key of their link', async () => {
    const key = '6891954eb23c48c1b14aae644b6c0bdf44c1537c75064887a757fa63a3468822'
    await app.inject({ url: '/api/v1/storefront/me/orders/ord-1/payment-instructions', headers: { authorization } })
    await app.inject({
      url: '/api/v1/storefront/order-link/payment-instructions',
      headers: { authorization, 'x-order-key': key },
    })
    expect(called.splice(0)).toEqual([
      ['getOrderPaymentInstructions', 'sess-token-1', { _tag: 'Mine', orderId: 'ord-1' }],
      ['getOrderPaymentInstructions', 'sess-token-1', { _tag: 'Link', key }],
    ])
  })

  it('never reaches the facade with a missing or malformed order key', async () => {
    for (const headers of [{ authorization }, { authorization, 'x-order-key': 'short' }])
      expect(
        (await app.inject({ method: 'POST', url: '/api/v1/storefront/order-link/claim', headers })).statusCode,
      ).toBe(404)
    expect(called).toEqual([])
  })

  it('limits uploads and guest sessions separately', async () => {
    const begin = () =>
      app.inject({
        method: 'POST',
        url: '/api/v1/storefront/uploads',
        headers: { authorization },
        payload: { purpose: 'Original', fileName: 'a.pdf', sizeBytes: 42 },
      })
    expect((await begin()).statusCode).toBe(403)
    const refused = await begin()
    expect([refused.statusCode, refused.headers['retry-after']]).toEqual([429, '60'])
    expect((await app.inject({ method: 'POST', url: '/api/v1/storefront/session' })).statusCode).toBe(429)
    expect(called.splice(0)).toEqual([['beginUpload', 'sess-token-1', 'Original', 'a.pdf', 42]])
  })
})
