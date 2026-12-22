import { BlobPaths, type HealthStatus } from '@mpb/api-kernel'
import { sendDownload } from '@mpb/api-kernel/server'
import { StagingArea } from '@mpb/artwork-core'
import { DesignAssetArea, ProductionArea } from '@mpb/design-core'
import { BlobError, type BlobInfo, BlobKey, type BlobStorage, FileFormat, MediaType } from '@mpb/shared'
import type { FastifyInstance } from 'fastify'

/** No scripts, plugins or network access for anything opened straight from the blob endpoint. */
const BlobCsp = "default-src 'none'; style-src 'unsafe-inline'; img-src data:; sandbox"

/** Staged uploads, private Design Studio photo originals and manufacturing PDFs: only the BFFs hand them out. */
const isPrivate = (key: BlobKey) => [StagingArea, DesignAssetArea, ProductionArea].some(area => area.contains(key))

/** The stored type (verified when the file was ingested), inline only for [[FileFormat]]s that are safe to open and as
 * an attachment otherwise (SVG included), never sniffable, sandboxed.
 */
const servingHeaders = ({ key, contentType }: BlobInfo): Record<string, string> => {
  const format = FileFormat.fromMediaType(contentType)
  const disposition = format && FileFormat.info(format).inlineSafe ? 'inline' : 'attachment'
  return {
    'Content-Disposition': `${disposition}; filename="${BlobKey.fileName(key).replace(/[^A-Za-z0-9._-]/g, '_')}"`,
    'X-Content-Type-Options': 'nosniff',
    'Cross-Origin-Resource-Policy': 'cross-origin',
    'Cache-Control': 'private, max-age=3600',
    // A sandbox CSP breaks the browsers' built-in PDF viewers.
    ...(contentType !== MediaType.Pdf && { 'Content-Security-Policy': BlobCsp }),
  }
}

/** Swagger UI (from a CDN) rendering the document generated from the endpoints. */
const swaggerUi = `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8"/>
  <meta name="viewport" content="width=device-width, initial-scale=1"/>
  <title>PrintCraft Platform API</title>
  <link rel="stylesheet" href="https://cdn.jsdelivr.net/npm/swagger-ui-dist@5.17.14/swagger-ui.css"/>
</head>
<body>
  <div id="swagger-ui"></div>
  <script src="https://cdn.jsdelivr.net/npm/swagger-ui-dist@5.17.14/swagger-ui-bundle.js"></script>
  <script>window.ui = SwaggerUIBundle({ url: "/openapi.json", dom_id: "#swagger-ui" });</script>
</body>
</html>
`

export type SystemRoutesOptions = {
  readonly blobs: BlobStorage
  readonly storageLabel: string
  readonly version: string
  /** Rejects while the server cannot serve requests. */
  readiness(): Promise<void>
  /** The OpenAPI document as JSON. */
  openApi(): string
}

/** Health probes, public blob downloads, the OpenAPI document and the Swagger UI page. */
export function registerSystemRoutes(app: FastifyInstance, options: SystemRoutesOptions): void {
  const { blobs, storageLabel: storage, version } = options
  const health = (status: string): HealthStatus => ({ status, storage, version })

  app.get('/healthz', async () => health('ok'))

  app.get('/readyz', async (_req, reply) => {
    try {
      await options.readiness()
      return health('ready')
    } catch (e) {
      console.warn('Not ready', e)
      return reply.code(503).send(health('unavailable'))
    }
  })

  app.get<{ Params: { '*': string } }>(`${BlobPaths.base}/*`, async (req, reply) => {
    const key = BlobKey.of(req.params['*'])
    if (!key.ok || isPrivate(key.value)) return reply.code(404).send()
    const opened = await blobs.open(key.value)
    if (!opened.ok) {
      console.warn(`Blob download of '${key.value}' failed: ${BlobError.message(opened.error)}`)
      return reply.code(503).send()
    }
    if (!opened.value) return reply.code(404).send()
    const { info, body } = opened.value
    return sendDownload(reply, {
      contentType: info.contentType,
      size: info.size,
      headers: servingHeaders(info),
      body,
    })
  })

  app.get('/openapi.json', async (_req, reply) => reply.type('application/json').send(options.openApi()))
  app.get('/docs', async (_req, reply) => reply.type('text/html; charset=utf-8').send(swaggerUi))
}
