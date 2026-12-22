import { join } from 'node:path'
import { createIdentityService, type IdentityService, type IdentityServiceDeps } from '@mpb/identity-core'
import type { IdentityRepositories } from '@mpb/identity-core/ports'
import { type Database, migrationSet } from '@mpb/platform-db'
import { createPostgresIdentityRepositories } from './identity-repositories.ts'
import { createSecureTokenGenerator } from './secure-token-generator.ts'

export { createPostgresIdentityRepositories, createSecureTokenGenerator }

export const identityMigrations = migrationSet(
  'identity',
  join(import.meta.dirname, '../migrations'),
  'V1__identity.sql',
)

/** `IdentityService` on PostgreSQL with cryptographically secure tokens. */
export const createPostgresIdentityService = (
  db: Database,
  deps: Omit<IdentityServiceDeps, keyof IdentityRepositories | 'tokens'>,
): IdentityService =>
  createIdentityService({ ...deps, ...createPostgresIdentityRepositories(db), tokens: createSecureTokenGenerator() })
