import { readFile } from 'node:fs/promises'
import { join } from 'node:path'
import { SampleCompanyRegistry } from '@mpb/demo-data'
import type { OrderStatus } from '@mpb/ordering-core'
import { createLocalFileBlobStorage } from '@mpb/platform-blob'
import { Database } from '@mpb/platform-db'
import { createPostgresServices, migrationSets, type PostgresServices } from '@mpb/server-prod'
import { Dimension2D, NonEmptyString } from '@mpb/shared'
import { ArtworkUploadPayload } from '@mpb/storefront-api'
import { BrowserPickedFile, FileSlicer, UploadTransport } from '@mpb/ui-files'
import { expect, it } from 'vitest'
import { seedDemoDataIfEmpty } from '../src/index.ts'
import { adminEmail, businessCards, buyNow, freshDatabase, must, staffPassword, tempDir } from './support.ts'

const pdf = new TextEncoder().encode('%PDF-1.7\n%%EOF')
const inProduction: OrderStatus = { _tag: 'InProduction' }

/** Runs `f` on services wired over a pool of their own, like one run of the server. */
async function withServices<A>(url: string, blobDir: string, f: (s: PostgresServices) => Promise<A>): Promise<A> {
  const db = await Database.open({ url }, migrationSets)
  try {
    const blobs = createLocalFileBlobStorage(blobDir)
    const services = await createPostgresServices({ db, blobs, companyRegistry: SampleCompanyRegistry.registry })
    await seedDemoDataIfEmpty(services)
    return await f(services)
  } finally {
    await db.close()
  }
}

it('serves the facades from a seeded database, and all state survives a restart', async () => {
  const url = await freshDatabase()
  const blobDir = await tempDir()

  const first = await withServices(url, blobDir, async ({ storefront: sf, backoffice: bo }) => {
    const { token: admin } = (await must(bo.loginStaff(adminEmail, staffPassword))).session
    const seeded = await must(bo.listOrders(admin))
    const cmd = businessCards(await sf.getCatalog(), 'cfg-pg')
    await must(sf.configureAndQuote(cmd, 'CZK'))
    const { token: guest } = (await sf.startSession()).session
    const upload = await must(
      UploadTransport.ofStorefront(sf, FileSlicer.inMemory).upload(
        guest,
        'Original',
        BrowserPickedFile.inMemory('front.pdf', pdf),
        () => {},
      ),
    )
    const draft = await must(
      sf.uploadDraftArtwork(
        guest,
        cmd.components[0]!.key,
        Dimension2D.unsafeMm(90, 50),
        2,
        ArtworkUploadPayload.make({ file: { original: upload } }),
      ),
    )
    const { order } = await must(sf.submitCheckout(guest, buyNow(cmd, 'Tereza Persistent', 'tereza@example.cz')))
    await must(bo.acceptOrder(admin, order.id))
    await must(bo.advanceOrderStage(admin, order.id, inProduction))
    const noted = await must(bo.addOrderInternalNote(admin, order.id, NonEmptyString.unsafe('persist me')))
    return {
      orderId: order.id,
      history: noted.statusHistory,
      artworkKey: draft.revisions.at(-1)!.file.original.key,
      seededOrders: seeded.length,
      guest,
    }
  })
  expect(first.seededOrders).toBe(4)
  // Ids that survive restarts come from platform.id_sequence, which starts at 10000.
  expect(Number(first.orderId.replace(/^ord-/, ''))).toBeGreaterThanOrEqual(10_000)

  await withServices(url, blobDir, async ({ storefront, backoffice, notifications }) => {
    const { token: admin } = (await must(backoffice.loginStaff(adminEmail, staffPassword))).session
    const order = await must(backoffice.getOrder(admin, first.orderId))
    expect(order.status).toEqual(inProduction)
    expect(order.statusHistory).toEqual(first.history)
    expect(order.internalNotes.map(n => n.text)).toContain('persist me')
    // The seeder did nothing this time.
    expect(await must(backoffice.listOrders(admin))).toHaveLength(5)
    expect((await must(storefront.currentSession(first.guest))).session.subject._tag).toBe('Guest')

    // Notifications queued before the restart are sent after it.
    expect(await notifications.dispatchDue()).toMatchObject({ sent: 2, failed: 0 })
    const mails = await notifications.listForOrder(first.orderId)
    expect(new Set(mails.map(m => m.kind))).toEqual(new Set(['OrderReceived', 'OrderAccepted']))
    for (const mail of mails) expect(mail).toMatchObject({ channel: 'Email', status: 'Sent' })
  })
  expect(new Uint8Array(await readFile(join(blobDir, first.artworkKey)))).toEqual(pdf)
}, 300_000)
