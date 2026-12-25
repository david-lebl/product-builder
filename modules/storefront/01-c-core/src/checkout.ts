import { ArtworkOwner, type ArtworkSubmissionView } from '@mpb/artwork-core'
import { type CustomerView, CzechBusinessIds, Ico } from '@mpb/customers-core'
import { DesignDocument, ProductionOutputId, ProductionProfiles } from '@mpb/design-core'
import {
  type AppliedPromoSnapshot,
  CartLine,
  type DeliverySelection,
  type OrderCustomerSnapshot,
  OrderLineId,
  OrderNumber,
  type OrderView,
  ProductSnapshot,
} from '@mpb/ordering-core'
import type { PromoEvaluation } from '@mpb/pricing-core'
import {
  type Address,
  type ComponentKey,
  type Currency,
  type Decimal,
  Decimals,
  DesignSnapshotId,
  err,
  Instant,
  Money,
  NonEmptyString,
  OrderId,
  ok,
  Result,
  TaxRate,
} from '@mpb/shared'
import type { CheckoutPreview, CheckoutSource, StorefrontFacade } from '@mpb/storefront-api'
import type { Drafts } from './drafts.ts'
import type { Quoting } from './quoting.ts'
import type { Caller, Sessions } from './sessions.ts'
import { type Answer, type StorefrontFacadeDeps, wrap } from './support.ts'
import * as Translators from './translators.ts'

/** Line id of quick-order lines in options / preview, so repeated previews don't consume the id sequence. */
const QuickPreviewLineId = OrderLineId.unsafe('quick-preview')

type Loaded = { lines: CartLine[]; appliedPromo: AppliedPromoSnapshot | undefined }

/** What the lines being checked out add up to. */
type Basket = {
  promo: AppliedPromoSnapshot | undefined
  itemsNet: Money
  /** `undefined` when the weight of some line is unknown. */
  weightGrams: Decimal | undefined
}

type AttachedArtwork = { line: CartLine; lineIndex: number; componentKey: ComponentKey; artwork: ArtworkSubmissionView }

export const itemsNetOf = (lines: readonly CartLine[]): Money =>
  Money.rounded(Money.sum(lines.map(CartLine.lineNetTotal)))

const weightOf = (lines: readonly CartLine[]): Decimal | undefined => {
  const weights = lines.map(CartLine.totalWeightGrams).filter(w => w !== undefined)
  return lines.length > 0 && weights.length === lines.length ? Decimals.sum(weights) : undefined
}

/** Tax of the lines after a discount; with mixed rates the discount is prorated by the lines' net value. */
const linesTax = (lines: readonly CartLine[], net: Money, discountedNet: Money): Money => {
  if (!Money.isPositive(net) || !Money.isPositive(discountedNet)) return Money.zero
  const rate = lines[0]!.price.taxRate
  if (lines.every(l => l.price.taxRate.eq(rate))) return TaxRate.taxOnNet(rate, discountedNet)
  const ratio = discountedNet.dividedBy(net)
  return Money.sum(
    lines.map(l => TaxRate.taxOnNet(l.price.taxRate, Money.rounded(CartLine.lineNetTotal(l).times(ratio)))),
  )
}

/** Whether `customer` may pay by invoice, and in how many days. */
export const invoiceTerms = (customer: CustomerView | undefined): { approved: boolean; dueDays?: number } =>
  customer?.status === 'Active' && customer.paymentTerms._tag === 'NetInvoice'
    ? { approved: true, dueDays: customer.paymentTerms.dueDays }
    : { approved: false }

/** The customer's shipping addresses, the default one first. */
const orderedShippingAddresses = (customer: CustomerView | undefined): Address[] => {
  if (!customer) return []
  const { shippingAddresses, defaultShippingIndex: index } = customer
  const preferred = index === undefined ? undefined : shippingAddresses[index]
  return preferred ? [preferred, ...shippingAddresses.filter((_, i) => i !== index)] : [...shippingAddresses]
}

/** The company identifiers typed at checkout, normalised; for a Czech billing address a given IČO / DIČ must be valid
 * (the same rules as customer accounts).
 */
const normalizeCompanyIds = (
  snapshot: OrderCustomerSnapshot,
  billing: Address,
): Result<
  OrderCustomerSnapshot,
  { _tag: 'CustomerFailure'; error: { _tag: 'InvalidCompanyIdentifier'; detail: string } }
