/** `pnpm build:server`: bundles `apps/server/prod` with every dependency into the single file `out/server/main.js`
 * (`node out/server/main.js`, no node_modules needed).
 */
import { readdir, readFile, rm } from 'node:fs/promises'
import { dirname, join, relative } from 'node:path'
import { build, type Plugin } from 'vite'
import { root } from './web-apps.ts'

const MIGRATIONS_DIR = /join\(\s*import\.meta\.dirname,\s*'\.\.\/migrations',?\s*\)/g
/** A use of the file's own location, outside comments. */
const OWN_LOCATION = /^(?!\s*(?:\*|\/[/*])).*?\bimport\.meta\.(dirname|filename|url)\b/m

const OUT_DIR = join(root, 'out/server')

/** Replaces `join(import.meta.dirname, '../migrations')` in workspace sources by the texts of that directory's scripts
 * (`MigrationSource`). Any other file lookup relative to a source file would break in the bundle, so it fails the build.
 */
const inlineMigrations = (): Plugin => ({
  name: 'mpb:inline-migrations',
  // Before anything rewrites `import.meta`.
  enforce: 'pre',
  async transform(code, id) {
    const file = id.split('?')[0]!
    if (file.includes('/node_modules/') || !file.startsWith(root) || !code.includes('import.meta.')) return
    let source = code
    if (code.search(MIGRATIONS_DIR) >= 0) {
      const dir = join(dirname(file), '../migrations')
      const texts: Record<string, string> = {}
      for (const name of (await readdir(dir)).filter(f => f.endsWith('.sql')).sort())
        texts[name] = await readFile(join(dir, name), 'utf8')
      source = code.replace(MIGRATIONS_DIR, () => JSON.stringify(texts))
    }
    const left = OWN_LOCATION.exec(source)?.[1]
    if (left) this.error(`${relative(root, file)}: import.meta.${left} does not work in the single-file server bundle`)
    return { code: source, map: null }
  },
})

await rm(OUT_DIR, { recursive: true, force: true })
await build({
  configFile: false,
  root,
  logLevel: 'warn',
  publicDir: false,
  plugins: [inlineMigrations()],
  ssr: { noExternal: true, target: 'node' },
  build: {
    ssr: join(root, 'apps/server/prod/src/main.ts'),
    outDir: OUT_DIR,
    target: 'node24',
    minify: false,
    sourcemap: true,
    rolldownOptions: { output: { format: 'es', entryFileNames: 'main.js', codeSplitting: false } },
  },
})
console.log('Server bundled into out/server/main.js')
