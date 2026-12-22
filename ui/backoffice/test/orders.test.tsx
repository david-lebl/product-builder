import { CustomerActor } from '@mpb/customers-core'
import { SampleCustomers } from '@mpb/demo-data'
import { OrderView } from '@mpb/ordering-core'
import { CustomerSegment, EmailAddress, NonEmptyString, OrderId } from '@mpb/shared'
import { BrowserPickedFile } from '@mpb/ui-files'
import { demoPrintReadyFile } from '@mpb/ui-shared'
import { mount } from '@mpb/ui-testkit'
import { describe, expect, it } from 'vitest'
import { BackofficeApp } from '../src/backoffice-app.tsx'
import { AdminRoute, type BackofficeState, StaffArtworkSlot } from '../src/state/index.ts'
import { OrderDetailView } from '../src/views/index.ts'
import { expectNoMissingCopy, setupBackoffice } from './harness.ts'

const mountApp = (state: BackofficeState) => mount(() => <BackofficeApp state={state} />)
const first = OrderId.unsafe('ord-seed-0901')
const second = OrderId.unsafe('ord-seed-0902')

describe('Order intake', () => {
  it('lists the newest orders first in a filterable master/detail table', async () => {
    const { state } = await setupBackoffice()
    await state.navigate(AdminRoute.Orders)
    const page = mountApp(state)
    for (const part of ['root', 'table', 'header-top', 'title-block', 'header-filters', 'ms-wrap', 'check'])
      expect(page.find(`.mp-dt-${part}`), part).toBeDefined()
    expect(page.html).toContain('Order # ↓')
    const numbers = [...page.get('.mp-dt-table').textContent!.matchAll(/ORD-2026-\d{4}/g)].map(m => m[0])
    expect(numbers).toEqual(['ORD-2026-0904', 'ORD-2026-0903', 'ORD-2026-0902', 'ORD-2026-0901'])
    expect(page.html).not.toContain('>Open<')
    for (const copy of ['Intake Status', 'Payment Status', 'Priority']) expect(page.html).toContain(copy)
    expectNoMissingCopy(page.html)
  })

  it('opens a clicked order beside the queue, and on its own page', async () => {
    const { state } = await setupBackoffice()
    await state.navigate(AdminRoute.Orders)
    const page = mountApp(state)
    await page.clickText('.mp-dt-table tbody tr', 'ORD-2026-0902')
    expect(state.selectedOrder()?.id).toBe(second)
    expect(page.find('.mp-tabs-sm')).toBeDefined()
    await page.clickText('.mp-tabs-sm button', 'Artwork')
    expect(page.html).toContain('Artwork &amp; Preflight Review')
    await page.clickText('button', 'Full View')
    expect(state.route()).toEqual(AdminRoute.OrderDetail(second))
    expect(page.find('.mp-admin-split')).toBeDefined()
  })
})

