import { type AsyncResult, err, ok } from '@mpb/shared'

export type BinaryRequest = {
  readonly method: string
  readonly url: string
  readonly headers: Readonly<Record<string, string>>
  readonly body: Uint8Array
}

/** A response of any status, its body read as text. */
export type BinaryAnswer = { readonly status: number; readonly body: string }

/** The exchange did not complete: no response was received (worth retrying). */
export type NetworkFailure = { readonly _tag: 'NetworkFailure'; readonly detail: string }

/** Sends one request with a binary body and reports how many of its bytes went out. Never counted as network activity:
 * uploads show their own progress.
 */
export type BinaryUpload = {
  /** Any HTTP status is returned; only a failed exchange (network error, timeout, aborted) is a [[NetworkFailure]].
   * Aborting `signal` stops sending at once.
   */
  send(
    request: BinaryRequest,
    onProgress: (sentBytes: number) => void,
    signal?: AbortSignal,
  ): AsyncResult<BinaryAnswer, NetworkFailure>
}

/** Browser uploads on `XMLHttpRequest`: unlike `fetch`, it reports upload progress. */
export const xhrBinaryUpload: BinaryUpload = {
  send: ({ method, url, headers, body }, onProgress, signal) =>
    new Promise(resolve => {
      const failed = (reason: string) => () =>
        resolve(err({ _tag: 'NetworkFailure', detail: `${method} ${url}: ${reason}` }))
      if (signal?.aborted) return failed('aborted')()
      const xhr = new XMLHttpRequest()
      const abort = () => xhr.abort()
      xhr.open(method, url)
      for (const [name, value] of Object.entries(headers)) xhr.setRequestHeader(name, value)
      xhr.upload.onprogress = e => {
        if (e.lengthComputable) onProgress(e.loaded)
      }
      xhr.onload = () => resolve(ok({ status: xhr.status, body: xhr.responseText }))
      xhr.onerror = failed('network error')
      xhr.ontimeout = failed('timed out')
      xhr.onabort = failed('aborted')
      xhr.onloadend = () => signal?.removeEventListener('abort', abort)
      signal?.addEventListener('abort', abort)
      xhr.send(body as Uint8Array<ArrayBuffer>)
    }),
}
