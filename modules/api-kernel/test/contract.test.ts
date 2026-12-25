import { golden } from '@mpb/golden'
import { type Brand, Bytes, err, idType, ok, stringType, tagged, variant } from '@mpb/shared'
import Fastify, { type FastifyInstance } from 'fastify'
import { afterAll, beforeAll, describe, expect, it } from 'vitest'
import { z } from 'zod'
import { ApiTransportError, createApiClient, defineApi, endpoint, statusOf } from '../src/index.ts'
import { installParsers, openApiDocument, RateLimiter, registerApi } from '../src/server/index.ts'

type Token = Brand<string, 'Token'>
const Token = idType<Token>('Token')
const NoSpaces = stringType<string>(s => (s.includes(' ') ? err('no spaces') : ok(s)))
const Err = tagged(variant('ItemNotFound', { id: z.string() }), variant('SessionNotFound'))
type Err = z.infer<typeof Err>
const Item = z.object({ id: z.string(), qty: z.int() })

const Api = defineApi({
  base: '/api/v1/demo',
  title: 'Demo',
  token: Token,
  error: Err,
  endpoints: {
    get: endpoint({
      method: 'GET',
      path: '/items/{id}',
      tag: 'T',
      summary: 'Get',
      auth: 'none',
      params: { id: NoSpaces },
      query: { q: z.string().optional() },
      response: Item,
    }),
    add: endpoint({
      method: 'POST',
      path: '/items',
      tag: 'T',
      summary: 'Add',
      auth: 'session',
      body: Item,
      response: Item,
    }),
    del: endpoint({
      method: 'DELETE',
      path: '/items/{id}',
      tag: 'T',
      summary: 'Delete',
      auth: 'optional',
      params: { id: NoSpaces },
    }),
    put: endpoint({
      method: 'PUT',
      path: '/raw',
      tag: 'T',
      summary: 'Raw',
      auth: 'none',
      body: 'octets',
      response: 'download',
      throttle: 'raw',
    }),
  },
})

describe('endpoint contracts over HTTP', () => {
  let app: FastifyInstance
  let base = ''
  beforeAll(async () => {
    app = Fastify()
    installParsers(app)
    registerApi<Token, Err, typeof Api.endpoints>(
      app,
      Api,
      {
        get: async ({ params, query }) =>
          params.id === 'missing'
            ? err({ _tag: 'ItemNotFound', id: params.id })
            : ok({ id: params.id + (query.q ?? ''), qty: 1 }),
        add: async ({ body, token }) => ok({ id: `${body.id}:${token}`, qty: body.qty }),
        del: async () => ok(),
        put: async ({ body }) => ok({ contentType: 'text/x', body: Bytes.streamOf(await Bytes.collect(body)) }),
      },
      {
        message: e => `failed: ${e._tag}`,
        unauthenticated: { _tag: 'SessionNotFound' },
        throttles: {
          raw: new RateLimiter({
            perClientMaxRequests: 1,
            globalMaxRequests: 1,
            windowSeconds: 60,
            trustProxyHeaders: false,
          }),
        },
      },
    )
    base = await app.listen({ port: 0 })
  })
  afterAll(() => app.close())

  it('round-trips typed values and errors', async () => {
    const client = createApiClient(Api, { baseUrl: base })
    expect(await client.get({ params: { id: 'a/č' }, query: { q: '!' } })).toEqual(ok({ id: 'a/č!', qty: 1 }))
    expect(await client.get({ params: { id: 'missing' }, query: {} })).toEqual(
      err({ _tag: 'ItemNotFound', id: 'missing' }),
    )
    expect(await client.add({ body: { id: 'x', qty: 2 }, token: Token.unsafe('tok') })).toEqual(
      ok({ id: 'x:tok', qty: 2 }),
    )
    expect(await client.del({ params: { id: 'x' } })).toEqual(ok())
  })
  it('streams octets both ways and throttles', async () => {
    const client = createApiClient(Api, { baseUrl: base })
    const r = await client.put({ body: Bytes.streamOf(Uint8Array.of(1, 2), Uint8Array.of(3)) })
    expect(r.ok && (await Bytes.collect(r.value.body))).toEqual(Uint8Array.of(1, 2, 3))
    await expect(client.put({ body: Bytes.streamOf() })).rejects.toBeInstanceOf(ApiTransportError)
  })
  it('answers malformed input with 400 and a missing token with 401', async () => {
    const post = (body: string, headers = {}) =>
      fetch(`${base}/api/v1/demo/items`, {
        method: 'POST',
        body,
        headers: { 'Content-Type': 'application/json', ...headers },
      })
    const bad = await post('{"id":', { Authorization: 'Bearer t' })
    expect([bad.status, (await bad.json()).name]).toEqual([400, 'MalformedBody'])
    expect((await post('{"id":"a"}', { Authorization: 'Bearer t' })).status).toBe(400)
    const anonymous = await post('{"id":"a","qty":1}')
    expect([anonymous.status, await anonymous.json()]).toEqual([
      401,
      { message: 'failed: SessionNotFound', error: { _tag: 'SessionNotFound' } },
    ])
    const path = await fetch(`${base}/api/v1/demo/items/a%20b`)
    expect([path.status, (await path.json()).name]).toEqual([400, 'MalformedPath'])
  })
  it('describes the endpoints as OpenAPI', () => {
    const doc = openApiDocument({ title: 'X', version: '1', description: '', apis: [Api], modules: [{ Item }] }) as {
      paths: Record<string, Record<string, { responses: object }>>
      components: { schemas: Record<string, object> }
    }
    expect(Object.keys(doc.paths)).toEqual(['/api/v1/demo/items/{id}', '/api/v1/demo/items', '/api/v1/demo/raw'])
    expect(doc.components.schemas.Item).toMatchObject({ type: 'object', required: ['id', 'qty'] })
    expect(JSON.stringify(doc.paths['/api/v1/demo/items']!.post!.responses)).toContain('#/components/schemas/Item')
  })
})

it.each(['storefront/StorefrontError', 'backoffice/BackofficeError'])('%s statuses match', path => {
  const wrong = golden<{ value: { _tag: string }; status: number }[]>(`${path}.messages`)
    .filter(({ value, status }) => statusOf(value) !== status)
    .map(({ value, status }) => `${JSON.stringify(value)}: expected ${status}, got ${statusOf(value)}`)
  expect(wrong).toEqual([])
})
