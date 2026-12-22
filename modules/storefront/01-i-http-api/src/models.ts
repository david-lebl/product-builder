import { UploadId } from '@mpb/artwork-core'
import { ConfigureProductCmd, PresetId, ProductSpecs } from '@mpb/catalog-core'
import { DesignAssetRecord, DesignDocument } from '@mpb/design-core'
import { LoginIdentifier, OtpChallengeId, OtpCode } from '@mpb/identity-core'
import { CartView, DeliveryOptionChoice } from '@mpb/ordering-core'
import {
  Address,
  ArtworkId,
  CategoryId,
  ComponentKey,
  Currency,
  DesignId,
  Dimension2D,
  dict,
  EmailAddress,
  FinishId,
  Language,
  list,
  ManufacturingSpeed,
  MaterialId,
  NonEmptyString,
  PrintingMethodId,
  Quantity,
  Sha256Digest,
} from '@mpb/shared'
import { ArtworkUploadPayload, CheckoutSource } from '@mpb/storefront-api'
import { z } from 'zod'

// ── Product builder ──────────────────────────────────────────────────────────

export const CompatibleFinishesRequest = z.object({
  categoryId: CategoryId,
  componentKey: ComponentKey,
  materialId: MaterialId,
  printingMethodId: PrintingMethodId.optional(),
  alreadySelectedFinishIds: list(FinishId),
})
export type CompatibleFinishesRequest = z.infer<typeof CompatibleFinishesRequest>

export const FinishLimitsRequest = z.object({
  categoryId: CategoryId,
  componentKey: ComponentKey,
  materialId: MaterialId,
  printingMethodId: PrintingMethodId.optional(),
})
export type FinishLimitsRequest = z.infer<typeof FinishLimitsRequest>

export const ConfigureAndQuoteRequest = z.object({
  cmd: ConfigureProductCmd,
  currency: Currency,
  speed: ManufacturingSpeed.default('Standard'),
  promoCode: z.string().optional(),
  lang: Language.default('En'),
})
export type ConfigureAndQuoteRequest = z.infer<typeof ConfigureAndQuoteRequest>

export const PricePresetRequest = z.object({
  categoryId: CategoryId,
  presetId: PresetId,
  currency: Currency,
  speed: ManufacturingSpeed.default('Standard'),
  specsOverride: ProductSpecs.optional(),
  lang: Language.default('En'),
})
export type PricePresetRequest = z.infer<typeof PricePresetRequest>

export const PriceMatrixRequest = z.object({
  cmd: ConfigureProductCmd,
  quantities: list(Quantity),
  currency: Currency,
  promoCode: z.string().optional(),
})
export type PriceMatrixRequest = z.infer<typeof PriceMatrixRequest>

// ── Authentication ───────────────────────────────────────────────────────────

export const PasswordLoginRequest = z.object({ email: EmailAddress, password: NonEmptyString })
export type PasswordLoginRequest = z.infer<typeof PasswordLoginRequest>

export const OtpRequest = z.object({ identifier: LoginIdentifier, language: Language.default('En') })
export type OtpRequest = z.infer<typeof OtpRequest>

export const OtpVerifyRequest = z.object({ challengeId: OtpChallengeId, code: OtpCode })
export type OtpVerifyRequest = z.infer<typeof OtpVerifyRequest>

// ── Cart ─────────────────────────────────────────────────────────────────────

/** Re-configures a cart line in place (its copies stay). */
export const UpdateCartLineRequest = z.object({
  cmd: ConfigureProductCmd,
  currency: Currency,
  speed: ManufacturingSpeed.default('Standard'),
  artworkIds: dict(ArtworkId),
  productionNote: z.string().optional(),
})
export type UpdateCartLineRequest = z.infer<typeof UpdateCartLineRequest>

export const AddToCartRequest = UpdateCartLineRequest.extend({ copies: Quantity.default(Quantity.one) })
export type AddToCartRequest = z.infer<typeof AddToCartRequest>

export const UpdateCopiesRequest = z.object({ copies: Quantity })
export type UpdateCopiesRequest = z.infer<typeof UpdateCopiesRequest>

/** Sets (or clears, when absent or blank) an order line's production instructions. */
export const ProductionNoteRequest = z.object({ note: z.string().optional() })
export type ProductionNoteRequest = z.infer<typeof ProductionNoteRequest>

export const ApplyPromoRequest = z.object({ code: z.string() })
export type ApplyPromoRequest = z.infer<typeof ApplyPromoRequest>

/** The session's cart, absent while the shopper has none (a cart exists only while it has lines). */
export const CartResponse = z.object({ cart: CartView.optional() })
export type CartResponse = z.infer<typeof CartResponse>

// ── Checkout & account ───────────────────────────────────────────────────────

export const CheckoutOptionsRequest = z.object({
  source: CheckoutSource,
  currency: Currency,
  promoCode: z.string().optional(),
})
export type CheckoutOptionsRequest = z.infer<typeof CheckoutOptionsRequest>

export const CheckoutPreviewRequest = CheckoutOptionsRequest.extend({ deliveryChoice: DeliveryOptionChoice.optional() })
export type CheckoutPreviewRequest = z.infer<typeof CheckoutPreviewRequest>

export const UpdateAddressesRequest = z.object({
  billingAddress: Address,
  shippingAddresses: list(Address),
  defaultShippingIndex: z.int().optional(),
})
export type UpdateAddressesRequest = z.infer<typeof UpdateAddressesRequest>

// ── Artwork ──────────────────────────────────────────────────────────────────

export const DraftArtworkRequest = z.object({
  componentKey: ComponentKey,
  expectedTrimSize: Dimension2D,
  expectedPageCount: z.int().optional(),
  payload: ArtworkUploadPayload,
})
export type DraftArtworkRequest = z.infer<typeof DraftArtworkRequest>

export const OrderLineArtworkRequest = z.object({
  lineIndex: z.int(),
  componentKey: ComponentKey,
  payload: ArtworkUploadPayload,
})
export type OrderLineArtworkRequest = z.infer<typeof OrderLineArtworkRequest>

// ── Design Studio ────────────────────────────────────────────────────────────

export const CreateDesignRequest = z.object({ id: DesignId, name: z.string(), document: DesignDocument })
export type CreateDesignRequest = z.infer<typeof CreateDesignRequest>

export const SaveDesignRequest = z.object({ expectedRevision: z.int(), name: z.string(), document: DesignDocument })
export type SaveDesignRequest = z.infer<typeof SaveDesignRequest>

export const RenameDesignRequest = z.object({ name: z.string() })
export type RenameDesignRequest = z.infer<typeof RenameDesignRequest>

export const DuplicateDesignRequest = z.object({ name: z.string() })
export type DuplicateDesignRequest = z.infer<typeof DuplicateDesignRequest>

export const CheckDesignAssetsRequest = z.object({ sha256s: list(Sha256Digest) })
export type CheckDesignAssetsRequest = z.infer<typeof CheckDesignAssetsRequest>

export const CheckDesignAssetsResponse = z.object({ assets: list(DesignAssetRecord) })
export type CheckDesignAssetsResponse = z.infer<typeof CheckDesignAssetsResponse>

export const RegisterDesignAssetRequest = z.object({
  uploadId: UploadId,
  pixelWidth: z.int(),
  pixelHeight: z.int(),
})
export type RegisterDesignAssetRequest = z.infer<typeof RegisterDesignAssetRequest>
