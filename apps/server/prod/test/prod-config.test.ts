import { BrandingSettings } from '@mpb/notifications-templates'
import type { Env } from '@mpb/platform-config'
import { Result } from '@mpb/shared'
import { describe, expect, it } from 'vitest'
import { ProdConfig } from '../src/index.ts'

const baseEnv = { DATABASE_URL: 'postgresql://postgres:5432/printcraft' }
const read = (env: Env): ProdConfig => Result.orThrow(ProdConfig.fromEnv(env))
const problems = (env: Env): string => {
  const r = ProdConfig.fromEnv(env)
  return r.ok ? '' : r.error
}

describe('ProdConfig.fromEnv', () => {
  it('loads the minimal environment with clean production defaults', () => {
    const config = read(baseEnv)
    expect(config).toMatchObject({
      http: { host: '0.0.0.0', port: 8080, corsOrigin: '*' },
      db: { url: 'postgresql://postgres:5432/printcraft', maxPoolSize: 10 },
      blobs: { _tag: 'File', dir: './data/blobs' },
      mail: { mode: { _tag: 'Log' }, allowSuffixes: [] },
    })
    expect(config.branding.storefrontUrl).toBeUndefined()
  })

  it('parses the full docker-compose environment and ignores blank optional variables', () => {
    const config = read({
      HOST: '0.0.0.0',
      PORT: '8080',
      DATABASE_URL: 'postgresql://postgres:5432/printcraft',
      DATABASE_USER: 'printcraft',
      DATABASE_PASSWORD: 'db-super-secret',
      DATABASE_POOL_SIZE: '16',
      BLOB_DIR: '/data/blobs',
      CORS_ORIGINS: 'https://shop.example.com',
      MAIL: 'smtp',
      SMTP_HOST: 'smtp.resend.com',
      SMTP_PORT: '587',
      SMTP_SECURITY: 'starttls',
      SMTP_USER: 'resend',
      SMTP_PASSWORD: 'smtp-super-secret',
      MAIL_FROM: 'orders@staging.example.com',
      MAIL_FROM_NAME: 'PrintCraft Staging',
      MAIL_REPLY_TO: '',
      STOREFRONT_URL: '   ',
      MAIL_ALLOW_SUFFIXES: ' @Company.CZ, tester@gmail.com , , @company.cz ',
    })
    expect(config).toMatchObject({
      http: { corsOrigin: 'https://shop.example.com' },
      db: { maxPoolSize: 16 },
      blobs: { _tag: 'File', dir: '/data/blobs' },
      mail: {
        mode: {
          _tag: 'Smtp',
          config: {
            host: 'smtp.resend.com',
            port: 587,
            security: 'StartTls',
            username: 'resend',
            password: 'smtp-super-secret',
          },
        },
        envelope: { from: { email: 'orders@staging.example.com', name: 'PrintCraft Staging' } },
      },
    })
    expect(config.mail.allowSuffixes).toEqual(['@company.cz', 'tester@gmail.com'])
    expect(config.mail.envelope.replyTo).toBeUndefined()
    expect(config.branding.storefrontUrl).toBeUndefined()

    const shown = ProdConfig.show(config)
    expect(shown).not.toContain('db-super-secret')
    expect(shown).not.toContain('smtp-super-secret')
    expect(shown).toContain('password=***')
  })

  it('takes the storefront URL of order links from STOREFRONT_URL', () => {
    const { branding } = read({ ...baseEnv, STOREFRONT_URL: 'https://staging.example.com/' })
    expect(BrandingSettings.orderUrl(branding, { _tag: 'Account' })).toBe('https://staging.example.com/#/account')
  })

  it('supports GCS blob storage while keeping files as the default', () => {
    const config = read({
      ...baseEnv,
      BLOB_STORAGE: 'gcs',
      GCS_BUCKET: 'printcraft-blobs',
      GCS_KEY_PREFIX: 'prod',
      GCS_CREDENTIALS_JSON: '{"private_key":"secret-sa-key"}',
    })
    expect(config.blobs).toMatchObject({ _tag: 'Gcs', config: { bucket: 'printcraft-blobs', keyPrefix: 'prod' } })
    expect(ProdConfig.show(config)).not.toContain('secret-sa-key')
  })

  it('rejects a missing DATABASE_URL, unknown MAIL modes (including file) and invalid settings', () => {
    expect(problems({})).toContain('DATABASE_URL')
    expect(problems({ ...baseEnv, MAIL: 'file' })).toContain('MAIL')
    expect(problems({ ...baseEnv, CORS_ORIGINS: 'https://a.test,https://b.test' })).toContain('CORS_ORIGINS')
    expect(problems({ ...baseEnv, PORT: 'not-a-port' })).toContain('PORT')
    expect(problems({ ...baseEnv, PORT: '70000' })).toContain('1..65535')
    expect(problems({ ...baseEnv, MAIL: 'smtp' })).toContain('SMTP_HOST')
    // Every invalid variable is reported at once, not just the first.
    const all = problems({ PORT: 'x', MAIL: 'smtp', MAIL_FROM: 'nope' })
    for (const key of ['DATABASE_URL', 'PORT', 'SMTP_HOST', 'MAIL_FROM']) expect(all).toContain(key)
  })
})
