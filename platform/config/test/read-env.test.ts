import { err, ok } from '@mpb/shared'
import { describe, expect, it } from 'vitest'
import { always, branch, csv, EnvType, oneOf, optional, readEnv, required, struct, withDefault } from '../src/index.ts'

describe('readEnv', () => {
  it('treats missing and blank values as unset', () => {
    const env = { A: '  ', B: '', C: '  hello  ' }
    expect(readEnv(optional('A'), env)).toEqual(ok(undefined))
    expect(readEnv(optional('B'), env)).toEqual(ok(undefined))
    expect(readEnv(optional('C'), env)).toEqual(ok('hello'))
    expect(readEnv(optional('D'), env)).toEqual(ok(undefined))
    expect(readEnv(withDefault('A', 'fallback'), env)).toEqual(ok('fallback'))
  })

  it('builds an object from typed readers, csv and oneOf', () => {
    const env = { PORT: '8080', FLAG: 'TRUE', TIMEOUT: '30s', LIST: ' a , b , , c ', LEVEL: 'WARN' }
    const reader = struct({
      name: withDefault('NAME', 'default'),
      port: required('PORT', EnvType.int),
      flag: withDefault('FLAG', false, EnvType.boolean),
      timeout: withDefault('TIMEOUT', 1000, EnvType.duration),
      list: csv('LIST'),
      level: oneOf('LEVEL', 'info', ['debug', 'info', 'warn']),
    })
    expect(readEnv(reader, env)).toEqual(
      ok({ name: 'default', port: 8080, flag: true, timeout: 30_000, list: ['a', 'b', 'c'], level: 'warn' }),
    )
  })

  it('accumulates the errors of every field in one pass', () => {
    const reader = struct({
      url: required('DB_URL', 'e.g. postgresql://…'),
      port: withDefault('PORT', 8080, EnvType.port),
      seed: withDefault('SEED', true, EnvType.boolean),
      mode: oneOf('MODE', 'a', ['a']),
      nested: struct({ timeout: required('TIMEOUT', EnvType.duration) }),
    })
    expect(readEnv(reader, { PORT: '99999', SEED: 'maybe', MODE: 'z', TIMEOUT: '5 parsecs' })).toEqual(
      err(
        [
          'DB_URL is not set (e.g. postgresql://…)',
          "Invalid PORT '99999'",
          "Invalid SEED 'maybe'",
          "Unknown MODE 'z' (expected one of: a)",
          "Invalid TIMEOUT '5 parsecs'",
        ].join('; '),
      ),
    )
  })

  it('reads dependent variables only for the chosen branch', () => {
    const reader = branch('MAIL', 'log', {
      log: always({ kind: 'log' }),
      smtp: struct({ kind: always('smtp'), host: required('SMTP_HOST') }),
    })
    expect(readEnv(reader, {})).toEqual(ok({ kind: 'log' }))
    expect(readEnv(reader, { MAIL: 'SMTP', SMTP_HOST: 'relay' })).toEqual(ok({ kind: 'smtp', host: 'relay' }))
    expect(readEnv(reader, { MAIL: 'smtp' })).toEqual(err('SMTP_HOST is not set'))
  })

  it.each([
    [EnvType.duration, { '500ms': 500, '5 minutes': 300_000, '24h': 86_400_000, '7d': 604_800_000 }],
    [EnvType.boolean, { yes: true, 0: false, Off: false, on: true }],
    [EnvType.int, { '-5': -5, '+7': 7 }],
  ])('decodes the spellings of a type', (type, cases) => {
    for (const [raw, value] of Object.entries(cases))
      expect(readEnv(optional('X', type), { X: raw })).toEqual(ok(value))
    expect(readEnv(optional('X', type), { X: '1.5x' })).toEqual(err("Invalid X '1.5x'"))
  })
})
