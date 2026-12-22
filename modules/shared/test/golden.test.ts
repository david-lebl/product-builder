import { checkRoundTrip, golden } from '@mpb/golden'
import { describe, expect, it } from 'vitest'
import * as Shared from '../src/index.ts'

const types = [
  'Address',
  'ArtworkId',
  'BlobKey',
  'ByteSize',
  'ComponentKey',
  'ContentRejection',
  'Currency',
  'CustomerSegment',
  'CustomerTier',
  'Dimension2D',
  'EmailAddress',
  'FileFormat',
  'Grams',
  'Language',
  'LocalizedString',
  'ManufacturingSpeed',
  'MediaType',
  'Money',
  'NonEmptyString',
  'NonNegativeMm',
  'OrderId',
  'PaperWeight',
  'Percentage',
  'PositiveMm',
  'PresignedRequest',
  'Quantity',
  'Sha256Digest',
  'Shopper',
  'SquareMeters',
  'TaxRate',
  'TransferMethod',
  'VerifiedContent',
  'Version',
  'VersionCount',
] as const

describe('shared golden values', () => {
  it.each(types)('%s round-trips', name => {
    expect(checkRoundTrip(`shared/${name}`, Shared[name]).mismatches).toEqual([])
  })
  it('rejection messages match', () => {
    for (const { value, message } of golden<{ value: Shared.ContentRejection; message: string }[]>(
      'shared/ContentRejection.messages',
    ))
      expect(Shared.ContentRejection.message(value)).toBe(message)
  })
})
