/** Production entrypoint (`pnpm build:server` → `node out/server/main.js`). */
import { runServer } from '@mpb/server-core'
import { createProdRuntime } from './postgres-runtime.ts'
import { ProdConfig } from './prod-config.ts'

await runServer({
  name: 'production server',
  config: ProdConfig.fromEnv(),
  show: ProdConfig.show,
  start: createProdRuntime,
})
