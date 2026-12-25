import { type IncomingHttpHeaders, request } from 'node:http'
import { type ApiServerOptions, startApiServer } from './api-server.ts'
import type { AppRuntime } from './app-runtime.ts'

export type HttpAnswer = {
  readonly status: number
  readonly headers: IncomingHttpHeaders
  readonly body: Buffer
  readonly text: string
  json<A = unknown>(): A
}
export type HttpCall = {
  readonly method?: string
  readonly token?: string | undefined
  readonly headers?: Readonly<Record<string, string>>
  /** Bytes or text as they are, anything else as JSON. */
  readonly body?: unknown
  /** Sends the body without announcing its length. */
  readonly chunked?: boolean
  /** Sends the body only once the server asks for it. */
  readonly expectContinue?: boolean
}

/** A plain HTTP client which, unlike `fetch`, sends exactly the headers it is given. */
export function http(url: string, call: HttpCall = {}): Promise<HttpAnswer> {
  const raw = typeof call.body === 'string' || call.body instanceof Uint8Array
  const body =
    call.body === undefined ? undefined : Buffer.from(raw ? (call.body as string) : JSON.stringify(call.body))
  const headers: Record<string, string | number> = {
    ...(call.body !== undefined && !raw && { 'Content-Type': 'application/json' }),
    ...(body && !call.chunked && { 'Content-Length': body.length }),
    ...(call.expectContinue && { Expect: '100-continue' }),
    ...(call.token !== undefined && { Authorization: `Bearer ${call.token}` }),
    ...call.headers,
  }
  return new Promise((resolve, reject) => {
    const req = request(url, { method: call.method ?? (body ? 'POST' : 'GET'), headers }, res => {
      const chunks: Buffer[] = []
      res.on('data', chunk => chunks.push(chunk))
      res.on('error', reject)
      res.on('end', () => {
        const answer = Buffer.concat(chunks)
        const text = answer.toString()
        resolve({ status: res.statusCode!, headers: res.headers, body: answer, text, json: () => JSON.parse(text) })
      })
    })
    req.on('error', reject)
    if (!body) req.end()
    else if (call.expectContinue) req.on('continue', () => req.end(body)).flushHeaders()
    else if (call.chunked) {
      req.write(body.subarray(0, 1024))
      req.end(body.subarray(1024))
    } else req.end(body)
  })
}

export type TestServer = {
  readonly base: string
  readonly call: (path: string, call?: HttpCall) => Promise<HttpAnswer>
  close(): Promise<void>
}

/** Serves `rt` on a free local port, without its background work and unlimited unless `options` say otherwise. */
export async function serve(
  rt: Pick<AppRuntime, 'storefront' | 'backoffice' | 'blobs'> & Partial<AppRuntime>,
  options: ApiServerOptions = {},
): Promise<TestServer> {
  const server = await startApiServer(
    { storageLabel: 'memory', readiness: async () => {}, ...rt },
    { host: '127.0.0.1', port: 0, corsOrigin: options.corsOrigin ?? '*' },
    options,
  )
  const base = `http://127.0.0.1:${server.port}`
  return { base, call: (path, call) => http(base + path, call), close: server.close }
}
