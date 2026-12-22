/** Dependency guard (`pnpm verify-deps`, first step of CI): checks the workspace graph against the layering rules of
 * docs/architecture/module-layout.md and that every import is declared in its package.json (`devDependencies` only
 * from tests). Prints the offending dependency path.
 */
import { globSync, readFileSync } from 'node:fs'
import { dirname, relative } from 'node:path'

const root = dirname(import.meta.dirname)
type Pkg = { dir: string; name: string; deps: string[]; devDeps: string[]; external: string[] }

const byName = new Map<string, Pkg>()
for (const file of globSync('{platform,modules,ui,apps,fixtures}/**/package.json', {
  cwd: root,
  exclude: ['**/node_modules/**'],
})) {
  const json = JSON.parse(readFileSync(`${root}/${file}`, 'utf8'))
  const names = Object.keys(json.dependencies ?? {})
  const own = (n: string) => n.startsWith('@mpb/')
  byName.set(json.name, {
    dir: dirname(file),
    name: json.name,
    deps: names.filter(own),
    devDeps: Object.keys(json.devDependencies ?? {}),
    external: names.filter(n => !own(n)),
  })
}
const pkgs = [...byName.values()]
const byDir = new Map(pkgs.map(p => [p.dir, p]))
const depDirs = (p: Pkg) => p.deps.map(d => byName.get(d)!.dir)

/** Every reachable directory with the path that reaches it. */
function reachable(from: Pkg): Map<string, string[]> {
  const seen = new Map<string, string[]>()
  const queue: [Pkg, string[]][] = [[from, [from.dir]]]
  for (let next = queue.shift(); next; next = queue.shift())
    for (const d of depDirs(next[0])) {
      if (d === from.dir || seen.has(d)) continue
      const path = [...next[1], d]
      seen.set(d, path)
      queue.push([byDir.get(d)!, path])
    }
  return seen
}

const BFFS = ['storefront', 'backoffice']
/** A context adapter's allowed direct dependencies on OTHER contexts. */
const crossContextAdapterDeps: Record<string, string[]> = {
  'modules/notifications/02-i-events': ['modules/ordering/01-c-core', 'modules/artwork/01-c-core'],
}
const parse = (dir: string) => {
  const [top, ctx, layer] = dir.split('/')
  return top === 'modules' && layer ? { ctx: ctx!, layer } : undefined
}
const isContextCore = (d: string) => parse(d)?.layer === '01-c-core' && !BFFS.includes(parse(d)!.ctx)
const isBffCore = (d: string) => parse(d)?.layer === '01-c-core' && BFFS.includes(parse(d)!.ctx)
const isAdapter = (d: string) => parse(d)?.layer.startsWith('02-') ?? false
const isHttpApi = (d: string) => parse(d)?.layer === '01-i-http-api'

const problems: string[] = []
for (const p of pkgs) {
  const { dir } = p
  if (dir === 'fixtures') continue
  const all = reachable(p)
  const forbid = (rule: string, bad: (d: string) => boolean) => {
    for (const [d, path] of all)
      if (bad(d) && !path.slice(1, -1).some(bad)) problems.push(`[${rule}] ${path.join(' → ')}`)
  }
  const at = parse(dir)
  if (dir.startsWith('platform/'))
    forbid(
      'platform/* depends only on modules/shared and platform/*',
      d => d !== 'modules/shared' && !d.startsWith('platform/'),
    )
  if (isContextCore(dir)) forbid('a context core depends only on modules/shared', d => d !== 'modules/shared')
  if (isAdapter(dir) && !BFFS.includes(at!.ctx)) {
    const allowed = ['modules/shared', ...(crossContextAdapterDeps[dir] ?? [])]
    for (const d of depDirs(p))
      if (parse(d)?.ctx !== at!.ctx && !allowed.includes(d) && !d.startsWith('platform/'))
        problems.push(`[a context adapter depends only on its own context, shared & platform/*] ${dir} → ${d}`)
    forbid(
      'a context adapter never sees other adapters, ui/* or apps/*',
      d => (isAdapter(d) && parse(d)!.ctx !== at!.ctx) || d.startsWith('ui/') || d.startsWith('apps/'),
    )
  }
  if (at?.layer === '01-c-api')
    forbid('a BFF 01-c-api depends only on shared & context cores', d => d !== 'modules/shared' && !isContextCore(d))
  if (!dir.startsWith('apps/')) forbid('only apps/* depends on a BFF 01-c-core', isBffCore)
  if (dir.startsWith('ui/')) {
    forbid('ui/* never depends on adapters or apps/*', d => isAdapter(d) || d.startsWith('apps/'))
    if (dir !== 'ui/http-client') forbid('only ui/http-client sees a BFF 01-i-http-api', isHttpApi)
  }
  if (dir === 'ui/kit') forbid('ui/kit is domain-free', d => d.startsWith('modules/'))
  if (['storefront', 'backoffice', 'calculator', 'studio'].some(a => dir === `apps/web/${a}`))
    forbid('production web bundles never depend on apps/runtime/*', d => d.startsWith('apps/runtime/'))
  if (dir.startsWith('apps/web/demo'))
    forbid('demo bundles never depend on ui/http-client', d => d === 'ui/http-client')
  if (dir === 'apps/server/prod')
    forbid(
      'apps/server/prod never depends on showcase / demo-data',
      d => d === 'apps/runtime/showcase' || d === 'apps/runtime/demo-data',
    )
}

const IMPORT = /(?:from|import)\s*\(?\s*'((?:@[\w-]+\/)?[\w.-]+)[^']*'/g
for (const p of pkgs)
  for (const file of globSync(`${p.dir}/{src,test}/**/*.{ts,tsx}`, { cwd: root })) {
    const test = relative(p.dir, file).startsWith('test')
    for (const [, name] of readFileSync(`${root}/${file}`, 'utf8').matchAll(IMPORT)) {
      if (name === p.name || name!.startsWith('node') || name!.startsWith('.')) continue
      const known = [
        ...p.deps,
        ...p.external,
        ...(test ? [...p.devDeps, 'vitest', 'jsdom', 'fastify', 'zod', 'solid-js'] : []),
      ]
      if (!known.includes(name!)) problems.push(`[undeclared import] ${file} imports ${name}`)
    }
  }

if (problems.length) {
  console.error(`verify-deps: ${problems.length} violation(s)\n${[...new Set(problems)].map(x => `  ${x}`).join('\n')}`)
  process.exit(1)
}
console.log(`verify-deps: ${pkgs.length} packages satisfy the dependency rules.`)
