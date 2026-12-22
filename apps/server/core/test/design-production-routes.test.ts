import { BlobPaths } from '@mpb/api-kernel'
import { ArtworkSubmissionView } from '@mpb/artwork-core'
import { ConfigurationId, ProductCatalog } from '@mpb/catalog-core'
import {
  AssetStorage,
  DesignAssetRecord,
  DesignElement,
  DesignIds,
  DesignOps,
  DesignSnapshot,
  DesignTemplates,
  ElementContent,
  Placement,
  ProductionOutput,
  ProductionProfile,
  ProductionProfiles,
} from '@mpb/design-core'
import { Sha256 } from '@mpb/shared'
import { CheckoutConfirmation, CheckoutOptionsView, QuickOrderItem } from '@mpb/storefront-api'
import { StorefrontTranslators } from '@mpb/storefront-core'
import { expect, it } from 'vitest'
import type { HttpAnswer } from '../src/testing.ts'
import { guestSession, serveShowcase, storefront, upload } from './support.ts'

const admin = (path: string) => `/api/v1/admin${path}`
/** The smallest valid PNG: one pixel. */
const onePixel = 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVQI12P4z8AAAAMBAQAY3Y2wAAAAAElFTkSuQmCC'
const png = Buffer.from(onePixel, 'base64')
const answered = (reply: HttpAnswer, status = 200): HttpAnswer => {
  expect(reply.status, reply.text).toBe(status)
  return reply
}

