import { createHash } from 'node:crypto'
import { RateLimiter } from '@mpb/api-kernel/server'
import { ArtworkStoragePolicy } from '@mpb/artwork-core'
import { type HttpExchange, httpExchanges, normalize } from '@mpb/golden'
import type { OtpChallengeId } from '@mpb/identity-core'
import type { NotificationSender } from '@mpb/notifications-core'
import { ByteSize, ok } from '@mpb/shared'
import { createShowcaseRuntime, type ShowcaseRuntime } from '@mpb/showcase'
import { afterAll, beforeAll, describe, expect, it, vi } from 'vitest'
import { type HttpAnswer, serve, type TestServer } from '../src/testing.ts'

/** Replays what the Scala stack answered during one long session against a fresh in-memory runtime, over real HTTP:
 * every value has to come out the same — statuses, headers, prices, ids, timestamps, error texts. The APIs were recorded
 * on ONE server whose clock advanced a second per request, which gives the order the recordings interleave in.
 */
type Recording = 'storefront' | 'backoffice' | 'system'
const recorded: Record<Recording, HttpExchange[]> = {
  storefront: httpExchanges('storefront'),
  backoffice: httpExchanges('backoffice'),
  system: httpExchanges('system'),
}
const timeline: [Recording, first: number, last: number][] = [
  ['storefront', 1, 111],
  ['backoffice', 1, 1],
  ['storefront', 112, 125],
  ['backoffice', 2, 2],
  ['storefront', 126, 131],
  ['backoffice', 3, 3],
  ['storefront', 132, 167],
  ['backoffice', 4, 8],
  ['storefront', 168, 168],
  ['backoffice', 9, 23],
  ['storefront', 169, 171],
  ['backoffice', 24, 40],
  ['storefront', 172, 172],
  ['backoffice', 41, 161],
  ['storefront', 173, 176],
  // The protocol checks: malformed requests, CORS, the body limit.
  ['storefront', 177, 199],
  ['backoffice', 162, 177],
  ['system', 1, 11],
]
const session = timeline.flatMap(([recording, first, last]) =>
  recorded[recording].slice(first - 1, last).map(x => ({ recording, x })),
)

/** The recordings hide the session tokens. A request carries its API's latest one unless its number is listed here. */
const tokens: Record<Recording, [first: number, last: number, token: string][]> = {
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
    [183, 183, 'unknown'],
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
    // A customer's.
    [164, 164, 'sess-token-1022'],
    [175, 175, 'sess-token-1022'],
  ],
  system: [],
}
const tokenOf = (recording: Recording, { name }: HttpExchange): string | undefined => {
  const n = Number.parseInt(name, 10)
  return tokens[recording].find(([first, last]) => first <= n && n <= last)?.[2]
}

const start = Date.parse('2025-06-15T12:00:00Z')
/** Ids drawn at random: upload ids, order link keys, staff artworks. */
const RANDOM = 'upl_[0-9a-f]{32}|\\b[0-9a-f]{64}\\b|art-staff-\\d+-\\d+'
const isRandom = (s: string) => new RegExp(`^(${RANDOM})$`).test(s)

const isPrintPdf = (value: { blobKey?: string } | null) => value?.blobKey?.startsWith('production/')
/** A body as compared: sets in one order; without the bytes of generated print PDFs — the stub renderer here draws every
 * page of the design with its page boxes, the Scala one a single summary page; and without the reason why a malformed
 * request could not be read, which each JSON library words its own way.
 */
const comparable = (body: unknown): unknown =>
  JSON.parse(JSON.stringify(normalize(body)), (key, value) => {
    if (key === 'allowed' && Array.isArray(value)) return value.toSorted()
    if (isPrintPdf(value)) return { ...value, size: undefined, sha256: undefined }
    if (typeof value?.name === 'string' && value.name.startsWith('Malformed')) return { name: value.name }
    return value
  })

/** The recorded bytes; long files were the same PDF, cut into parts of 4096 bytes. */
const press = Buffer.from(`%PDF-1.7\n${'x'.repeat(9000)}\n%%EOF`)
const payloadOf = ({ path, requestBody, requestBodyBytes: b }: HttpExchange): Buffer | string | undefined => {
  if (b?.base64) return Buffer.from(b.base64, 'base64')
  if (b && b.length > press.length) return Buffer.alloc(b.length)
  if (b) {
    const offset = Number(path.split('/').at(-1)) * 4096
    return press.subarray(offset, offset + b.length)
  }
  if (requestBody === null) return undefined
  return typeof requestBody === 'string' ? requestBody : JSON.stringify(requestBody)
}

