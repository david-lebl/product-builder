import { createAresCompanyRegistry } from '@mpb/customers-ares'
import { CompanyRegistry } from '@mpb/customers-core'
import { SampleCompanyRegistry } from '@mpb/demo-data'
import { createPdfRenderer } from '@mpb/design-pdf'
import type { NotificationSender } from '@mpb/notifications-core'
import { createEmailNotificationRenderer } from '@mpb/notifications-templates'
import { createFileDropMailClient, createSmtpClient, type MailClient } from '@mpb/platform-mail'
import { type AppRuntime, Housekeeping } from '@mpb/server-core'
import { MailConfig, openPostgresRuntime, seedCatalogAndPricingIfEmpty } from '@mpb/server-prod'
import { absurd } from '@mpb/shared'
import { createShowcaseRuntime } from '@mpb/showcase'
import { seedDemoDataIfEmpty } from './demo-seeder.ts'
import type { CompanyRegistryMode, DevMailMode, DevPostgresConfig, MemoryConfig } from './dev-config.ts'

const companyRegistryOf = (mode: CompanyRegistryMode): CompanyRegistry =>
  mode === 'ares' ? CompanyRegistry.cached(createAresCompanyRegistry()) : SampleCompanyRegistry.registry

const mailClientOf = (mode: DevMailMode): MailClient | undefined => {
  switch (mode._tag) {
    case 'Log':
      return undefined
    case 'File':
      return createFileDropMailClient(mode.dir)
    case 'Smtp':
      return createSmtpClient(mode.config)
    default:
      return absurd(mode)
  }
}
const notificationSenderOf = (mail: MailConfig<DevMailMode>): NotificationSender =>
  MailConfig.notificationSender(mail, mailClientOf(mail.mode))

/** The in-memory showcase behind the HTTP API. */
export async function createMemoryRuntime(config: MemoryConfig): Promise<AppRuntime> {
  const rt = await createShowcaseRuntime({
    companyRegistry: companyRegistryOf(config.companyRegistry),
    notificationRenderer: createEmailNotificationRenderer(config.branding),
    notificationSender: notificationSenderOf(config.mail),
    pdfRenderer: createPdfRenderer,
  })
  return {
    ...rt,
    housekeeping: Housekeeping.standard(rt.identity, rt.artwork),
    storageLabel: 'memory',
    readiness: async () => {},
    close: async () => {},
  }
}

/** Local PostgreSQL, filled with the whole demo data set or only with catalog & pricing. */
export const createDevPostgresRuntime = (config: DevPostgresConfig): Promise<AppRuntime> =>
  openPostgresRuntime(
    config,
    {
      companyRegistry: companyRegistryOf(config.companyRegistry),
      notificationRenderer: createEmailNotificationRenderer(config.branding),
      notificationSender: notificationSenderOf(config.mail),
    },
    services => (config.seedDemoData ? seedDemoDataIfEmpty(services) : seedCatalogAndPricingIfEmpty(services.db)),
  )
