import { ArtworkOwner, ArtworkStoragePolicy, type FileUpload, PartNumber } from '@mpb/artwork-core'
import { ConfigurationId, type ConfigureProductCmd, InkConfiguration, PresetId } from '@mpb/catalog-core'
import { CustomerView } from '@mpb/customers-core'
import { SampleDeliveryCatalog, SampleIdentity } from '@mpb/demo-data'
import { SessionToken } from '@mpb/identity-core'
import { type DeliveryOptionChoice, OrderAccessKey, OrderLineId, ProductSnapshot } from '@mpb/ordering-core'
import { SampleCatalog } from '@mpb/seed'
import {
  ArtworkId,
  ByteSize,
  Bytes,
  ComponentKey,
  Dimension2D,
  dec,
  type Instant,
  ManufacturingSpeed,
  Money,
  NonNegativeMm,
  Quantity,
  Sha256,
  Shopper,
} from '@mpb/shared'
import {
  ArtworkUploadPayload,
  CheckoutSource,
  OrderAccess,
  PriceMatrixTiers,
  QuickOrderItem,
  type StorefrontError,
  type StorefrontFacade,
} from '@mpb/storefront-api'
import { createCurrencyConversionService, ExchangeRateProvider, StorefrontTranslators } from '@mpb/storefront-core'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  address,
  checkoutCmd,
  createRuntime,
  defined,
  demoCustomerEmail,
  email,
  failure,
  html,
  individual,
  loginCustomer,
  loginStaff,
  must,
  nes,
  pdf,
  pdfPayload,
  presetCmd,
  sendParts,
  sizeOf,
  stage,
  svgPreview,
} from './support.ts'

const validNow = '2025-06-15T12:00:00Z' as Instant
const qty = Quantity.unsafe

const prague = address('Vinohradská 10', 'Praha', '12000')
const guestCustomer = individual('Anna Nová', 'anna@example.com', { phone: nes('+420 600 111 222') })
const standardCourier: DeliveryOptionChoice = {
  _tag: 'Courier',
  serviceId: SampleDeliveryCatalog.courierStandardId,
  shippingAddress: prague,
}

const flyers = (quantity = 500): ConfigureProductCmd => ({
  configurationId: ConfigurationId.unsafe(`cfg-flyers-${quantity}`),
  categoryId: SampleCatalog.flyersId,
  components: [
    {
      key: ComponentKey.Main,
      materialId: SampleCatalog.coatedGlossy170gsmId,
      printingMethodId: SampleCatalog.digitalId,
      inkConfiguration: InkConfiguration.cmyk4_4,
      finishes: [],
    },
  ],
  specs: {
    ...defined(SampleCatalog.catalog.categories[SampleCatalog.flyersId]?.presets[0]).defaultSpecs,
    dimensions: { _tag: 'Flat2D', size: Dimension2D.A5 },
    quantity: qty(quantity),
    orientation: 'Portrait',
    bleed: undefined,
  },
})
const flyerItem = (quantity = 500, more: Partial<QuickOrderItem> = {}): CheckoutSource =>
  CheckoutSource.QuickSingleLine(QuickOrderItem.make({ cmd: flyers(quantity), currency: 'CZK', ...more }))

const guestToken = async (sf: StorefrontFacade): Promise<SessionToken> => (await sf.startSession()).session.token

const sessionNotFound: StorefrontError = { _tag: 'IdentityFailure', error: { _tag: 'SessionNotFound' } }
const linkNotFound: StorefrontError = { _tag: 'OrderFailure', error: { _tag: 'OrderLinkNotFound' } }
const forMain = (artworkId: ArtworkId) => ({ [ComponentKey.Main]: artworkId })

/** Uploads a two-page A5 PDF as a draft of the session's shopper. */
const uploadDraft = async (sf: StorefrontFacade, token: SessionToken, payload?: ArtworkUploadPayload) =>
  must(sf.uploadDraftArtwork(token, ComponentKey.Main, Dimension2D.A5, 2, payload ?? (await pdfPayload(sf, token))))

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'], now: new Date(validNow) })
})
afterEach(() => {
  vi.useRealTimers()
})

const emptyRuntime = () => createRuntime({ seedSampleOrders: false })

