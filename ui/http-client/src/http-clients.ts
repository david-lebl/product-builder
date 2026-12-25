import { BlobPaths, createApiClient } from '@mpb/api-kernel'
import type { BackofficeFacade } from '@mpb/backoffice-api'
import { BackofficeApi } from '@mpb/backoffice-http-api'
import type { StorefrontFacade } from '@mpb/storefront-api'
import { StorefrontApi } from '@mpb/storefront-http-api'
import { type BlobLinks, type FileSlicer, UploadIssue, type UploadTransport } from '@mpb/ui-files'
import { type BinaryUpload, xhrBinaryUpload } from './binary-upload.ts'
import { createHttpBackofficeFacade } from './http-backoffice-facade.ts'
import { createHttpStorefrontFacade } from './http-storefront-facade.ts'
import { createHttpUploadTransport } from './http-upload-transport.ts'

export type HttpClientOptions = {
  /** Default: `globalThis.fetch`; see [[trackedFetch]] for a page's network activity bar. */
  readonly fetch?: typeof fetch
}
export type HttpUploadsOptions = HttpClientOptions & {
  /** Default: `XMLHttpRequest`, for byte-level progress. */
  readonly binary?: BinaryUpload
}

/** Boot-time factories of the network-backed BFF facades:
 *
 * ```ts
 * const activity = new NetworkActivity()
 * const facade = HttpClients.storefront(ApiBase.fromPage(), { fetch: trackedFetch(w => activity.track(w)) })
 * const uploads = HttpClients.storefrontUploads(ApiBase.fromPage(), slicer)
 * ```
 */
export const HttpClients = {
  /** Storefront over HTTP (one-time codes are delivered out-of-band, so there is no demo code lookup). */
  storefront: (baseUrl: string, options: HttpClientOptions = {}): StorefrontFacade =>
    createHttpStorefrontFacade({ ...options, baseUrl }),

  backoffice: (baseUrl: string, options: HttpClientOptions = {}): BackofficeFacade =>
    createHttpBackofficeFacade({ ...options, baseUrl }),

  /** Shopper uploads to the storefront BFF. Never counted as network activity (uploads report their own progress). */
  storefrontUploads: (baseUrl: string, slicer: FileSlicer, options: HttpUploadsOptions = {}): UploadTransport => {
    const api = createApiClient(StorefrontApi, { ...options, baseUrl })
    return createHttpUploadTransport({
      baseUrl,
      begin: (token, body) => api.beginUpload({ token, body }),
      error: StorefrontApi.error,
      issueOf: UploadIssue.fromStorefront,
      binary: options.binary ?? xhrBinaryUpload,
      slicer,
    })
  },

  /** Staff uploads to the backoffice BFF. */
  backofficeUploads: (baseUrl: string, slicer: FileSlicer, options: HttpUploadsOptions = {}): UploadTransport => {
    const api = createApiClient(BackofficeApi, { ...options, baseUrl })
    return createHttpUploadTransport({
      baseUrl,
      begin: (token, body) => api.beginUpload({ token, body }),
      error: BackofficeApi.error,
      issueOf: UploadIssue.fromBackoffice,
      binary: options.binary ?? xhrBinaryUpload,
      slicer,
    })
  },

  /** Download links served by the API, on the API origin. */
  blobLinks: (baseUrl: string): BlobLinks => {
    const root = baseUrl.replace(/\/$/, '')
    return { url: key => root + BlobPaths.download(key) }
  },
}
