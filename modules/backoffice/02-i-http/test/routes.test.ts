import { UploadReceipt } from '@mpb/api-kernel'
import { installParsers } from '@mpb/api-kernel/server'
import { BackofficeError, type BackofficeFacade } from '@mpb/backoffice-api'
import { type HttpExchange, httpExchanges, normalize } from '@mpb/golden'
import { err, ok } from '@mpb/shared'
import Fastify from 'fastify'
import { afterAll, describe, expect, it } from 'vitest'
import { registerBackofficeRoutes } from '../src/index.ts'

const plain = new Set(['logoutStaff'])
/** Facade values that are not the JSON answer itself. */
const answers: Record<string, (x: HttpExchange) => unknown> = {
  beginUpload: ({ responseBody }) => {
    const { uploadId, partSize, expiresAt } = responseBody as Record<string, unknown>
    return { id: uploadId, target: { _tag: 'ThroughApi', partSize }, size: 1, expiresAt }
  },
  receiveUpload: x => UploadReceipt.progress(UploadReceipt.parse(x.responseBody)),
  downloadProductionFile: x => [
    { fileName: 'ord-57-die-cut-logo-sticker-rip-gosign-split-print.pdf' },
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
  if (x.status >= 400) return err(BackofficeError.parse((body as { error: unknown }).error))
  const value = method in answers ? answers[method]!(x) : (body ?? undefined)
  return plain.has(method) ? value : ok(value)
}

describe('recorded backoffice exchanges through the routes', () => {
  let current: HttpExchange
  let calls: string[] = []
  const facade = new Proxy({} as BackofficeFacade, {
    get: (_, method: string) => async () => {
      calls.push(method)
      return outcome(method, current)
    },
  })
  const app = Fastify({ routerOptions: { maxParamLength: 500 } })
  installParsers(app)
  registerBackofficeRoutes(app, facade)
  afterAll(() => app.close())

  // Preflights, the body limit and the rate limits belong to the server.
  const exchanges = httpExchanges('backoffice').filter(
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
