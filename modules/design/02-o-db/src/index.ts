import { join } from 'node:path'
import type { DesignServices, PdfRenderer } from '@mpb/design-core'
import { createDesignProductionService, createDesignService, type DesignRepositories } from '@mpb/design-core/ports'
import { type Database, migrationSet } from '@mpb/platform-db'
import type { BlobStorage, EventBus } from '@mpb/shared'
import { createPostgresDesignAssetRepository } from './asset-repository.ts'
import { createPostgresProductionOutputRepository } from './output-repository.ts'
import { createPostgresDesignRepository } from './project-repository.ts'
import { createPostgresDesignSnapshotRepository } from './snapshot-repository.ts'

export const designMigrations = migrationSet('design', join(import.meta.dirname, '../migrations'), 'V1__design.sql')

export const createPostgresDesignRepositories = (db: Database): DesignRepositories => ({
  projects: createPostgresDesignRepository(db),
  assets: createPostgresDesignAssetRepository(db),
  snapshots: createPostgresDesignSnapshotRepository(db),
  outputs: createPostgresProductionOutputRepository(db),
})

/** The design services over PostgreSQL; the stub PDF renderer unless `renderer` is given. */
export function createPostgresDesignServices(deps: {
  db: Database
  blobs: BlobStorage
  events?: EventBus | undefined
  renderer?: PdfRenderer | undefined
}): DesignServices {
  const repositories = createPostgresDesignRepositories(deps.db)
  return {
    designs: createDesignService({ ...repositories, ...deps }),
    production: createDesignProductionService({ ...repositories, ...deps }),
  }
}
