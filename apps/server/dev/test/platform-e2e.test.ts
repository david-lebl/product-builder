import { BlobPaths } from '@mpb/api-kernel'
import { RateLimiter, RateLimits } from '@mpb/api-kernel/server'
import { ArtworkStoragePolicy, PartNumber, type StoredFile } from '@mpb/artwork-core'
import type { BackofficeFacade } from '@mpb/backoffice-api'
import { BackofficeApi } from '@mpb/backoffice-http-api'
import { SampleIdentity } from '@mpb/demo-data'
import { SessionToken } from '@mpb/identity-core'
import { OrderAccessKey } from '@mpb/ordering-core'
import type { ApiServerOptions, AppRuntime } from '@mpb/server-core'
import { serve, type TestServer } from '@mpb/server-core/testing'
import {
  type BlobKey,
  ByteSize,
  Bytes,
  Dimension2D,
  EmailAddress,
  err,
  NonEmptyString,
  OrderId,
  ok,
  Quantity,
  Result,
  Sha256,
} from '@mpb/shared'
import { ArtworkUploadPayload, OrderAccess, type StorefrontFacade } from '@mpb/storefront-api'
import { StorefrontApi } from '@mpb/storefront-http-api'
import {
  type BlobLinks,
  BrowserPickedFile,
  FileSlicer,
  type TransferProgress,
  type UploadTransport,
} from '@mpb/ui-files'
import { type BinaryUpload, HttpClients } from '@mpb/ui-http-client'
import { describe, expect, it } from 'vitest'
import { createDevPostgresRuntime, createMemoryRuntime, DevPostgresConfig, MemoryConfig } from '../src/index.ts'
import { adminEmail, businessCards, buyNow, freshDatabase, must, staffPassword, tempDir } from './support.ts'

/** The storefront and the backoffice over HTTP: only the network clients the SPAs use, against the real composition
 * roots.
 */
type Clients = {
  sf: StorefrontFacade
  bo: BackofficeFacade
  sfUploads: UploadTransport
  boUploads: UploadTransport
  links: BlobLinks
  server: TestServer
}

/** Stands in for the browser's `XMLHttpRequest`: progress is only known once a request is out. */
const fetchUpload: BinaryUpload = {
  send: async ({ method, url, headers, body }, onProgress) => {
    const answer = await fetch(url, { method, headers, body: new Uint8Array(body) })
    onProgress(body.length)
    return ok({ status: answer.status, body: await answer.text() })
  },
}

async function connect(rt: AppRuntime, options: ApiServerOptions = {}): Promise<Clients> {
  const server = await serve(rt, options)
  const uploads = { binary: fetchUpload }
  return {
    sf: HttpClients.storefront(server.base),
    bo: HttpClients.backoffice(server.base),
    sfUploads: HttpClients.storefrontUploads(server.base, FileSlicer.inMemory, uploads),
    boUploads: HttpClients.backofficeUploads(server.base, FileSlicer.inMemory, uploads),
    links: HttpClients.blobLinks(server.base),
    server,
  }
}

/** Runs `f` against a served runtime, then stops both. */
async function withServer<A>(
  runtime: Promise<AppRuntime>,
  f: (c: Clients) => Promise<A>,
  options?: ApiServerOptions,
): Promise<A> {
  const rt = await runtime
  const clients = await connect(rt, options)
  try {
    return await f(clients)
  } finally {
    await clients.server.close()
    await rt.close()
  }
}
const memory = () => createMemoryRuntime(Result.orThrow(MemoryConfig.fromEnv({ COMPANY_REGISTRY: 'sample' })))

const ascii = (text: string) => new TextEncoder().encode(text)
const partSize = ArtworkStoragePolicy.default.uploadPartSize
/** A PDF of three upload parts (two full ones and the rest). */
const bigPdf = ascii(`%PDF-1.7\n${'x'.repeat(2 * partSize + 1000)}\n%%EOF`)
const tinyPdf = ascii('%PDF-1.7\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF')
const svg = ascii('<svg xmlns="http://www.w3.org/2000/svg"/>')
const html = ascii('<html><script>alert(1)</script>')
const cardSize = Dimension2D.unsafeMm(90, 50)
const janEmail = EmailAddress.unsafe('jan@printshoppro.cz')
const sessionNotFound = err({ _tag: 'IdentityFailure', error: { _tag: 'SessionNotFound' } })
const linkNotFound = err({ _tag: 'OrderFailure', error: { _tag: 'OrderLinkNotFound' } })

