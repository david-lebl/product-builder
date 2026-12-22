/** Local development server on PostgreSQL with demo data: `docker compose up -d postgres`, then
 * `node --watch apps/server/dev/src/postgres-main.ts`.
 */
import { runServer } from '@mpb/server-core'
import { DevPostgresConfig } from './dev-config.ts'
import { createDevPostgresRuntime } from './dev-runtime.ts'

await runServer({
  name: 'dev PostgreSQL server',
  config: DevPostgresConfig.fromEnv(),
  show: DevPostgresConfig.show,
  start: createDevPostgresRuntime,
})