describe('Order detail', () => {
  it('toggles the payment, edits lines and requests artwork changes', async () => {
    const { state } = await setupBackoffice()
    await state.navigate(AdminRoute.OrderDetail(first))
    const page = mountApp(state)
    await state.markOrderPaymentStatus(first, 'Confirmed', 'Wire settled')
    await state.editOrderLine({
      orderId: first,
      lineId: state.selectedOrder()!.lines[0]!.lineId,
      speed: 'Express',
      specNote: { _tag: 'Some', value: 'Pantone 286 C spot check' },
    })
    expect(state.selectedOrder()).toMatchObject({
      payment: { status: 'Confirmed' },
      lines: [{ specNote: 'Pantone 286 C spot check' }],
    })
    expect(OrderView.priority(state.selectedOrder()!)).toBe('Urgent')
    const [artwork] = state.selectedOrderArtwork()
    await state.requestArtworkChanges(first, artwork!.id, 'Increase to 300 DPI')
    expect(page.html).toContain('Re-upload Feedback')
    expect(page.html).toContain('Increase to 300 DPI')

    for (const part of ['.mp-detail-head-row', '.mp-detail-tags-row', '.mp-action-bar', '.mp-action-menu-wrap'])
      expect(page.find(part), part).toBeDefined()
    // The full ordered configuration: physical spec and finishes with their sides & settings
    expect(page.find('.mp-od-line-spec')).toBeDefined()
    for (const copy of [
      'Next stage:',
      'Pantone 286 C spot check',
      'Orientation: Landscape',
      'Bleed: 3 mm',
      'Delivery: Cut Singles',
      'Matte Lamination (Both sides)',
      'Rounded Corners (4 corners, r 3 mm)',
      'Artwork &amp; Preflight Review',
    ])
      expect(page.html).toContain(copy)
    expectNoMissingCopy(page.html)
  })

  it('renders compact sub-tabs when embedded', async () => {
    const { state } = await setupBackoffice()
    await state.navigate(AdminRoute.OrderDetail(first))
    const page = mount(() => <OrderDetailView state={state} embedded />)
    for (const part of ['.mp-tabs-sm', '.mp-detail-head-row', '.mp-action-menu-wrap'])
      expect(page.find(part), part).toBeDefined()
    for (const tab of ['Artwork', 'Customer & Pay', 'Notes & History', 'Items']) {
      await page.clickText('.mp-tabs-sm button', tab)
      expectNoMissingCopy(page.html)
    }
  })

  it('walks an order through its lifecycle with the confirmation dialogs', async () => {
    const { state } = await setupBackoffice()
    await state.navigate(AdminRoute.OrderDetail(first))
    const page = mountApp(state)
    await state.addOrderNote(first, 'Call the customer first')
    expect(page.html).toContain('Call the customer first')
    await page.clickText('button', 'Next stage: Accept')
    await page.clickText('.mp-modal .mp-btn-primary', 'Accept Order')
    expect(state.selectedOrder()!.status._tag).toBe('Accepted')
    await page.clickText('button', 'Next stage: In Production')
    await page.clickText('.mp-modal button', 'Mark In Production')
    expect(state.selectedOrder()!.status._tag).toBe('InProduction')
    expect(page.html).toContain('Next stage: Ready to Dispatch')
    // A reason is required to put it on hold.
    await page.click('.mp-action-menu-wrap button')
    await page.clickText('button', 'Put On Hold')
    await page.clickText('.mp-modal .mp-btn', 'Put On Hold')
    expect(page.html).toContain('Please enter a hold reason.')
    await page.fill('.mp-modal textarea', 'Waiting for Pantone match')
    await page.clickText('.mp-modal .mp-btn', 'Put On Hold')
    expect(state.selectedOrder()!.status._tag).toBe('OnHold')
    expect(page.html).toContain('Waiting for Pantone match')
  })
})

