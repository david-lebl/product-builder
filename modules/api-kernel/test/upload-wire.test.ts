import { PartNumber, UploadId, type UploadProgress, UploadTicket } from '@mpb/artwork-core'
import { checkRoundTrip, golden } from '@mpb/golden'
import { Instant } from '@mpb/shared'
import { describe, expect, it } from 'vitest'
import { BeginUploadRequest, HealthStatus, UploadInstruction, UploadReceipt } from '../src/index.ts'

const schemas = { BeginUploadRequest, HealthStatus, UploadInstruction, UploadReceipt }

describe('api-kernel golden values', () => {
  it.each(Object.entries(schemas))('%s round-trips', (name, schema) => {
    expect(checkRoundTrip(`api-kernel/${name}`, schema).mismatches).toEqual([])
  })
})

describe('upload wire types', () => {
  const partsUrl = (id: UploadId) => `/api/v1/storefront/uploads/${id}/parts/`

  it('a through-API ticket becomes the recorded parts instruction', () => {
    const instructions = golden<{ uploadId: string }[]>('api-kernel/UploadInstruction')
    for (const raw of golden<unknown[]>('artwork/UploadTicket').slice(0, 6)) {
      const ticket = UploadTicket.parse(raw)
      const recorded = UploadInstruction.parse(instructions.find(i => i.uploadId === ticket.id))
      expect(UploadInstruction.from(ticket, partsUrl)).toEqual(recorded)
    }
  })

  it('a direct ticket becomes the presigned request itself', () => {
    const request = {
      method: 'PUT',
      url: 'https://store.example/x',
      headers: { 'x-a': '1' },
      expiresAt: Instant.unsafe('2026-01-01T00:00:00Z'),
    } as const
    const id = UploadId.random()
    const ticket = UploadTicket.parse({
      id,
      target: { _tag: 'Direct', request },
      size: 5,
      expiresAt: request.expiresAt,
    })
    expect(UploadInstruction.from(ticket, partsUrl)).toEqual({ kind: 'single', uploadId: id, ...request })
  })

  it('receipts carry the upload progress both ways', () => {
    for (const raw of golden<unknown[]>('api-kernel/UploadReceipt')) {
      const receipt = UploadReceipt.parse(raw)
      expect(UploadReceipt.from(UploadReceipt.progress(receipt))).toEqual(receipt)
    }
    const stored: UploadProgress = { _tag: 'PartStored', id: UploadId.random(), next: PartNumber.unsafe(3) }
    expect(UploadReceipt.progress(UploadReceipt.from(stored))).toEqual(stored)
  })
})