it('design sync, private photos, checkout with automatic print PDF, multi-RIP downloads, customer isolation', async () => {
  const server = await serveShowcase()
  const { call, rt } = server

  // 1. A guest creates a design and uploads its photo.
  const guest = await guestSession(server)
  const sha256 = Sha256.digest(png)
  const assetId = DesignAssetRecord.idForSha256(sha256)
  const localPhoto = {
    id: assetId,
    fileName: 'logo.png',
    mimeType: 'image/png',
    pixelWidth: 1000,
    pixelHeight: 1000,
    sizeBytes: png.length,
    sha256,
    storage: AssetStorage.DeviceOnly,
  }
  const blank = DesignTemplates.blank({ language: 'En', year: 2027 }, 'Sticker')
  const localDesign = DesignOps.addElement(
    DesignOps.addAsset(blank, localPhoto),
    blank.pages[0]!.id,
    DesignElement.make(DesignIds.freshElementId(blank), Placement.make(10, 10, 60, 60), ElementContent.Image(assetId)),
  )
  const design = { id: 'design-e2e-sticker', name: 'Die-Cut Logo Sticker' }
  const created = answered(
    await call(storefront('/designs'), { token: guest, body: { ...design, document: localDesign } }),
  ).json<{ revision: number }>()

  const photoUpload = await upload(server, guest, png, { fileName: 'logo.png', purpose: 'DesignAsset' })
  const photo = DesignAssetRecord.parse(
    answered(
      await call(storefront('/designs/assets'), {
        token: guest,
        body: { uploadId: photoUpload, pixelWidth: 1000, pixelHeight: 1000 },
      }),
    ).json(),
  )
  const known = answered(await call(storefront('/designs/assets/check'), { token: guest, body: { sha256s: [sha256] } }))
  expect(known.json<{ assets: { id: string }[] }>().assets.map(a => a.id)).toEqual([photo.id])
  expect((await call(BlobPaths.download(photo.storageKey))).status).toBe(404)

  // 2. Signing in moves the design and its photo to the customer, who sees both on any device.
  const login = answered(
    await call(storefront('/auth/login'), {
      token: guest,
      body: { email: 'jan@printshoppro.cz', password: 'demo1234' },
    }),
  )
  const customer = login.json<{ session: { session: { token: string } } }>().session.session.token
  expect(answered(await call(storefront('/designs'), { token: customer })).text).toContain(design.id)
  const photoUrl = storefront(`/designs/assets/${photo.id}`)
  expect(answered(await call(photoUrl, { token: customer })).body.equals(png)).toBe(true)
  expect((await call(photoUrl)).status).toBe(401)

  // 3. The design becomes the artwork of an order; its photo must be uploaded first.
  const proof = await upload(server, customer, png, { fileName: 'sticker-preview.png' })
  const artwork = ArtworkSubmissionView.parse(
    answered(
      await call(storefront('/artwork/drafts'), {
        token: customer,
        body: {
          componentKey: 'main',
          expectedTrimSize: { width: '80', height: '80' },
          payload: {
            file: { original: proof },
            resolutionDpi: 300,
            bleedMm: 2,
            colorSpace: 'RGB',
            fontsEmbedded: true,
            pageCount: 1,
            designId: design.id,
          },
        },
      }),
    ).json(),
  )
  expect(artwork.source).toEqual({ _tag: 'DesignStudio', designId: design.id })

  const catalog = ProductCatalog.parse(answered(await call(storefront('/catalog'))).json())
  const stickers = Object.values(catalog.categories).find(c => c.id === 'cat-stickers')!
  const item = QuickOrderItem.make({
    cmd: StorefrontTranslators.presetToConfigureCmd(
      ConfigurationId.unsafe('cfg-e2e-stk'),
      stickers.id,
      stickers.presets[0]!,
    ),
    currency: 'CZK',
    artworkIds: { main: artwork.id },
  })
  const source = { _tag: 'QuickSingleLine', item }
  const options = CheckoutOptionsView.parse(
    answered(
      await call(storefront('/checkout/options'), { token: customer, body: { source, currency: 'CZK' } }),
    ).json(),
  )
  const checkout = {
    source,
    customer: { segment: 'Business', fullName: 'Jan Novak', email: 'jan@printshoppro.cz', language: 'En' },
    billingAddress: { street: 'Main 1', city: 'Prague', postalCode: '11000', countryCode: 'CZ' },
    deliveryChoice: { _tag: 'ShopPickup', locationId: options.deliveryOptions.find(o => o.isPickup)!.id },
    paymentMethod: 'BankTransferQR',
  }
  const blocked = await call(storefront('/checkout'), { token: customer, body: checkout })
  expect([blocked.status, blocked.text]).toEqual([409, expect.stringContaining('PendingAssetUploads')])

  const document = { ...localDesign, assets: [{ ...localPhoto, storage: AssetStorage.Uploaded(photo.storageKey) }] }
  answered(
    await call(storefront(`/designs/${design.id}`), {
      method: 'PUT',
      token: customer,
      body: { expectedRevision: created.revision + 1, name: design.name, document },
    }),
  )
  const { order } = CheckoutConfirmation.parse(
    answered(await call(storefront('/checkout'), { token: customer, body: checkout })).json(),
  )

  // 4. Staff see the frozen snapshot and the queued Mimaki RasterLink output, rendered outside the checkout request.
  const staffLogin = answered(
    await call(admin('/auth/login'), { body: { email: 'admin@printshop.cz', password: 'staff1234' } }),
  )
  const staff = staffLogin.json<{ session: { token: string } }>().session.token
  const profiles = ProductionProfile.array().parse(
    answered(await call(admin('/production-profiles'), { token: staff })).json(),
  )
  expect(profiles.map(p => p.ripProvider)).toEqual(expect.arrayContaining(['RasterLink', 'GoSign']))
  const snapshots = DesignSnapshot.array().parse(
    answered(await call(admin(`/orders/${order.id}/design-snapshots`), { token: staff })).json(),
  )
  expect(snapshots.map(s => s.designId)).toEqual([design.id])
  const outputs = async () =>
    ProductionOutput.array().parse(
      answered(await call(admin(`/orders/${order.id}/production-outputs`), { token: staff })).json(),
    )
  expect(await outputs()).toMatchObject([{ ripProvider: 'RasterLink', status: { _tag: 'Queued' }, files: [] }])
  expect(await rt.production.processQueued()).toEqual({ processed: 1, ready: 1, failed: 0 })
  const [automatic, ...others] = await outputs()
  expect(others).toEqual([])
  expect(automatic).toMatchObject({ ripProvider: 'RasterLink', status: { _tag: 'Ready' } })

  // 5. Neither customers nor public blob URLs give the print PDFs away.
  const file = (output: ProductionOutput, role: string) => admin(`/production-outputs/${output.id}/files/${role}`)
  expect((await call(BlobPaths.download(automatic!.files[0]!.blobKey))).status).toBe(404)
  expect((await call(file(automatic!, 'Combined'), { token: customer })).status).toBe(403)
  expect((await call(file(automatic!, 'Combined'))).status).toBe(401)

  // 6. Staff render again for Summa GoSign (separate print and cut files) and download both.
  const split = ProductionOutput.parse(
    answered(
      await call(admin(`/orders/${order.id}/production-outputs`), {
        token: staff,
        body: { snapshotId: snapshots[0]!.id, profileId: ProductionProfiles.SummaGoSignSplit.id },
      }),
    ).json(),
  )
  expect(split.files.map(f => f.role)).toEqual(['Print', 'Cut'])
  for (const role of ['Print', 'Cut']) {
    const pdf = answered(await call(file(split, role), { token: staff }))
    expect(pdf.text).toMatch(/^%PDF-1\.4/)
    expect(pdf.headers).toMatchObject({
      'content-type': 'application/pdf',
      'content-disposition': expect.stringContaining('attachment'),
    })
  }
})
