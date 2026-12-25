import { installParsers } from '@mpb/api-kernel/server'
import { ArtworkStoragePolicy } from '@mpb/artwork-core'
import { registerBackofficeRoutes } from '@mpb/backoffice-http'
import { type HttpExchange, httpExchanges, normalize } from '@mpb/golden'
import type { OtpChallengeId } from '@mpb/identity-core'
import { ByteSize } from '@mpb/shared'
import { registerStorefrontRoutes } from '@mpb/storefront-http'
import Fastify from 'fastify'
import { afterAll, beforeAll, describe, expect, it, vi } from 'vitest'
import { createRuntime, defined } from './support.ts'

/** Replays what the Scala stack answered during one long session against a fresh showcase runtime: every value has to
 * come out the same — prices, ids, timestamps, error texts. Both BFFs were recorded on ONE runtime whose clock advanced
 * a second per request, which gives the order the two recordings interleave in. The protocol checks at the end of the
 * recordings (malformed requests, CORS, rate limits) belong to the routes and are left to their own tests.
 */
type Bff = 'storefront' | 'backoffice'
const timeline: [Bff, first: number, last: number][] = [
  ['storefront', 0, 110],
  ['backoffice', 0, 0],
  ['storefront', 111, 124],
  ['backoffice', 1, 1],
  ['storefront', 125, 130],
  ['backoffice', 2, 2],
  ['storefront', 131, 166],
  ['backoffice', 3, 7],
  ['storefront', 167, 167],
  ['backoffice', 8, 22],
  ['storefront', 168, 170],
  ['backoffice', 23, 39],
  ['storefront', 171, 171],
  ['backoffice', 40, 160],
  ['storefront', 172, 175],
]
const recorded = { storefront: httpExchanges('storefront'), backoffice: httpExchanges('backoffice') }
const session = timeline.flatMap(([bff, first, last]) => recorded[bff].slice(first, last + 1).map(x => ({ bff, x })))

/** The recordings hide the session tokens. A request carries the BFF's latest one unless its number is listed here. */
const tokens: Record<Bff, [first: number, last: number, token: string][]> = {
  storefront: [
    [17, 17, 'unknown'],
    [22, 22, 'sess-token-1014'],
    [35, 35, 'sess-token-1020'],
    [59, 85, 'sess-token-1022'],
    [86, 86, 'sess-token-1020'],
    [89, 98, 'sess-token-1028'],
    [102, 106, 'sess-token-1028'],
    [108, 111, 'sess-token-1028'],
    [176, 176, 'sess-token-1057'],
  ],
  backoffice: [
    [12, 12, 'sess-token-1041'],
    [15, 15, 'sess-token-1040'],
    [24, 68, 'sess-token-1031'],
    [74, 74, 'sess-token-1031'],
    [142, 142, 'sess-token-1051'],
    [143, 144, 'sess-token-1050'],
    [146, 151, 'sess-token-1050'],
    [152, 160, 'sess-token-1051'],
  ],
}
const tokenOf = (bff: Bff, { name }: HttpExchange): string | undefined => {
  const n = Number.parseInt(name, 10)
  return tokens[bff].find(([first, last]) => first <= n && n <= last)?.[2]
}

const start = Date.parse('2025-06-15T12:00:00Z')
/** Ids drawn at random: upload ids, order link keys, staff artworks. */
const RANDOM = 'upl_[0-9a-f]{32}|\\b[0-9a-f]{64}\\b|art-staff-\\d+-\\d+'
const isRandom = (s: string) => new RegExp(`^(${RANDOM})$`).test(s)

/** The answer as compared: sets in one order, and without the bytes of generated print PDFs — the stub renderer here
 * draws every page of the design with its page boxes, the Scala one a single summary page.
 */
