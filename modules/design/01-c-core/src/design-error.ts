import { absurd, DesignId, DesignSnapshotId, tagged, variant } from '@mpb/shared'
import { z } from 'zod'
import { AssetId, ProductionOutputId, ProductionProfileId } from './ids.ts'
import { ProductionFileRole } from './production.ts'

const designError = tagged(
  variant('NotFound', { id: DesignId }),
  variant('AlreadyExists', { id: DesignId }),
  variant('AccessDenied', { id: DesignId }),
  variant('RevisionConflict', { id: DesignId, expected: z.int(), actual: z.int() }),
  variant('NotEditable', { id: DesignId }),
  variant('InvalidDocument', { errors: z.array(z.string()) }),
  variant('InvalidName', { name: z.string() }),
  variant('PendingAssetUploads', { designId: DesignId, assetIds: z.array(AssetId) }),
  variant('AssetNotFound', { assetId: AssetId }),
  variant('SnapshotNotFound', { snapshotId: DesignSnapshotId }),
  variant('ProfileNotFound', { profileId: ProductionProfileId }),
  variant('OutputNotFound', { outputId: ProductionOutputId }),
  variant('OutputFileNotFound', { outputId: ProductionOutputId, role: ProductionFileRole }),
  variant('StorageUnavailable', { detail: z.string() }),
)
export type DesignError = z.infer<typeof designError>
export const DesignError = Object.assign(designError, {
  message: (e: DesignError): string => {
    switch (e._tag) {
      case 'NotFound':
        return `Design '${e.id}' not found`
      case 'AlreadyExists':
        return `Design '${e.id}' already exists`
      case 'AccessDenied':
        return `Design '${e.id}' belongs to someone else`
      case 'RevisionConflict':
        return `Design '${e.id}' was changed elsewhere (expected revision ${e.expected}, found ${e.actual})`
      case 'NotEditable':
        return `Design '${e.id}' was already submitted and can no longer be edited`
      case 'InvalidDocument':
        return `Invalid design: ${e.errors.join('; ')}`
      case 'InvalidName':
        return 'Design name must be 1–120 characters'
      case 'PendingAssetUploads':
        return `Design '${e.designId}' still has ${e.assetIds.length} photo(s) not uploaded to the server`
      case 'AssetNotFound':
        return `Design asset '${e.assetId}' not found`
      case 'SnapshotNotFound':
        return `Design snapshot '${e.snapshotId}' not found`
      case 'ProfileNotFound':
        return `Production profile '${e.profileId}' not found`
      case 'OutputNotFound':
        return `Production output '${e.outputId}' not found`
      case 'OutputFileNotFound':
        return `Production output '${e.outputId}' has no ${ProductionFileRole.fileSlug(e.role)} file`
      case 'StorageUnavailable':
        return `Design storage is unavailable: ${e.detail}`
      default:
        return absurd(e)
    }
  },
})
