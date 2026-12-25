import { createMemoryIdentityService } from '@mpb/identity-memory'
import { createEventBus, inMemoryBlobStorage, Result, Sha256 } from '@mpb/shared'
import { describe, expect, it } from 'vitest'
import { artworkFiles } from '../src/artwork-files.ts'
import { SampleArtworks, SampleCustomers, SampleIdentity, SampleSeedOrders } from '../src/index.ts'

describe('demo data', () => {
  it('brings exactly the files its artworks reference, byte for byte', async () => {
    const referenced = SampleArtworks.submissions.flatMap(s =>
      s.revisions.flatMap(({ file: { original, preview } }) => (preview ? [original, preview] : [original])),
    )
    expect(artworkFiles.map(f => f.key).sort()).toEqual(referenced.map(f => f.key).sort())
    for (const file of referenced) {
      const bytes = new TextEncoder().encode(artworkFiles.find(f => f.key === file.key)?.text)
      expect([bytes.length, Sha256.digest(bytes)], file.key).toEqual([file.size, file.sha256])
    }
    const blobs = inMemoryBlobStorage()
    Result.orThrow(await SampleArtworks.seedFiles(blobs))
    expect(await SampleArtworks.seedFiles(blobs), 'idempotent').toMatchObject({ ok: true })
  })

  it('links artworks and registered customers of the demo orders to existing ones', () => {
    const artworks = new Set<string>(SampleArtworks.submissions.map(a => a.id))
    const customers = new Set<string>(SampleCustomers.all.map(c => c.id))
    expect(SampleSeedOrders.initialOrders).toHaveLength(4)
    for (const { customer, lines } of SampleSeedOrders.initialOrders) {
      if (customer.customerId) expect(customers).toContain(customer.customerId)
      for (const id of lines.flatMap(l => Object.values(l.artworkIds))) expect(artworks).toContain(id)
    }
  })

  it('registers the demo logins once', async () => {
    const identity = createMemoryIdentityService({
      customerLookup: { resolveCustomer: async () => undefined },
      otpDelivery: { sendOtp: async () => {} },
      eventBus: createEventBus(),
    })
    expect(await SampleIdentity.registerDemoCredentials(identity)).toBeGreaterThan(SampleIdentity.demoStaff.length)
    expect(await SampleIdentity.registerDemoCredentials(identity)).toBe(0)
  })
})
