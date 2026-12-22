import { UploadInstruction } from '@mpb/api-kernel'
import { ArtworkStoragePolicy, type UploadPurpose } from '@mpb/artwork-core'
import type { NotificationSender } from '@mpb/notifications-core'
import { ok } from '@mpb/shared'
import { createShowcaseRuntime, type ShowcaseRuntime } from '@mpb/showcase'
import type { ShopperSession } from '@mpb/storefront-api'
import { StorefrontApi } from '@mpb/storefront-http-api'
import { expect, onTestFinished } from 'vitest'
import type { ApiServerOptions } from '../src/index.ts'
import { type HttpAnswer, serve, type TestServer } from '../src/testing.ts'

export const storefront = (path: string) => `${StorefrontApi.base}${path}`
const silent: NotificationSender = { send: async () => ok() }

/** A fresh in-memory runtime (demo artworks included) behind a real server, closed with the test. */
export async function serveShowcase(options: ApiServerOptions = {}): Promise<TestServer & { rt: ShowcaseRuntime }> {
  const storagePolicy = options.artworkPolicy ?? ArtworkStoragePolicy.default
  const rt = await createShowcaseRuntime({ notificationSender: silent, storagePolicy })
  const server = await serve(rt, options)
  onTestFinished(() => server.close())
  return { ...server, rt }
}

export const guestSession = async ({ call }: TestServer): Promise<string> =>
  (await call(storefront('/session'), { method: 'POST' })).json<{ session: ShopperSession }>().session.token

export const begin = (
  { call }: TestServer,
  token: string,
  bytes: Uint8Array,
  { fileName = 'a.pdf', purpose = 'Original' }: { fileName?: string; purpose?: UploadPurpose } = {},
): Promise<HttpAnswer> => call(storefront('/uploads'), { token, body: { purpose, fileName, sizeBytes: bytes.length } })

export type Parts = Extract<UploadInstruction, { kind: 'parts' }>
export const partsOf = (begun: HttpAnswer): Parts => {
  expect(begun.status, begun.text).toBe(201)
  const instruction = UploadInstruction.parse(begun.json())
  if (instruction.kind !== 'parts') throw new Error(`Expected a parts instruction, got ${begun.text}`)
  return instruction
}

/** Sends part `n` of `bytes`, by default with its length like browsers do. */
export const putPart = (
  { call }: TestServer,
  token: string | undefined,
  { url, partSize, headers }: Parts,
  bytes: Uint8Array,
  n: number,
  chunked = false,
): Promise<HttpAnswer> =>
  call(`${url}${n}`, {
    method: 'PUT',
    token,
    headers,
    chunked,
    body: bytes.subarray(n * partSize, (n + 1) * partSize),
  })

/** Uploads a file of a single part. */
export async function upload(
  server: TestServer,
  token: string,
  bytes: Uint8Array,
  options: { fileName?: string; purpose?: UploadPurpose },
): Promise<string> {
  const parts = partsOf(await begin(server, token, bytes, options))
  const done = await putPart(server, token, parts, bytes, 0)
  expect(done.status, done.text).toBe(200)
  return parts.uploadId
}