describe('Storefront facade: sessions', () => {
  it('companies sign in with a code sent for their IČO, customers with a password; staff and suspended accounts do not', async () => {
    const { storefront: sf, otpInbox } = await createRuntime()

    // 12345601 is Print Shop Pro
    const challenge = await must(sf.requestCustomerOtp({ _tag: 'CompanyRegNo', registrationNumber: nes('12345601') }))
    const code = defined(await otpInbox.codeFor(challenge.challengeId))
    const guest = await sf.startSession()
    expect(guest.customer).toBeUndefined()
    expect(guest.session.subject._tag).toBe('Guest')
    const byCode = await must(sf.verifyOtp(guest.session.token, challenge.challengeId, code))
    expect(byCode.session.customer?.company?.legalName).toBe('Print Shop Pro s.r.o.')
    // Signing in replaces the guest session: the old token stops working.
    expect(await failure(sf.currentSession(guest.session.token))).toEqual(sessionNotFound)

    expect((await loginCustomer(sf, email('marie@graphicdesign.cz'))).customer?.tier).toBe('Silver')

    // Staff credentials are refused; the caller keeps their guest session.
    const visitor = await guestToken(sf)
    const { adminEmployeePrincipal, demoEmployeePassword } = SampleIdentity
    expect(await failure(sf.loginWithPassword(visitor, adminEmployeePrincipal.email, demoEmployeePassword))).toEqual({
      _tag: 'NotAShopperSession',
    })
    const kept = await must(sf.currentSession(visitor))
    expect(kept.session.token).toBe(visitor)
    expect(kept.customer).toBeUndefined()

    const suspended = await sf.requestCustomerOtp({ _tag: 'Email', email: email('karel@suspendedco.cz') })
    expect(suspended.ok).toBe(false)
  })

  it("signing in carries the guest's cart, drafts and unclaimed uploads over; a failed sign-in keeps the guest; sign-out starts a new one", async () => {
    const { storefront: sf, artwork } = await emptyRuntime()
    const guest = await guestToken(sf)
    const payload = await pdfPayload(sf, guest)
    const art = await uploadDraft(sf, guest, payload)
    const guestCart = await must(sf.addConfiguredProductToCart(guest, flyers(250), 'CZK'))
    const pending = await stage(sf, guest)

    expect((await sf.loginWithPassword(guest, demoCustomerEmail, nes('wrong'))).ok).toBe(false)
    expect((await must(sf.currentSession(guest))).session.token).toBe(guest)

    const signedIn = await must(sf.loginWithPassword(guest, demoCustomerEmail, SampleIdentity.demoCustomerPassword))
    expect(signedIn.droppedCartLines).toEqual([])
    const { token } = signedIn.session.session
    const shopper = Shopper.Customer(defined(signedIn.session.customer).id)
    expect(token).not.toBe(guest)

    expect((await must(artwork.getById(art.id))).owner).toEqual(ArtworkOwner.Draft(shopper))
    const claimed = await uploadDraft(
      sf,
      token,
      ArtworkUploadPayload.make({ file: { original: pending }, pageCount: 2 }),
    )
    expect(claimed.owner).toEqual(ArtworkOwner.Draft(shopper))
    const added = await must(
      sf.addConfiguredProductToCart(token, flyers(500), 'CZK', undefined, undefined, forMain(art.id)),
    )
    expect(added.owner).toEqual(shopper)
    expect(added.lines).toHaveLength(2)
    expect(added.lines[0]?.lineId).toBe(guestCart.lines[0]?.lineId)
    expect(added.lines[1]?.artworkIds).toEqual(forMain(art.id))

    expect(await failure(sf.uploadDraftArtwork(guest, ComponentKey.Main, Dimension2D.A5, 2, payload))).toEqual(
      sessionNotFound,
    )
    const signedOut = await sf.logout(token)
    expect(signedOut.customer).toBeUndefined()
    expect(signedOut.session.token).not.toBe(token)
    expect(await failure(sf.currentSession(token))).toEqual(sessionNotFound)
    expect(await must(sf.getCart(signedOut.session.token))).toBeUndefined()
  })

  it('company lookup needs a session and resolves IČO / DIČ; checkout normalises and validates Czech company ids', async () => {
    const { storefront: sf } = await emptyRuntime()
    const guest = await guestToken(sf)
    const byIco = await must(sf.lookupCompany(guest, '289 911 25'))
    expect(byIco.legalName).toBe('Atelier Nova s.r.o.')
    expect(byIco.address?.city).toBe('Praha 10')
    expect(await must(sf.lookupCompany(guest, 'cz28991125'))).toEqual(byIco)
    expect(await failure(sf.lookupCompany(guest, '87654334'))).toEqual({
      _tag: 'CompanyLookupFailure',
      error: { _tag: 'NotFound', registrationNumber: '87654334' },
    })
    expect((await failure(sf.lookupCompany(guest, '28991126')))._tag).toBe('CompanyLookupFailure')
    expect((await failure(sf.lookupCompany(SessionToken.unsafe('nope'), '28991125')))._tag).toBe('IdentityFailure')

    const submitAs = (companyRegNo: string, vatId?: string, countryCode = 'CZ') =>
      sf.submitCheckout(
        guest,
        checkoutCmd(
          flyerItem(250),
          {
            ...guestCustomer,
            segment: 'Business',
            companyName: nes('Atelier Nova s.r.o.'),
            companyRegNo: nes(companyRegNo),
            vatId: vatId === undefined ? undefined : nes(vatId),
          },
          { billingAddress: { ...prague, countryCode: nes(countryCode) } },
        ),
      )
    expect(await failure(submitAs('289 911 26'))).toMatchObject({
      _tag: 'CustomerFailure',
      error: { _tag: 'InvalidCompanyIdentifier' },
    })
    const { order } = await must(submitAs('289 911 25', 'cz28991125'))
    expect(order.customer).toMatchObject({ companyRegNo: '28991125', vatId: 'CZ28991125' })
    const foreign = await must(submitAs('HRB 12345', undefined, 'DE'))
    expect(foreign.order.customer.companyRegNo).toBe('HRB12345')
  })
})

