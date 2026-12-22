import { ArtworkOwner, type ColorSpace, FileUpload, PreflightRequirement, UploadOwner } from '@mpb/artwork-core'
import {
  type ConfiguredComponent,
  type ConfiguredProduct,
  InkConfiguration,
  PrintingProcessType,
  ProductDimensions,
} from '@mpb/catalog-core'
import { SampleManufacturing } from '@mpb/demo-data'
import {
  type ComponentPrintJob,
  type PrintStationKind,
  type ProductionSpec,
  Workflow,
  type WorkflowStep,
} from '@mpb/manufacturing-core'
import { CartLine, OrderLineId, OrderNumber } from '@mpb/ordering-core'
import { SampleCatalog } from '@mpb/seed'
import {
  ArtworkId,
  ComponentKey,
  CustomerId,
  Dimension2D,
  GuestId,
  JobId,
  LocalizedString,
  Money,
  NonNegativeMm,
  OrderId,
  Quantity,
  Shopper,
  TaxRate,
} from '@mpb/shared'
import { StorefrontTranslators } from '@mpb/storefront-core'
import { describe, expect, it } from 'vitest'
import { pricePreset } from './pricing-support.ts'
import { address, contact, createRuntime, defined, must, nes, pdf, sendParts, sizeOf } from './support.ts'

const { bookletsId, businessCardsId, coated300gsmId, rollUpsId } = SampleCatalog

// ── What an integrator translates between the contexts ───────────────────────

const printOf = (component: ConfiguredComponent) => defined(component.print)

/** The print-readiness contract of a printed component. */
const toPreflightRequirement = (product: ConfiguredProduct, key: ComponentKey): PreflightRequirement => {
  const component = defined(product.components.find(c => c.key === key))
  const { ink, printingMethod } = printOf(component)
  const { binding, bleed } = product.specs
  const special = InkConfiguration.allSpecialInks(ink).length > 0
  const allowed: ColorSpace[] = special
    ? ['CMYK', 'CMYKWithSpot', 'SpotPantone']
    : ['CMYK', 'Grayscale', 'CMYKWithSpot']
  return PreflightRequirement.make({
    expectedTrimSize: component.geometry.finishedSize,
    requiredBleed: bleed ?? StorefrontTranslators.defaultBleed(product),
    minResolutionDpi: PrintingProcessType.isLargeFormatInkjet(printingMethod.processType) ? 150 : 300,
    expectedPageCount:
      binding && key === ComponentKey.Body
        ? Math.max(1, binding.totalPages - (binding.selfCover ? 0 : 4))
        : InkConfiguration.isDoubleSided(ink)
          ? 2
          : 1,
    allowedColorSpaces: allowed,
  })
}

const stationKinds: Record<PrintingProcessType, PrintStationKind> = {
  Digital: 'Digital',
  Offset: 'Offset',
  Letterpress: 'Letterpress',
  ScreenPrint: 'ScreenPrint',
  DTG: 'DTG',
  Sublimation: 'Sublimation',
  HeatTransfer: 'DTG',
  UVCurableInkjet: 'LargeFormatInkjet',
  LatexInkjet: 'LargeFormatInkjet',
  SolventInkjet: 'LargeFormatInkjet',
}

const toPrintJob = ({ print, geometry }: ConfiguredComponent): ComponentPrintJob | undefined => {
  if (!print) return undefined
  const { imposition } = geometry
  return {
    stationKind: stationKinds[print.printingMethod.processType],
    inkNotation: InkConfiguration.notation(print.ink),
    sheetsToPrint: imposition._tag === 'SheetImposition' ? imposition.sheetsNeeded : geometry.totalFlatUnits,
    requiresGuillotineCut: imposition._tag === 'SheetImposition' && imposition.piecesPerSheet > 1,
  }
}

/** One order line as the shop floor sees it. */
const toProductionSpec = (orderId: OrderId, orderLineIndex: number, product: ConfiguredProduct): ProductionSpec => {
  const { quantity, dimensions, binding } = product.specs
  return {
    orderId,
    orderLineIndex,
    categoryId: product.categoryId,
    productLabel: LocalizedString.text(product.categoryName, 'En'),
    quantity,
    speed: 'Standard',
    components: product.components.map(c => ({
      key: c.key,
      materialName: LocalizedString.text(c.material.name, 'En'),
      printJob: toPrintJob(c),
      finishingOperations: [
        ...new Set(c.finishes.flatMap(f => StorefrontTranslators.toFinishingOperation(f.finish.finishType) ?? [])),
      ],
    })),
    hasFolding: ProductDimensions.foldTypeOpt(dimensions) !== undefined,
    bindingLabel: binding && `${binding.method} (${binding.totalPages}pp)`,
  }
}

