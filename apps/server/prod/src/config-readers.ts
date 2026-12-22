import { type NotificationChannel, NotificationSender } from '@mpb/notifications-core'
import { createEmailNotificationSender, EmailEnvelopeConfig } from '@mpb/notifications-email'
import { BrandingSettings } from '@mpb/notifications-templates'
import { createLocalFileBlobStorage, GcsBlobConfig, openGcsBlobStorage } from '@mpb/platform-blob'
import {
  always,
  branch,
  csv,
  type EnvReader,
  EnvType,
  oneOf,
  optional,
  required,
  struct,
  withDefault,
} from '@mpb/platform-config'
import type { DbConfig } from '@mpb/platform-db'
import { createFilteredMailClient, type MailClient, type SmtpConfig, SmtpSecurity } from '@mpb/platform-mail'
import { HttpConfig } from '@mpb/server-core'
import { absurd, type BlobStorage, EmailAddress, err, Result } from '@mpb/shared'

/** Backing store of uploaded files: a local directory or a Google Cloud Storage bucket. */
export type BlobConfig =
  { readonly _tag: 'File'; readonly dir: string } | { readonly _tag: 'Gcs'; readonly config: GcsBlobConfig }
export const BlobConfig = {
  default: { _tag: 'File', dir: './data/blobs' } satisfies BlobConfig,
  open: (c: BlobConfig): BlobStorage => {
    switch (c._tag) {
      case 'File':
        return createLocalFileBlobStorage(c.dir)
      case 'Gcs':
        return openGcsBlobStorage(c.config)
      default:
        return absurd(c)
    }
  },
  show: (c: BlobConfig): string => (c._tag === 'File' ? `File(${c.dir})` : GcsBlobConfig.show(c.config)),
}

/** Outbound customer e-mail: a delivery `mode` (each entrypoint defines the ones it supports), the envelope, and an
 * optional recipient allow-list (staging: deliver only to `@company.cz` or named testers).
 */
export type MailConfig<Mode> = {
  readonly mode: Mode
  readonly envelope: EmailEnvelopeConfig
  readonly allowSuffixes: readonly string[]
}
export const MailConfig = {
  /** `mode` with the default envelope, delivering to everybody. */
  of: <Mode>(mode: Mode): MailConfig<Mode> => ({ mode, envelope: EmailEnvelopeConfig.default, allowSuffixes: [] }),

  /** The notification sender for this config over the transport `client`; without one, messages are only logged. */
  notificationSender: (
    { envelope, allowSuffixes }: MailConfig<unknown>,
    client: MailClient | undefined,
  ): NotificationSender =>
    client
      ? NotificationSender.byChannel({
          Email: createEmailNotificationSender(createFilteredMailClient(client, allowSuffixes), envelope),
        } satisfies Partial<Record<NotificationChannel, NotificationSender>>)
      : NotificationSender.logging,

  show: ({ envelope: { from }, allowSuffixes }: MailConfig<unknown>, mode: string): string =>
    `MailConfig(${mode}, from=${from.email}, allowSuffixes=[${allowSuffixes.join(', ')}])`,
}

/** Fails with `message` when the value read is not `valid`. */
const ensure =
  <A>(reader: EnvReader<A>, valid: (a: A) => boolean, message: (a: A) => string): EnvReader<A> =>
  env => {
    const read = reader(env)
    return !read.ok || valid(read.value) ? read : err([message(read.value)])
  }

const mapped =
  <A, B>(reader: EnvReader<A>, f: (a: A) => B): EnvReader<B> =>
  env =>
    Result.map(reader(env), f)

const port = (key: string): EnvReader<number | undefined> =>
  ensure(
    optional(key, EnvType.int),
    p => p === undefined || (p >= 1 && p <= 65_535),
    p => `Invalid ${key} '${p}' (expected port 1..65535)`,
  )

/** The ONE place that maps environment variables onto typed configuration, for production and dev entrypoints. The
 * platform's and adapters' own config types know nothing about variable names.
 */