describe('Storefront facade: quoting', () => {
  it('quotes base and customer price, EN/CS breakdown, speed options and finish parameter limits', async () => {
    const { storefront: sf } = await createRuntime()
    const { session } = await loginCustomer(sf, email('petr@megacorp.cz'))
    const quoteIn = (lang: 'Cs' | 'En') =>
      must(sf.configureAndQuote(flyers(500), 'CZK', 'Standard', session.token, undefined, lang))
    const cs = await quoteIn('Cs')
    const en = await quoteIn('En')

    // MegaCorp's Platinum agreement saves over the walk-in price.
    const { effectiveQuote, walkInBaseQuote, savingsNet, savingsPercent } = cs.pricing
    expect(effectiveQuote.netTotal.lt(defined(walkInBaseQuote).netTotal)).toBe(true)
    expect(defined(savingsNet).gt(0)).toBe(true)
    expect(defined(savingsPercent).gt(0)).toBe(true)

    expect(new Set(cs.speedOptions.map(o => o.speed))).toEqual(new Set(ManufacturingSpeed.options))
    const surcharge = (speed: ManufacturingSpeed) =>
      defined(cs.speedOptions.find(o => o.speed === speed)).surchargePercent
    expect(surcharge('Express').gt(0)).toBe(true)
    expect(surcharge('Economy').lt(0)).toBe(true)

    const labels = (q: typeof cs) => q.localizedBreakdown.map(l => l.label)
    expect(labels(cs).length).toBeGreaterThan(0)
    expect(labels(en)).toHaveLength(labels(cs).length)
    expect(labels(cs)).not.toEqual(labels(en))

    // The rules' crease cap is known before scoring is picked.
    const limits = await must(
      sf.finishParameterLimits(
        SampleCatalog.brochuresId,
        ComponentKey.Main,
        SampleCatalog.coatedGlossy350gsmId,
        SampleCatalog.digitalId,
      ),
    )
    expect(limits.Scoring).toEqual(dec(4))
  })

  it('converts CZK prices to EUR through the exchange rate provider', async () => {
    const { storefront: sf } = await emptyRuntime()
    const { rate } = await must(sf.getExchangeRate('CZK', 'EUR'))
    expect(rate).toEqual(dec('0.04'))
    expect((await must(sf.getExchangeRate('EUR', 'CZK'))).rate).toEqual(dec(25))
    expect(await failure(sf.getExchangeRate('CZK', 'GBP'))).toEqual({
      _tag: 'UnsupportedCurrencyConversion',
      from: 'CZK',
      to: 'GBP',
    })

    const czk = await must(sf.configureAndQuote(flyers(500), 'CZK'))
    const eur = await must(sf.configureAndQuote(flyers(500), 'EUR'))
    const czkQuote = czk.pricing.effectiveQuote
    const eurQuote = eur.pricing.effectiveQuote
    expect(czkQuote.currency).toBe('CZK')
    expect(eurQuote.currency).toBe('EUR')
    expect(eurQuote.netTotal).toEqual(Money.rounded(czkQuote.netTotal.times(rate)))
    expect(eurQuote.grossTotal).toEqual(Money.rounded(eurQuote.netTotal.plus(eurQuote.tax.taxAmount)))
    expect(eur.localizedBreakdown).toHaveLength(czk.localizedBreakdown.length)
    expect(eur.localizedBreakdown[0]?.total).toEqual(
      Money.rounded(defined(czk.localizedBreakdown[0]).total.times(rate)),
    )

    // Another provider: 1 EUR = 20 CZK
    const custom = createCurrencyConversionService(ExchangeRateProvider.hardcoded(dec(20)))
    const converted = (await must(custom.convertQuoteResult(czk, 'EUR'))).pricing.effectiveQuote
    expect(converted.currency).toBe('EUR')
    expect(converted.netTotal).toEqual(Money.rounded(czkQuote.netTotal.times('0.05')))
  })

  it('price matrix: volume breaks, savings badges, speed tiers, B2B discounts and EUR conversion', async () => {
    const { storefront: sf } = await emptyRuntime()
    const tiers = PriceMatrixTiers.forAnchor(250)
    expect(tiers).toEqual([100, 250, 500, 1000, 2500])
    expect(PriceMatrixTiers.forAnchor(1)).toEqual([1, 2, 5, 10, 25])

    const czk = await must(sf.quotePriceMatrix(flyers(250), tiers, 'CZK'))
    expect(czk.currency).toBe('CZK')
    expect(czk.speeds).toEqual(['Economy', 'Standard', 'Express'])
    expect(czk.rows.map(r => r.quantity)).toEqual(tiers)
    expect(czk.rows[0]?.savingsVsSmallestPercent).toBeUndefined()
    expect(defined(czk.rows.at(-1)?.savingsVsSmallestPercent).gt(0)).toBe(true)

    const cell = (matrix: typeof czk, quantity: number, speed: ManufacturingSpeed) =>
      defined(matrix.rows.find(r => r.quantity === quantity)?.cells.find(c => c.speed === speed))
    expect(cell(czk, 100, 'Standard').unitNet.gt(cell(czk, 2500, 'Standard').unitNet)).toBe(true)
    const standard = cell(czk, 500, 'Standard')
    expect(cell(czk, 500, 'Economy').netTotal.lte(standard.netTotal)).toBe(true)
    expect(standard.netTotal.lte(cell(czk, 500, 'Express').netTotal)).toBe(true)
    const reference = (await must(sf.configureAndQuote(flyers(500), 'CZK', 'Standard'))).pricing.effectiveQuote
    expect(standard.netTotal).toEqual(reference.netTotal)
    expect(standard.grossTotal).toEqual(reference.grossTotal)

    const eur = await must(sf.quotePriceMatrix(flyers(250), tiers, 'EUR'))
    expect(eur.currency).toBe('EUR')
    expect(cell(eur, 500, 'Standard').netTotal.lt(standard.netTotal)).toBe(true)

    const { session } = await loginCustomer(sf)
    const b2b = await must(sf.quotePriceMatrix(flyers(250), tiers, 'CZK', session.token))
    expect(cell(b2b, 500, 'Standard').netTotal.lt(standard.netTotal)).toBe(true)
  })
})

