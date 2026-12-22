import type { Env, EnvReader } from '@mpb/platform-config'
import { readEnv } from '@mpb/platform-config'
import { SmtpConfig } from '@mpb/platform-mail'
import { Result } from '@mpb/shared'
import { describe, expect, it } from 'vitest'
import { BlobConfig, ConfigReaders } from '../src/index.ts'

const read = <A>(reader: EnvReader<A>, env: Env): A => Result.orThrow(readEnv(reader, env))
const problems = (reader: EnvReader<unknown>, env: Env): string => {
  const r = readEnv(reader, env)
  return r.ok ? '' : r.error
}

describe('ConfigReaders.http', () => {
  it('listens on every interface at 8080 for any origin by default', () => {
    expect(read(ConfigReaders.http, {})).toEqual({ host: '0.0.0.0', port: 8080, corsOrigin: '*' })
  })
})

describe('ConfigReaders.smtp', () => {
  it('applies default ports per security mode', () => {
    expect(read(ConfigReaders.smtp, { SMTP_HOST: 'smtp.example.test' })).toMatchObject({
      host: 'smtp.example.test',
      port: 587,
      security: 'StartTls',
    })
    expect(read(ConfigReaders.smtp, { SMTP_HOST: 'smtp.example.test', SMTP_SECURITY: 'smtps' })).toMatchObject({
      port: 465,
      security: 'Tls',
    })
    expect(
      read(ConfigReaders.smtp, { SMTP_HOST: 'localhost', SMTP_SECURITY: 'plain', SMTP_PORT: '1025' }),
    ).toMatchObject({ host: 'localhost', port: 1025, security: 'Plain' })
  })

  it('reads credentials and hides the password when shown', () => {
    const config = read(ConfigReaders.smtp, {
      SMTP_HOST: 'h',
      SMTP_PORT: '2525',
      SMTP_USER: 'mailer',
      SMTP_PASSWORD: 'super-secret',
    })
    expect(config).toMatchObject({ port: 2525, username: 'mailer', password: 'super-secret' })
    expect(SmtpConfig.show(config)).not.toContain('super-secret')
  })

  it('reports missing host, invalid port and unknown security together', () => {
    const message = problems(ConfigReaders.smtp, { SMTP_PORT: '70000', SMTP_SECURITY: 'ssl2' })
    for (const key of ['SMTP_HOST', 'SMTP_PORT', 'SMTP_SECURITY']) expect(message).toContain(key)
  })
})

describe('ConfigReaders.db', () => {
  it('requires DATABASE_URL unless a local default is given, and validates the pool size', () => {
    expect(problems(ConfigReaders.db(), {})).toContain('DATABASE_URL')
    expect(problems(ConfigReaders.db(), { DATABASE_URL: 'postgresql://h:5432/db', DATABASE_POOL_SIZE: '0' })).toContain(
      'DATABASE_POOL_SIZE',
    )
    expect(
      read(ConfigReaders.db(), {
        DATABASE_URL: 'postgresql://db:5432/printcraft',
        DATABASE_USER: 'app',
        DATABASE_PASSWORD: 's3cr3t!',
        DATABASE_POOL_SIZE: '16',
      }),
    ).toEqual({ url: 'postgresql://db:5432/printcraft', user: 'app', password: 's3cr3t!', maxPoolSize: 16 })
    expect(read(ConfigReaders.db('postgresql://localhost:5432/printcraft'), {}).url).toBe(
      'postgresql://localhost:5432/printcraft',
    )
  })
})

describe('ConfigReaders.blobs', () => {
  it('defaults to local filesystem storage', () => {
    expect(read(ConfigReaders.blobs, {})).toEqual({ _tag: 'File', dir: './data/blobs' })
  })

  it('parses GCS configuration and hides inline credentials when shown', () => {
    const credentialsJson = '{"private_key":"gcs-super-secret"}'
    const config = read(ConfigReaders.blobs, {
      BLOB_STORAGE: 'gcs',
      GCS_BUCKET: 'printcraft-prod-blobs',
      GCS_PROJECT_ID: 'printcraft-gcp',
      GCS_KEY_PREFIX: 'artwork',
      GCS_CREDENTIALS_JSON: credentialsJson,
      GCS_ENDPOINT: 'http://localhost:4443',
    })
    expect(config).toEqual({
      _tag: 'Gcs',
      config: {
        bucket: 'printcraft-prod-blobs',
        projectId: 'printcraft-gcp',
        keyPrefix: 'artwork',
        credentialsJson,
        endpoint: 'http://localhost:4443',
      },
    })
    expect(BlobConfig.show(config)).not.toContain('gcs-super-secret')
    expect(BlobConfig.show(config)).toContain('credentialsJson=***')
  })

  it('requires GCS_BUCKET when BLOB_STORAGE=gcs and rejects unknown modes or conflicting credentials', () => {
    expect(problems(ConfigReaders.blobs, { BLOB_STORAGE: 'gcs' })).toContain('GCS_BUCKET')
    expect(problems(ConfigReaders.blobs, { BLOB_STORAGE: 's3' })).toContain('BLOB_STORAGE')
    expect(
      problems(ConfigReaders.blobs, {
        BLOB_STORAGE: 'gcs',
        GCS_BUCKET: 'b',
        GCS_CREDENTIALS_FILE: '/tmp/sa.json',
        GCS_CREDENTIALS_JSON: '{}',
      }),
    ).toContain('GCS_CREDENTIALS_FILE')
  })
})

describe('ConfigReaders.pdfRenderer', () => {
  it('falls back to the stub, and refuses engines this server does not have', () => {
    expect(read(ConfigReaders.pdfRenderer, {})).toBe('auto')
    expect(read(ConfigReaders.pdfRenderer, { PDF_RENDERER: 'stub' })).toBe('stub')
    expect(problems(ConfigReaders.pdfRenderer, { PDF_RENDERER: 'chromium' })).toContain('PDF_RENDERER')
  })
})
