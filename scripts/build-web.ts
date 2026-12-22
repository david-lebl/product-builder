/** `pnpm build:web [demo|prod|all]` (default: all): assembles the static sites, see `web-apps.ts`.
 *
 *   demo → out/site        /  /calculator/  /editor/  (/admin/ redirects to /#/admin)
 *   prod → out/site-prod   /  /admin/  /calculator/  /editor/
 */
import { cp, mkdir, rm, stat } from 'node:fs/promises'
import { join, relative, sep } from 'node:path'
import { build } from 'vite'
import solid from 'vite-plugin-solid'
import { appDir, entryOf, root, type Site, sites } from './web-apps.ts'

async function buildApp(app: string, outDir: string): Promise<void> {
  const result = await build({
    configFile: false,
    root,
    logLevel: 'warn',
    plugins: [solid({ ssr: false })],
    publicDir: false,
    build: {
      outDir,
      emptyOutDir: false,
      // One file per app: assets are inlined and dynamic imports become part of the bundle.
      assetsInlineLimit: () => true,
      modulePreload: false,
      rolldownOptions: {
        input: join(root, entryOf(app)),
        output: { format: 'iife', entryFileNames: 'main.js', codeSplitting: false },
      },
    },
  })
  const files = [result].flat().flatMap(r => ('output' in r ? r.output.map(o => o.fileName) : []))
  const extra = files.filter(f => f !== 'main.js')
  if (extra.length) throw new Error(`${app}: pages load only main.js, but the build also emitted ${extra.join(', ')}`)
}

/** Copies the app's static files (`index.html`, `embed-example.html`, `admin/`, …). */
async function copyStatic(app: string, outDir: string): Promise<void> {
  const from = appDir(app)
  const skipped = new Set(['src', 'test', 'node_modules', 'package.json'])
  await cp(from, outDir, { recursive: true, filter: f => !skipped.has(relative(from, f).split(sep)[0]!) })
}

async function buildSite(name: string, { outDir, apps }: Site): Promise<void> {
  const siteDir = join(root, outDir)
  await rm(siteDir, { recursive: true, force: true })
  for (const [app, path] of Object.entries(apps)) {
    const dir = join(siteDir, path)
    await mkdir(dir, { recursive: true })
    await copyStatic(app, dir)
    await buildApp(app, dir)
    const kb = Math.round((await stat(join(dir, 'main.js'))).size / 1024)
    console.log(`[${name}] /${path && `${path}/`} ← apps/web/${app} (main.js ${kb} kB)`)
  }
  console.log(`[${name}] site assembled in ${outDir}`)
}

const target = process.argv[2] ?? 'all'
if (target !== 'all' && !Object.hasOwn(sites, target)) {
  console.error(`Unknown site '${target}'. Usage: pnpm build:web [demo|prod|all]`)
  process.exit(1)
}
for (const [name, site] of Object.entries(sites)) if (target === 'all' || target === name) await buildSite(name, site)
