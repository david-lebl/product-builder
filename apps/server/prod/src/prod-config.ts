import type { BrandingSettings } from '@mpb/notifications-templates'
import { always, type Env, type EnvReader, readEnv, struct } from '@mpb/platform-config'
import { DbConfig } from '@mpb/platform-db'
import { SmtpConfig } from '@mpb/platform-mail'
import type { HttpConfig } from '@mpb/server-core'
import { Result } from '@mpb/shared'
import { BlobConfig, ConfigReaders, MailConfig } from './config-readers.ts'

/** Mail delivery of the production server: only logged (smoke tests before SMTP is set up) or sent. */
export type ProdMailMode = { readonly _tag: 'Log' } | { readonly _tag: 'Smtp'; readonly config: SmtpConfig }

/** Production server configuration. The database is mandatory, and there is no in-memory storage, offline company
 * registry, file-drop mail or demo data to choose by mistake.
 */
export type ProdConfig = {
  readonly http: HttpConfig
  readonly db: DbConfig
  readonly blobs: BlobConfig
  readonly mail: MailConfig<ProdMailMode>
  readonly branding: BrandingSettings
  readonly pdfRenderer: 'auto' | 'stub'
}

const reader: EnvReader<ProdConfig> = struct<ProdConfig>({
  http: ConfigReaders.http,
  db: ConfigReaders.db(),
  blobs: ConfigReaders.blobs,
  mail: ConfigReaders.mail<ProdMailMode>({
    log: always({ _tag: 'Log' }),
    smtp: env => Result.map(ConfigReaders.smtp(env), config => ({ _tag: 'Smtp', config })),
  }),
  branding: ConfigReaders.branding(),
  pdfRenderer: ConfigReaders.pdfRenderer,
})

export const ProdConfig = {
  /** The error lists every invalid variable. */
  fromEnv: (env: Env = process.env): Result<ProdConfig, string> => readEnv(reader, env),
  /** For logs: hides every secret. */
  show: ({ http, db, blobs, mail, branding }: ProdConfig): string =>
    [
      `http=${http.host}:${http.port} (CORS ${http.corsOrigin})`,
      `db=${DbConfig.show(db)}`,
      `blobs=${BlobConfig.show(blobs)}`,
      `mail=${MailConfig.show(mail, mail.mode._tag === 'Smtp' ? SmtpConfig.show(mail.mode.config) : 'Log')}`,
      `storefrontUrl=${branding.storefrontUrl ?? '-'}`,
    ].join(', '),
}