const upload = (
  transport: UploadTransport,
  token: SessionToken,
  name: string,
  bytes: Uint8Array<ArrayBuffer>,
  onProgress: (p: TransferProgress) => void = () => {},
) => transport.upload(token, 'Original', BrowserPickedFile.inMemory(name, bytes), onProgress)

const get = async (url: string) => {
  const res = await fetch(url)
  return { status: res.status, headers: res.headers, body: new Uint8Array(await res.arrayBuffer()) }
}
const sha = (bytes: Uint8Array) => Sha256.digest(bytes)

const originalOf = (artwork: { revisions: readonly { file: { original: StoredFile } }[] }): StoredFile =>
  artwork.revisions.at(-1)!.file.original

/** The whole way of an order from the storefront to the backoffice. */
async function storefrontToIntake({ sf, bo, sfUploads, boUploads, links, server }: Clients, tag: string) {
  const link = (file: StoredFile): string => links.url(file.key)!

  // Storefront: catalog, quote, then a three-part file → draft → download
  const cmd = businessCards(await sf.getCatalog(), `cfg-${tag}`)
  const { key } = cmd.components[0]!
  const quote = await must(sf.configureAndQuote(cmd, 'CZK'))
  expect(quote.pricing.effectiveQuote.netTotal.gt(0)).toBe(true)
  const { token: guest } = (await sf.startSession()).session
  const progress: TransferProgress[] = []
  const uploadId = await must(upload(sfUploads, guest, 'card front.pdf', bigPdf, p => progress.push(p)))
  expect([...new Set(progress.map(p => p.sent))].filter(sent => sent > 0)).toEqual([
    partSize,
    2 * partSize,
    bigPdf.length,
  ])
  expect(progress.every(p => p.total === bigPdf.length)).toBe(true)
  const payload = ArtworkUploadPayload.make({
    file: { original: uploadId },
    pageCount: 2,
    trimSizeOverride: cardSize,
  })
  const draft = await must(sf.uploadDraftArtwork(guest, key, cardSize, 2, payload))
  const { file } = draft.revisions.at(-1)!
  const { original } = file
  expect(file.fileName).toBe('card front.pdf')
  expect(file.preview).toBeUndefined()
  expect(original).toMatchObject({ sha256: sha(bigPdf), size: bigPdf.length, format: 'pdf' })
  expect(link(original)).toBe(server.base + BlobPaths.download(original.key))
  expect(link(original).startsWith(`${server.base}/api/v1/blobs/artwork/${draft.id}/r1-`)).toBe(true)
  const blob = await get(link(original))
  expect([blob.status, sha(blob.body), blob.headers.get('content-type')]).toEqual([200, sha(bigPdf), 'application/pdf'])
  expect(blob.headers.get('content-disposition')).toMatch(/^inline/)

  // Abuse guards: content sniffing, ownership by session, safe serving
  const forged = SessionToken.unsafe(`forged-${tag}`)
  expect(await sf.uploadDraftArtwork(forged, key, cardSize, 2, payload)).toEqual(sessionNotFound)
  expect(await upload(sfUploads, guest, 'page.pdf', html)).toEqual(
    err({ _tag: 'UnsupportedFormat', allowed: expect.arrayContaining(['pdf']) }),
  )

  // The facade's own staged-upload calls (begin → binary part → claim)
  const size = ByteSize.bytes(svg.length)
  const ticket = await must(sf.beginUpload(guest, 'Original', NonEmptyString.unsafe('proof.svg'), size))
  expect(ticket.target).toEqual({ _tag: 'ThroughApi', partSize })
  expect(await sf.receiveUpload(guest, ticket.id, PartNumber.First, Bytes.streamOf(svg))).toMatchObject(
    ok({ _tag: 'Complete', upload: { id: ticket.id, fileName: 'proof.svg', content: { format: 'svg' } } }),
  )
  const proofPayload = ArtworkUploadPayload.make({ file: { original: ticket.id } })
  const proof = await must(sf.uploadDraftArtwork(guest, key, cardSize, 2, proofPayload))
  const { headers } = await get(link(originalOf(proof)))
  expect(headers.get('content-type')).toContain('image/svg+xml')
  expect(headers.get('content-disposition')).toMatch(/^attachment/)
  expect(headers.get('content-security-policy')).toContain('sandbox')
  expect(headers.get('x-content-type-options')).toBe('nosniff')
  const { token: stranger } = (await sf.startSession()).session
  expect(await sf.deleteDraftArtwork(stranger, proof.id)).toEqual(
    err({ _tag: 'DraftArtworkNotOwned', artworkId: proof.id }),
  )
  expect(await sf.deleteDraftArtwork(guest, proof.id)).toEqual(ok())

  // Sign-in upgrades the guest session: its drafts now belong to the customer
  expect((await sf.loginWithPassword(guest, janEmail, NonEmptyString.unsafe('wrong'))).ok).toBe(false)
  const signedIn = await must(sf.loginWithPassword(guest, janEmail, SampleIdentity.demoCustomerPassword))
  const { token: customer } = signedIn.session.session
  expect((await must(sf.currentSession(customer))).customer?.contact.email).toBe(janEmail)
  expect(await sf.currentSession(guest)).toEqual(sessionNotFound)

  // Cart: a line re-opened for editing or as an alternative keeps its configuration and artworks
  const carried = await must(
    sf.addConfiguredProductToCart(customer, cmd, 'CZK', undefined, undefined, { [key]: draft.id }),
  )
  const line = carried.lines.at(-1)!
  expect(Object.values(line.artworkIds)).toContain(draft.id)
  const reopened = await must(sf.getCartLineConfiguration(customer, line.lineId))
  const artworkIds = Object.fromEntries(Object.entries(reopened.artworks).map(([k, a]) => [k, a.id]))
  expect(Object.values(artworkIds)).toEqual([draft.id])
  const copied = await must(
    sf.addConfiguredProductToCart(customer, reopened.cmd, 'CZK', undefined, undefined, artworkIds),
  )
  expect(copied.lines.at(-1)!.product).toEqual(line.product)
  expect(Object.values(copied.lines.at(-1)!.artworkIds)).not.toContain(draft.id)
  const quantity = Quantity.unsafe(reopened.cmd.specs.quantity * 2)
  const doubled = { ...reopened.cmd, specs: { ...reopened.cmd.specs, quantity } }
  const edited = await must(
    sf.updateCartLineConfiguration(customer, line.lineId, doubled, 'CZK', reopened.speed, artworkIds, 'edited'),
  )
  expect(edited.lines.find(l => l.lineId === line.lineId)).toMatchObject({
    runQuantity: quantity,
    productionNote: 'edited',
  })

  // Checkout as another guest
  const { token: buyer } = (await sf.startSession()).session
  const placed = await must(
    sf.submitCheckout(buyer, {
      ...buyNow(cmd, `Tereza ${tag}`, 'tereza@example.cz'),
      customerNote: 'Call when ready',
    }),
  )
  const orderId = placed.order.id

  // Backoffice: roles, intake, lifecycle, audit trail
  expect(await bo.getDashboardSummary(customer)).toMatchObject(err({ _tag: 'NotAnEmployeeSession' }))
  const prepress = await must(bo.loginStaff(SampleIdentity.prepressEmployeePrincipal.email, staffPassword))
  expect(await bo.acceptOrder(prepress.session.token, orderId)).toMatchObject(err({ _tag: 'Forbidden' }))
  const { token: admin } = (await must(bo.loginStaff(adminEmail, staffPassword))).session
  expect(await upload(boUploads, customer, 'x.pdf', tinyPdf)).toEqual(err({ _tag: 'SignInRequired' }))
  expect(await must(upload(boUploads, admin, 'prepress.pdf', tinyPdf))).not.toBe('')
  expect((await must(bo.listOrders(admin, { query: `Tereza ${tag}` }))).map(o => o.id)).toContain(orderId)
  const accepted = await must(bo.acceptOrder(admin, orderId, NonEmptyString.unsafe('Artwork OK')))
  expect(accepted.status._tag).toBe('Accepted')
  const inProduction = await must(bo.advanceOrderStage(admin, orderId, { _tag: 'InProduction' }))
  expect(inProduction.status._tag).toBe('InProduction')
  const noted = await must(bo.addOrderInternalNote(admin, orderId, NonEmptyString.unsafe(`note-${tag}`)))
  expect(noted.internalNotes.map(n => n.text)).toContain(`note-${tag}`)
  expect(await bo.getOrder(admin, OrderId.unsafe('ord-does-not-exist'))).toMatchObject(
    err({ _tag: 'OrderFailure', error: { _tag: 'OrderNotFound' } }),
  )
  return { orderId, artworkKey: original.key as BlobKey, history: noted.statusHistory }
}

