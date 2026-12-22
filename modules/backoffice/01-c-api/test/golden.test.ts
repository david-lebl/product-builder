import { checkRoundTrip, golden } from '@mpb/golden'
import { describe, expect, it } from 'vitest'
import {
  BackofficeDashboardSummary,
  BackofficeError,
  CustomerDetailView,
  MarginSimulationCmd,
  MarginSimulationResult,
  StaffArtworkUploadPayload,
  StaffAuthResult,
  StoreDeliverySettingsView,
} from '../src/index.ts'

const types = {
  BackofficeDashboardSummary,
  BackofficeError,
  CustomerDetailView,
  MarginSimulationCmd,
  MarginSimulationResult,
  StaffArtworkUploadPayload,
  StaffAuthResult,
  StoreDeliverySettingsView,
}

describe('backoffice golden values', () => {
  it.each(Object.entries(types))('%s round-trips', (name, schema) => {
    expect(checkRoundTrip(`backoffice/${name}`, schema).mismatches).toEqual([])
  })
  it('error messages match', () => {
    for (const { value, message } of golden<{ value: unknown; message: string }[]>(
      'backoffice/BackofficeError.messages',
    ))
      expect(BackofficeError.message(BackofficeError.parse(value))).toBe(message)
  })
})
