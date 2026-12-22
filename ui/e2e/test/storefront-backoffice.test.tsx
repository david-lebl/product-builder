import { ProductDimensions } from '@mpb/catalog-core'
import { EmailAddress, type Language, NonEmptyString, type OrderId, Result } from '@mpb/shared'
import { createShowcaseRuntime, type ShowcaseRuntime } from '@mpb/showcase'
import { AdminRoute, adminBundles, BackofficeApp, BackofficeState } from '@mpb/ui-backoffice'
import { configuratorBundles } from '@mpb/ui-configurator'
import { type BlobLinks, FileSlicer, UploadTransport } from '@mpb/ui-files'
import type { AppI18n } from '@mpb/ui-kit'
import { demoPrintReadyFile, Languages } from '@mpb/ui-shared'
import { AppRoute, StorefrontApp, StorefrontState, storefrontBundles } from '@mpb/ui-storefront'
import { mount } from '@mpb/ui-testkit'
import { describe, expect, it } from 'vitest'

const links: BlobLinks = { url: key => `/test-blobs/${key}` }

/** The unified demo's bundles: shared + configurator + storefront + backoffice. */
const unifiedI18n = (): AppI18n<Language> => Languages.init('En', configuratorBundles, storefrontBundles, adminBundles)

const storefrontOver = ({ storefront: client }: ShowcaseRuntime, i18n: AppI18n<Language>, initialRoute?: AppRoute) =>
  StorefrontState.init(client, i18n, {
    uploads: UploadTransport.ofStorefront(client, FileSlicer.inMemory),
    blobLinks: links,
    initialRoute,
  })

const backofficeOver = (
  { backoffice: client }: ShowcaseRuntime,
  i18n: AppI18n<Language>,
  onDataMutated?: () => unknown,
) =>
  BackofficeState.init({
    client,
    i18n,
    uploads: UploadTransport.ofBackoffice(client, FileSlicer.inMemory),
    blobLinks: links,
    onDataMutated,
  })

const signInStaff = async (state: BackofficeState) =>
  expect((await state.login('manager@printshop.cz', 'staff1234')).ok).toBe(true)

function expectNoMissingCopy(html: string): void {
  expect(html).not.toContain('‹')
  expect(html).not.toContain('›')
}

/** Flows spanning apps over ONE in-memory showcase runtime (as in the unified demo): storefront orders landing in the
 * backoffice and backoffice changes reflecting back on the storefront.
 */
