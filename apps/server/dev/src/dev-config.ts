import type { BrandingSettings } from '@mpb/notifications-templates'
import { always, type Env, EnvType, oneOf, readEnv, struct, withDefault } from '@mpb/platform-config'
import { DbConfig } from '@mpb/platform-db'
import { SmtpConfig } from '@mpb/platform-mail'
import type { HttpConfig } from '@mpb/server-core'
import { BlobConfig, ConfigReaders, MailConfig } from '@mpb/server-prod'
import { absurd, Result } from '@mpb/shared'

/** Where company autofill looks IČO / DIČ up: the real (cached) ARES registry, or the offline demo fixtures. */
export type CompanyRegistryMode = 'ares' | 'sample'

/** Where customer e-mails go: the server log, a folder of `.eml` + `.html` files, or SMTP (e.g. a local Mailpit). */
export type DevMailMode =
  | { readonly _tag: 'Log' }
  | { readonly _tag: 'File'; readonly dir: string }
  | { readonly _tag: 'Smtp'; readonly config: SmtpConfig }

/** The local storefront (`pnpm dev:web`), so that even mails only logged carry working order links. */
const DefaultStorefrontUrl = 'http://localhost:3000/'
export const DefaultLocalDbUrl = 'postgresql://localhost:5432/printcraft'

const companyRegistry = oneOf('COMPANY_REGISTRY', 'ares', ['ares', 'sample'])
const mail = ConfigReaders.mail<DevMailMode>({
  log: always({ _tag: 'Log' }),
  file: env => Result.map(withDefault('MAIL_DIR', './data/mail')(env), dir => ({ _tag: 'File', dir })),
  smtp: env => Result.map(ConfigReaders.smtp(env), config => ({ _tag: 'Smtp', config })),
})

const showMode = (m: DevMailMode): string => {
  switch (m._tag) {
    case 'Log':
      return 'Log'
    case 'File':
      return `File(${m.dir})`
    case 'Smtp':
      return SmtpConfig.show(m.config)
    default:
      return absurd(m)
  }
}

/** The in-memory server; needs no environment variable at all. */
export type MemoryConfig = {
  readonly http: HttpConfig
  readonly companyRegistry: CompanyRegistryMode
  readonly mail: MailConfig<DevMailMode>
  readonly branding: BrandingSettings
  readonly pdfRenderer: 'auto' | 'stub'
}
const memoryFields = {
  http: ConfigReaders.http,
  companyRegistry,
  mail,
  branding: ConfigReaders.branding(DefaultStorefrontUrl),
  pdfRenderer: ConfigReaders.pdfRenderer,
}
export const MemoryConfig = {
  fromEnv: (env: Env = process.env): Result<MemoryConfig, string> => readEnv(struct<MemoryConfig>(memoryFields), env),
  /** For logs: hides every secret. */
  show: (c: MemoryConfig): string =>
    [
      `http=${c.http.host}:${c.http.port} (CORS ${c.http.corsOrigin})`,
      `companyRegistry=${c.companyRegistry}`,
      `mail=${MailConfig.show(c.mail, showMode(c.mail.mode))}`,
      `storefrontUrl=${c.branding.storefrontUrl ?? '-'}`,
    ].join(', '),
}

/** Local PostgreSQL with demo data; the defaults match the root `docker-compose.yml`. */
export type DevPostgresConfig = MemoryConfig & {
  readonly db: DbConfig
  readonly blobs: BlobConfig
  readonly seedDemoData: boolean
}
const postgresReader = struct<DevPostgresConfig>({
  ...memoryFields,
  db: ConfigReaders.db(DefaultLocalDbUrl),
  blobs: ConfigReaders.blobs,
  seedDemoData: withDefault('SEED_DEMO_DATA', true, EnvType.boolean),
})
export const DevPostgresConfig = {
  fromEnv: (env: Env = process.env): Result<DevPostgresConfig, string> => readEnv(postgresReader, env),
  /** For logs: hides every secret. */
  show: (c: DevPostgresConfig): string =>
    [
      MemoryConfig.show(c),
      `db=${DbConfig.show(c.db)}`,
      `blobs=${BlobConfig.show(c.blobs)}`,
      `seedDemoData=${c.seedDemoData}`,
    ].join(', '),
}