> => {
  const czech = CzechBusinessIds.isCzech(billing.countryCode)
  const check = (raw: string | undefined, validate: (id: string) => Result<string, string>) => {
    if (raw === undefined) return ok(undefined)
    const compact = CzechBusinessIds.compact(raw)
    return Result.map(czech ? validate(compact) : ok(compact), NonEmptyString.unsafe)
  }
  const regNo = check(snapshot.companyRegNo, Ico.of)
  const vatId = check(snapshot.vatId, CzechBusinessIds.validateDic)
  const failed = regNo.ok ? vatId : regNo
  if (!failed.ok)
    return err({ _tag: 'CustomerFailure', error: { _tag: 'InvalidCompanyIdentifier', detail: failed.error } })
  return ok({ ...snapshot, companyRegNo: Result.toOption(regNo), vatId: Result.toOption(vatId) })
}

export function createCheckout(deps: StorefrontFacadeDeps, sessions: Sessions, quoting: Quoting, drafts: Drafts) {
  const { pricing, artwork, carts, checkoutOptions, orders, designs, production, idSequence } = deps

  const evaluatePromo = (
    code: string,
    lines: readonly CartLine[],
    currency: Currency,
    customer: CustomerView | undefined,
  ): Answer<PromoEvaluation> =>
    wrap(
      'PricingFailure',
      pricing.evaluatePromoCode({
        code,
        orderNetTotal: itemsNetOf(lines),
        categoryIds: [...new Set(lines.map(l => l.product.categoryId))],
        currency,
        customerId: customer?.id,
        customerSegment: customer?.segment,
      }),
    )

  const promoSnapshot = async (...args: Parameters<typeof evaluatePromo>): Answer<AppliedPromoSnapshot> =>
    Result.map(await evaluatePromo(...args), ({ codeId, code, discountNet, freeDelivery }) => ({
      codeId,
      code,
      discountNet,
      freeDelivery,
    }))

  /** Loads the lines to check out. Cart lines carry the server-side price snapshot taken when they were added; a
   * quick-order item is always re-configured and re-priced here — the client never supplies a price.
   */
  const loadLines = async (
    source: CheckoutSource,
    { shopper, customer }: Caller,
    quickLineId: () => Promise<OrderLineId>,
  ): Answer<Loaded> => {
    if (source._tag === 'FromCart') {
      const cart = await carts.getCart(shopper)
      return ok({ lines: cart?.lines ?? [], appliedPromo: cart?.appliedPromo })
    }
    const { cmd, currency, speed, copies, artworkIds, productionNote } = source.item
    const quoted = await quoting.quote({ customer, cmd, currency, speed })
    if (!quoted.ok) return quoted
    const line = Translators.toCartLine({
      lineId: await quickLineId(),
      product: quoted.value.configuration.product,
      speed,
      quote: quoted.value.pricing.effectiveQuote,
      copies,
      artworkIds,
      productionNote,
    })
    return ok({ lines: [line], appliedPromo: undefined })
  }

  /** Sums `loaded` up, with the promo code typed at checkout or else the cart's (re-evaluated either way). */
  const basketOf = async (
    { lines, appliedPromo }: Loaded,
    promoCode: string | undefined,
    currency: Currency,
    customer: CustomerView | undefined,
  ): Answer<Basket> => {
    const basket = { promo: undefined, itemsNet: itemsNetOf(lines), weightGrams: weightOf(lines) }
    const code = promoCode?.trim() || appliedPromo?.code
    if (!code || lines.length === 0) return ok(basket)
    return Result.map(await promoSnapshot(code, lines, currency, customer), promo => ({ ...basket, promo }))
  }

  const loadPreview = async (
    caller: Caller,
    source: CheckoutSource,
    currency: Currency,
    promoCode: string | undefined,
  ): Answer<Basket & { lines: CartLine[] }> => {
    const loaded = await loadLines(source, caller, async () => QuickPreviewLineId)
    if (!loaded.ok) return loaded
    const basket = await basketOf(loaded.value, promoCode, currency, caller.customer)
    return Result.map(basket, b => ({ ...b, lines: loaded.value.lines }))
  }

  const loadAttachedArtworks = async (lines: readonly CartLine[]): Answer<AttachedArtwork[]> => {
    const attached: AttachedArtwork[] = []
    for (const [lineIndex, line] of lines.entries())
      for (const [componentKey, artworkId] of Object.entries(line.artworkIds)) {
        const view = await wrap('ArtworkFailure', artwork.getById(artworkId))
        if (!view.ok) return view
        attached.push({ line, lineIndex, componentKey: componentKey as ComponentKey, artwork: view.value })
      }
    return ok(attached)
  }

  /** Design Studio artwork needs its source design on the server, with every photo it uses uploaded. */
  const verifyDesigns = async (caller: Caller, attached: readonly AttachedArtwork[]): Answer<void> => {
    for (const { source } of attached.map(a => a.artwork)) {
      if (source._tag !== 'DesignStudio') continue
      const { designId } = source
      const design = await wrap('DesignFailure', designs.get(designId, caller.shopper))
      if (!design.ok) return design
      const pending = DesignDocument.pendingUploads(design.value.document).map(a => a.id)
      if (pending.length > 0)
        return err({ _tag: 'DesignFailure', error: { _tag: 'PendingAssetUploads', designId, assetIds: pending } })
    }
    return ok()
  }

  /** Moves an artwork of the placed `order` to its line; for a Design Studio one also freezes the design and queues its
   * default manufacturing PDF.
   */
  const claimArtwork = async (
    caller: Caller,
    order: OrderView,
    { line, lineIndex, componentKey, artwork: { id, source } }: AttachedArtwork,
  ): Answer<void> => {
    const owner = ArtworkOwner.OrderLineRef(order.id, lineIndex)
    const claimed = await wrap('ArtworkFailure', artwork.reassignOwner(id, owner))
    if (!claimed.ok) return claimed
    if (source._tag !== 'DesignStudio') return ok()

    const snapshot = await wrap(
      'DesignFailure',
      designs.createSnapshot({
        snapshotId: DesignSnapshotId.unsafe(`dsnap-${await idSequence.next()}`),
        designId: source.designId,
        requester: caller.shopper,
        orderId: order.id,
        lineIndex,
        componentKey,
        artworkId: id,
      }),
    )
    if (!snapshot.ok) return snapshot
    const attached = await wrap('ArtworkFailure', artwork.attachDesignSnapshot(id, snapshot.value.id))
    if (!attached.ok) return attached

    const { ink } = ProductSnapshot.component(line.product, componentKey)
    // Only queued: checkout never waits for rendering, and staff can generate the PDF later if this fails.
    const queued = await production.enqueue({
      outputId: ProductionOutputId.unsafe(`pout-${await idSequence.next()}`),
      snapshotId: snapshot.value.id,
      profileId: ProductionProfiles.recommendFor(snapshot.value.document).id,
      includeWhiteUnderprint: [ink?.front, ink?.back].some(side => side?.specialInks.includes('White')),
    })
    if (!queued.ok)
      console.warn(`Enqueueing manufacturing PDF for snapshot '${snapshot.value.id}' failed:`, queued.error)
    return ok()
  }

  const facade: Pick<StorefrontFacade, 'getCheckoutOptions' | 'previewCheckout' | 'submitCheckout'> = {
    async getCheckoutOptions(token, source, currency, promoCode) {
      const caller = await sessions.caller(token)
      if (!caller.ok) return caller
      const { customer } = caller.value
      const basket = await loadPreview(caller.value, source, currency, promoCode)
      if (!basket.ok) return basket
      const { promo, itemsNet, weightGrams } = basket.value
      const invoice = invoiceTerms(customer)
      return ok({
        prefill: {
          customer,
          billingAddress: customer?.billingAddress,
          shippingAddresses: orderedShippingAddresses(customer),
          invoiceApproved: invoice.approved,
          invoiceDueDays: invoice.dueDays,
        },
        deliveryOptions: await checkoutOptions.availableDeliveryOptions(
          currency,
          itemsNet,
          weightGrams,
          promo?.freeDelivery,
        ),
        paymentOptions: await checkoutOptions.availablePaymentOptions(invoice.approved),
      })
    },

    async previewCheckout(token, source, currency, deliveryChoice, promoCode) {
      const caller = await sessions.caller(token)
      if (!caller.ok) return caller
      const basket = await loadPreview(caller.value, source, currency, promoCode)
      if (!basket.ok) return basket
      const { lines, promo, itemsNet, weightGrams } = basket.value
      let delivery: DeliverySelection | undefined
      if (deliveryChoice) {
        const resolved = await wrap(
          'OrderFailure',
          checkoutOptions.resolveDelivery(deliveryChoice, currency, itemsNet, weightGrams, promo?.freeDelivery),
        )
        if (!resolved.ok) return resolved
        delivery = resolved.value
      }
      const promoDiscountNet = Money.rounded(Money.atMost(promo?.discountNet ?? Money.zero, itemsNet))
      const discountedNet = Money.rounded(Money.sub(itemsNet, promoDiscountNet))
      const courier = delivery?._tag === 'Courier' ? delivery : undefined
      const shippingNet = courier ? Money.rounded(courier.shippingFeeNet) : Money.zero
      const shippingTax = courier ? TaxRate.taxOnNet(courier.shippingTaxRate, courier.shippingFeeNet) : Money.zero
      const taxTotal = Money.rounded(Money.add(linesTax(lines, itemsNet, discountedNet), shippingTax))
      const preview: CheckoutPreview = {
        lines,
        currency,
        itemsNetTotal: itemsNet,
        promoDiscountNet,
        appliedPromo: promo,
        delivery,
        shippingNet,
        taxTotal,
        grandTotalGross: Money.rounded(Money.sum([discountedNet, shippingNet, taxTotal])),
        totalWeightGrams: weightGrams,
      }
      return ok(preview)
    },

    async submitCheckout(token, cmd) {
      const caller = await sessions.caller(token)
      if (!caller.ok) return caller
      const { shopper, customer } = caller.value
      const buyer = normalizeCompanyIds(cmd.customer, cmd.billingAddress)
      if (!buyer.ok) return buyer
      const loaded = await loadLines(cmd.source, caller.value, async () =>
        OrderLineId.unsafe(`line-${await idSequence.next()}`),
      )
      if (!loaded.ok) return loaded
      const { lines } = loaded.value
      const currency = lines[0]?.price.currency
      if (!currency) return err({ _tag: 'OrderFailure', error: { _tag: 'EmptyCart' } })
      const basket = await basketOf(loaded.value, cmd.promoCode, currency, customer)
      if (!basket.ok) return basket
      const { promo, itemsNet, weightGrams } = basket.value
      const delivery = await wrap(
        'OrderFailure',
        checkoutOptions.resolveDelivery(cmd.deliveryChoice, currency, itemsNet, weightGrams, promo?.freeDelivery),
      )
      if (!delivery.ok) return delivery

      const invoice = invoiceTerms(customer)
      const method = cmd.paymentMethod
      const payment = (await checkoutOptions.availablePaymentOptions(invoice.approved)).find(o => o.method === method)
      if (!payment?.available) {
        const reason = payment ? (payment.unavailableReason ?? 'Not available') : 'Unknown payment method'
        return err({ _tag: 'PaymentMethodNotAllowed', method, reason })
      }

      // Fail before placing the order: every attached artwork must still be an unclaimed draft of the caller, and its
      // design (if any) complete. Cart lines were ownership-checked when added; they must not have been claimed since.
      const unclaimed =
        cmd.source._tag === 'QuickSingleLine'
          ? await drafts.verifyOwned(shopper, cmd.source.item.artworkIds)
          : await drafts.verify(
              lines.flatMap(l => Object.values(l.artworkIds)),
              v => ArtworkOwner.isDraft(v.owner),
            )
      if (!unclaimed.ok) return unclaimed
      const attached = await loadAttachedArtworks(lines)
      if (!attached.ok) return attached
      const designsReady = await verifyDesigns(caller.value, attached.value)
      if (!designsReady.ok) return designsReady

      const orderId = OrderId.unsafe(`ord-${await idSequence.next()}`)
      const year = Instant.toDate(Instant.now()).getUTCFullYear()
      const orderNumber = OrderNumber.unsafe(`ORD-${year}-${String(await idSequence.next()).padStart(4, '0')}`)
      const placed = await wrap(
        'OrderFailure',
        orders.placeOrder({
          orderId,
          orderNumber,
          customer: customer ? { ...buyer.value, customerId: customer.id, segment: customer.segment } : buyer.value,
          billingAddress: cmd.billingAddress,
          delivery: delivery.value,
          paymentMethod: method,
          invoiceApproved: invoice.approved,
          lines: lines.map(CartLine.toOrderLine),
          customerNote: cmd.customerNote,
          appliedPromo: promo,
        }),
      )
      if (!placed.ok) return placed
      const order = placed.value

      for (const a of attached.value) {
        const claimed = await claimArtwork(caller.value, order, a)
        if (!claimed.ok) return claimed
      }
      if (promo) {
        const redeemed = await wrap('PricingFailure', pricing.redeemPromoCode(promo.codeId))
        if (!redeemed.ok) return redeemed
      }
      if (cmd.source._tag === 'FromCart') await carts.clearCart(shopper)
      const paymentInstructions = await checkoutOptions.generatePaymentInstructions(
        order.orderNumber,
        method,
        order.totals.grandTotalGross,
        order.totals.currency,
        invoice.dueDays,
      )
      return ok({ order, paymentInstructions })
    },
  }
  return { ...facade, promoSnapshot }
}