describe('Unified storefront ↔ backoffice', () => {
  it('an order placed in the shop lands in order intake, flows to Completed, and the customer sees it', async () => {
    const rt = await createShowcaseRuntime()
    const i18n = unifiedI18n()

    // 1. The customer signs in, attaches artwork and orders on account.
    const shop = await storefrontOver(rt, i18n, AppRoute.Builder())
    await shop.completeAuth(
      Result.orThrow(
        await rt.storefront.loginWithPassword(
          shop.sessionToken(),
          EmailAddress.unsafe('jan@printshoppro.cz'),
          NonEmptyString.unsafe('demo1234'),
        ),
      ),
    )
    const initial = shop.configurator.draft()
    const { key } = initial.components[0]!
    shop
      .draftArtworkZone(key)
      .pick(demoPrintReadyFile(key, ProductDimensions.finishedBoundingBox(initial.specs.dimensions)))
    await shop.settled()
    expect(shop.draftArtworkZone(key).state()).toEqual({ _tag: 'Done' })
    const draft = shop.configurator.draft()
    expect(draft.artworks[key]).toBeDefined()
    shop.configurator.productionNote.set('Logo side is the front')
    await shop.addDraftToCart(draft)
    expect(shop.configurator.productionNote()).toBe('')
    await shop.startCartCheckout()
    const checkout = shop.checkoutSession()!
    checkout.selectedPay.set('InvoiceOnAccount')
    await checkout.submitOrder()
    const placed = checkout.confirmationRef()!.order
    expect(placed.lines[0]!.productionNote).toBe('Logo side is the front')

    // 2. Staff on the SAME runtime see it, accept → hold → resume → complete it.
    const staff = await backofficeOver(rt, i18n)
    await signInStaff(staff)
    await staff.navigate(AdminRoute.Orders)
    expect(staff.orders().map(o => o.id)).toContain(placed.id)
    const id: OrderId = placed.id
    await staff.navigate(AdminRoute.OrderDetail(id))
    expect(staff.selectedOrderArtwork()).toMatchObject([
      { componentKey: key, latestRevision: { file: { original: { format: 'pdf' } } } },
    ])
    await staff.acceptOrder(id, 'Specs verified')
    await staff.putOrderOnHold(id, 'Waiting for Pantone match')
    await staff.resumeOrderFromHold(id, 'Pantone confirmed')
    await staff.advanceOrderStage(id, { _tag: 'InProduction' }, 'Press #1')
    await staff.advanceOrderStage(id, { _tag: 'ReadyForDispatch' })
    await staff.advanceOrderStage(id, { _tag: 'Dispatched' })
    await staff.advanceOrderStage(id, { _tag: 'Completed' })
    await staff.addOrderNote(id, 'Customer confirmed delivery')
    const completed = staff.selectedOrder()!
    expect(completed.status._tag).toBe('Completed')
    expect(completed.internalNotes.map(n => n.text)).toContain('Customer confirmed delivery')
    expect(completed.statusHistory.length).toBeGreaterThanOrEqual(7)

    // 3. The order's page shows it all, and the customer sees it completed.
    const page = mount(() => <BackofficeApp state={staff} />)
    for (const copy of [placed.orderNumber, 'Customer confirmed delivery', 'Status Audit Trail'])
      expect(page.html).toContain(copy)
    expectNoMissingCopy(page.html)
    shop.refreshOrders()
    await shop.settled()
    expect(shop.orders().find(o => o.id === id)?.status._tag).toBe('Completed')
    shop.close()
  })

  it('catalog availability switched in the backoffice shows live in the shop (EN & CS)', async () => {
    const rt = await createShowcaseRuntime()
    const i18n = unifiedI18n()
    const shop = await storefrontOver(rt, i18n)
    const staff = await backofficeOver(rt, i18n, () => {
      shop.refreshCatalog()
      return shop.settled()
    })
    const shopPage = mount(() => <StorefrontApp state={shop} />)
    const page = mount(() => <BackofficeApp state={staff} />)
    await signInStaff(staff)
    await staff.navigate(AdminRoute.Catalog)
    const before = staff.catalog()!
    const listed = () => shop.listingsRef().map(l => l.categoryId)
    expect(listed()).toHaveLength(15)

    // A disabled showcase listing disappears though its category stays enabled …
    const showcase = Object.values(before.showcases)[0]!
    await staff.upsertShowcaseListing({ ...showcase, enabled: false })
    expect(listed()).toHaveLength(14)
    expect(listed()).not.toContain(showcase.categoryId)
    // … and so does the showcase of a disabled category.
    const category = Object.values(before.categories).find(c => c.id !== showcase.categoryId)!
    await staff.upsertCategory({ ...category, enabled: false })
    expect(listed()).toHaveLength(13)
    expect(listed()).not.toContain(category.id)
    expect(shopPage.html).not.toContain(category.id)

    const material = Object.values(before.materials)[0]!
    const finish = Object.values(before.finishes)[0]!
    const method = Object.values(before.printingMethods)[0]!
    const rule = staff.ruleset()!.rules[0]!
    await staff.upsertMaterial({ ...material, enabled: false })
    await staff.upsertFinish({ ...finish, enabled: false })
    await staff.upsertPrintingMethod({ ...method, enabled: false })
    await staff.upsertRule({ ...rule, enabled: false })
    const after = staff.catalog()!
    expect(after.categories[category.id]!.enabled).toBe(false)
    expect(after.materials[material.id]!.enabled).toBe(false)
    expect(after.finishes[finish.id]!.enabled).toBe(false)
    expect(after.printingMethods[method.id]!.enabled).toBe(false)
    expect(after.showcases[showcase.categoryId]!.enabled).toBe(false)
    expect(staff.ruleset()!.rules.find(r => r.id === rule.id)!.enabled).toBe(false)

    for (const copy of ['Enabled', 'Disabled', 'Availability']) expect(page.html).toContain(copy)
    expectNoMissingCopy(page.html)
    staff.setLanguage('Cs')
    for (const copy of ['Aktivní', 'Neaktivní', 'Dostupnost']) expect(page.html).toContain(copy)
    expectNoMissingCopy(page.html)

    await staff.upsertShowcaseListing({ ...showcase, enabled: true })
    await staff.upsertCategory({ ...category, enabled: true })
    expect(listed()).toHaveLength(15)
    shop.close()
  })
})
