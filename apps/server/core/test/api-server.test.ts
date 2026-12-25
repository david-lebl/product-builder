import { BackofficeApi } from '@mpb/backoffice-http-api'
import { err, Sha256 } from '@mpb/shared'
import { StorefrontApi } from '@mpb/storefront-http-api'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  type AppRuntime,
  Housekeeping,
  HttpConfig,
  platformOpenApi,
  startAppServer,
  useNativeSha256,
} from '../src/index.ts'
import { http } from '../src/testing.ts'
import { serveShowcase, storefront } from './support.ts'

const catalog = storefront('/catalog')

describe('the API server', () => {
  beforeEach(() => {
    vi.spyOn(console, 'error').mockImplementation(() => {})
    vi.spyOn(console, 'warn').mockImplementation(() => {})
  })
  afterEach(() => {
    vi.restoreAllMocks()
  })

  it('allows only the configured origin when there is one', async () => {
    const { call } = await serveShowcase({ corsOrigin: 'https://shop.example.com' })
    const origin = (Origin: string, more = {}) => ({ headers: { Origin, ...more } })
    const own = await call(catalog, origin('https://shop.example.com'))
    expect(own.headers).toMatchObject({ 'access-control-allow-origin': 'https://shop.example.com', vary: 'Origin' })
    const other = await call(catalog, origin('https://evil.example.com'))
    expect([other.status, other.headers['access-control-allow-origin']]).toEqual([200, undefined])
    const asked = { 'Access-Control-Request-Method': 'POST', 'Access-Control-Request-Headers': 'x-other, Content-Type' }
    const preflight = await call(catalog, { method: 'OPTIONS', ...origin('https://shop.example.com', asked) })
    expect([preflight.status, preflight.headers['access-control-allow-headers']]).toEqual([204, 'Content-Type'])
    expect((await call(catalog, { method: 'OPTIONS', ...origin('https://evil.example.com', asked) })).status).toBe(404)
  })

  it('answers defects, unknown routes and malformed URLs with a bare status', async () => {
    const { call, rt } = await serveShowcase()
    vi.spyOn(rt.storefront, 'getCatalog').mockRejectedValue(new Error('secret detail'))
    for (const [path, status] of [
      [catalog, 500],
      ['/nope', 404],
      ['/%zz', 400],
    ] as const) {
      const answer = await call(path)
      expect([answer.status, answer.text, answer.headers['content-length']]).toEqual([status, '', '0'])
    }
    expect(console.error).toHaveBeenCalledOnce()
  })

  it('answers 503 while the runtime is not ready or its blob store fails', async () => {
    const { rt } = await serveShowcase()
    const { startApiServer } = await import('../src/index.ts')
    const server = await startApiServer(
      {
        ...rt,
        storageLabel: 'postgres',
        blobs: { ...rt.blobs, open: async () => err({ _tag: 'StorageFailure', detail: 'disk' }) },
        readiness: () => Promise.reject(new Error('database unreachable')),
      },
      { ...HttpConfig.default, host: '127.0.0.1', port: 0 },
    )
    const base = `http://127.0.0.1:${server.port}`
    const ready = await http(`${base}/readyz`)
    expect([ready.status, ready.json()]).toEqual([
      503,
      { status: 'unavailable', storage: 'postgres', version: '1.0.0' },
    ])
    expect((await http(`${base}/healthz`)).status).toBe(200)
    expect((await http(`${base}/api/v1/blobs/artwork/art-1/r1-x`)).status).toBe(503)
    await server.close()
  })

  it('documents every endpoint, with every schema it refers to', () => {
    const document = platformOpenApi()
    const operations = Object.values(document.paths).flatMap(Object.keys)
    const endpoints = [StorefrontApi, BackofficeApi].flatMap(api => Object.keys(api.endpoints))
    expect(operations).toHaveLength(endpoints.length + 2)
    expect(operations.length).toBeGreaterThan(130)
    const { schemas } = (document as unknown as { components: { schemas: object } }).components
    const refs = JSON.stringify(document).matchAll(/"#\/components\/schemas\/([^"]+)"/g)
    expect([...new Set([...refs].map(m => m[1]!))].filter(name => !Object.hasOwn(schemas, name))).toEqual([])
    expect(Object.keys(schemas)).toEqual(expect.arrayContaining(['ProductCatalog', 'StorefrontError', 'HealthStatus']))
  })
})

describe('the app server', () => {
  it('runs the background work at once and shuts down in order', async () => {
    const { rt } = await serveShowcase()
    const log: string[] = []
    let finishPurge = () => {}
    const purging = new Promise<void>(resolve => {
      finishPurge = resolve
    })
    const app: AppRuntime = {
      ...rt,
      housekeeping: [
        { name: 'broken job', every: 1000, run: () => Promise.reject(new Error('no luck')) },
        {
          name: 'slow job',
          every: 1000,
          run: async () => {
            await purging
            log.push('purged')
            return 1
          },
        },
      ],
      storageLabel: 'memory',
      readiness: async () => {},
      close: async () => void log.push('closed'),
    }
    const failures = vi.spyOn(console, 'error').mockImplementation(() => {})
    const dispatch = vi.spyOn(rt.notifications, 'dispatchDue')
    const render = vi.spyOn(rt.production, 'processQueued')
    const server = await startAppServer(app, { ...HttpConfig.default, host: '127.0.0.1', port: 0 })
    const url = `http://127.0.0.1:${server.port}/healthz`
    expect((await http(url)).status).toBe(200)
    await vi.waitFor(() => expect([dispatch, render, failures].map(f => f.mock.calls.length)).toEqual([1, 1, 1]))
    const closed = server.close()
    setTimeout(finishPurge, 50)
    await closed
    expect(log).toEqual(['purged', 'closed'])
    await expect(http(url)).rejects.toThrow()
    vi.restoreAllMocks()
  })

  it('purges ended sessions and expired uploads hourly', async () => {
    const { rt } = await serveShowcase()
    const jobs = Housekeeping.standard(rt.identity, rt.artwork)
    expect(jobs.map(j => [j.name, j.every])).toEqual([
      ['ended sessions', 3_600_000],
      ['expired uploads', 3_600_000],
    ])
    expect(await Promise.all(jobs.map(j => j.run()))).toEqual([0, 0])
  })
})

it('the native SHA-256 agrees with the portable one', () => {
  const portable = Sha256.ofText('příliš žluťoučký kůň')
  useNativeSha256()
  expect(Sha256.ofText('příliš žluťoučký kůň')).toBe(portable)
  Sha256.use(Sha256.portable)
})
