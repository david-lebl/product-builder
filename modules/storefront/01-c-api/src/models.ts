import { ArtworkSubmissionView, ColorSpace, type ExtractedFileSpecs, FileUpload } from '@mpb/artwork-core'
import { ConfigurationResult, ConfigureProductCmd } from '@mpb/catalog-core'
import { CustomerView } from '@mpb/customers-core'
import { AuthSession, type SessionToken } from '@mpb/identity-core'
import {
  AppliedPromoSnapshot,
  CartLine,
  DeliveryOptionChoice,
  DeliveryOptionQuote,
  DeliverySelection,
  OrderAccessKey,
  OrderCustomerSnapshot,
  OrderLineId,
  OrderView,
  PaymentInstructions,
  PaymentMethod,
  PaymentOption,
} from '@mpb/ordering-core'
import { PriceQuote } from '@mpb/pricing-core'
import {
  Address,
  ArtworkId,
  ComponentKey,
  Currency,
  DecimalSchema,
  DesignId,
  Dimension2D,
  dict,
  list,
  ManufacturingSpeed,
  Money,
  NonNegativeMm,
  OrderId,
  Quantity,
  tagged,
  variant,
} from '@mpb/shared'
import { z } from 'zod'

export const ExchangeRateQuote = z.object({ from: Currency, to: Currency, rate: DecimalSchema })
export type ExchangeRateQuote = z.infer<typeof ExchangeRateQuote>

// ── Artwork upload payload ───────────────────────────────────────────────────

/** Customer artwork submission (draft or order line): the staged uploads to claim (`file`, see
 * `StorefrontFacade.beginUpload`) plus the print specifications the client measured. The file's name, format and size
 * come from the verified upload, never from this payload.
 */
const artworkUploadPayload = z.object({
  file: FileUpload,
  resolutionDpi: z.int().default(300),
  bleedMm: z.int().default(3),
  colorSpace: ColorSpace.default('CMYK'),
  pageCount: z.int().optional(),
  fontsEmbedded: z.boolean().default(true),
  hasUnflattenedTransparency: z.boolean().default(false),
  trimSizeOverride: Dimension2D.optional(),
  /** When attached from Design Studio, links this artwork to the source design. */
  designId: DesignId.optional(),
})
export type ArtworkUploadPayload = z.infer<typeof artworkUploadPayload>
export const ArtworkUploadPayload = Object.assign(artworkUploadPayload, {
  /** A payload with the defaults (300 DPI, 3 mm bleed, CMYK, embedded fonts) for what is not given. */
  make: (payload: Pick<ArtworkUploadPayload, 'file'> & Partial<ArtworkUploadPayload>): ArtworkUploadPayload => ({
    resolutionDpi: 300,
    bleedMm: 3,
    colorSpace: 'CMYK',
    fontsEmbedded: true,
    hasUnflattenedTransparency: false,
    ...payload,
  }),
  extractedSpecs: (p: ArtworkUploadPayload, trimSize: Dimension2D, pageCount: number): ExtractedFileSpecs => ({
    resolutionDpi: p.resolutionDpi,
    trimSize,
    bleed: NonNegativeMm.unsafe(Math.max(0, p.bleedMm)),
    colorSpace: p.colorSpace,
    pageCount,
    fontsEmbedded: p.fontsEmbedded,
    hasUnflattenedTransparency: p.hasUnflattenedTransparency,
  }),
})

// ── Product builder & dual pricing ───────────────────────────────────────────

/** Speed tier option rendered as a card in the product builder form. */
export const SpeedTierOption = z.object({
  speed: ManufacturingSpeed,
  available: z.boolean(),
  unavailableReason: z.string().optional(),
  baseMultiplier: DecimalSchema,
  effectiveMultiplier: DecimalSchema,
  surchargePercent: DecimalSchema,
})
export type SpeedTierOption = z.infer<typeof SpeedTierOption>

/** Effective quote + optional walk-in comparison quote, so signed-in B2B customers see their savings. */
export const DualPriceQuote = z.object({
  effectiveQuote: PriceQuote,
  walkInBaseQuote: PriceQuote.optional(),
  savingsNet: Money.optional(),
  savingsPercent: DecimalSchema.optional(),
})
export type DualPriceQuote = z.infer<typeof DualPriceQuote>

/** Localized presentation line derived from the language-independent `ChargeKind` and the catalog. */
export const LocalizedChargeLine = z.object({
  label: z.string(),
  componentKey: ComponentKey.optional(),
  unitPrice: Money,
  quantity: DecimalSchema,
  total: Money,
})
export type LocalizedChargeLine = z.infer<typeof LocalizedChargeLine>

export const ProductBuilderQuoteResult = z.object({
  configuration: ConfigurationResult,
  pricing: DualPriceQuote,
  speedOptions: z.array(SpeedTierOption),
  localizedBreakdown: z.array(LocalizedChargeLine),
})
export type ProductBuilderQuoteResult = z.infer<typeof ProductBuilderQuoteResult>

// ── Session ──────────────────────────────────────────────────────────────────

