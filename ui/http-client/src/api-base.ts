/** Where a production SPA finds the API (`/api/v1/…`). */
export const ApiBase = {
  /** `window.__API_BASE_URL__` when the host page sets it (an API on another origin, e.g. via `/env-config.js`), otherwise
   * the page's own origin: same-origin deployments need no configuration.
   */
  fromPage: (): string => ApiBase.configured() ?? globalThis.location.origin,

  /** The page-wide `window.__API_BASE_URL__` override, if set and non-blank. */
  configured: (): string | undefined => {
    const raw = (globalThis as { __API_BASE_URL__?: unknown }).__API_BASE_URL__
    return raw === undefined || raw === null ? undefined : String(raw).trim() || undefined
  },
}