describe('Storefront facade: cart & checkout', () => {
  it('a guest edits a cart, applies FREESHIP, gets QR payment instructions and an empty cart', async () => {
    const { storefront: sf } = await createRuntime()
    const guest = await guestToken(sf)
    const added = await must(sf.addConfiguredProductToCart(guest, flyers(250), 'CZK'))
    const doubled = await must(sf.updateCartLineCopies(guest, defined(added.lines[0]).lineId, qty(2)))
    expect(doubled.linesNetTotal).toEqual(Money.rounded(added.linesNetTotal.times(2)))
    expect((await must(sf.applyCartPromo(guest, 'FREESHIP'))).appliedPromo?.freeDelivery).toBe(true)

    const options = await must(sf.getCheckoutOptions(guest, CheckoutSource.FromCart, 'CZK'))
    expect(options.paymentOptions.find(o => o.method === 'InvoiceOnAccount')?.available).toBe(false)
    expect(options.deliveryOptions.find(o => o.id === SampleDeliveryCatalog.courierStandardId)).toMatchObject({
      feeNet: Money.zero,
      freeShippingApplied: true,
    })
    const preview = await must(sf.previewCheckout(guest, CheckoutSource.FromCart, 'CZK', standardCourier))
    expect(preview.shippingNet).toEqual(Money.zero)

    const byCourier = checkoutCmd(CheckoutSource.FromCart, guestCustomer, {
      billingAddress: prague,
      deliveryChoice: standardCourier,
      customerNote: 'Leave at reception',
    })
    expect((await sf.submitCheckout(guest, { ...byCourier, paymentMethod: 'InvoiceOnAccount' })).ok).toBe(false)
    const { order, paymentInstructions } = await must(sf.submitCheckout(guest, byCourier))
    expect(order.status._tag).toBe('AwaitingPayment')
    expect(order.totals.shippingNet).toEqual(Money.zero)
    expect(paymentInstructions).toMatchObject({
      _tag: 'BankTransferQR',
      currency: 'CZK',
      amount: order.totals.grandTotalGross,
      qrPayload: expect.stringMatching(/^SPD\*1\.0\*ACC:/),
    })
    expect(await must(sf.getCart(guest))).toBeUndefined()
  })

  it('invoices confirm at once, a single-use promo redeems once, quick checkout keeps the cart, history lists both', async () => {
    const { storefront: sf } = await emptyRuntime()
    const { session, customer: found } = await loginCustomer(sf)
    const { token } = session
    const customer = defined(found)
    const buyer = StorefrontTranslators.toOrderCustomerSnapshot(customer)
    await must(sf.addConfiguredProductToCart(token, flyers(500), 'CZK'))

    const basic = SampleCatalog.catalog.categories[SampleCatalog.businessCardsId]?.presets.findIndex(
      p => p.id === PresetId.unsafe('preset-bc-basic'),
    )
    const cmd = presetCmd('cfg-quick-1', SampleCatalog.businessCardsId, basic)
    const quick = CheckoutSource.QuickSingleLine(QuickOrderItem.make({ cmd, currency: 'CZK' }))
    const serverQuote = (await must(sf.configureAndQuote(cmd, 'CZK', 'Standard', token))).pricing.effectiveQuote

    const { prefill } = await must(sf.getCheckoutOptions(token, quick, 'CZK'))
    expect(prefill).toMatchObject({ invoiceApproved: true, invoiceDueDays: 14 })

    const onInvoice = (source: CheckoutSource, promoCode?: string) =>
      sf.submitCheckout(
        token,
        checkoutCmd(source, buyer, {
          billingAddress: customer.billingAddress,
          paymentMethod: 'InvoiceOnAccount',
          promoCode,
        }),
      )
    const first = await must(onInvoice(quick, 'ONEUSE'))
    expect(first.order.status._tag).toBe('Confirmed')
    // Priced server-side from the configuration, not taken from the client.
    expect({ ...defined(first.order.lines[0]).price, quoteId: serverQuote.quoteId }).toEqual(
      StorefrontTranslators.toLinePriceSnapshot(serverQuote),
    )
    expect(first.order.totals.promoDiscountNet.gt(0)).toBe(true)
    expect(first.paymentInstructions).toEqual({
      _tag: 'InvoiceScheduled',
      dueDays: 14,
      invoiceReference: first.order.orderNumber,
    })
    expect((await must(sf.getCart(token)))?.lines).toHaveLength(1)

    expect((await onInvoice(CheckoutSource.FromCart, 'ONEUSE')).ok).toBe(false)
    const second = await must(onInvoice(CheckoutSource.FromCart))
    expect(second.order.status._tag).toBe('Confirmed')
    const history = await must(sf.listMyOrders(token))
    expect(history.map(o => o.id).sort()).toEqual([first.order.id, second.order.id].sort())
  })

  it('the full configuration (orientation, bleed, binding, delivery format, finish sides) is frozen on cart and order lines', async () => {
    const { storefront: sf } = await emptyRuntime()
    const presets = defined(SampleCatalog.catalog.categories[SampleCatalog.bookletsId]).presets
    const index = presets.findIndex(p => p.id === PresetId.unsafe('preset-booklet-a4-saddle'))
    const booklet = presetCmd('cfg-booklet-full-spec', SampleCatalog.bookletsId, index)
    const cmd: ConfigureProductCmd = {
      ...booklet,
      specs: { ...booklet.specs, orientation: 'Landscape', bleed: NonNegativeMm.unsafe(2) },
    }
    const guest = await guestToken(sf)
    const product = defined((await must(sf.addConfiguredProductToCart(guest, cmd, 'CZK'))).lines[0]).product
    expect(product.specs).toEqual({
      dimensions: { _tag: 'Flat2D', size: Dimension2D.A4 },
      orientation: 'Landscape',
      bleed: NonNegativeMm.unsafe(2),
      binding: { method: 'SaddleStitch', totalPages: 16, selfCover: false },
      deliveryFormat: { _tag: 'CutSingles' },
    })
    const cover = ProductSnapshot.component(product, ComponentKey.Cover)
    expect(cover.finishes.map(f => [f.finishId, f.finishType, f.side])).toEqual([
      [SampleCatalog.matteLaminationId, 'Lamination', 'Front'],
    ])
    // 16 pp minus a separate 4-page cover
    expect(ProductSnapshot.expectedArtworkPages(product, ComponentKey.Body)).toBe(12)
    expect(ProductSnapshot.expectedArtworkPages(product, ComponentKey.Cover)).toBe(2)

    // No bleed chosen: the digital-print default (3 mm) is frozen.
    const defaulted = await must(sf.addConfiguredProductToCart(await guestToken(sf), flyers(), 'CZK'))
    expect(defaulted.lines[0]?.product.specs.bleed).toEqual(NonNegativeMm.unsafe(3))

    const { order } = await must(
      sf.submitCheckout(guest, checkoutCmd(CheckoutSource.FromCart, individual('Eva Spec', 'eva.spec@email.cz'))),
    )
    expect(order.lines[0]?.product).toEqual(product)
  })

  it('a cart line re-opens as its exact configuration and is edited in place; replaced artwork is deleted', async () => {
    const { storefront: sf, artwork, catalog } = await emptyRuntime()
    const token = await guestToken(sf)
    const first = await uploadDraft(sf, token)
    const other = await must(sf.addConfiguredProductToCart(token, flyers(250), 'CZK'))
    const added = await must(
      sf.addConfiguredProductToCart(token, flyers(500), 'CZK', 'Express', qty(2), forMain(first.id), 'logo side first'),
    )
    const line = defined(added.lines[1])

    const config = await must(sf.getCartLineConfiguration(token, line.lineId))
    expect(config).toMatchObject({
      lineId: line.lineId,
      speed: 'Express',
      copies: 2,
      productionNote: 'logo side first',
    })
    expect(config.cmd.specs.bleed).toBeUndefined() // the default bleed is not pinned
    expect(config.artworks[ComponentKey.Main]?.id).toBe(first.id)
    const reopened = await must(catalog.configure(config.cmd))
    expect(StorefrontTranslators.toProductSnapshot(reopened.product)).toEqual(line.product)

    // The configurator re-opening the line lets go of its artwork without deleting it.
    await must(sf.deleteDraftArtwork(token, first.id))
    expect((await artwork.getById(first.id)).ok).toBe(true)

    const second = await uploadDraft(sf, token)
    const edited = await must(
      sf.updateCartLineConfiguration(
        token,
        line.lineId,
        flyers(1000),
        'CZK',
        'Standard',
        forMain(second.id),
        'new note',
      ),
    )
    expect(edited.lines.map(l => l.lineId)).toEqual(added.lines.map(l => l.lineId))
    expect(edited.lines[0]).toEqual(other.lines[0])
    const editedLine = defined(edited.lines[1])
    expect(editedLine).toMatchObject({ runQuantity: 1000, speed: 'Standard', copies: 2, productionNote: 'new note' })
    expect(editedLine.artworkIds).toEqual(forMain(second.id))
    expect(editedLine.price.netAmount.eq(line.price.netAmount)).toBe(false)
    expect((await artwork.getById(first.id)).ok).toBe(false)

    const lineId = OrderLineId.unsafe('line-missing')
    expect(await failure(sf.getCartLineConfiguration(token, lineId))).toEqual({
      _tag: 'OrderFailure',
      error: { _tag: 'CartLineNotFound', lineId },
    })
  })

  it('a line copied as an alternative gets its own copy of the artwork, so both can be checked out', async () => {
    const { storefront: sf, artwork } = await emptyRuntime()
    const token = await guestToken(sf)
    const art = await uploadDraft(sf, token)
    const add = (cmd: ConfigureProductCmd) =>
      must(sf.addConfiguredProductToCart(token, cmd, 'CZK', undefined, undefined, forMain(art.id)))
    const original = defined((await add(flyers(500))).lines[0])
    const { cmd } = await must(sf.getCartLineConfiguration(token, original.lineId))
    const copied = await add({ ...cmd, specs: { ...cmd.specs, quantity: qty(1000) } })
    expect(copied.lines).toHaveLength(2)
    expect(copied.lines[0]?.artworkIds[ComponentKey.Main]).toBe(art.id)
    const copyId = defined(copied.lines[1]?.artworkIds[ComponentKey.Main])
    expect(copyId).not.toBe(art.id)
    expect(await must(artwork.getById(copyId))).toMatchObject({ componentKey: ComponentKey.Main, owner: art.owner })

    const { order } = await must(sf.submitCheckout(token, checkoutCmd(CheckoutSource.FromCart, guestCustomer)))
    expect((await must(artwork.getById(art.id))).owner).toEqual(ArtworkOwner.OrderLineRef(order.id, 0))
    expect((await must(artwork.getById(copyId))).owner).toEqual(ArtworkOwner.OrderLineRef(order.id, 1))
  })

  it('production instructions flow from cart to order, stay editable until acceptance, then lock', async () => {
    const { storefront: sf, backoffice: bo } = await emptyRuntime()
    const { session, customer: found } = await loginCustomer(sf)
    const { token } = session
    const customer = defined(found)
    const admin = await loginStaff(bo)

    const added = await must(
      sf.addConfiguredProductToCart(
        token,
        flyers(500),
        'CZK',
        undefined,
        undefined,
        undefined,
        '  Logo side is the front  ',
      ),
    )
    expect(added.lines[0]?.productionNote).toBe('Logo side is the front')
    const { lineId } = defined(added.lines[0])
    const editNote = async (note: string) =>
      (await must(sf.updateCartLineConfiguration(token, lineId, flyers(500), 'CZK', undefined, undefined, note)))
        .lines[0]?.productionNote
    expect(await editNote('   ')).toBeUndefined()
    expect(await editNote('Match Pantone 286 C')).toBe('Match Pantone 286 C')

    const { order } = await must(
      sf.submitCheckout(
        token,
        checkoutCmd(CheckoutSource.FromCart, StorefrontTranslators.toOrderCustomerSnapshot(customer), {
          billingAddress: customer.billingAddress,
          paymentMethod: 'InvoiceOnAccount',
        }),
      ),
    )
    const line = defined(order.lines[0])
    expect(line.productionNote).toBe('Match Pantone 286 C')

    const access = OrderAccess.Mine(order.id)
    const note = 'Match Pantone 286 C, cut tight to trim'
    const updated = await must(sf.updateOrderLineProductionNote(token, access, line.lineId, note))
    expect(updated.lines[0]?.productionNote).toBe(note)
    expect(updated.statusHistory.some(e => e.note?.startsWith('Production instructions updated'))).toBe(true)
    expect((await must(bo.getOrder(admin, order.id))).lines[0]?.productionNote).toBe(note)

    await must(bo.acceptOrder(admin, order.id))
    expect(await failure(sf.updateOrderLineProductionNote(token, access, line.lineId, 'Too late'))).toEqual({
      _tag: 'OrderFailure',
      error: { _tag: 'ProductionNoteLocked', orderId: order.id, status: { _tag: 'Accepted' } },
    })
  })
})

