import { ArtworkStoragePolicy } from '@mpb/artwork-core'
import { artworkMigrations } from '@mpb/artwork-db'
import { catalogMigrations, seedCatalogIfEmpty } from '@mpb/catalog-db'
import { createAresCompanyRegistry } from '@mpb/customers-ares'
import { CompanyRegistry } from '@mpb/customers-core'
import { customersMigrations } from '@mpb/customers-db'
import { designMigrations } from '@mpb/design-db'
import { createPdfRenderer } from '@mpb/design-pdf'
import { identityMigrations } from '@mpb/identity-db'
import { type NotificationRenderer, NotificationSender } from '@mpb/notifications-core'
import { notificationsMigrations } from '@mpb/notifications-db'
import { createEmailNotificationRenderer } from '@mpb/notifications-templates'
import { orderingMigrations } from '@mpb/ordering-db'
import { Database, type DbConfig, type MigrationSet } from '@mpb/platform-db'
import { createSmtpClient } from '@mpb/platform-mail'
import { pricingMigrations, seedPricingIfEmpty } from '@mpb/pricing-db'
import {
  SampleAgreements,
  SampleCatalog,
  SampleCostSheets,
  SamplePricelist,
  SamplePromoCodes,
  SampleRules,
} from '@mpb/seed'
import { type AppRuntime, Housekeeping } from '@mpb/server-core'
import type { BlobStorage } from '@mpb/shared'
import { type AppServices, assembleApp } from '@mpb/wiring'
import { BlobConfig, MailConfig } from './config-readers.ts'
import { createPostgresAdapters } from './postgres-adapters.ts'
import type { ProdConfig } from './prod-config.ts'

/** Every context's schema (manufacturing is in memory). */
export const migrationSets: readonly MigrationSet[] = [
  identityMigrations,
  customersMigrations,
  catalogMigrations,
  pricingMigrations,
  orderingMigrations,
  artworkMigrations,
  designMigrations,
  notificationsMigrations,
]

/** The assembled platform over PostgreSQL, plus the database it runs on. */
export type PostgresServices = AppServices & { readonly db: Database }

export type PostgresServicesOptions = {
  readonly db: Database
  readonly blobs: BlobStorage
  readonly companyRegistry: CompanyRegistry
  readonly storagePolicy?: ArtworkStoragePolicy | undefined
  readonly notificationRenderer?: NotificationRenderer | undefined
  /** Notifications are only enqueued by the event handlers; the server's dispatcher sends (and retries) them here. */
  readonly notificationSender?: NotificationSender | undefined
}

export async function createPostgresServices(options: PostgresServicesOptions): Promise<PostgresServices> {
  const { db, blobs, companyRegistry } = options
  const app = await assembleApp(createPostgresAdapters(db), {
    blobs,
    storagePolicy: options.storagePolicy ?? ArtworkStoragePolicy.default,
    pdfRenderer: createPdfRenderer(),
    companyRegistry,
    notificationRenderer: options.notificationRenderer ?? createEmailNotificationRenderer(),
    notificationSender: options.notificationSender ?? NotificationSender.logging,
    notificationDispatch: 'Background',
  })
  return { ...app, db }
}

/** Fills an empty catalog and empty pricing, and nothing else: never demo users, staff, customers, orders or artwork.
 * Answers which of the two it filled.
 */
export async function seedCatalogAndPricingIfEmpty(db: Database): Promise<{ catalog: boolean; pricing: boolean }> {
  const catalog = await seedCatalogIfEmpty(db, SampleCatalog.catalog, SampleRules.ruleset)
  const pricing = await seedPricingIfEmpty(db, {
    pricelists: SamplePricelist.defaultPricelists(),
    agreements: SampleAgreements.all,
    promoCodes: SamplePromoCodes.all,
    costSheets: SampleCostSheets.all,
  })
  console.info(`Catalog/pricing bootstrap seeder: catalog=${catalog} pricing=${pricing}`)
  return { catalog, pricing }
}

/** Opens the pool, migrates every schema, wires all services and fills the database with `seed`. The pool is closed
 * again when any of it fails.
 */
export async function openPostgresRuntime(
  config: { readonly db: DbConfig; readonly blobs: BlobConfig },
  options: Omit<PostgresServicesOptions, 'db' | 'blobs'>,
  seed: (services: PostgresServices) => Promise<unknown>,
): Promise<AppRuntime> {
  const blobs = BlobConfig.open(config.blobs)
  const db = await Database.open(config.db, migrationSets)
  try {
    const services = await createPostgresServices({ ...options, db, blobs })
    await seed(services)
    return {
      ...services,
      housekeeping: Housekeeping.standard(services.identity, services.artwork),
      storageLabel: 'postgres',
      readiness: () => db.ping(),
      close: () => db.close(),
    }
  } catch (e) {
    await db.close()
    throw e
  }
}

/** The production runtime: PostgreSQL, the configured blob store, cached ARES lookups, catalog & pricing bootstrap. */
export const createProdRuntime = ({ db, blobs, mail, branding }: ProdConfig): Promise<AppRuntime> =>
  openPostgresRuntime(
    { db, blobs },
    {
      companyRegistry: CompanyRegistry.cached(createAresCompanyRegistry()),
      notificationRenderer: createEmailNotificationRenderer(branding),
      notificationSender: MailConfig.notificationSender(
        mail,
        mail.mode._tag === 'Smtp' ? createSmtpClient(mail.mode.config) : undefined,
      ),
    },
    services => seedCatalogAndPricingIfEmpty(services.db),
  )
