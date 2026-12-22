import { mkdtemp, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { afterAll, beforeAll, describe, expect, it } from 'vitest'
import { Database, DbConfig, migrate, migrationSet, postgresIdSequence } from '../src/index.ts'
import { testDatabase } from '../src/testing.ts'

describe('database', () => {
  let t: Awaited<ReturnType<typeof testDatabase>>
  beforeAll(async () => {
    t = await testDatabase([])
  })
  afterAll(() => t?.close())

  it('draws increasing ids', async () => {
    const seq = postgresIdSequence(t.db)
    const a = await seq.next()
    expect(await seq.next()).toBeGreaterThan(a)
  })

  it('applies migrations once, refuses edited ones and surfaces unique violations', async () => {
    const dir = await mkdtemp(join(tmpdir(), 'mig-'))
    await writeFile(join(dir, 'V1__a.sql'), 'CREATE TABLE demo.t (id INT PRIMARY KEY);\nINSERT INTO demo.t VALUES (1);')
    const set = migrationSet('demo', dir, 'V1__a.sql')
    await Promise.all([migrate(t.db.sql, [set]), migrate(t.db.sql, [set])])
    expect(await t.db.attempt(sql => sql`INSERT INTO demo.t VALUES (1)`)).toMatchObject({
      ok: false,
      error: { _tag: 'UniqueViolation', constraint: 't_pkey' },
    })
    await expect(
      t.db.tx(async sql => {
        await sql`INSERT INTO demo.t VALUES (2)`
        throw new Error('undo')
      }),
    ).rejects.toThrow('undo')
    expect((await t.db.run(sql => sql`SELECT id FROM demo.t`)).length).toBe(1)
    await writeFile(join(dir, 'V1__a.sql'), 'SELECT 1;')
    await expect(migrate(t.db.sql, [set])).rejects.toThrow('was modified after it ran')
  })

  it('prefers the credentials in the URL', async () => {
    const db = await Database.open({ url: t.url, user: 'nobody', password: 'wrong' }, [])
    await db.ping()
    await db.close()
  })
})

describe('DbConfig.show', () => {
  it('hides passwords, also one inside the URL', () => {
    const inline = DbConfig.show({ url: 'postgresql://admin:topsecret@db:5432/app', password: 'topsecret' })
    expect(inline).not.toContain('topsecret')
    expect(inline).toContain('postgresql://admin:***@db:5432/app')
    expect(inline).toContain('password=***')
  })
})
