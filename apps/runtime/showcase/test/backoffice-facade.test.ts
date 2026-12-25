import { ArtworkSubmissionView, PreflightReport } from '@mpb/artwork-core'
import { StaffArtworkUploadPayload } from '@mpb/backoffice-api'
import { SampleCustomers, SampleIdentity } from '@mpb/demo-data'
import { SessionToken } from '@mpb/identity-core'
import { DeliveryOptionId, OrderView } from '@mpb/ordering-core'
import { PromoCode, PromoConstraints } from '@mpb/pricing-core'
import { SampleCatalog } from '@mpb/seed'
import {
  ArtworkId,
  ComponentKey,
  CustomerId,
  DiscountCodeId,
  Durations,
  EmployeeId,
  FileFormat,
  Instant,
  LocalizedString,
  MaterialId,
  Money,
  OrderId,
  Percentage,
  Quantity,
} from '@mpb/shared'
import { OrderAccess } from '@mpb/storefront-api'
import { afterEach, describe, expect, it, vi } from 'vitest'
import {
  address,
  cardItem,
  checkoutCmd,
  contact,
  createRuntime,
  defined,
  demoCustomerEmail,
  email,
  failure,
  individual,
  loginCustomer,
  loginStaff,
  must,
  nes,
  pdfPayload,
  stage,
  svgPreview,
} from './support.ts'

const managerEmail = SampleIdentity.managerEmployeePrincipal.email
const prepressEmail = SampleIdentity.prepressEmployeePrincipal.email

afterEach(() => {
  vi.useRealTimers()
})

