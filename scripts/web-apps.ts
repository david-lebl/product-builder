/** The web bundles and the two sites made of them; shared by `build-web.ts` and the dev server (`vite.config.ts`).
 *
 * Every folder `apps/web/<app>` holds static files (`index.html`, …) which load ONE classic script `main.js`, built
 * from `src/main.tsx`. The entry runs on load; the calculators assign `window.MPCalculator = { mount }`, which the page
 * (or a partner's website) calls right after the script.
 */
import { join } from 'node:path'

export const root = join(import.meta.dirname, '..')

/** URL path of each app within its site (`''` is the site's root). */
export type Site = { readonly outDir: string; readonly apps: Readonly<Record<string, string>> }

export const sites = {
  /** GitHub Pages: everything runs on the in-memory showcase. `/admin/` redirects to `/#/admin`. */
  demo: { outDir: 'out/site', apps: { demo: '', 'demo-calculator': 'calculator', studio: 'editor' } },
  /** Docker image: the apps talk to the HTTP API. */
  prod: {
    outDir: 'out/site-prod',
    apps: { storefront: '', backoffice: 'admin', calculator: 'calculator', studio: 'editor' },
  },
} satisfies Record<string, Site>

export const appDir = (app: string): string => join(root, 'apps/web', app)
export const entryOf = (app: string): string => `apps/web/${app}/src/main.tsx`

/** The tag in every page that loads the bundle (deploy/Dockerfile.web matches the same one). */
export const MAIN_SCRIPT = /<script[^>]*src="main\.js"[^>]*><\/script>/