/** What a browser on another origin asks before a request with these headers. */
const preflight = ({ server }: Clients, path: string, method: string, headers: string) =>
  server.call(path, {
    method: 'OPTIONS',
    headers: {
      Origin: 'http://localhost:3000',
      'Access-Control-Request-Method': method,
      'Access-Control-Request-Headers': headers,
    },
  })

describe('the platform over HTTP', () => {
  it('in memory: a storefront checkout lands in the backoffice intake', () =>
    withServer(memory(), async c => {
      await storefrontToIntake(c, 'mem')
      const openapi = await c.server.call('/openapi.json')
      expect([openapi.status, openapi.text]).toEqual([200, expect.stringContaining('/api/v1/admin/orders/search')])
      expect((await c.server.call('/docs')).status).toBe(200)
      for (const path of ['/api/v1/storefront/builder/quote', '/api/v1/admin/orders/search']) {
        const answer = await preflight(c, path, 'POST', 'content-type,authorization')
        expect(Math.trunc(answer.status / 100)).toBe(2)
        expect(answer.headers['access-control-allow-origin']).toBe('*')
        expect(String(answer.headers['access-control-allow-headers']).toLowerCase()).toContain('authorization')
      }
    }))

  it('opens a guest order by the secret of its link in the X-Order-Key header', () =>
    withServer(memory(), async c => {
      const { sf, server } = c
      const path = `${StorefrontApi.base}/order-link`
      const { token: guest } = (await sf.startSession()).session
      const cmd = businessCards(await sf.getCatalog(), 'cfg-link')
      const { order } = await must(sf.submitCheckout(guest, buyNow(cmd, 'Eva Link', 'eva@example.com')))
      const key = order.accessKey!
      // Opened later from the e-mail, in another browser: a new guest session.
      const { token: other } = (await sf.startSession()).session
      expect((await must(sf.getOrder(other, OrderAccess.Link(key)))).id).toBe(order.id)
      expect((await must(sf.getOrderPaymentInstructions(other, OrderAccess.Link(key))))._tag).toBe('BankTransferQR')
      expect(await must(sf.listOrderArtworks(other, OrderAccess.Link(key)))).toEqual([])
      const wrong = OrderAccess.Link(OrderAccessKey.unsafe('not-the-right-order-key'))
      expect(await sf.getOrder(other, wrong)).toEqual(linkNotFound)
      const status = async (headers: Record<string, string>) =>
        (await server.call(path, { token: other, headers })).status
      expect(await status({})).toBe(404)
      expect(await status({ [StorefrontApi.OrderKeyHeader]: 'short' })).toBe(404)
      expect(await status({ [StorefrontApi.OrderKeyHeader]: key })).toBe(200)
      const asked = await preflight(c, path, 'GET', 'authorization,x-order-key')
      expect(Math.trunc(asked.status / 100)).toBe(2)
      expect(String(asked.headers['access-control-allow-headers']).toLowerCase()).toContain('x-order-key')

      // Linking needs a customer session; then the order is among theirs and the link stops working.
      expect(await sf.linkGuestOrderToAccount(other, key)).toEqual(err({ _tag: 'NotACustomerSession' }))
      const { session } = await must(sf.loginWithPassword(other, janEmail, SampleIdentity.demoCustomerPassword))
      const { token } = session.session
      const linked = await must(sf.linkGuestOrderToAccount(token, key))
      expect([linked.id, linked.accessKey, linked.customer.customerId]).toEqual([
        order.id,
        undefined,
        session.customer!.id,
      ])
      expect((await must(sf.listMyOrders(token))).map(o => o.id)).toContain(order.id)
      expect(await sf.getOrder(token, OrderAccess.Link(key))).toEqual(linkNotFound)
    }))

  it('looks companies up with typed errors', () =>
    withServer(memory(), async ({ sf, bo, server }) => {
      const { token: guest } = (await sf.startSession()).session
      const found = await must(sf.lookupCompany(guest, 'CZ28991125'))
      expect(found.legalName).toBe('Atelier Nova s.r.o.')
      expect(await sf.lookupCompany(guest, '87654334')).toEqual(
        err({ _tag: 'CompanyLookupFailure', error: { _tag: 'NotFound', registrationNumber: '87654334' } }),
      )
      const status = async (query: string) =>
        (await server.call(`${StorefrontApi.base}/company-registry/${query}`, { token: guest })).status
      expect(await status('28991126')).toBe(400)
      expect(await status('87654334')).toBe(404)
      const { token: admin } = (await must(bo.loginStaff(adminEmail, staffPassword))).session
      expect(await must(bo.lookupCompany(admin, '28991125'))).toEqual(found)
      expect(await bo.lookupCompany(guest, '28991125')).toMatchObject(err({ _tag: 'NotAnEmployeeSession' }))
    }))

  it('answers 400, not 500, to a malformed path segment of a download', () =>
    withServer(memory(), async ({ server }) => {
      const role = await server.call(`${BackofficeApi.base}/production-outputs/out-1/files/NoSuchRole`)
      expect([role.status, role.text]).toEqual([400, expect.stringContaining('NoSuchRole')])
      expect((await server.call(`${StorefrontApi.base}/designs/assets/%20`)).status).toBe(400)
    }))

  it('answers 429 once the upload budget is spent, on upload routes only', () => {
    const uploads = new RateLimiter({
      ...RateLimits.uploads,
      perClientMaxRequests: 1,
      globalMaxRequests: 2,
      trustProxyHeaders: true,
    })
    const run = async ({ sf, server }: Clients) => {
      const { token } = (await sf.startSession()).session
      const begin = async (ip: string) =>
        (
          await server.call(`${StorefrontApi.base}/uploads`, {
            token,
            headers: { 'X-Real-IP': ip },
            body: { purpose: 'Original', fileName: 'a.pdf', sizeBytes: tinyPdf.length },
          })
        ).status
      // The client's budget (1) is spent by the second, everybody's (2) by the third accepted one.
      expect([await begin('10.0.0.1'), await begin('10.0.0.1'), await begin('10.0.0.2')]).toEqual([201, 429, 201])
      expect(await begin('10.0.0.3')).toBe(429)
      expect((await server.call(`${StorefrontApi.base}/builder/quote`, { body: {} })).status).not.toBe(429)
    }
    return withServer(memory(), run, { throttles: { uploads } })
  })

  it('answers 429 once the budget of new guest sessions is spent', () => {
    const guestSessions = new RateLimiter({
      ...RateLimits.guestSessions,
      perClientMaxRequests: 2,
      globalMaxRequests: 100,
      trustProxyHeaders: true,
    })
    const run = async ({ server }: Clients) => {
      const start = async (ip: string) =>
        (await server.call(`${StorefrontApi.base}/session`, { method: 'POST', headers: { 'X-Real-IP': ip } })).status
      expect([await start('10.0.0.1'), await start('10.0.0.1'), await start('10.0.0.1')]).toEqual([200, 200, 429])
      expect(await start('10.0.0.2')).toBe(200)
    }
    return withServer(memory(), run, { throttles: { guestSessions } })
  })

  it('on PostgreSQL: the same flow, and its state survives a full server restart', async () => {
    const env = { DATABASE_URL: await freshDatabase(), BLOB_DIR: await tempDir(), COMPANY_REGISTRY: 'sample' }
    const start = () => createDevPostgresRuntime(Result.orThrow(DevPostgresConfig.fromEnv(env)))
    const placed = await withServer(start(), c => storefrontToIntake(c, 'pg'))
    await withServer(start(), async ({ bo, links, server }) => {
      const { token } = (await must(bo.loginStaff(adminEmail, staffPassword))).session
      const order = await must(bo.getOrder(token, placed.orderId))
      expect(order.status._tag).toBe('InProduction')
      expect(order.statusHistory).toEqual(placed.history)
      expect(placed.history.map(e => e.to._tag).slice(-2)).toEqual(['Accepted', 'InProduction'])
      expect(order.internalNotes.map(n => n.text)).toContain('note-pg')
      // 4 seeded demo orders and the new one: the seeder did not run twice.
      expect(await must(bo.listOrders(token))).toHaveLength(5)
      const blob = await get(links.url(placed.artworkKey)!)
      expect([blob.status, sha(blob.body)]).toEqual([200, sha(bigPdf)])
      expect((await server.call('/readyz')).status).toBe(200)
    })
  }, 300_000)
})
