import { checkRoundTrip, golden, goldenFiles } from '@mpb/golden'
import { describe, expect, it } from 'vitest'
import type { z } from 'zod'
import * as Artwork from '../src/index.ts'

const types = goldenFiles('artwork').filter(name => !name.endsWith('.messages'))
const schemas = Artwork as unknown as Record<string, z.ZodType>

describe('artwork golden values', () => {
  it.each(types)('%s round-trips', name => {
    expect(checkRoundTrip(`artwork/${name}`, schemas[name]!).mismatches).toEqual([])
  })
  it('error messages match', () => {
    for (const { value, message } of golden<{ value: unknown; message: string }[]>('artwork/ArtworkError.messages'))
      expect(Artwork.ArtworkError.message(Artwork.ArtworkError.parse(value))).toBe(message)
  })
})