/** What of an answer is compared; the Scala server also gave its empty `204` answers a type. */
const observed = (status: number, allHeaders: Record<string, unknown>, body: unknown) => {
  const { 'content-length': _, 'content-type': type, ...headers } = allHeaders
  return { status, headers, type: status === 204 ? undefined : String(type).split(';')[0], body: comparable(body) }
}
/** The answer with the headers that were recorded. */
const actual = (res: HttpAnswer, { responseHeaders }: HttpExchange) => {
  const headers = Object.fromEntries(Object.keys(responseHeaders).map(name => [name, res.headers[name]]))
  const type = String(headers['content-type'])
  const body = res.text && type.includes('json') ? res.json() : type.includes('html') ? res.text : null
  return observed(res.status, headers, body)
}
const expected = (x: HttpExchange) => observed(x.status, x.responseHeaders, x.responseBody)

const silent: NotificationSender = { send: async () => ok() }
const storagePolicy = { ...ArtworkStoragePolicy.default, uploadPartSize: ByteSize.bytes(4096) }

beforeAll(() => {
  vi.useFakeTimers({ toFake: ['Date'], now: start })
})
afterAll(() => {
  vi.useRealTimers()
})

describe('the recorded session', () => {
  let rt: ShowcaseRuntime
  let server: TestServer
  beforeAll(async () => {
    rt = await createShowcaseRuntime({ notificationSender: silent, storagePolicy })
    server = await serve(rt, { artworkPolicy: storagePolicy })
  })
  afterAll(() => server?.close())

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
  const latest: Record<Recording, string> = { storefront: '', backoffice: '', system: '' }

  it.each(session.map(({ recording, x }, second) => [`${recording} ${x.name}`, recording, x, second] as const))(
    '%s',
    async (_title, recording, x, second) => {
      vi.setSystemTime(start + second * 1000)
      const request = x.requestBody as Record<string, unknown> | null
      if (typeof request?.challengeId === 'string' && request.code !== '000000')
        request.code = await rt.otpInbox.codeFor(request.challengeId as OtpChallengeId)
      // The recorded server rendered queued print PDFs in the background.
      if (recording === 'backoffice' && x.name.startsWith('007-')) await rt.production.processQueued()

      const token = tokenOf(recording, x) ?? latest[recording]
      const payload = payloadOf(x)
      const res = await server.call(translate(x.path), {
        method: x.method,
        headers: Object.fromEntries(
          Object.entries(x.requestHeaders).map(([name, v]) => [name, translate(v.replace('<token>', token))]),
        ),
        body: typeof payload === 'string' ? translate(payload) : payload,
      })
      const minted = /"token":"([^"]+)"/.exec(res.text)?.[1]
      if (minted) latest[recording] = minted

      if (x.name.endsWith('openapi.json')) return expect(res.status).toBe(200)
      if (res.headers['content-type']?.includes('json') && res.text) learn(x.responseBody, res.json())
      expect(actual(res, x)).toEqual(expected(JSON.parse(translate(JSON.stringify(x)))))
      const bytes = x.responseBodyBytes
      if (bytes && !x.path.includes('production-outputs')) {
        expect(res.headers['content-length']).toBe(String(bytes.length))
        expect(createHash('sha256').update(res.body).digest('hex')).toBe(bytes.sha256)
      }
    },
  )
})

describe('the recorded rate limits', () => {
  const budget = () =>
    new RateLimiter({ perClientMaxRequests: 1, globalMaxRequests: 100, windowSeconds: 600, trustProxyHeaders: true })
  let server: TestServer
  let token = ''
  beforeAll(async () => {
    vi.setSystemTime('2025-06-15T12:06:27Z')
    const rt = await createShowcaseRuntime({ notificationSender: silent, storagePolicy })
    const throttles = { uploads: budget(), guestSessions: budget() }
    server = await serve(rt, { artworkPolicy: storagePolicy, throttles })
  })
  afterAll(() => server?.close())

  it.each(recorded.storefront.slice(199).map(x => [x.name, x] as const))('%s', async (_name, x) => {
    const res = await server.call(x.path, {
      method: x.method,
      headers: Object.fromEntries(
        Object.entries(x.requestHeaders).map(([name, v]) => [name, v.replace('<token>', token)]),
      ),
      body: payloadOf(x),
    })
    token ||= /"token":"([^"]+)"/.exec(res.text)?.[1] ?? ''
    const withoutIds = (value: unknown) => JSON.parse(JSON.stringify(value).replaceAll(new RegExp(RANDOM, 'g'), '<id>'))
    expect(withoutIds(actual(res, x))).toEqual(withoutIds(expected(x)))
  })
})