/** The caller's storefront session (guest or signed-in customer) and, when signed in, their customer account. */
const shopperSession = z.object({ session: AuthSession, customer: CustomerView.optional() })
export type ShopperSession = z.infer<typeof shopperSession>
export const ShopperSession = Object.assign(shopperSession, {
  token: (s: ShopperSession): SessionToken => s.session.token,
  isSignedIn: (s: ShopperSession): boolean => s.customer !== undefined,
  /** The signed-in person's name; empty for a guest. */
  displayName: (s: ShopperSession): string => AuthSession.displayName(s.session) ?? '',
})

/** A successful sign-in: the customer's session, and the guest cart lines that could not join the customer's cart
 * because it is in another currency (normally none).
 */
export const SignedIn = z.object({ session: ShopperSession, droppedCartLines: list(CartLine) })
export type SignedIn = z.infer<typeof SignedIn>

/** A cart line re-opened in the configurator ("Edit" / "Copy as alternative"): the configuration that reproduces its
 * frozen product, plus its speed, copies, attached artworks and production note.
 */
export const CartLineConfiguration = z.object({
  lineId: OrderLineId,
  cmd: ConfigureProductCmd,
  speed: ManufacturingSpeed,
  copies: Quantity,
  artworks: dict(ArtworkSubmissionView),
  productionNote: z.string().optional(),
})
export type CartLineConfiguration = z.infer<typeof CartLineConfiguration>

// ── Checkout & order history ─────────────────────────────────────────────────

/** A single "buy now" item. Carries only the configuration, never a price: the facade re-configures and re-prices it on
 * every options / preview / submit call, so a client cannot tamper with the line price or product snapshot.
 */
const quickOrderItem = z.object({
  cmd: ConfigureProductCmd,
  currency: Currency,
  speed: ManufacturingSpeed.default('Standard'),
  copies: Quantity.default(Quantity.one),
  artworkIds: dict(ArtworkId),
  productionNote: z.string().optional(),
})
export type QuickOrderItem = z.infer<typeof quickOrderItem>
export const QuickOrderItem = Object.assign(quickOrderItem, {
  /** One copy at standard speed, without artwork, unless given. */
  make: (item: Pick<QuickOrderItem, 'cmd' | 'currency'> & Partial<QuickOrderItem>): QuickOrderItem => ({
    speed: 'Standard',
    copies: Quantity.one,
    artworkIds: {},
    ...item,
  }),
})

const checkoutSource = tagged(variant('FromCart'), variant('QuickSingleLine', { item: QuickOrderItem }))
/** Checkout either consumes the session shopper's cart (clearing it on submit) or orders a single quick item. */
export type CheckoutSource = z.infer<typeof checkoutSource>
export const CheckoutSource = Object.assign(checkoutSource, {
  FromCart: { _tag: 'FromCart' } as CheckoutSource,
  QuickSingleLine: (item: QuickOrderItem): CheckoutSource => ({ _tag: 'QuickSingleLine', item }),
})

export const CheckoutPrefill = z.object({
  customer: CustomerView.optional(),
  billingAddress: Address.optional(),
  shippingAddresses: list(Address),
  invoiceApproved: z.boolean(),
  invoiceDueDays: z.int().optional(),
})
export type CheckoutPrefill = z.infer<typeof CheckoutPrefill>

export const CheckoutOptionsView = z.object({
  prefill: CheckoutPrefill,
  deliveryOptions: z.array(DeliveryOptionQuote),
  paymentOptions: z.array(PaymentOption),
})
export type CheckoutOptionsView = z.infer<typeof CheckoutOptionsView>

export const CheckoutPreview = z.object({
  lines: z.array(CartLine),
  currency: Currency,
  itemsNetTotal: Money,
  promoDiscountNet: Money,
  appliedPromo: AppliedPromoSnapshot.optional(),
  delivery: DeliverySelection.optional(),
  shippingNet: Money,
  taxTotal: Money,
  grandTotalGross: Money,
  totalWeightGrams: DecimalSchema.optional(),
})
export type CheckoutPreview = z.infer<typeof CheckoutPreview>

export const SubmitCheckoutCmd = z.object({
  source: CheckoutSource,
  customer: OrderCustomerSnapshot,
  billingAddress: Address,
  deliveryChoice: DeliveryOptionChoice,
  paymentMethod: PaymentMethod,
  promoCode: z.string().optional(),
  customerNote: z.string().optional(),
})
export type SubmitCheckoutCmd = z.infer<typeof SubmitCheckoutCmd>

const orderAccess = tagged(variant('Mine', { orderId: OrderId }), variant('Link', { key: OrderAccessKey }))
/** How a storefront caller reaches one placed order: as the signed-in customer who placed it, or — a guest order —
 * through the secret key of the link e-mailed with it. The link is the credential: any storefront session holding it may
 * follow the order and supply its artwork, without signing in. Guest orders are never attached to an account by e-mail
 * address (an unverified address must not unlock order history).
 */
export type OrderAccess = z.infer<typeof orderAccess>
export const OrderAccess = Object.assign(orderAccess, {
  Mine: (orderId: OrderId): OrderAccess => ({ _tag: 'Mine', orderId }),
  Link: (key: OrderAccessKey): OrderAccess => ({ _tag: 'Link', key }),
})

export const CheckoutConfirmation = z.object({ order: OrderView, paymentInstructions: PaymentInstructions })
export type CheckoutConfirmation = z.infer<typeof CheckoutConfirmation>