describe('the whole showcase', () => {
  it('takes a new agency from registration over configuration, preflight and order to the shop floor', async () => {
    const shop = await createRuntime()
    const { catalog, customers, artwork, carts, orders, manufacturing, eventBus } = shop
    const events = eventBus.subscribe()

    // 1. 15 showcase listings, in order.
    const listings = Object.values((await catalog.getCatalog()).showcases).sort((a, b) => a.sortOrder - b.sortOrder)
    expect(listings.map(l => l.sortOrder)).toEqual(Array.from({ length: 15 }, (_, i) => i + 1))

    // 2. A new agency is approved, gets the Gold tier and invoice terms.
    const customerId = CustomerId.unsafe('cust-new-agency')
    const registered = await must(
      customers.register({
        id: customerId,
        segment: 'Agency',
        company: {
          legalName: nes('Pixel Craft s.r.o.'),
          registrationNumber: nes('22334459'),
          vatId: nes('CZ22334459'),
          contactPerson: nes('Ondřej Marek'),
        },
        contact: contact('Ondřej', 'Marek', 'ondrej@pixelcraft.cz', { phone: nes('+420 601 234 567') }),
        billingAddress: address('Korunní 45', 'Praha', '12000'),
        additionalContacts: [],
        shippingAddresses: [],
      }),
    )
    expect(registered.status).toBe('PendingApproval')
    expect((await must(customers.approve(customerId))).status).toBe('Active')
    const gold = await must(customers.changeTier(customerId, 'Gold'))
    expect(gold.tier).toBe('Gold')
    const customer = await must(
      customers.grantPaymentTerms(customerId, {
        _tag: 'NetInvoice',
        dueDays: 14,
        creditLimit: { amount: Money.unsafe('200000'), currency: 'CZK' },
      }),
    )

    // 3. A premium roll-up (graphic + stand) and a saddle-stitched A4 booklet (cover + body).
    const buyer = { customerId, customerTier: gold.tier, customerSegment: gold.segment }
    const rollup = await pricePreset(shop, rollUpsId, 'preset-rollup-premium-100x200', {
      ...buyer,
      promoCode: 'AGENCY15',
    })
    const booklet = await pricePreset(shop, bookletsId, 'preset-booklet-a4-saddle', buyer)
    expect(rollup.quote.promoDiscount).toBeDefined()

    // 4. The roll-up graphic passes preflight (180 dpi is enough for large format) and an operator approves it.
    const guest = Shopper.Guest(GuestId.unsafe('guest-1'))
    const owner = UploadOwner.Shopper(guest)
    const ticket = await must(
      artwork.beginUpload({
        owner,
        purpose: 'Original',
        fileName: nes('rollup-banner-100x200.pdf'),
        size: sizeOf(pdf),
        uploader: 'B2b',
      }),
    )
    await must(sendParts(ticket, pdf, (part, body) => artwork.receiveUpload(ticket.id, owner, part, body)))
    const uploaded = await must(
      artwork.upload({
        artworkId: ArtworkId.unsafe('art-rollup-main-1'),
        owner: ArtworkOwner.Draft(guest),
        componentKey: ComponentKey.Main,
        file: FileUpload.parse({ original: ticket.id }),
        extractedSpecs: {
          resolutionDpi: 180,
          trimSize: Dimension2D.unsafeMm(1000, 2000),
          bleed: NonNegativeMm.unsafe(5),
          colorSpace: 'CMYK',
          pageCount: 1,
          fontsEmbedded: true,
          hasUnflattenedTransparency: false,
        },
        requirement: toPreflightRequirement(rollup.configuration.product, ComponentKey.Main),
        uploader: 'B2b',
        uploadedBy: owner,
      }),
    )
    expect(uploaded.status._tag).toBe('PreflightPassed')
    const approved = await must(artwork.approve(uploaded.id, SampleManufacturing.empPrepressId))
    expect(approved.status._tag).toBe('OperatorApproved')

    // 5. Both lines go through the cart into an order on account, which starts confirmed.
    const line = (id: string, { configuration, quote }: typeof rollup, artworkIds = {}) =>
      StorefrontTranslators.toCartLine({
        lineId: OrderLineId.unsafe(id),
        product: configuration.product,
        speed: 'Standard',
        quote,
        artworkIds,
      })
    const lines = [line('line-1', rollup, { [ComponentKey.Main]: approved.id }), line('line-2', booklet)] as const
    const shopper = Shopper.Guest(GuestId.unsafe('guest-showcase'))
    await must(carts.addLine(shopper, lines[0]))
    expect((await must(carts.addLine(shopper, lines[1]))).lines).toHaveLength(2)
    const order = await must(
      orders.placeOrder({
        orderId: OrderId.unsafe('ord-2026-0001'),
        orderNumber: OrderNumber.unsafe('2026-0001'),
        customer: StorefrontTranslators.toOrderCustomerSnapshot(customer),
        billingAddress: customer.billingAddress,
        delivery: {
          _tag: 'Courier',
          serviceId: nes('ppl-cz'),
          shippingAddress: customer.billingAddress,
          shippingFeeNet: Money.unsafe('149.00'),
          shippingTaxRate: TaxRate.czStandard,
        },
        paymentMethod: 'InvoiceOnAccount',
        invoiceApproved: customer.paymentTerms._tag !== 'PrepaidOnly',
        lines: lines.map(CartLine.toOrderLine),
      }),
    )
    expect(order.status._tag).toBe('Confirmed')
    expect(order.totals.linesNetTotal).toEqual(Money.rounded(rollup.quote.netTotal.plus(booklet.quote.netTotal)))

    // 6. Express is refused for long runs and for embossing or foil.
    const express = (quantity: number, finishing: Parameters<typeof manufacturing.checkSpeedAvailability>[5]) =>
      manufacturing.checkSpeedAvailability(
        businessCardsId,
        'Express',
        Quantity.unsafe(quantity),
        1,
        [coated300gsmId],
        finishing,
      )
    expect((await express(5000, [])).ok).toBe(false)
    expect((await express(100, ['EmbossingOrFoil'])).ok).toBe(false)

    // 7. The order enters the shop floor, which raises the live load.
    const before = await manufacturing.currentCapacity()
    const job = await must(
      manufacturing.createJob(JobId.unsafe('job-2026-0001'), [
        toProductionSpec(order.id, 0, rollup.configuration.product),
        toProductionSpec(order.id, 1, booklet.configuration.product),
      ]),
    )
    const after = await manufacturing.currentCapacity()
    expect(before.globalUtilisation.isZero()).toBe(true)
    expect(after.globalUtilisation.gte(before.globalUtilisation)).toBe(true)

    // The unprinted stand needs assembly only and is ready at once, in parallel with the prepress of the graphic.
    const workflow = defined(job.workflows[0])
    const stationsOf = (key: ComponentKey) => workflow.steps.filter(s => s.componentKey === key)
    const stationTypes = (steps: WorkflowStep[]) => steps.map(s => s.stationType)
    expect(stationTypes(stationsOf(ComponentKey.Stand))).toEqual(['Assembly'])
    expect(stationTypes(stationsOf(ComponentKey.Main))).toEqual(['LargeFormatPrinter', 'Laminator'])
    const stand = defined(stationsOf(ComponentKey.Stand)[0])
    const claimed = await must(
      manufacturing.claimStep(job.id, workflow.id, stand.id, SampleManufacturing.empLargeFmtId),
    )
    expect(claimed.workflows[0]?.status).toBe('InProgress')
    const done = await must(manufacturing.completeStep(job.id, workflow.id, stand.id, 'Stand checked & loaded'))
    expect(done.workflows[0]?.steps.find(s => s.id === stand.id)?.status).toBe('Completed')

    // A machine under maintenance takes no work.
    const ready = defined(Workflow.readySteps(workflow)[0])
    const { empLeadAllId, machMaintenanceId } = SampleManufacturing
    expect((await manufacturing.claimStep(job.id, workflow.id, ready.id, empLeadAllId, machMaintenanceId)).ok).toBe(
      false,
    )

    // 8. Every context announced its part on the shared event bus.
    expect(events.drain().map(e => e._tag)).toEqual(
      expect.arrayContaining([
        'CustomerRegistered',
        'QuoteIssued',
        'ArtworkApproved',
        'OrderConfirmed',
        'ProductionJobCreated',
        'WorkflowStepCompleted',
      ]),
    )
    events.close()
  })
})
