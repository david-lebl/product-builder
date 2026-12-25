import type { AddressInfo } from 'node:net'
import { installParsers, type RateLimiter } from '@mpb/api-kernel/server'
import { ArtworkStoragePolicy } from '@mpb/artwork-core'
import { registerBackofficeRoutes } from '@mpb/backoffice-http'
import { ByteSize, Durations } from '@mpb/shared'
import { registerStorefrontRoutes } from '@mpb/storefront-http'
import Fastify, { type FastifyInstance, type FastifyReply, type FastifyRequest } from 'fastify'
import type { AppRuntime } from './app-runtime.ts'
import { installCors } from './cors.ts'
import type { HttpConfig } from './http-config.ts'
import { ApiTitle, ApiVersion, platformOpenApi } from './openapi.ts'
import { registerSystemRoutes } from './system-routes.ts'

/** Rate limiters of the throttled route groups; a missing one means unlimited. */
export type Throttles = { readonly uploads?: RateLimiter; readonly guestSessions?: RateLimiter }

/** Headroom above one upload part for every other body (JSON requests are a few KiB). */
export const RequestHeadroom = ByteSize.mib(1)

/** The largest request body the server accepts: files travel in parts, so it stays at one part whatever the file size. */
export const maxRequestBytes = (policy: ArtworkStoragePolicy): ByteSize =>
  ByteSize.add(policy.uploadPartSize, RequestHeadroom)

export type ApiServerOptions = {
  /** See [[HttpConfig]]; any origin by default. */
  readonly corsOrigin?: string
  readonly throttles?: Throttles
  readonly artworkPolicy?: ArtworkStoragePolicy
}

type Served = Pick<AppRuntime, 'storefront' | 'backoffice' | 'blobs' | 'storageLabel' | 'readiness'>

/** Every route of the platform on one Fastify instance: both BFFs, health probes, blob downloads and API docs. Apart
 * from the APIs' own answers, errors (unknown routes, bodies over the limit, defects) are bare statuses without a body.
 */
export function createApiServer(rt: Served, options: ApiServerOptions = {}): FastifyInstance {
  const { corsOrigin = '*', throttles = {}, artworkPolicy = ArtworkStoragePolicy.default } = options
  const bodyLimit = maxRequestBytes(artworkPolicy)

  const failed = (error: { statusCode?: number }, req: FastifyRequest, reply: FastifyReply): FastifyReply => {
    const status = error.statusCode ?? 500
    if (status >= 500) console.error(`${req.method} ${req.url} failed`, error)
    if (status === 413) {
      // Closing the connection on a client still sending would lose the answer: read and drop the rest instead (for at
      // most `requestTimeout`).
      reply.removeHeader('connection')
      reply.raw.once('finish', () => req.raw.resume())
    }
    return reply.code(status).send()
  }
  const app = Fastify({
    bodyLimit,
    // Slower uploads of one part are cut off, so stalled clients cannot pile up.
    requestTimeout: Durations.minutes(5),
    routerOptions: { maxParamLength: 500 },
    frameworkErrors: failed,
  })
  app.setErrorHandler(failed)
  app.setNotFoundHandler((_req, reply) => reply.code(404).send())

  installCors(app, corsOrigin)
  // A declared body over the limit is refused before routing; one of unknown length while it is read.
  const isTooLarge = (length: string | undefined) => Number(length ?? 0) > bodyLimit
  app.addHook('onRequest', async (req, reply) => {
    if (isTooLarge(req.headers['content-length'])) return reply.code(413).send()
  })
  // Clients waiting for a go-ahead never send the refused body, so their connection cannot be used again.
  app.server.on('checkContinue', (req, res) => {
    if (isTooLarge(req.headers['content-length'])) res.setHeader('Connection', 'close')
    else res.writeContinue()
    app.server.emit('request', req, res)
  })

  installParsers(app)
  registerStorefrontRoutes(app, rt.storefront, { throttles })
  registerBackofficeRoutes(app, rt.backoffice, { throttles })
  let openApi: string | undefined
  registerSystemRoutes(app, {
    blobs: rt.blobs,
    storageLabel: rt.storageLabel,
    version: ApiVersion,
    readiness: () => rt.readiness(),
    openApi: () => (openApi ??= JSON.stringify(platformOpenApi())),
  })
  return app
}

export type ApiServer = {
  readonly port: number
  /** Stops accepting connections and resolves once the running requests were answered. */
  close(): Promise<void>
}

/** Serves `rt` on `http`'s address (port 0: any free one). */
export async function startApiServer(
  rt: Served,
  { host, port: wanted, corsOrigin }: HttpConfig,
  options: Omit<ApiServerOptions, 'corsOrigin'> = {},
): Promise<ApiServer> {
  const app = createApiServer(rt, { ...options, corsOrigin })
  await app.listen({ host, port: wanted })
  const { port } = app.server.address() as AddressInfo
  console.info(`${ApiTitle} listening on http://${host}:${port} (OpenAPI: /openapi.json, Swagger UI: /docs)`)
  return { port, close: () => app.close() }
}