describe('Storefront facade: placed orders', () => {
  it('draft artwork follows checkout to the order line; uploads lock on acceptance unless changes are requested', async () => {
    const { storefront: sf, backoffice: bo } = await emptyRuntime()
    const { session, customer: found } = await loginCustomer(sf)
    const { token } = session
    const customer = defined(found)
    const admin = await loginStaff(bo)

    const draft = await uploadDraft(
      sf,
      token,
      ArtworkUploadPayload.make({
        file: {
          original: await stage(sf, token, { fileName: 'flyers-draft-press.pdf' }),
          preview: await stage(sf, token, { bytes: svgPreview, purpose: 'Preview', fileName: 'preview.svg' }),
        },
        pageCount: 2,
      }),
    )
    expect(draft.owner).toEqual(ArtworkOwner.Draft(Shopper.Customer(customer.id)))
    expect(draft.latestRevision.file).toMatchObject({
      fileName: 'flyers-draft-press.pdf',
      original: { format: 'pdf' },
      preview: { format: 'svg' },
    })

    await must(sf.addConfiguredProductToCart(token, flyers(500), 'CZK', 'Standard', qty(1), forMain(draft.id)))
    await must(sf.addConfiguredProductToCart(token, flyers(1000), 'CZK'))
    const { order } = await must(
      sf.submitCheckout(
        token,
        checkoutCmd(CheckoutSource.FromCart, StorefrontTranslators.toOrderCustomerSnapshot(customer), {
          billingAddress: customer.billingAddress,
          paymentMethod: 'InvoiceOnAccount',
        }),
      ),
    )
    expect(order.lines[0]?.artworkIds).toEqual(forMain(draft.id))
    const access = OrderAccess.Mine(order.id)
    const claimed = await must(sf.listOrderArtworks(token, access))
    expect(claimed.map(a => [a.id, a.owner])).toEqual([[draft.id, ArtworkOwner.OrderLineRef(order.id, 0)]])

    // Before acceptance the missing artwork of line 1 can be added.
    const upload = async (fileName: string, pageCount: number) =>
      sf.uploadOrderLineArtwork(
        token,
        access,
        1,
        ComponentKey.Main,
        await pdfPayload(sf, token, { fileName, pageCount }),
      )
    const late = await must(upload('line2-artwork.pdf', 1))
    expect(late.owner).toEqual(ArtworkOwner.OrderLineRef(order.id, 1))

    await must(bo.acceptOrder(admin, order.id, nes('Accepted for prepress')))
    expect(await failure(upload('late-upload.pdf', 2))).toEqual({
      _tag: 'OrderAlreadyAcceptedForArtwork',
      orderId: order.id,
      status: { _tag: 'Accepted' },
    })

    // Once prepress asks for changes, a corrected file is welcome again.
    await must(bo.requestArtworkChanges(admin, late.id, nes('Please outline fonts')))
    const corrected = await pdfPayload(sf, token, { fileName: 'line2-artwork-v2.pdf', pageCount: 1 })
    const fixed = await must(sf.reuploadOrderArtwork(token, access, late.id, corrected))
    expect(fixed.revisionCount).toBe(2)
    expect(fixed.latestRevision.file.fileName).toBe('line2-artwork-v2.pdf')
  })

  it('a guest order opens by its e-mailed link from any session: view, pay, upload and revise artwork, nothing else', async () => {
    const { storefront: sf, backoffice: bo } = await emptyRuntime()
    const admin = await loginStaff(bo)
    const checkoutSession = await guestToken(sf)
    const placeOrder = async (address: string) =>
      (
        await must(
          sf.submitCheckout(checkoutSession, checkoutCmd(flyerItem(), { ...guestCustomer, email: email(address) })),
        )
      ).order
    const order = await placeOrder('anna@example.com')
    const other = await placeOrder('someone.else@example.com')
    const key = defined(order.accessKey)
    expect(defined(other.accessKey)).not.toBe(key)
    const link = OrderAccess.Link(key)

    // The e-mail is opened later, in a new browser: a fresh guest session holding only the link.
    const token = await guestToken(sf)
    const opened = await must(sf.getOrder(token, link))
    expect(opened).toMatchObject({ id: order.id, accessKey: key })
    expect(await must(sf.getOrderPaymentInstructions(token, link))).toMatchObject({
      _tag: 'BankTransferQR',
      amount: opened.totals.grandTotalGross,
    })
    const payloadOf = (fileName: string) => pdfPayload(sf, token, { fileName })
    const uploadTo = async (access: OrderAccess, fileName: string) =>
      sf.uploadOrderLineArtwork(token, access, 0, ComponentKey.Main, await payloadOf(fileName))
    const art = await must(uploadTo(link, 'guest-flyer.pdf'))
    expect(art.owner).toEqual(ArtworkOwner.OrderLineRef(order.id, 0))
    const noted = await must(
      sf.updateOrderLineProductionNote(token, link, defined(opened.lines[0]).lineId, 'Matte look please'),
    )
    expect(noted.lines[0]?.productionNote).toBe('Matte look please')
    expect(noted.statusHistory.at(-1)?.actor).toEqual({ _tag: 'Customer', name: guestCustomer.fullName })
    expect((await must(sf.listOrderArtworks(token, link))).map(a => a.id)).toEqual([art.id])

    // Neither a wrong key, nor the id route without an account, nor this link on another order's artwork.
    const wrongKey = OrderAccessKey.unsafe('not-the-right-order-key')
    expect(await failure(sf.getOrder(token, OrderAccess.Link(wrongKey)))).toEqual(linkNotFound)
    expect(await failure(sf.getOrder(token, OrderAccess.Mine(order.id)))).toEqual({ _tag: 'NotACustomerSession' })
    const otherArt = await must(uploadTo(OrderAccess.Link(defined(other.accessKey)), 'other.pdf'))
    expect(await failure(sf.reuploadOrderArtwork(token, link, otherArt.id, await payloadOf('cross.pdf')))).toEqual({
      _tag: 'OrderNotOwned',
      orderId: order.id,
    })

    // Prepress asks for a new file after acceptance: the guest revises it through the link.
    await must(bo.acceptOrder(admin, order.id))
    expect(await failure(uploadTo(link, 'late.pdf'))).toEqual({
      _tag: 'OrderAlreadyAcceptedForArtwork',
      orderId: order.id,
      status: { _tag: 'Accepted' },
    })
    await must(bo.requestArtworkChanges(admin, art.id, nes('Please add 3 mm bleed')))
    const fixed = await must(sf.reuploadOrderArtwork(token, link, art.id, await payloadOf('guest-flyer-v2.pdf')))
    expect(fixed.revisionCount).toBe(2)
    expect(fixed.latestRevision.file.fileName).toBe('guest-flyer-v2.pdf')

    // Signed-in customers do not get it into their history, but the link works for them too.
    const { session } = await loginCustomer(sf)
    expect((await must(sf.listMyOrders(session.token))).map(o => o.id)).not.toContain(order.id)
    expect((await must(sf.getOrder(session.token, link))).id).toBe(order.id)
  })

  it('a signed-in customer links a guest order to their account via its private link', async () => {
    const { storefront: sf } = await emptyRuntime()
    const guest = await guestToken(sf)
    const { order } = await must(
      sf.submitCheckout(guest, checkoutCmd(flyerItem(), { ...guestCustomer, email: email('guest.claim@example.com') })),
    )
    const key = defined(order.accessKey)
    expect(await failure(sf.linkGuestOrderToAccount(guest, key))).toEqual({ _tag: 'NotACustomerSession' })

    const { session, customer } = await loginCustomer(sf)
    const { token } = session
    const unknown = OrderAccessKey.unsafe('not-a-real-order-key')
    expect(await failure(sf.linkGuestOrderToAccount(token, unknown))).toEqual(linkNotFound)

    // Linking attaches the order to the account and revokes the bearer link.
    const linked = await must(sf.linkGuestOrderToAccount(token, key))
    expect(linked.id).toBe(order.id)
    expect(linked.customer.customerId).toBe(defined(customer).id)
    expect(linked.accessKey).toBeUndefined()
    expect((await must(sf.listMyOrders(token))).map(o => o.id)).toContain(order.id)
    expect((await must(sf.getOrder(token, OrderAccess.Mine(order.id)))).id).toBe(order.id)
    expect(await failure(sf.getOrder(token, OrderAccess.Link(key)))).toEqual(linkNotFound)
    expect(await failure(sf.linkGuestOrderToAccount(token, key))).toEqual(linkNotFound)
  })

  it('order-line revisions are capped per customer tier and a capped upload stays staged', async () => {
    const { storefront: sf, artwork } = await emptyRuntime()
    const { session, customer } = await loginCustomer(sf)
    const { token } = session
    expect(CustomerView.isActiveB2b(defined(customer))).toBe(true)
    const limit = defined(ArtworkStoragePolicy.default.b2b.maxRevisionsPerArtwork)
    const { order } = await must(
      sf.submitCheckout(
        token,
        checkoutCmd(flyerItem(), { ...guestCustomer, customerId: defined(customer).id }, { billingAddress: prague }),
      ),
    )
    const access = OrderAccess.Mine(order.id)
    const revision = () => pdfPayload(sf, token, { fileName: 'rev.pdf' })
    const first = await must(sf.uploadOrderLineArtwork(token, access, 0, ComponentKey.Main, await revision()))
    for (let n = 2; n <= limit; n++) await must(sf.reuploadOrderArtwork(token, access, first.id, await revision()))
    const refused = await revision()
    expect(await failure(sf.reuploadOrderArtwork(token, access, first.id, refused))).toEqual({
      _tag: 'ArtworkFailure',
      error: { _tag: 'TooManyRevisions', id: first.id, max: limit },
    })
    expect((await must(artwork.getById(first.id))).revisionCount).toBe(limit)
    // The refused upload was not consumed: it can still be claimed elsewhere.
    expect((await uploadDraft(sf, token, refused)).latestRevision.file.fileName).toBe('rev.pdf')
  })
})

