import { PartNumber } from '@mpb/artwork-core'
import { ConfigurationId } from '@mpb/catalog-core'
import { DesignTemplates, ProductionProfiles } from '@mpb/design-core'
import {
  Address,
  type AsyncResult,
  ByteSize,
  Bytes,
  ComponentKey,
  DesignId,
  Dimension2D,
  EmailAddress,
  NonEmptyString,
  type OrderId,
  Result,
} from '@mpb/shared'
import type { ShowcaseRuntime } from '@mpb/showcase'
import { ArtworkUploadPayload, QuickOrderItem } from '@mpb/storefront-api'
import { mount } from '@mpb/ui-testkit'
import { expect, it } from 'vitest'
import { AdminRoute } from '../src/state/index.ts'
import { OrderDetailView } from '../src/views/index.ts'
import { expectNoMissingCopy, setupBackoffice } from './harness.ts'

/** The smallest valid PNG: one pixel. */
const png = Uint8Array.from(
  atob('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVQI12P4z8AAAAMBAQAY3Y2wAAAAAElFTkSuQmCC'),
  c => c.charCodeAt(0),
)
const must = async <A, E>(answer: AsyncResult<A, E>): Promise<A> => Result.orThrow(await answer)
const nes = NonEmptyString.unsafe

/** A guest orders stickers designed in the Design Studio. */
async function orderStudioSticker({ storefront }: ShowcaseRuntime): Promise<OrderId> {
  const { token } = (await storefront.startSession()).session
  const designId = DesignId.unsafe('design-ui-stk')
  const document = DesignTemplates.blank({ language: 'En', year: 2027 }, 'Sticker')
  await must(storefront.createDesign(token, designId, nes('Studio Sticker'), document))
  const ticket = await must(storefront.beginUpload(token, 'Original', nes('preview.png'), ByteSize.bytes(png.length)))
  await must(storefront.receiveUpload(token, ticket.id, PartNumber.First, Bytes.streamOf(png)))
  const artwork = await must(
    storefront.uploadDraftArtwork(
      token,
      ComponentKey.Main,
      Dimension2D.unsafeMm(80, 80),
      undefined,
      ArtworkUploadPayload.make({
        file: { original: ticket.id },
        bleedMm: 2,
        colorSpace: 'RGB',
        pageCount: 1,
        designId,
      }),
    ),
  )
  const stickers = Object.values((await storefront.getCatalog()).categories).find(c => c.id === 'cat-stickers')!
  const preset = stickers.presets[0]!
  const source = {
    _tag: 'QuickSingleLine' as const,
    item: QuickOrderItem.make({
      cmd: {
        configurationId: ConfigurationId.unsafe('cfg-ui-stk'),
        categoryId: stickers.id,
        components: preset.components,
        specs: preset.defaultSpecs,
      },
      currency: 'CZK',
      artworkIds: { main: artwork.id },
    }),
  }
  const options = await must(storefront.getCheckoutOptions(token, source, 'CZK'))
  const confirmation = await must(
    storefront.submitCheckout(token, {
      source,
      customer: {
        segment: 'Individual',
        fullName: nes('Guest Designer'),
        email: EmailAddress.unsafe('guest@example.com'),
        language: 'En',
      },
      billingAddress: Address.parse({ street: 'Main 1', city: 'Prague', postalCode: '11000', countryCode: 'CZ' }),
      deliveryChoice: { _tag: 'ShopPickup', locationId: options.deliveryOptions.find(o => o.isPickup)!.id },
      paymentMethod: 'BankTransferQR',
    }),
  )
  return confirmation.order.id
}

it('Design Studio orders get their manufacturing PDF in the background; staff generate & download more (EN & CS)', async () => {
  const downloads: [string, string, number][] = []
  const { runtime, state } = await setupBackoffice('admin@printshop.cz', {
    onDownloadBytes: (name, type, bytes) => downloads.push([name, type, bytes.length]),
  })
  const orderId = await orderStudioSticker(runtime)
  await state.navigate(AdminRoute.OrderDetail(orderId), { syncHash: false })
  const page = mount(() => <OrderDetailView state={state} />)
  expect(state.selectedOrderSnapshots()).toHaveLength(1)
  expect(state.selectedOrderProductionOutputs()).toMatchObject([{ status: { _tag: 'Queued' } }])
  expect(page.html).toContain('Queued')
  expectNoMissingCopy(page.html)

  expect(await runtime.production.processQueued()).toEqual({ processed: 1, ready: 1, failed: 0 })
  await page.clickText('button', 'Refresh status')
  expect(state.selectedOrderProductionOutputs()).toMatchObject([
    { ripProvider: 'RasterLink', status: { _tag: 'Ready' } },
  ])
  expect(page.html).toContain('Manufacturing PDF (RIP)')
  expect(page.html).toContain('Mimaki RasterLink')
  expectNoMissingCopy(page.html)

  const goSign = ProductionProfiles.SummaGoSignSplit.id
  await page.fill('select', goSign)
  await page.clickText('button', 'Generate')
  const outputs = state.selectedOrderProductionOutputs()
  expect(outputs).toHaveLength(2)
  expect(outputs.find(o => o.profileId === goSign)?.files.map(f => f.role)).toEqual(['Print', 'Cut'])

  state.setLanguage('Cs')
  expect(page.html).toContain('Výrobní PDF (RIP)')
  await page.clickText('button', 'Stáhnout ořezové PDF')
  expect(downloads).toEqual([[expect.stringMatching(/-cut\.pdf$/), 'application/pdf', expect.any(Number)]])
  expect(downloads[0]![2]).toBeGreaterThan(100)
  expectNoMissingCopy(page.html)
})