const comparable = (body: unknown): unknown =>
  JSON.parse(JSON.stringify(normalize(body)), (key, value) => {
    if (key === 'allowed' && Array.isArray(value)) return value.toSorted()
    if (value?.blobKey?.startsWith('production/')) return { ...value, size: undefined, sha256: undefined }
    return value
  })

describe('the recorded session replayed on the showcase', () => {
  const app = Fastify({ routerOptions: { maxParamLength: 500 } })
  installParsers(app)
  let renderQueued: () => Promise<unknown>
  let otpCodeOf: (id: OtpChallengeId) => Promise<string | undefined>
  beforeAll(async () => {
    vi.useFakeTimers({ toFake: ['Date'], now: start })
    const rt = await createRuntime({
      storagePolicy: { ...ArtworkStoragePolicy.default, uploadPartSize: ByteSize.bytes(4096) },
    })
    renderQueued = () => rt.production.processQueued()
    otpCodeOf = rt.otpInbox.codeFor
    registerStorefrontRoutes(app, rt.storefront)
    registerBackofficeRoutes(app, rt.backoffice)
  })
  afterAll(async () => {
    vi.useRealTimers()
    await app.close()
  })

  /** Recorded random ids → this run's. */
  const ids = new Map<string, string>()
  const translate = (s: string) => s.replaceAll(new RegExp(RANDOM, 'g'), id => ids.get(id) ?? id)
  /** Learns the random ids of an answer from where they appear in the recording. */
  const learn = (expected: unknown, actual: unknown): void => {
    if (typeof expected === 'string' && typeof actual === 'string') {
      if (isRandom(expected) && isRandom(actual) && !ids.has(expected)) ids.set(expected, actual)
    } else if (expected && actual && typeof expected === 'object' && typeof actual === 'object')
      for (const [key, value] of Object.entries(expected)) learn(value, (actual as Record<string, unknown>)[key])
  }
  const latest: Record<Bff, string> = { storefront: '', backoffice: '' }

  /** The recorded bytes; long files were the same PDF, cut into parts of 4096 bytes. */
  const press = Buffer.from(`%PDF-1.7\n${'x'.repeat(9000)}\n%%EOF`)
  const bytesOf = ({ path, requestBodyBytes: b }: HttpExchange): Buffer | undefined => {
    if (!b) return undefined
    const offset = Number(path.split('/').at(-1)) * 4096
    return b.base64 ? Buffer.from(b.base64, 'base64') : press.subarray(offset, offset + b.length)
  }

  it.each(session.map(({ bff, x }, second) => [`${bff} ${x.name}`, bff, x, second] as const))(
    '%s',
    async (_title, bff, x, second) => {
      vi.setSystemTime(start + second * 1000)
      const body = x.requestBody as Record<string, unknown> | null
      if (typeof body?.challengeId === 'string' && body.code !== '000000')
        body.code = defined(await otpCodeOf(body.challengeId as OtpChallengeId))
      // The recorded server rendered queued print PDFs in the background.
      if (x.name.startsWith('007-') && bff === 'backoffice') await renderQueued()
      const token = tokenOf(bff, x) ?? latest[bff]
      const res = await app.inject({
        method: x.method as 'GET',
        url: translate(x.path),
        headers: Object.fromEntries(
          Object.entries(x.requestHeaders).map(([name, v]) => [name, translate(v.replace('<token>', token))]),
        ),
        payload: bytesOf(x) ?? (body === null ? undefined : translate(JSON.stringify(body))),
      })
      const isJson = res.headers['content-type']?.toString().includes('json')
      const actual: unknown = isJson && res.body ? res.json() : null
      const minted = /"token":"([^"]+)"/.exec(res.body)?.[1]
      if (minted) latest[bff] = minted

      learn(x.responseBody, actual)
      const expected: unknown = JSON.parse(translate(JSON.stringify(x.responseBody)))
      expect({ status: res.statusCode, body: comparable(actual) }).toEqual({
        status: x.status,
        body: comparable(expected),
      })
    },
  )
})