export const ConfigReaders = {
  /** `HOST`, `PORT`, `CORS_ORIGINS` (`*` or exactly one origin). */
  http: struct<HttpConfig>({
    host: withDefault('HOST', HttpConfig.default.host),
    port: mapped(port('PORT'), p => p ?? HttpConfig.default.port),
    corsOrigin: mapped(
      ensure(
        csv('CORS_ORIGINS'),
        origins => origins.length <= 1,
        origins => `CORS_ORIGINS accepts \`*\` or a single origin, got: ${origins.join(', ')}`,
      ),
      ([origin]) => origin ?? HttpConfig.default.corsOrigin,
    ),
  }),

  /** `DATABASE_URL` (required unless `defaultUrl` is given), `DATABASE_USER`, `DATABASE_PASSWORD`,
   * `DATABASE_POOL_SIZE`.
   */
  db: (defaultUrl?: string): EnvReader<DbConfig> =>
    struct<DbConfig>({
      url:
        defaultUrl === undefined
          ? required('DATABASE_URL', 'e.g. postgresql://localhost:5432/printcraft')
          : withDefault('DATABASE_URL', defaultUrl),
      user: withDefault('DATABASE_USER', 'printcraft'),
      password: withDefault('DATABASE_PASSWORD', 'printcraft'),
      maxPoolSize: ensure(
        withDefault('DATABASE_POOL_SIZE', 10, EnvType.int),
        n => n > 0,
        n => `Invalid DATABASE_POOL_SIZE '${n}' (expected positive integer)`,
      ),
    }),

  /** `BLOB_STORAGE` (`file` by default, or `gcs`), then `BLOB_DIR` or `GCS_BUCKET` (required), `GCS_PROJECT_ID`,
   * `GCS_KEY_PREFIX`, `GCS_CREDENTIALS_FILE`, `GCS_CREDENTIALS_JSON`, `GCS_ENDPOINT`.
   */
  blobs: branch('BLOB_STORAGE', 'file', {
    file: mapped(withDefault('BLOB_DIR', BlobConfig.default.dir), (dir): BlobConfig => ({ _tag: 'File', dir })),
    gcs: mapped(
      ensure(
        struct<GcsBlobConfig>({
          bucket: required('GCS_BUCKET', 'required when BLOB_STORAGE=gcs'),
          projectId: optional('GCS_PROJECT_ID'),
          keyPrefix: optional('GCS_KEY_PREFIX'),
          credentialsFile: optional('GCS_CREDENTIALS_FILE'),
          credentialsJson: optional('GCS_CREDENTIALS_JSON'),
          endpoint: optional('GCS_ENDPOINT'),
        }),
        c => !(c.credentialsFile && c.credentialsJson),
        () => 'Set at most one of GCS_CREDENTIALS_FILE or GCS_CREDENTIALS_JSON',
      ),
      (config): BlobConfig => ({ _tag: 'Gcs', config }),
    ),
  }) satisfies EnvReader<BlobConfig>,

  /** `SMTP_HOST` (required), `SMTP_SECURITY` (`starttls`, `tls` = `smtps`, or `plain`), `SMTP_PORT` (default: the usual
   * one of the security), `SMTP_USER`, `SMTP_PASSWORD`.
   */
  smtp: mapped(
    struct<SmtpConfig & { security: SmtpSecurity }>({
      host: required('SMTP_HOST', 'required when MAIL=smtp'),
      security: branch('SMTP_SECURITY', 'starttls', {
        starttls: always('StartTls'),
        tls: always('Tls'),
        smtps: always('Tls'),
        plain: always('Plain'),
      }),
      port: port('SMTP_PORT'),
      username: optional('SMTP_USER'),
      password: optional('SMTP_PASSWORD'),
      timeout: always(undefined),
    }),
    (c): SmtpConfig => ({ ...c, port: c.port ?? SmtpSecurity.defaultPort(c.security) }),
  ),

  /** `MAIL` picks the delivery mode among `modes` (default `log`); then `MAIL_FROM`, `MAIL_FROM_NAME`, `MAIL_REPLY_TO`
   * and `MAIL_ALLOW_SUFFIXES`.
   */
  mail: <Mode>(
    modes: { readonly log: EnvReader<Mode> } & Record<string, EnvReader<Mode>>,
  ): EnvReader<MailConfig<Mode>> => {
    const { from } = EmailEnvelopeConfig.default
    return struct<MailConfig<Mode>>({
      mode: branch<Record<string, EnvReader<Mode>>>('MAIL', 'log', modes),
      envelope: struct<EmailEnvelopeConfig>({
        from: struct<EmailEnvelopeConfig['from']>({
          email: withDefault('MAIL_FROM', from.email, EmailAddress),
          name: withDefault('MAIL_FROM_NAME', from.name),
        }),
        replyTo: optional('MAIL_REPLY_TO', EmailAddress),
      }),
      allowSuffixes: mapped(csv('MAIL_ALLOW_SUFFIXES'), all => [...new Set(all.map(s => s.toLowerCase()))]),
    })
  },

  /** `STOREFRONT_URL`: where the order links in customer e-mails point; without it (and a `defaultUrl`) they carry none.
   */
  branding: (defaultUrl?: string): EnvReader<BrandingSettings> =>
    mapped(optional('STOREFRONT_URL'), url => ({
      ...BrandingSettings.default,
      storefrontUrl: url ?? defaultUrl,
    })),

  /** `PDF_RENDERER`. There is only the stub so far, which `auto` falls back to: a deployment asking for a real engine
   * (`chromium`, …) must not silently start without one.
   */
  pdfRenderer: oneOf('PDF_RENDERER', 'auto', ['auto', 'stub']),
}
