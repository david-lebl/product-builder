import { join } from 'node:path'
import { type CustomerService, createCustomerService } from '@mpb/customers-core'
import { type Database, migrationSet } from '@mpb/platform-db'
import type { EventBus } from '@mpb/shared'
import { createPostgresCustomerRepository } from './customer-repository.ts'

export { createPostgresCustomerRepository }

export const customersMigrations = migrationSet(
  'customers',
  join(import.meta.dirname, '../migrations'),
  'V1__customers.sql',
)

/** `CustomerService` backed by PostgreSQL. */
export const createPostgresCustomerService = (db: Database, eventBus: EventBus): CustomerService =>
  createCustomerService({ repository: createPostgresCustomerRepository(db), eventBus })
