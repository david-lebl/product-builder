import { ArtworkSubmissionView, ColorSpace, type ExtractedFileSpecs, FileUpload } from '@mpb/artwork-core'
import { PresetId } from '@mpb/catalog-core'
import { CustomerView } from '@mpb/customers-core'
import { AuthSession, EmployeeRole } from '@mpb/identity-core'
import {
  BankAccountConfig,
  CourierServiceOption,
  OrderNumber,
  OrderStatus,
  OrderView,
  ShopPickupLocation,
} from '@mpb/ordering-core'
import { CustomerPriceAgreement, MarginAnalysis, PriceQuote } from '@mpb/pricing-core'
import {
  CategoryId,
  Currency,
  CustomerId,
  CustomerTier,
  type Dimension2D,
  EmailAddress,
  EmployeeId,
  enumDict,
  LocalizedString,
  list,
  ManufacturingSpeed,
  NonEmptyString,
  NonNegativeMm,
  OrderId,
  Quantity,
} from '@mpb/shared'
import { z } from 'zod'

// ── Staff auth & dashboard ───────────────────────────────────────────────────

/** `employee` is the session's principal (without its `_tag`, as only employees get here). */
export const StaffAuthResult = z.object({
  session: AuthSession,
  employee: z.object({
    employeeId: EmployeeId,
    displayName: NonEmptyString,
    email: EmailAddress,
    /** A set. */
    roles: list(EmployeeRole),
  }),
})
export type StaffAuthResult = z.infer<typeof StaffAuthResult>

export const BackofficeDashboardSummary = z.object({
  totalOrders: z.int(),
  ordersAwaitingIntake: z.int(),
  ordersAwaitingPayment: z.int(),
  ordersAccepted: z.int(),
  ordersInProduction: z.int(),
  ordersReadyForDispatch: z.int(),
  ordersOnHold: z.int(),
  ordersCompleted: z.int(),
  pendingB2BCustomers: z.int(),
  totalCustomers: z.int(),
  activePromoCodes: z.int(),
  catalogCategoryCount: z.int(),
  catalogMaterialCount: z.int(),
  recentOrders: list(OrderView),
  pendingCustomers: list(CustomerView),
})
export type BackofficeDashboardSummary = z.infer<typeof BackofficeDashboardSummary>

export const CustomerArtworkEntry = z.object({
  artwork: ArtworkSubmissionView,
  orderId: OrderId,
  orderNumber: OrderNumber,
  orderStatus: OrderStatus,
  lineIndex: z.int(),
  productName: LocalizedString,
})
export type CustomerArtworkEntry = z.infer<typeof CustomerArtworkEntry>

/** Staff artwork submission: the staged uploads to claim (`file`, see `BackofficeFacade.beginUpload`) plus the print
 * specifications. Name, format and size come from the verified upload.
 */
const staffArtworkUploadPayload = z.object({
  file: FileUpload,
  resolutionDpi: z.int().default(300),
  bleedMm: z.int().default(3),
  colorSpace: ColorSpace.default('CMYK'),
  pageCount: z.int().optional(),
  fontsEmbedded: z.boolean().default(true),
})
export type StaffArtworkUploadPayload = z.infer<typeof staffArtworkUploadPayload>
export const StaffArtworkUploadPayload = Object.assign(staffArtworkUploadPayload, {
  /** A payload with the defaults (300 DPI, 3 mm bleed, CMYK, embedded fonts) for what is not given. */
  make: (
    payload: Pick<StaffArtworkUploadPayload, 'file'> & Partial<StaffArtworkUploadPayload>,
  ): StaffArtworkUploadPayload => ({
    resolutionDpi: 300,
    bleedMm: 3,
    colorSpace: 'CMYK',
    fontsEmbedded: true,
    ...payload,
  }),
  extractedSpecs: (p: StaffArtworkUploadPayload, trimSize: Dimension2D, pageCount: number): ExtractedFileSpecs => ({
    resolutionDpi: p.resolutionDpi,
    trimSize,
    bleed: NonNegativeMm.unsafe(Math.max(0, p.bleedMm)),
    colorSpace: p.colorSpace,
    pageCount,
    fontsEmbedded: p.fontsEmbedded,
    hasUnflattenedTransparency: false,
  }),
})

// ── Customers, margin simulation & store settings ────────────────────────────

export const CustomerDetailView = z.object({
  customer: CustomerView,
  orders: list(OrderView),
  agreements: list(CustomerPriceAgreement),
  artworks: list(CustomerArtworkEntry),
})
export type CustomerDetailView = z.infer<typeof CustomerDetailView>

export const MarginSimulationCmd = z.object({
  categoryId: CategoryId,
  presetId: PresetId,
  quantity: Quantity,
  currency: Currency,
  speed: ManufacturingSpeed.default('Standard'),
  customerId: CustomerId.optional(),
  customerTier: CustomerTier.optional(),
  promoCode: z.string().optional(),
})
export type MarginSimulationCmd = z.infer<typeof MarginSimulationCmd>

export const MarginSimulationResult = z.object({
  quote: PriceQuote,
  margin: MarginAnalysis,
  sheetsUsedTotal: z.int(),
})
export type MarginSimulationResult = z.infer<typeof MarginSimulationResult>

export const StoreDeliverySettingsView = z.object({
  pickupLocations: list(ShopPickupLocation),
  couriersByCurrency: enumDict(Currency, z.array(CourierServiceOption)).default({}),
  bankAccounts: enumDict(Currency, BankAccountConfig).default({}),
})
export type StoreDeliverySettingsView = z.infer<typeof StoreDeliverySettingsView>
