import type { CompanyLookupError, CompanyRegistry } from '@mpb/customers-core'
import { Durations, err } from '@mpb/shared'
import { AresMapping } from './ares-mapping.ts'

export * from './ares-mapping.ts'

export const aresDefaultBaseUrl = 'https://ares.gov.cz/ekonomicke-subjekty-v-be/rest'

export type AresOptions = {
  /** The transport; the global `fetch` by default (ARES allows any origin, so browsers may call it directly). */
  readonly fetch?: ((url: string, init: RequestInit) => Promise<Response>) | undefined
  readonly baseUrl?: string | undefined
  /** In ms, for the whole exchange. */
  readonly timeout?: number | undefined
}

/** `CompanyRegistry` backed by ARES, the Czech public register of economic subjects
 * (`GET /ekonomicke-subjekty-v-be/rest/ekonomicke-subjekty/{ico}`).
 */
export function createAresCompanyRegistry({
  fetch: send = (url, init) => fetch(url, init),
  baseUrl = aresDefaultBaseUrl,
  timeout = Durations.seconds(5),
}: AresOptions = {}): CompanyRegistry {
  const root = baseUrl.replace(/\/$/, '')
  const unavailable = (detail: string) => err<CompanyLookupError>({ _tag: 'RegistryUnavailable', detail })
  return {
    async lookup(ico) {
      const signal = AbortSignal.timeout(timeout)
      let status: number
      let body: string
      try {
        const response = await send(`${root}/ekonomicke-subjekty/${ico}`, {
          headers: { Accept: 'application/json' },
          signal,
        })
        status = response.status
        body = await response.text()
      } catch (e) {
        return unavailable(signal.aborted ? 'ARES did not answer in time' : String(e))
      }
      if (status === 404) return err({ _tag: 'NotFound', registrationNumber: ico })
      if (status === 400) return err({ _tag: 'InvalidIdentifier', input: ico, reason: 'rejected by ARES' })
      if (status !== 200) return unavailable(`ARES answered HTTP ${status}`)
      const company = AresMapping.decode(body)
      return company.ok ? company : unavailable(`unexpected ARES response: ${company.error}`)
    },
  }
}
