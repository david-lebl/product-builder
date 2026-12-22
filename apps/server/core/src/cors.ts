import { StorefrontApi } from '@mpb/storefront-http-api'
import type { FastifyInstance } from 'fastify'

const allowedHeaders = ['content-type', 'authorization', StorefrontApi.OrderKeyHeader.toLowerCase()]

/** CORS for every route, unknown ones included: answers browser preflights (sent before JSON requests and before
 * `Authorization` or `X-Order-Key` headers) and marks the answers. Credentials are not used — session tokens travel in
 * headers — which keeps `*` valid. A request from another origin than the allowed one gets no CORS headers.
 */
export function installCors(app: FastifyInstance, allowedOrigin: string): void {
  app.addHook('onRequest', async (req, reply) => {
    const { origin } = req.headers
    if (origin === undefined || (allowedOrigin !== '*' && origin !== allowedOrigin)) return
    reply.headers({
      'Access-Control-Allow-Origin': allowedOrigin,
      'Access-Control-Allow-Methods': '*',
      'Access-Control-Allow-Credentials': 'false',
      ...(allowedOrigin !== '*' && { Vary: 'Origin' }),
    })
    if (req.method === 'OPTIONS' && req.headers['access-control-request-method'] !== undefined) {
      const requested = (req.headers['access-control-request-headers'] ?? '').split(',').map(h => h.trim())
      const allowed = requested.filter(h => allowedHeaders.includes(h.toLowerCase()))
      if (allowed.length > 0) reply.header('Access-Control-Allow-Headers', allowed.join(', '))
      return reply.code(204).send()
    }
    reply.header('Access-Control-Expose-Headers', '*')
  })
}
