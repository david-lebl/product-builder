/** Local development server without a database: `pnpm dev:server`. */
import { runServer } from '@mpb/server-core'
import { MemoryConfig } from './dev-config.ts'
import { createMemoryRuntime } from './dev-runtime.ts'

await runServer({
  name: 'in-memory dev server',
  config: MemoryConfig.fromEnv(),
  show: MemoryConfig.show,
  start: createMemoryRuntime,
})
