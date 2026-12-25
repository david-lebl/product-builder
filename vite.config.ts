import { readFile } from 'node:fs/promises'
import { join, normalize } from 'node:path'
import { defineConfig, type Plugin } from 'vite'
import solid from 'vite-plugin-solid'
import { appDir, entryOf, MAIN_SCRIPT, root, type Site, sites } from './scripts/web-apps.ts'

const API = `http://localhost:${process.env.API_PORT ?? 8080}`

/** `pnpm dev:web`: the production apps under their deployed paths, with the API of `pnpm dev:server` proxied;
 * `pnpm dev:web --mode demo`: the static demo site, which needs no API.
 */
export default defineConfig(({ mode }) => ({
  root,
  appType: 'custom',
  publicDir: false,
  plugins: [solid({ ssr: false }), mode === 'demo' ? pages(sites.demo) : pages(sites.prod, '/')],
  server: {
    port: Number(process.env.FRONTEND_PORT ?? 3000),
    proxy: Object.fromEntries(['/api', '/healthz', '/readyz', '/docs', '/openapi.json'].map(p => [p, API])),
  },
}))

/** Serves the pages of `site`, loading each app's source entry where the built page loads `main.js`. */
function pages(site: Site, apiBaseUrl?: string): Plugin {
  // Longest path first, so the app at the site's root does not shadow the others.
  const apps = Object.entries(site.apps).sort(([, a], [, b]) => b.length - a.length)

  const devPage = (app: string, html: string): string => {
    const at = html.search(MAIN_SCRIPT)
    if (at < 0) return html
    const config =
      apiBaseUrl === undefined ? '' : `<script>window.__API_BASE_URL__ = ${JSON.stringify(apiBaseUrl)}</script>\n  `
    const entry = `${config}<script type="module" src="/${entryOf(app)}"></script>`
    // Module scripts are deferred: inline scripts after the bundle (`MPCalculator.mount(…)`) must wait for it too.
    const after = html.slice(at).replace(MAIN_SCRIPT, '').replaceAll('<script>', '<script type="module">')
    return html.slice(0, at) + entry + after
  }

  return {
    name: 'mpb:pages',
    configureServer(server) {
      server.middlewares.use(async (req, res, next) => {
        const url = new URL(req.url ?? '/', 'http://localhost')
        const app = apps.find(([, path]) => path === '' || `${url.pathname}/`.startsWith(`/${path}/`))
        if (!app) return next()
        const [name, path] = app
        if (path && url.pathname === `/${path}`) {
          res.writeHead(302, { Location: `/${path}/${url.search}` }).end()
          return
        }
        const file = normalize(url.pathname.slice(path ? path.length + 1 : 0)).replace(/\/$/, '/index.html')
        if (!file.endsWith('.html')) return next()
        const raw = await readFile(join(appDir(name), file), 'utf8').catch(() => undefined)
        if (raw === undefined) return next()
        try {
          const html = await server.transformIndexHtml(url.pathname, devPage(name, raw))
          res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store' }).end(html)
        } catch (e) {
          next(e)
        }
      })
    },
  }
}
