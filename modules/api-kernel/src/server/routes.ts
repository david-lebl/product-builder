import { Readable } from 'node:stream'
import type { ByteStream } from '@mpb/shared'
import type { FastifyInstance, FastifyReply, FastifyRequest } from 'fastify'
import type { z } from 'zod'
import type { ApiContract, Download, Endpoint, Handlers, StringInputs } from '../contract.ts'
import { type ApiError, statusOf } from '../conventions.ts'
import type { RateLimiter } from './rate-limiter.ts'

/** Refused before reaching a handler; answered as `{name, message}`. */
class Malformed extends Error {
  constructor(name: 'MalformedPath' | 'MalformedQuery' | 'MalformedHeader' | 'MalformedBody', message: string) {
    super(message)
    this.name = name
  }
}

export type RouteOptions<E> = {
  readonly message: (error: E) => string
  /** The error answered when a `session` endpoint is called without a (well-formed) token. */
  readonly unauthenticated: E
  /** Rate limiters by the endpoints' `throttle` name; a missing one means unlimited. */
  readonly throttles?: Readonly<Record<string, RateLimiter | undefined>>
}

/** Installs the body parsers [[registerApi]] relies on; call once per server. */
export function installParsers(app: FastifyInstance): void {
  app.removeAllContentTypeParsers()
  app.addContentTypeParser('application/json', { parseAs: 'string' }, (_req, body, done) => done(null, body))
  app.addContentTypeParser('application/octet-stream', (_req, payload, done) => done(null, payload))
  app.addContentTypeParser('*', { parseAs: 'string' }, (_req, _body, done) => done(null, undefined))
}

export function registerApi<Token, E extends { readonly _tag: string }, Eps extends Record<string, Endpoint>>(
  app: FastifyInstance,
  api: ApiContract<Token, E, Eps>,
  handlers: Handlers<ApiContract<Token, E, Eps>>,
  options: RouteOptions<E>,
): void {
  for (const [name, ep] of Object.entries(api.endpoints) as [string, Endpoint][]) {
    const handler = (
      handlers as Record<string, (input: unknown) => Promise<{ ok: boolean; value?: unknown; error?: E }>>
    )[name]!.bind(handlers)
    const limiter = ep.throttle === undefined ? undefined : options.throttles?.[ep.throttle]
    app.route({
      method: ep.method,
      url: api.base + ep.path.replace(/\{(\w+)\}/g, ':$1'),
      ...(limiter && {
        onRequest: async (req: FastifyRequest, reply: FastifyReply) => {
          if (!limiter.allow(req.headers))
            return reply.code(429).header('Retry-After', String(limiter.config.windowSeconds)).send()
        },
      }),
      handler: async (req, reply) => {
        // Read what is left of a refused upload once it is answered: a client still sending reads the answer instead of
        // stalling, and the connection can carry the next request.
        if (ep.body === 'octets') reply.raw.once('finish', () => req.raw.resume())
        let input: Record<string, unknown>
        try {
          input = readInput(api, ep, req)
        } catch (e) {
          if (e instanceof Malformed) return reply.code(400).send({ name: e.name, message: e.message })
          throw e
        }
        if (ep.auth === 'session' && input.token === undefined)
          return sendError(reply, options.unauthenticated, options.message)
        const result = await handler(input)
        if (!result.ok) return sendError(reply, result.error as E, options.message)
        if (!ep.response) return reply.code(204).send()
        if (ep.response === 'download') return sendDownload(reply, result.value as Download)
        return reply
          .code(ep.status ?? 200)
          .type('application/json')
          .send(JSON.stringify(result.value))
      },
    })
  }
}

export function sendError<E extends { readonly _tag: string }>(
  reply: FastifyReply,
  error: E,
  message: (error: E) => string,
): FastifyReply {
  const envelope: ApiError<E> = { message: message(error), error }
  return reply.code(statusOf(error)).type('application/json').send(JSON.stringify(envelope))
}

export function sendDownload(reply: FastifyReply, d: Download): FastifyReply {
  reply.header('Content-Type', d.contentType)
  if (d.size !== undefined) reply.header('Content-Length', d.size)
  for (const [k, v] of Object.entries(d.headers ?? {})) reply.header(k, v)
  return reply.send(Readable.from(d.body, { objectMode: false }))
}

/** `Authorization: Bearer <token>` → the token text (absent or malformed → `undefined`). */
export const bearerToken = (header: string | undefined): string | undefined =>
  /^bearer\s+(.+)$/i.exec(header?.trim() ?? '')?.[1]?.trim()

const issues = (error: z.ZodError): string =>
  error.issues.map(i => (i.path.length ? `${i.path.join('.')}: ${i.message}` : i.message)).join('; ')

function readStrings(
  inputs: StringInputs,
  raw: Record<string, unknown>,
  kind: 'MalformedPath' | 'MalformedQuery' | 'MalformedHeader',
): Record<string, unknown> {
  const out: Record<string, unknown> = {}
  for (const [name, schema] of Object.entries(inputs)) {
    const value = raw[kind === 'MalformedHeader' ? name.toLowerCase() : name]
    const r = schema.safeParse(value)
    // Header values may be secrets, path segments never are.
    const given = kind === 'MalformedPath' ? ` '${value}'` : ''
    if (!r.success) throw new Malformed(kind, `'${name}'${given}: ${issues(r.error)}`)
    out[name] = r.data
  }
  return out
}

function readInput(api: ApiContract<unknown, unknown>, ep: Endpoint, req: FastifyRequest): Record<string, unknown> {
  const input: Record<string, unknown> = {}
  if (ep.params) input.params = readStrings(ep.params, req.params as Record<string, unknown>, 'MalformedPath')
  if (ep.query) input.query = readStrings(ep.query, req.query as Record<string, unknown>, 'MalformedQuery')
  if (ep.headers) input.headers = readStrings(ep.headers, req.headers, 'MalformedHeader')
  if (ep.auth !== 'none') {
    const raw = bearerToken(req.headers.authorization)
    const token = raw === undefined ? undefined : api.token.of(raw)
    if (token?.ok) input.token = token.value
  }
  if (ep.body === 'octets') input.body = lent((req.body as Readable | undefined) ?? Readable.from([]))
  else if (ep.body) input.body = readJson(ep.body, req.body)
  return input
}

/** The bytes of `stream`, which stays usable when a reader stops early (a request is otherwise destroyed by that). */
const lent = (stream: Readable): ByteStream => ({
  [Symbol.asyncIterator]: () => stream.iterator({ destroyOnReturn: false }),
})

function readJson(schema: z.ZodType, body: unknown): unknown {
  if (typeof body !== 'string') throw new Malformed('MalformedBody', 'expected an application/json body')
  let json: unknown
  try {
    json = JSON.parse(body)
  } catch (e) {
    throw new Malformed('MalformedBody', `invalid JSON: ${(e as Error).message}`)
  }
  const r = schema.safeParse(json)
  if (!r.success) throw new Malformed('MalformedBody', issues(r.error))
  return r.data
}
