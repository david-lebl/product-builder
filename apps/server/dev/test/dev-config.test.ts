import { BrandingSettings } from '@mpb/notifications-templates'
import { Result } from '@mpb/shared'
import { describe, expect, it } from 'vitest'
import { DefaultLocalDbUrl, DevPostgresConfig, MemoryConfig } from '../src/index.ts'

describe('MemoryConfig.fromEnv', () => {
  it('needs no environment variable', () => {
    const config = Result.orThrow(MemoryConfig.fromEnv({}))
    expect(config).toMatchObject({
      http: { host: '0.0.0.0', port: 8080, corsOrigin: '*' },
      companyRegistry: 'ares',
      mail: { mode: { _tag: 'Log' }, allowSuffixes: [] },
    })
    expect(BrandingSettings.orderUrl(config.branding, { _tag: 'Guest', accessKey: 'k' })).toBe(
      'http://localhost:3000/#/order/k',
    )
  })

  it('supports file-drop mail, the offline company registry and SMTP', () => {
    const files = MemoryConfig.fromEnv({
      PORT: '9090',
      COMPANY_REGISTRY: 'sample',
      MAIL: 'file',
      MAIL_DIR: '/tmp/dev-mail',
    })
    expect(Result.orThrow(files)).toMatchObject({
      http: { port: 9090 },
      companyRegistry: 'sample',
      mail: { mode: { _tag: 'File', dir: '/tmp/dev-mail' } },
    })

    const smtp = Result.orThrow(
      MemoryConfig.fromEnv({
        MAIL: 'smtp',
        SMTP_HOST: 'localhost',
        SMTP_PORT: '1025',
        SMTP_SECURITY: 'plain',
        SMTP_PASSWORD: 'dev-secret',
        MAIL_ALLOW_SUFFIXES: '@Local.Test, dev@example.com',
        STOREFRONT_URL: 'http://localhost:3000/',
      }),
    )
    expect(smtp.mail.allowSuffixes).toEqual(['@local.test', 'dev@example.com'])
    expect(smtp.mail.mode).toEqual({
      _tag: 'Smtp',
      config: { host: 'localhost', port: 1025, security: 'Plain', password: 'dev-secret' },
    })
    expect(BrandingSettings.orderUrl(smtp.branding, { _tag: 'Account' })).toBe('http://localhost:3000/#/account')
    expect(MemoryConfig.show(smtp)).not.toContain('dev-secret')
  })
})

describe('DevPostgresConfig.fromEnv', () => {
  it('points to the docker-compose PostgreSQL by default', () => {
    const config = Result.orThrow(DevPostgresConfig.fromEnv({}))
    expect(config).toMatchObject({
      db: { url: DefaultLocalDbUrl, user: 'printcraft', password: 'printcraft', maxPoolSize: 10 },
      seedDemoData: true,
      mail: { mode: { _tag: 'Log' } },
    })
    expect(DevPostgresConfig.show(config)).toContain('password=***')
    expect(DevPostgresConfig.show(config)).not.toContain('password=printcraft')
  })

  it('respects SEED_DEMO_DATA=false, a custom DATABASE_URL and SMTP', () => {
    const config = Result.orThrow(
      DevPostgresConfig.fromEnv({
        DATABASE_URL: 'postgresql://127.0.0.1:5433/custom',
        DATABASE_PASSWORD: 'local-secret',
        SEED_DEMO_DATA: 'false',
        MAIL: 'smtp',
        SMTP_HOST: 'localhost',
        SMTP_PORT: '1025',
        SMTP_SECURITY: 'plain',
      }),
    )
    expect(config).toMatchObject({
      db: { url: 'postgresql://127.0.0.1:5433/custom' },
      seedDemoData: false,
      mail: { mode: { _tag: 'Smtp' } },
    })
    expect(DevPostgresConfig.show(config)).not.toContain('local-secret')
  })

  it('rejects an invalid SEED_DEMO_DATA and an unknown COMPANY_REGISTRY', () => {
    expect(DevPostgresConfig.fromEnv({ SEED_DEMO_DATA: 'nope' })).toMatchObject({
      ok: false,
      error: expect.stringContaining('SEED_DEMO_DATA'),
    })
    expect(DevPostgresConfig.fromEnv({ COMPANY_REGISTRY: 'magic' })).toMatchObject({
      ok: false,
      error: expect.stringContaining('COMPANY_REGISTRY'),
    })
  })
})
