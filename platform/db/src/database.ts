import { type AsyncResult, err, ok } from '@mpb/shared'
import postgres, { type Sql as PgSql, type TransactionSql } from 'postgres'
import { type MigrationSet, migrate, platformMigrations } from './migrations.ts'

export type DbConfig = {
  /** `postgresql://[user:password@]host:port/db`; credentials in the URL win over `user` / `password`. */
  readonly url: string
  readonly user?: string | undefined
  readonly password?: string | undefined
  readonly maxPoolSize?: number | undefined
}
export const DbConfig = {
  /** For logs: hides the password, also one inside the URL. */
  show: (c: DbConfig): string =>
    `DbConfig(${c.url.replace(/:\/\/([^:/@]+):([^@]+)@/, '://$1:***@')}, user=${c.user ?? '-'}, ` +
    `password=${c.password === undefined ? '-' : '***'}, maxPoolSize=${c.maxPoolSize ?? 10})`,
}

export type DbError =
  { _tag: 'UniqueViolation'; constraint: string; detail: string } | { _tag: 'MigrationFailed'; detail: string }

/** A tagged-template query runner on a pool or a transaction. Values are always bound as parameters. */
export type Sql = PgSql | TransactionSql

/** The connection pool of one application instance. Persistence is not a business failure, so SQL errors are thrown;
 * adapters translate the expected ones with [[Database.attempt]].
 *
 * Row conventions: `numeric` and `int8` arrive as strings/numbers as configured below, `timestamptz` as `Date`,
 * `jsonb` parsed. Decode rows explicitly in the adapters.
 */
export class Database {
  readonly sql: PgSql
  #blocks = 0

  private constructor(sql: PgSql) {
    this.sql = sql
  }

  /** Opens the pool and runs every migration set. */
  static async open(config: DbConfig, sets: readonly MigrationSet[]): Promise<Database> {
    // postgres.js would prefer its options to the credentials in the URL.
    const [, urlUser, urlPassword] = /^[^:]+:\/\/([^:/@]+)(:[^/]*)?@/.exec(config.url) ?? []
    const db = new Database(
      postgres(config.url, {
        max: config.maxPoolSize ?? 10,
        ...(!urlUser && config.user !== undefined && { username: config.user }),
        ...(!urlPassword && config.password !== undefined && { password: config.password }),
        onnotice: () => {},
        types: {
          // Ids and byte counts stay below 2^53.
          int8: { to: 20, from: [20], serialize: String, parse: Number },
        },
      }) as unknown as PgSql,
    )
    try {
      await migrate(db.sql, [platformMigrations, ...sets])
    } catch (e) {
      await db.close()
      throw e
    }
    return db
  }

  /** Blocks started so far (≈ round trips), for tests guarding query budgets. */
  get blockCount(): number {
    return this.#blocks
  }

  /** Runs statements on the pool (auto-commit). */
  run<A>(f: (sql: Sql) => Promise<A>): Promise<A> {
    this.#blocks++
    return f(this.sql)
  }

  /** Runs statements inside one transaction (commit on success, rollback when `f` throws). */
  tx<A>(f: (sql: Sql) => Promise<A>): Promise<A> {
    this.#blocks++
    return this.sql.begin(tx => f(tx)) as Promise<A>
  }

  /** [[tx]] surfacing unique violations as typed errors. */
  async attempt<A>(f: (sql: Sql) => Promise<A>): AsyncResult<A, DbError> {
    try {
      return ok(await this.tx(f))
    } catch (e) {
      if (e instanceof postgres.PostgresError && e.code === '23505')
        return err({ _tag: 'UniqueViolation', constraint: e.constraint_name ?? '', detail: e.message })
      throw e
    }
  }

  async ping(): Promise<void> {
    await this.sql`SELECT 1`
  }

  close(): Promise<void> {
    return this.sql.end({ timeout: 5 })
  }
}