describe('Order artwork', () => {
  it('previews, downloads, re-checks and replaces files, and shows them with their customer (EN & CS)', async () => {
    const { state } = await setupBackoffice()
    const page = mountApp(state)
    await state.navigate(AdminRoute.OrderDetail(second))
    for (const part of ['.mp-art-thumb', '[data-mp-download-url]', '[data-mp-copy-url]'])
      expect(page.find(part), part).toBeDefined()
    for (const copy of ['Upload Prepress Fix', 'Revision History (', 'Re-run Preflight', 'Preview'])
      expect(page.html).toContain(copy)
    expectNoMissingCopy(page.html)

    // A prepress fix, and at the same time a rejected file (HTML bytes) in another zone: zones upload in parallel.
    const before = state.selectedOrderArtwork()[0]!
    const trim = before.latestRevision.extractedSpecs.trimSize
    const fix = StaffArtworkSlot.Revision(second, before.id, trim)
    const bad = StaffArtworkSlot.Line(second, 0, before.componentKey, trim)
    await page.clickText('button', 'Upload Prepress Fix')
    state.staffUploads.zone(fix).pick(demoPrintReadyFile(before.componentKey, trim))
    state.staffUploads
      .zone(bad)
      .pick(BrowserPickedFile.inMemory('fix.pdf', new TextEncoder().encode('<html><script>x</script></html>')))
    await state.settled()
    expect(state.staffUploads.stateOf(fix)).toEqual({ _tag: 'Done' })
    expect(state.staffUploads.stateOf(bad)).toMatchObject({ _tag: 'Failed', issue: { _tag: 'UnsupportedFormat' } })
    const current = () => state.selectedOrderArtwork().find(a => a.id === before.id)!
    expect(current().revisionCount).toBe(before.revisionCount + 1)
    await page.clickText('button', 'Revision History (')
    expect(page.html).toContain(`v${before.latestRevision.revisionNumber}`)

    state.artworkPreview.open(current(), undefined, 'Order #0902 · Main')
    expect(page.find('.mp-art-preview-modal')).toBeDefined()
    expect(page.html).toContain('Order #0902 · Main')
    state.artworkPreview.close()
    await page.click('.mp-art-thumb')
    expect(page.html).toContain('ORD-2026-0902 · #1 ')
    state.artworkPreview.close()

    await page.clickText('button', 'Re-run Preflight')
    expect(current().revisionCount).toBe(before.revisionCount + 1)
    expect(current().latestRevision.preflight).toBeDefined()
    expect(state.toast.message()).toBe('Preflight re-run completed.')

    await state.navigate(AdminRoute.Customers)
    await state.selectCustomer(SampleCustomers.printShopProId)
    expect(state.selectedCustomer()!.artworks.map(a => a.orderId)).toContain(second)
    expectNoMissingCopy(page.html)
    state.setLanguage('Cs')
    expectNoMissingCopy(page.html)
    await state.navigate(AdminRoute.OrderDetail(second))
    expectNoMissingCopy(page.html)
  })

  it('lets reviewers approve a warned file only after confirming the exception', async () => {
    const { state } = await setupBackoffice('prepress@printshop.cz')
    await state.navigate(AdminRoute.OrderDetail(second))
    const page = mountApp(state)
    expect(page.html).not.toContain('Upload Prepress Fix')
    await page.clickText('.mp-action-bar button', 'Approve with Warning')
    await page.clickText('.mp-modal button', 'Confirm & Approve')
    expect(state.selectedOrderArtwork()[0]!.status._tag).toBe('OperatorApproved')
  })
})

describe('Customers & pricing around orders', () => {
  it('edits contacts with an employee audit entry and deep-links to the customer prices', async () => {
    const { state } = await setupBackoffice()
    await state.navigate(AdminRoute.Customers)
    const page = mountApp(state)
    const b2b = state.customers().find(c => CustomerSegment.isB2b(c.segment))!
    await state.updateCustomerProfile({
      id: b2b.id,
      company: b2b.company,
      contact: b2b.contact,
      billingAddress: b2b.billingAddress,
      tags: b2b.tags,
      additionalContacts: [
        ...b2b.additionalContacts,
        {
          firstName: NonEmptyString.unsafe('Klára'),
          lastName: NonEmptyString.unsafe('Benešová'),
          email: EmailAddress.unsafe('klara@printshoppro.cz'),
          roleTitle: NonEmptyString.unsafe('Production Coordinator'),
        },
      ],
      actor: CustomerActor.System,
    })
    const updated = state.customers().find(c => c.id === b2b.id)!
    expect(updated.additionalContacts.map(c => c.email)).toContain('klara@printshoppro.cz')
    expect(updated.auditLog.filter(e => e.actor._tag === 'Employee').map(e => e.action)).toContain('ProfileUpdated')

    await state.openCustomerPricing(b2b.id)
    expect(state.pricingFocusTab()).toBe('agreements')
    expect(state.pricingFocusCustomerId()).toBe(b2b.id)
    expect(page.find('.mp-dt-table')).toBeDefined()
    state.pricingFocusTab.set('promos')
    expect(page.html).toContain('Lifecycle')
    state.pricingFocusTab.set('pricelists')
    expect(page.find('.mp-dt-table')).toBeDefined()
    expectNoMissingCopy(page.html)
    state.setLanguage('Cs')
    expectNoMissingCopy(page.html)
  })
})
