import { type AsyncResult, type ByteStream, err, ok } from '@mpb/shared'
import type { z } from 'zod'
import type { ApiContract, Download, Endpoint, EndpointInput, EndpointOutput, TokenInput } from './contract.ts'
import { segment } from './conventions.ts'

/** The server was unreachable or answered outside the contract (a defect, unlike the API's typed errors). */
export class ApiTransportError extends Error {
  readonly status: number | undefined
  constructor(message: string, status?: number, options?: ErrorOptions) {
    super(message, options)
    this.status = status
  }
}

export type ClientOptions = {
  /** Origin (and optional prefix) of the API server; empty = the page's own origin. */
  readonly baseUrl: string
  readonly fetch?: typeof fetch
}

export type ApiClient<Api> =
  Api extends ApiContract<infer Token, infer E, infer Eps>
    ? {
        [K in keyof Eps]: (
          input: EndpointInput<Eps[K]> & TokenInput<Eps[K], Token>,
        ) => AsyncResult<EndpointOutput<Eps[K]>, E>
      }
    : never

type AnyInput = {
  token?: string
  params?: Record<string, unknown>
  query?: Record<string, unknown>
  headers?: Record<string, unknown>
  body?: unknown
}

/** The URL of `ep` for `input`. */
export function endpointUrl(api: { base: string }, ep: Endpoint, input: AnyInput): string {
  const path = ep.path.replace(/\{(\w+)\}/g, (_, name: string) => segment(String(input.params?.[name])))
  const query = new URLSearchParams()
  for (const [k, v] of Object.entries(input.query ?? {})) {
    if (v === undefined) continue
    for (const x of Array.isArray(v) ? v : [v]) query.append(k, String(x))
  }
  const qs = query.toString()
  return api.base + path + (qs ? `?${qs}` : '')
}

async function* readable(stream: ReadableStream<Uint8Array> | null): ByteStream & AsyncGenerator<Uint8Array> {
  if (!stream) return
  const reader = stream.getReader()
  try {
    for (;;) {
      const { done, value } = await reader.read()
      if (done) return
      yield value
    }
  } finally {
    reader.releaseLock()
  }
}

/** A typed client over `fetch` (browsers and Node). */
export function createApiClient<Token, E, Eps extends Record<string, Endpoint>>(
  api: ApiContract<Token, E, Eps>,
  options: ClientOptions,
): ApiClient<ApiContract<Token, E, Eps>> {
  const call = async (ep: Endpoint, input: AnyInput = {}): AsyncResult<unknown, E> => {
    const url = options.baseUrl.replace(/\/$/, '') + endpointUrl(api, ep, input)
    const headers: Record<string, string> = {}
    for (const [k, v] of Object.entries(input.headers ?? {})) if (v !== undefined) headers[k] = String(v)
    if (ep.auth !== 'none' && input.token !== undefined) headers.Authorization = `Bearer ${input.token}`
    let body: BodyInit | undefined
    if (ep.body === 'octets') {
      headers['Content-Type'] = 'application/octet-stream'
      const chunks: BlobPart[] = []
      for await (const c of input.body as ByteStream) chunks.push(c as Uint8Array<ArrayBuffer>)
      body = new Blob(chunks)
    } else if (ep.body) {
      headers['Content-Type'] = 'application/json'
      body = JSON.stringify(input.body)
    }
    let res: Response
    try {
      res = await (options.fetch ?? globalThis.fetch)(url, {
        method: ep.method,
        headers,
        ...(body !== undefined && { body }),
      })
    } catch (cause) {
      throw new ApiTransportError(`${ep.method} ${url} failed: ${cause}`, undefined, { cause })
    }
    if (!res.ok) return failure(ep, url, res)
    if (!ep.response) return ok()
    if (ep.response === 'download') {
      const size = res.headers.get('content-length')
      const download: Download = {
        contentType: res.headers.get('content-type') ?? 'application/octet-stream',
        size: size === null ? undefined : Number(size),
        headers: Object.fromEntries(res.headers.entries()),
        body: readable(res.body),
      }
      return ok(download)
    }
    return ok(decode(ep.response, await res.text(), `${ep.method} ${url}`, res.status))
  }

  const failure = async (ep: Endpoint, url: string, res: Response): AsyncResult<never, E> => {
    const text = await res.text()
    try {
      const envelope = JSON.parse(text) as { error?: unknown }
      const parsed = api.error.safeParse(envelope.error)
      if (parsed.success) return err(parsed.data)
    } catch {
      // Not an error envelope: reported below.
    }
    throw new ApiTransportError(`${ep.method} ${url} answered ${res.status}: ${text.slice(0, 500)}`, res.status)
  }

  return Object.fromEntries(
    Object.entries(api.endpoints).map(([name, ep]) => [name, (input: AnyInput) => call(ep, input)]),
  ) as unknown as ApiClient<ApiContract<Token, E, Eps>>
}

function decode(schema: z.ZodType, text: string, what: string, status: number): unknown {
  let json: unknown
  try {
    json = JSON.parse(text)
  } catch (cause) {
    throw new ApiTransportError(`${what} answered invalid JSON`, status, { cause })
  }
  const r = schema.safeParse(json)
  if (!r.success) throw new ApiTransportError(`${what} answered an unexpected body: ${r.error.message}`, status)
  return r.data
}