describe('Backoffice facade', () => {
  it('enforces staff authentication and roles across customers, prepress, managers and admins', async () => {
    const { storefront: sf, backoffice: bo } = await createRuntime()

    // Customers and invalid tokens are turned away.
    const customer = await loginCustomer(sf)
    expect(await failure(bo.getDashboardSummary(customer.session.token))).toEqual({ _tag: 'NotAnEmployeeSession' })
    expect(await failure(bo.loginStaff(demoCustomerEmail, SampleIdentity.demoCustomerPassword))).toEqual({
      _tag: 'NotAnEmployeeSession',
    })
    expect(await failure(bo.getDashboardSummary(SessionToken.unsafe('non-existent-token')))).toMatchObject({
      _tag: 'Unauthenticated',
    })

    // Prepress sees everything and adds notes, but neither takes orders in nor edits the catalog.
    const prepress = await loginStaff(bo, prepressEmail)
    expect((await must(bo.getDashboardSummary(prepress))).totalOrders).toBeGreaterThanOrEqual(4)
    const first = defined((await must(bo.listOrders(prepress)))[0])
    expect(await failure(bo.acceptOrder(prepress, first.id))).toEqual({
      _tag: 'Forbidden',
      requiredRoles: ['Operator', 'Manager', 'Admin'],
      actualRoles: ['Prepress'],
    })
    expect(await failure(bo.deleteMaterial(prepress, MaterialId.unsafe('non-existent')))).toMatchObject({
      _tag: 'Forbidden',
    })
    const noted = await must(bo.addOrderInternalNote(prepress, first.id, nes('Checked fonts')))
    expect(noted.internalNotes.map(n => n.text)).toContain('Checked fonts')

    // Managers list staff but do not create it.
    const manager = await loginStaff(bo, managerEmail)
    expect(await must(bo.listStaffMembers(manager))).toHaveLength(3)
    const newStaff = (id: string, name: string, address: string, password: string) => ({
      employeeId: EmployeeId.unsafe(id),
      displayName: nes(name),
      email: email(address),
      roles: ['Operator' as const],
      initialPassword: nes(password),
    })
    expect(
      await failure(bo.createStaffMember(manager, newStaff('emp-99', 'Unauth New', 'unauth@printshop.cz', 'pass1234'))),
    ).toMatchObject({ _tag: 'Forbidden' })

    // Admins create staff, change roles and deactivate.
    const admin = await loginStaff(bo)
    const jana = newStaff('emp-10', 'Jana Novotná', 'jana@printshop.cz', 'newpass123')
    const created = await must(bo.createStaffMember(admin, jana))
    const janaAuth = await must(bo.loginStaff(jana.email, jana.initialPassword))
    expect(janaAuth.employee.employeeId).toBe(created.employeeId)
    const promoted = await must(bo.updateStaffRoles(admin, created.employeeId, ['Operator', 'Prepress']))
    expect([...promoted.roles].sort()).toEqual(['Operator', 'Prepress'])
    expect((await must(bo.setStaffActive(admin, created.employeeId, false))).isActive).toBe(false)
    expect((await bo.loginStaff(jana.email, jana.initialPassword)).ok).toBe(false)
  })

  it('a storefront checkout lands in the order intake at once and flows through the manual lifecycle', async () => {
    const { storefront: sf, backoffice: bo } = await createRuntime()
    const admin = await loginStaff(bo)

    const item = cardItem('cfg-e2e-intake')
    await must(sf.configureAndQuote(item.cmd, 'CZK'))
    const guest = await sf.startSession()
    const { order } = await must(
      sf.submitCheckout(
        guest.session.token,
        checkoutCmd({ _tag: 'QuickSingleLine', item }, individual('Tereza Horáková', 'tereza@example.cz'), {
          customerNote: 'Call when ready',
        }),
      ),
    )
    const intake = await must(bo.listOrders(admin, { query: 'Tereza' }))
    expect(intake.map(o => o.id)).toContain(order.id)

    expect((await must(bo.acceptOrder(admin, order.id, nes('Artwork OK')))).status._tag).toBe('Accepted')
    expect((await must(bo.confirmOrderPayment(admin, order.id, nes('TX-5501')))).payment.status).toBe('Confirmed')
    expect((await must(bo.putOrderOnHold(admin, order.id, nes('Confirming paper finish')))).status._tag).toBe('OnHold')
    const resumed = await must(bo.resumeOrderFromHold(admin, order.id, nes('Customer confirmed silk')))
    expect(resumed.status._tag).toBe('Accepted')
    const advance = (target: 'InProduction' | 'ReadyForDispatch' | 'Completed', note?: string) =>
      must(bo.advanceOrderStage(admin, order.id, { _tag: target }, note === undefined ? undefined : nes(note)))
    expect((await advance('InProduction')).status._tag).toBe('InProduction')
    expect((await advance('ReadyForDispatch')).status._tag).toBe('ReadyForDispatch')
    const done = await advance('Completed', 'Picked up')
    expect(done.status._tag).toBe('Completed')
    expect(done.statusHistory).toHaveLength(8)
  })

  it('catalog editing protects used entities and shows in the storefront at once', async () => {
    const { storefront: sf, backoffice: bo } = await createRuntime()
    const manager = await loginStaff(bo, managerEmail)
    const initial = await must(bo.getCatalog(manager))

    const inUse = defined(Object.values(initial.categories)[0]?.components[0]?.allowedMaterialIds[0])
    expect(await failure(bo.deleteMaterial(manager, inUse))).toMatchObject({
      _tag: 'CatalogFailure',
      error: { _tag: 'EntityInUse' },
    })

    const bamboo = {
      ...defined(Object.values(initial.materials)[0]),
      id: MaterialId.unsafe('mat-bamboo-300'),
      name: LocalizedString.make('Bamboo Paper 300g', 'Bambusový papír 300g'),
    }
    const added = await must(bo.upsertMaterial(manager, bamboo))
    expect(added.materials).toHaveProperty(bamboo.id)
    expect(added.version).not.toBe(initial.version)
    expect((await sf.getCatalog()).materials).toHaveProperty(bamboo.id)
    expect((await must(bo.deleteMaterial(manager, bamboo.id))).materials).not.toHaveProperty(bamboo.id)
  })

  it('promo codes, margin simulation, customer approval and store settings work end to end', async () => {
    const { backoffice: bo } = await createRuntime()
    const manager = await loginStaff(bo, managerEmail)

    const before = await must(bo.listPromoCodes(manager))
    const summer: PromoCode = {
      id: DiscountCodeId.unsafe('promo-summer-26'),
      code: nes('SUMMER26'),
      benefit: { _tag: 'PercentageOff', percent: Percentage.unsafe(15) },
      constraints: PromoConstraints.make(),
      isActive: true,
      createdAt: PromoCode.NotCreatedYet,
    }
    await must(bo.savePromoCode(manager, summer))
    expect((await must(bo.setPromoCodeActive(manager, summer.id, false))).isActive).toBe(false)
    expect(await must(bo.listPromoCodes(manager))).toHaveLength(before.length + 1)
    await must(bo.deletePromoCode(manager, summer.id))
    expect(await must(bo.listPromoCodes(manager))).toHaveLength(before.length)

    const cards = defined((await must(bo.getCatalog(manager))).categories[SampleCatalog.businessCardsId])
    const simulation = await must(
      bo.simulateMargin(manager, {
        categoryId: cards.id,
        presetId: defined(cards.presets[0]).id,
        quantity: Quantity.unsafe(500),
        currency: 'CZK',
        speed: 'Standard',
      }),
    )
    expect(Money.isPositive(simulation.quote.netTotal)).toBe(true)
    expect(Money.isNegative(simulation.margin.productionCostNet)).toBe(false)

    const pendingId = SampleCustomers.pendingCoId
    const pending = await must(bo.listCustomers(manager, { status: 'PendingApproval' }))
    expect(pending.map(c => c.id)).toContain(pendingId)
    expect((await must(bo.approveCustomer(manager, pendingId))).status).toBe('Active')
    expect((await must(bo.changeCustomerTier(manager, pendingId, 'Gold'))).tier).toBe('Gold')
    const credited = await must(
      bo.grantCustomerPaymentTerms(manager, pendingId, {
        _tag: 'NetInvoice',
        dueDays: 14,
        creditLimit: { amount: Money.unsafe(50000), currency: 'CZK' },
      }),
    )
    expect(credited.paymentTerms._tag).toBe('NetInvoice')
    const noted = await must(bo.addCustomerNote(manager, pendingId, nes('Verified VAT registration')))
    expect(noted.notes.map(n => n.text)).toContain('Verified VAT registration')
    expect((await must(bo.getCustomerDetail(manager, pendingId))).customer.id).toBe(pendingId)

    const { pickupLocations } = await must(bo.getStoreDeliverySettings(manager))
    const plzen = {
      id: DeliveryOptionId.unsafe('shop-plzen'),
      name: LocalizedString.make('Plzeň — Republic Square 2', 'Plzeň — náměstí Republiky 2'),
      address: LocalizedString.make('Republic Square 2, 301 00 Plzeň', 'náměstí Republiky 2, 301 00 Plzeň'),
      isActive: true,
    }
    expect(await must(bo.upsertPickupLocation(manager, plzen))).toHaveLength(pickupLocations.length + 1)
    expect(await must(bo.deletePickupLocation(manager, plzen.id))).toHaveLength(pickupLocations.length)
    const banks = await must(
      bo.upsertBankAccount(manager, 'EUR', {
        iban: nes('DE89370400440532013000'),
        bic: nes('COBADEFFXXX'),
        accountHolder: nes('MP PrintShop s.r.o.'),
      }),
    )
    expect(banks).toHaveProperty('EUR')
  })

  it('audited customer contacts, promo lifecycle, order line edits, payment status and artwork review', async () => {
    const now = Instant.unsafe('2026-07-01T12:00:00Z')
    vi.useFakeTimers({ toFake: ['Date'], now: new Date(now) })
    const { backoffice: bo } = await createRuntime()
    const manager = await loginStaff(bo, managerEmail)

    // Several contacts on a business account, recorded in its audit log; individuals have one.
    const { customer } = await must(bo.getCustomerDetail(manager, SampleCustomers.printShopProId))
    const eva = contact('Eva', 'Nováková', 'eva@printshoppro.cz', {
      phone: nes('+420 777 111 222'),
      roleTitle: nes('Billing Lead'),
    })
    const edited = await must(
      bo.updateCustomerProfile(manager, {
        id: customer.id,
        company: customer.company,
        contact: customer.contact,
        billingAddress: customer.billingAddress,
        tags: customer.tags,
        additionalContacts: [...customer.additionalContacts, eva],
        actor: { _tag: 'System' },
      }),
    )
    expect(edited.additionalContacts.map(c => c.email)).toContain('eva@printshoppro.cz')
    expect(edited.auditLog).toContainEqual(
      expect.objectContaining({ action: 'ProfileUpdated', actor: expect.objectContaining({ _tag: 'Employee' }) }),
    )
    const anna = await must(
      bo.registerCustomer(manager, {
        id: CustomerId.unsafe('cust-indiv-test'),
        segment: 'Individual',
        contact: contact('Anna', 'Svobodová', 'anna.indiv@example.cz'),
        billingAddress: customer.billingAddress,
        additionalContacts: [],
        shippingAddresses: [],
      }),
    )
    expect(
      await failure(
        bo.updateCustomerProfile(manager, {
          id: anna.id,
          contact: anna.contact,
          billingAddress: anna.billingAddress,
          tags: anna.tags,
          additionalContacts: [eva],
          actor: { _tag: 'System' },
        }),
      ),
    ).toMatchObject({ _tag: 'CustomerFailure', error: { _tag: 'MultipleContactsNotAllowed' } })

    // Promo codes: newest first, in every lifecycle status.
    await must(
      bo.savePromoCode(manager, {
        id: DiscountCodeId.unsafe('promo-newest-99'),
        code: nes('NEWEST99'),
        benefit: { _tag: 'PercentageOff', percent: Percentage.unsafe(10) },
        constraints: PromoConstraints.make({ validUntil: Instant.plus(now, Durations.days(30)) }),
        isActive: true,
        createdAt: PromoCode.NotCreatedYet,
      }),
    )
    const promos = await must(bo.listPromoCodes(manager))
    expect(promos[0]?.code).toBe('NEWEST99')
    expect(new Set(promos.map(p => PromoCode.lifecycleStatus(p, now)))).toEqual(
      new Set(['Active', 'Expired', 'Exhausted', 'Inactive']),
    )

    // Payment status changes without moving the order; line edits re-price it.
    const orderId = OrderId.unsafe('ord-seed-0902')
    const order = await must(bo.getOrder(manager, orderId))
    expect(OrderView.priority(order)).toBe('Urgent')
    expect(OrderView.calculatedDeadline(order)).toBe(Instant.plus(order.placedAt, Durations.hours(24)))
    const paid = await must(bo.markOrderPaymentStatus(manager, orderId, 'Confirmed', nes('Manual bank match')))
    expect(paid.payment.status).toBe('Confirmed')
    expect(paid.status).toEqual(order.status)
    const unpaid = await must(bo.markOrderPaymentStatus(manager, orderId, 'Pending', nes('Reverted')))
    expect(unpaid.payment.status).toBe('Pending')
    const relined = await must(
      bo.editOrderLine(manager, {
        orderId,
        lineId: defined(order.lines[0]).lineId,
        copies: Quantity.unsafe(2),
        speed: 'Economy',
        specNote: { _tag: 'Some', value: 'Use Pantone 286C match' },
      }),
    )
    expect(OrderView.priority(relined)).toBe('Economy')
    expect(relined.lines[0]).toMatchObject({ copies: 2, specNote: 'Use Pantone 286C match' })
    expect(relined.totals.linesNetTotal.gt(order.totals.linesNetTotal)).toBe(true)

    const [artwork] = await must(bo.listOrderArtwork(manager, OrderId.unsafe('ord-seed-0901')))
    const rejected = await must(bo.rejectArtwork(manager, defined(artwork).id, nes('Corrupted PDF')))
    expect(rejected.status).toEqual({ _tag: 'Rejected', reason: 'Corrupted PDF' })
  })

  it('customers edit their addresses, see payment instructions again and re-upload artwork', async () => {
    const { storefront: sf } = await createRuntime()
    const { session, customer } = await loginCustomer(sf)
    const { token } = session

    const billing = { ...defined(customer).billingAddress, street: nes('Na Příkopě 22') }
    const deliveries = [address('Křižíkova 10', 'Praha', '18600'), address('Masarykova 5', 'Brno', '60200')]
    const updated = await must(sf.updateMyAddresses(token, billing, deliveries, 1))
    expect(updated.billingAddress.street).toBe('Na Příkopě 22')
    expect(updated.shippingAddresses).toEqual(deliveries)
    expect(updated.defaultShippingIndex).toBe(1)
    expect(updated.auditLog.map(e => e.actor._tag)).toContain('CustomerSelf')

    const order = defined((await must(sf.listMyOrders(token))).find(o => o.id === 'ord-seed-0902'))
    const access = OrderAccess.Mine(order.id)
    const instructions = await must(sf.getOrderPaymentInstructions(token, access))
    if (instructions._tag === 'InvoiceScheduled') expect(instructions.dueDays).toBeGreaterThan(0)
    else if (instructions._tag === 'BankTransferQR') expect(instructions.amount).toEqual(order.totals.grandTotalGross)
    else expect(instructions.message).not.toBe('')

    const artwork = defined((await must(sf.listOrderArtworks(token, access)))[0])
    expect(artwork.status._tag).toBe('ChangesRequested')
    const payload = await pdfPayload(sf, token, {
      fileName: 'printshoppro-a5-flyers-cmyk-v2.pdf',
      pageCount: undefined,
    })
    const corrected = await must(sf.reuploadOrderArtwork(token, access, artwork.id, payload))
    expect(corrected.revisionCount).toBe(artwork.revisionCount + 1)
    expect(corrected.status._tag).toBe('PreflightPassed')
  })

  it('staff upload revisions and missing artwork, rerun preflight and see it all on the customer', async () => {
    const { backoffice: bo, blobs } = await createRuntime()
    const admin = await loginStaff(bo)
    const customerArtworks = async () =>
      (await must(bo.getCustomerDetail(admin, SampleCustomers.printShopProId))).artworks

    // The seeded demo files are real bytes in the blob store.
    const seeded = await customerArtworks()
    expect(seeded.length).toBeGreaterThan(0)
    for (const { artwork, orderNumber } of seeded) {
      expect(orderNumber).not.toBe('')
      expect(Instant.toMillis(artwork.createdAt)).toBeGreaterThan(0)
      const { original, preview } = artwork.latestRevision.file
      for (const f of [original, ...(preview ? [preview] : [])])
        expect(await must(blobs.stat(f.key))).toEqual({
          key: f.key,
          size: f.size,
          contentType: FileFormat.mimeType(f.format),
        })
    }

    const orderId = OrderId.unsafe('ord-seed-0902')
    const artwork = defined((await must(bo.listOrderArtwork(admin, orderId)))[0])

    const original = await stage(bo, admin, { fileName: 'prepress-fixed-v3.pdf' })
    const preview = await stage(bo, admin, { bytes: svgPreview, purpose: 'Preview', fileName: 'preview.svg' })
    const fixed = await must(
      bo.uploadStaffArtworkRevision(
        admin,
        orderId,
        artwork.id,
        StaffArtworkUploadPayload.make({
          file: { original, preview },
          pageCount: artwork.latestRevision.extractedSpecs.pageCount,
        }),
      ),
    )
    expect(fixed.latestRevision.file.fileName).toBe('prepress-fixed-v3.pdf')
    expect(fixed.revisionCount).toBe(artwork.revisionCount + 1)
    expect(ArtworkSubmissionView.allRevisions(fixed)).toHaveLength(fixed.revisionCount)
    expect(fixed.status._tag).toBe('PreflightPassed')

    const rerun = await must(bo.rerunArtworkPreflight(admin, orderId, artwork.id))
    expect(rerun.revisionCount).toBe(fixed.revisionCount)
    expect(PreflightReport.isCleanPass(defined(rerun.latestRevision.preflight))).toBe(true)
    expect(rerun.status._tag).toBe('PreflightPassed')

    const cover = { original: await stage(bo, admin, { fileName: 'cover-spot-uv.pdf' }) }
    const added = await must(
      bo.uploadStaffOrderLineArtwork(
        admin,
        orderId,
        0,
        ComponentKey.Cover,
        StaffArtworkUploadPayload.make({ file: cover, pageCount: 2 }),
      ),
    )
    expect(added.componentKey).toBe(ComponentKey.Cover)
    expect(added.id).toMatch(/^art-staff-\d+-\d{4}$/)
    expect((await customerArtworks()).map(a => a.artwork.id)).toContain(added.id)

    // A staff member's uploads are their own: another one cannot claim them.
    const foreign = await stage(bo, await loginStaff(bo, prepressEmail))
    const stolen = StaffArtworkUploadPayload.make({ file: { original: foreign } })
    expect(await failure(bo.uploadStaffArtworkRevision(admin, orderId, artwork.id, stolen))).toEqual({
      _tag: 'ArtworkFailure',
      error: { _tag: 'UploadNotFound', id: foreign },
    })
  })

  it('an unknown order line, artwork or preset is reported as such', async () => {
    const { backoffice: bo } = await createRuntime()
    const admin = await loginStaff(bo)
    const orderId = OrderId.unsafe('ord-seed-0902')
    const payload = StaffArtworkUploadPayload.make({ file: { original: await stage(bo, admin) } })
    expect(await failure(bo.uploadStaffOrderLineArtwork(admin, orderId, 7, ComponentKey.Main, payload))).toEqual({
      _tag: 'OrderFailure',
      error: { _tag: 'OrderLineNotFound', orderId, lineId: 'index-7' },
    })
    const artworkId = ArtworkId.unsafe('art-unknown')
    expect(await failure(bo.approveArtwork(admin, artworkId))).toMatchObject({ _tag: 'ArtworkFailure' })
  })
})
