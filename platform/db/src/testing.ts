import { randomUUID } from 'node:crypto'
import { existsSync } from 'node:fs'
import { homedir } from 'node:os'
import { join } from 'node:path'
import postgres from 'postgres'
import { Database } from './database.ts'
import type { MigrationSet } from './migrations.ts'

let server: Promise<string> | undefined

/** One PostgreSQL per test process: `TEST_DATABASE_URL` (a role with CREATEDB) or a Testcontainers one. */
const serverUrl = (): Promise<string> =>
  (server ??= (async () => {
    const external = process.env.TEST_DATABASE_URL
    if (external) return external
    const colima = join(homedir(), '.colima/default/docker.sock')
    if (!process.env.DOCKER_HOST && !existsSync('/var/run/docker.sock') && existsSync(colima)) {
      process.env.DOCKER_HOST = `unix://${colima}`
      process.env.TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE ??= '/var/run/docker.sock'
    }
    const { PostgreSqlContainer } = await import('@testcontainers/postgresql')
    return (await new PostgreSqlContainer('postgres:17-alpine').start()).getConnectionUri()
  })())

/** A migrated, empty database of its own for one spec, at `url` for whoever opens a pool itself; `close` drops it. */
export async function testDatabase(
  sets: readonly MigrationSet[],
): Promise<{ db: Database; url: string; close(): Promise<void> }> {
  const base = await serverUrl()
  const name = `test_${randomUUID().replaceAll('-', '')}`
  const admin = postgres(base, { max: 1, onnotice: () => {} })
  await admin.unsafe(`CREATE DATABASE ${name}`)
  const url = new URL(base)
  url.pathname = `/${name}`
  const db = await Database.open({ url: url.toString(), maxPoolSize: 4 }, sets)
  return {
    db,
    url: url.toString(),
    close: async () => {
      await db.close()
      await admin.unsafe(`DROP DATABASE IF EXISTS ${name} WITH (FORCE)`)
      await admin.end()
    },
  }
}