describe('Storefront facade: uploads', () => {
  it("draft artwork belongs to the session's shopper: others cannot delete, attach or check it out", async () => {
    const { storefront: sf, artwork } = await emptyRuntime()
    const owner = await sf.startSession()
    const { token } = owner.session
    const thief = await guestToken(sf)
    const art = await uploadDraft(sf, token)
    const second = await uploadDraft(sf, token)

    const forged = SessionToken.unsafe('forged-token')
    expect(await failure(sf.beginUpload(forged, 'Original', nes('flyer.pdf'), sizeOf(pdf)))).toEqual(sessionNotFound)

    const addWith = (session: SessionToken, id: ArtworkId) =>
      sf.addConfiguredProductToCart(session, flyers(500), 'CZK', undefined, undefined, forMain(id))
    const notOwned = (artworkId: ArtworkId): StorefrontError => ({ _tag: 'DraftArtworkNotOwned', artworkId })
    const unknown = ArtworkId.unsafe('art-999999')
    expect(await failure(sf.deleteDraftArtwork(thief, art.id))).toEqual(notOwned(art.id))
    expect(await failure(addWith(thief, art.id))).toEqual(notOwned(art.id))
    expect(await failure(addWith(token, unknown))).toEqual(notOwned(unknown))
    const stolen = flyerItem(500, { artworkIds: forMain(art.id) })
    expect(await failure(sf.submitCheckout(thief, checkoutCmd(stolen, guestCustomer)))).toEqual(notOwned(art.id))

    const { subject } = owner.session
    if (subject._tag !== 'Guest') throw new Error('expected a guest session')
    expect((await must(artwork.getById(art.id))).owner).toEqual(ArtworkOwner.Draft(Shopper.Guest(subject.guestId)))
    expect((await must(addWith(token, art.id))).lines[0]?.artworkIds).toEqual(forMain(art.id))
    await must(sf.deleteDraftArtwork(token, second.id))
    expect((await artwork.getById(second.id)).ok).toBe(false)
  })

  it('bytes are verified on their way in, claimed once by their owner only, and bad files are refused', async () => {
    const { storefront: sf, blobs } = await emptyRuntime()
    const policy = ArtworkStoragePolicy.default
    const name = nes('flyer.pdf')
    const token = await guestToken(sf)
    const thief = await guestToken(sf)
    const artworkFailure = (error: unknown) => ({ _tag: 'ArtworkFailure', error })
    const claim = (session: SessionToken, file: FileUpload) =>
      sf.uploadDraftArtwork(
        session,
        ComponentKey.Main,
        Dimension2D.A5,
        2,
        ArtworkUploadPayload.make({ file, pageCount: 2 }),
      )
    const begin = async (size: ByteSize) => must(sf.beginUpload(token, 'Original', name, size))
    const put = (session: SessionToken, id: typeof ticket.id, bytes: Uint8Array) =>
      sf.receiveUpload(session, id, PartNumber.First, Bytes.streamOf(bytes))

    const ticket = await begin(sizeOf(pdf))
    const { id } = ticket
    expect(ticket).toMatchObject({
      target: { _tag: 'ThroughApi', partSize: policy.uploadPartSize },
      size: sizeOf(pdf),
    })
    // Someone else's upload looks missing, both when sending its bytes and when claiming it.
    const notFound = artworkFailure({ _tag: 'UploadNotFound', id })
    expect(await failure(put(thief, id, pdf))).toEqual(notFound)
    expect(await failure(claim(token, { original: id }))).toEqual(artworkFailure({ _tag: 'UploadNotReceived', id }))
    const received = await must(sendParts(ticket, pdf, (part, body) => sf.receiveUpload(token, id, part, body)))
    expect(received.content).toMatchObject({ format: 'pdf', size: sizeOf(pdf), sha256: Sha256.digest(pdf) })
    // The last part sent again: the same answer, as if its response had been lost.
    expect(await must(put(token, id, pdf))).toEqual({ _tag: 'Complete', upload: received })
    expect(await failure(claim(thief, { original: id }))).toEqual(notFound)

    const { file } = (await must(claim(token, { original: id }))).latestRevision
    expect(file.fileName).toBe(name)
    expect(file.original).toEqual({
      key: file.original.key,
      format: 'pdf',
      size: received.content.size,
      sha256: received.content.sha256,
    })
    expect(await failure(claim(token, { original: id }))).toEqual(notFound)
    const stored = defined(await must(blobs.open(file.original.key)))
    expect(await Bytes.collect(stored.body)).toEqual(pdf)

    // Refused bytes: wrong format (and a retry of it), fewer than announced.
    const page = await begin(sizeOf(html))
    for (const _ of ['first', 'retry']) {
      const refused = await failure(put(token, page.id, html))
      expect(refused).toMatchObject(artworkFailure({ _tag: 'FileRejected', reason: { _tag: 'UnsupportedFormat' } }))
      expect(refused).not.toHaveProperty('error.reason.detected', expect.anything())
    }
    const short = await begin(ByteSize.bytes(pdf.length + 10))
    expect(await failure(put(token, short.id, pdf))).toMatchObject(
      artworkFailure({ _tag: 'FileRejected', reason: { _tag: 'SizeMismatch', received: sizeOf(pdf) } }),
    )

    // Refused announcements: over the tier's or the preview limit.
    const over = (max: ByteSize) => ByteSize.bytes(max + 1)
    const tooLarge = (max: ByteSize) => artworkFailure({ _tag: 'FileTooLarge', size: over(max), max })
    const { maxFileBytes } = policy.standard
    expect(await failure(sf.beginUpload(token, 'Original', name, over(maxFileBytes)))).toEqual(tooLarge(maxFileBytes))
    const { session: b2b, customer } = await loginCustomer(sf)
    expect(CustomerView.isActiveB2b(defined(customer))).toBe(true)
    expect((await must(sf.beginUpload(b2b.token, 'Original', name, over(maxFileBytes)))).size).toBe(over(maxFileBytes))
    const { maxPreviewBytes } = policy
    expect(await failure(sf.beginUpload(token, 'Preview', name, over(maxPreviewBytes)))).toEqual(
      tooLarge(maxPreviewBytes),
    )

    // A preview cannot be claimed as the original.
    const preview = await stage(sf, token, { bytes: svgPreview, purpose: 'Preview', fileName: 'p.svg' })
    expect(await failure(claim(token, { original: preview }))).toEqual(
      artworkFailure({ _tag: 'UploadPurposeMismatch', id: preview, expected: 'Original' }),
    )
  })
})
