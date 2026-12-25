import {
  BeginUploadRequest,
  defineApi,
  endpointGroup,
  segment,
  UploadInstruction,
  UploadReceipt,
} from '@mpb/api-kernel'
import { ArtworkSubmissionView, PartNumber, UploadId } from '@mpb/artwork-core'
import { Finish, FinishType, ProductCatalog, ShowcaseListing } from '@mpb/catalog-core'
import { CustomerView, RegisteredCompany } from '@mpb/customers-core'
import { AssetId, DesignAssetRecord, DesignProject, DesignSummary } from '@mpb/design-core'
import { OtpChallengeView, SessionToken } from '@mpb/identity-core'
import { CartView, OrderLineId, OrderView, PaymentInstructions } from '@mpb/ordering-core'
import { ArtworkId, Currency, DecimalSchema, DesignId, enumDict, OrderId } from '@mpb/shared'
import {
  ArtworkUploadPayload,
  CartLineConfiguration,
  CheckoutConfirmation,
  CheckoutOptionsView,
  CheckoutPreview,
  ExchangeRateQuote,
  PriceMatrix,
  ProductBuilderQuoteResult,
  ShopperSession,
  SignedIn,
  StorefrontError,
  SubmitCheckoutCmd,
} from '@mpb/storefront-api'
import { z } from 'zod'
import {
  AddToCartRequest,
  ApplyPromoRequest,
  CartResponse,
  CheckDesignAssetsRequest,
  CheckDesignAssetsResponse,
  CheckoutOptionsRequest,
  CheckoutPreviewRequest,
  CompatibleFinishesRequest,
  ConfigureAndQuoteRequest,
  CreateDesignRequest,
  DraftArtworkRequest,
  DuplicateDesignRequest,
  FinishLimitsRequest,
  OrderLineArtworkRequest,
  OtpRequest,
  OtpVerifyRequest,
  PasswordLoginRequest,
  PriceMatrixRequest,
  PricePresetRequest,
  ProductionNoteRequest,
  RegisterDesignAssetRequest,
  RenameDesignRequest,
  SaveDesignRequest,
  UpdateAddressesRequest,
  UpdateCartLineRequest,
  UpdateCopiesRequest,
} from './models.ts'

const Tags = {
  Catalog: 'Storefront · Catalog & Product Builder',
  Auth: 'Storefront · Session & Authentication',
  Cart: 'Storefront · Cart',
  Registry: 'Storefront · Company Registry',
  Checkout: 'Storefront · Checkout',
  Me: 'Storefront · My Account',
  Link: 'Storefront · Guest Order Link',
  Artwork: 'Storefront · Artwork',
  Designs: 'Storefront · Design Studio',
} as const

/** Header carrying a guest order link's secret on the `/order-link` routes. A header rather than a path segment, so the
 * secret stays out of URLs (access logs, proxies). Not validated here: a missing or malformed key is an unknown link.
 */
const OrderKeyHeader = 'X-Order-Key'
const OrderKey = { [OrderKeyHeader]: z.string().optional() } as const

/** A part number in a URL path. */
const PartSegment = z.string().transform((raw, ctx) => {
  const part = PartNumber.fromString(raw)
  if (part.ok) return part.value
  ctx.addIssue({ code: 'custom', message: part.error })
  return z.NEVER
})

const base = '/api/v1/storefront'
const catalogAnon = endpointGroup(Tags.Catalog, 'none')
const catalogOptional = endpointGroup(Tags.Catalog, 'optional')
const authAnon = endpointGroup(Tags.Auth, 'none')
const auth = endpointGroup(Tags.Auth, 'session')
const registry = endpointGroup(Tags.Registry, 'session')
const cart = endpointGroup(Tags.Cart, 'session')
const checkout = endpointGroup(Tags.Checkout, 'session')
const me = endpointGroup(Tags.Me, 'session')
const link = endpointGroup(Tags.Link, 'session')
const artwork = endpointGroup(Tags.Artwork, 'session')
const designs = endpointGroup(Tags.Designs, 'session')

const api = defineApi({
  base,
  title: 'Storefront',
  token: SessionToken,
  error: StorefrontError,
  endpoints: {
    getCatalog: catalogAnon({
      method: 'GET',
      path: '/catalog',
      summary: 'Active product catalog',
      response: ProductCatalog,
    }),
    listShowcaseListings: catalogAnon({
      method: 'GET',
      path: '/showcases',
      summary: 'Showcase listings (sorted)',
      response: z.array(ShowcaseListing),
    }),
    getExchangeRate: catalogAnon({
      method: 'GET',
      path: '/currency/rate/{from}/{to}',
      summary: 'Exchange rate between two currencies',
      params: { from: Currency, to: Currency },
      response: ExchangeRateQuote,
    }),
    compatibleFinishes: catalogAnon({
      method: 'POST',
      path: '/builder/compatible-finishes',
      summary: 'Finishes compatible with the selected component material/method',
      body: CompatibleFinishesRequest,
      response: z.array(Finish),
    }),
    finishParameterLimits: catalogAnon({
      method: 'POST',
      path: '/builder/finish-limits',
      summary: 'Rule-derived maxima for finish parameters',
      body: FinishLimitsRequest,
      response: enumDict(FinishType, DecimalSchema),
    }),
    configureAndQuote: catalogOptional({
      method: 'POST',
      path: '/builder/quote',
      summary: 'Configure a product and price it (B2B dual pricing when signed in)',
      body: ConfigureAndQuoteRequest,
      response: ProductBuilderQuoteResult,
    }),
    pricePreset: catalogOptional({
      method: 'POST',
      path: '/builder/preset-quote',
      summary: 'Price a category preset',
      body: PricePresetRequest,
      response: ProductBuilderQuoteResult,
    }),
    quotePriceMatrix: catalogOptional({
      method: 'POST',
      path: '/builder/price-matrix',
      summary: 'Quantity × speed price tier matrix for a configuration',
      body: PriceMatrixRequest,
      response: PriceMatrix,
    }),
    startSession: authAnon({
      method: 'POST',
      path: '/session',
      summary: 'Start a guest session (send its token as `Authorization: Bearer` on every shopper call)',
      response: ShopperSession,
      throttle: 'guestSessions',
    }),
    currentSession: auth({
      method: 'GET',
      path: '/session',
      summary: "The caller's session and, when signed in, customer account (401 once expired)",
      response: ShopperSession,
    }),
    loginWithPassword: auth({
      method: 'POST',
      path: '/auth/login',
      summary: "Password sign-in; replaces the caller's session (guest drafts and cart move to the customer)",
      body: PasswordLoginRequest,
      response: SignedIn,
    }),
    requestCustomerOtp: authAnon({
      method: 'POST',
      path: '/auth/otp/request',
      summary: 'Request a passwordless one-time code (e-mail, IČO or DIČ)',
      body: OtpRequest,
      response: OtpChallengeView,
    }),
    verifyOtp: auth({
      method: 'POST',
      path: '/auth/otp/verify',
      summary: "Verify a one-time code; replaces the caller's session like password sign-in",
      body: OtpVerifyRequest,
      response: SignedIn,
    }),
    logout: auth({
      method: 'POST',
      path: '/auth/logout',
      summary: 'Revoke the session; returns a fresh guest session',
      response: ShopperSession,
    }),
    lookupCompany: registry({
      method: 'GET',
      path: '/company-registry/{query}',
      summary: 'Look a company up in ARES by IČO or legal-entity DIČ, to pre-fill company details',
      params: { query: z.string() },
      response: RegisteredCompany,
    }),
    getCart: cart({
      method: 'GET',
      path: '/cart',
      summary: "The session's cart (absent until something is added)",
      response: CartResponse,
    }),
    addConfiguredProductToCart: cart({
      method: 'POST',
      path: '/cart/lines',
      summary: 'Add a configured product to the cart',
      body: AddToCartRequest,
      response: CartView,
    }),
    getCartLineConfiguration: cart({
      method: 'GET',
      path: '/cart/lines/{lineId}/configuration',
      summary: "A cart line's configuration, to re-open it in the configurator (edit / copy as alternative)",
      params: { lineId: OrderLineId },
      response: CartLineConfiguration,
    }),
    updateCartLineConfiguration: cart({
      method: 'PUT',
      path: '/cart/lines/{lineId}/configuration',
      summary: 'Re-configure and re-price a cart line in place (artworks it no longer uses are deleted)',
      params: { lineId: OrderLineId },
      body: UpdateCartLineRequest,
      response: CartView,
    }),
    updateCartLineCopies: cart({
      method: 'PATCH',
      path: '/cart/lines/{lineId}',
      summary: 'Change the number of copies of a cart line',
      params: { lineId: OrderLineId },
      body: UpdateCopiesRequest,
      response: CartView,
    }),
    removeCartLine: cart({
      method: 'DELETE',
      path: '/cart/lines/{lineId}',
      summary: 'Remove a cart line (the cart is gone once its last line is removed)',
      params: { lineId: OrderLineId },
      response: CartResponse,
    }),
    clearCart: cart({ method: 'DELETE', path: '/cart/lines', summary: 'Empty the cart' }),
    applyCartPromo: cart({
      method: 'PUT',
      path: '/cart/promo',
      summary: 'Apply a promo code',
      body: ApplyPromoRequest,
      response: CartView,
    }),
    removeCartPromo: cart({
      method: 'DELETE',
      path: '/cart/promo',
      summary: 'Remove the applied promo code',
      response: CartResponse,
    }),
    getCheckoutOptions: checkout({
      method: 'POST',
      path: '/checkout/options',
      summary: 'Delivery & payment options with prefill',
      body: CheckoutOptionsRequest,
      response: CheckoutOptionsView,
    }),
    previewCheckout: checkout({
      method: 'POST',
      path: '/checkout/preview',
      summary: 'Totals preview for the selected delivery option',
      body: CheckoutPreviewRequest,
      response: CheckoutPreview,
    }),
    submitCheckout: checkout({
      method: 'POST',
      path: '/checkout',
      summary: 'Place the order',
      body: SubmitCheckoutCmd,
      response: CheckoutConfirmation,
    }),
    listMyOrders: me({
      method: 'GET',
      path: '/me/orders',
      summary: 'Order history of the signed-in customer',
      response: z.array(OrderView),
    }),
    updateMyAddresses: me({
      method: 'PUT',
      path: '/me/addresses',
      summary: 'Update billing & shipping addresses',
      body: UpdateAddressesRequest,
      response: CustomerView,
    }),
    getOrder: me({
      method: 'GET',
      path: '/me/orders/{orderId}',
      summary: 'One of my orders',
      params: { orderId: OrderId },
      response: OrderView,
    }),
    getOrderPaymentInstructions: me({
      method: 'GET',
      path: '/me/orders/{orderId}/payment-instructions',
      summary: 'Bank transfer / QR payment instructions',
      params: { orderId: OrderId },
      response: PaymentInstructions,
    }),
    listOrderArtworks: me({
      method: 'GET',
      path: '/me/orders/{orderId}/artwork',
      summary: 'Artwork attached to my order',
      params: { orderId: OrderId },
      response: z.array(ArtworkSubmissionView),
    }),
    uploadOrderLineArtwork: me({
      method: 'POST',
      path: '/me/orders/{orderId}/artwork',
      summary: "Claim staged uploads as an order line's artwork (or its new revision)",
      params: { orderId: OrderId },
      body: OrderLineArtworkRequest,
      response: ArtworkSubmissionView,
    }),
    updateOrderLineProductionNote: me({
      method: 'PUT',
      path: '/me/orders/{orderId}/lines/{lineId}/production-note',
      summary: "Set or clear an order line's production instructions (until the order is accepted)",
      params: { orderId: OrderId, lineId: OrderLineId },
      body: ProductionNoteRequest,
      response: OrderView,
    }),
    reuploadOrderArtwork: me({
      method: 'POST',
      path: '/me/orders/{orderId}/artwork/{artworkId}/revisions',
      summary: 'Claim staged uploads as a new revision of an order artwork',
      params: { orderId: OrderId, artworkId: ArtworkId },
      body: ArtworkUploadPayload,
      response: ArtworkSubmissionView,
    }),
    getLinkedOrder: link({
      method: 'GET',
      path: '/order-link',
      summary: 'The guest order the link opens',
      headers: OrderKey,
      response: OrderView,
    }),
    getLinkedOrderPaymentInstructions: link({
      method: 'GET',
      path: '/order-link/payment-instructions',
      summary: 'Bank transfer / QR payment instructions of the linked order',
      headers: OrderKey,
      response: PaymentInstructions,
    }),
    listLinkedOrderArtworks: link({
      method: 'GET',
      path: '/order-link/artwork',
      summary: 'Artwork attached to the linked order',
      headers: OrderKey,
      response: z.array(ArtworkSubmissionView),
    }),
    uploadLinkedOrderLineArtwork: link({
      method: 'POST',
      path: '/order-link/artwork',
      summary: "Claim staged uploads as a linked order line's artwork (or its new revision)",
      headers: OrderKey,
      body: OrderLineArtworkRequest,
      response: ArtworkSubmissionView,
    }),
    updateLinkedOrderLineProductionNote: link({
      method: 'PUT',
      path: '/order-link/lines/{lineId}/production-note',
      summary: "Set or clear a linked order line's production instructions (until the order is accepted)",
      params: { lineId: OrderLineId },
      headers: OrderKey,
      body: ProductionNoteRequest,
      response: OrderView,
    }),
    reuploadLinkedOrderArtwork: link({
      method: 'POST',
      path: '/order-link/artwork/{artworkId}/revisions',
      summary: "Claim staged uploads as a new revision of a linked order's artwork",
      params: { artworkId: ArtworkId },
      headers: OrderKey,
      body: ArtworkUploadPayload,
      response: ArtworkSubmissionView,
    }),
    linkGuestOrderToAccount: link({
      method: 'POST',
      path: '/order-link/claim',
      summary: "Link the guest order to the signed-in customer's account and revoke its private link",
      headers: OrderKey,
      response: OrderView,
    }),
    beginUpload: artwork({
      method: 'POST',
      path: '/uploads',
      summary: "Announce a file (exact size, checked against the caller's limit) and get where to send its bytes",
      body: BeginUploadRequest,
      response: UploadInstruction,
      status: 201,
      throttle: 'uploads',
    }),
    receiveUpload: artwork({
      method: 'PUT',
      path: '/uploads/{uploadId}/parts/{part}',
      summary:
        'Send one part (raw application/octet-stream bytes) of a staged upload; the last part completes and verifies it',
      params: { uploadId: UploadId, part: PartSegment },
      body: 'octets',
      response: UploadReceipt,
      throttle: 'uploads',
    }),
    uploadDraftArtwork: artwork({
      method: 'POST',
      path: '/artwork/drafts',
      summary: 'Claim staged uploads as a draft artwork, with automated preflight',
      body: DraftArtworkRequest,
      response: ArtworkSubmissionView,
    }),
    deleteDraftArtwork: artwork({
      method: 'DELETE',
      path: '/artwork/drafts/{artworkId}',
      summary: "Discard one of the session's draft artworks",
      params: { artworkId: ArtworkId },
    }),
    listMyDesigns: designs({
      method: 'GET',
      path: '/designs',
      summary: "List the session shopper's saved designs",
      response: z.array(DesignSummary),
    }),
    createDesign: designs({
      method: 'POST',
      path: '/designs',
      summary: 'Create a new Design Studio project',
      body: CreateDesignRequest,
      response: DesignProject,
    }),
    checkDesignAssets: designs({
      method: 'POST',
      path: '/designs/assets/check',
      summary: 'Check which SHA-256 photo digests are already uploaded for this shopper',
      body: CheckDesignAssetsRequest,
      response: CheckDesignAssetsResponse,
    }),
    registerDesignAsset: designs({
      method: 'POST',
      path: '/designs/assets',
      summary: 'Claim a staged DesignAsset upload into private content-addressed storage',
      body: RegisterDesignAssetRequest,
      response: DesignAssetRecord,
    }),
    openDesignAsset: designs({
      method: 'GET',
      path: '/designs/assets/{assetId}',
      summary: 'Download an owned Design Studio photo original',
      params: { assetId: AssetId },
      response: 'download',
    }),
    getDesign: designs({
      method: 'GET',
      path: '/designs/{designId}',
      summary: 'Get one owned design project',
      params: { designId: DesignId },
      response: DesignProject,
    }),
    saveDesign: designs({
      method: 'PUT',
      path: '/designs/{designId}',
      summary: 'Save a design project with optimistic concurrency (409 on revision conflict)',
      params: { designId: DesignId },
      body: SaveDesignRequest,
      response: DesignProject,
    }),
    renameDesign: designs({
      method: 'PATCH',
      path: '/designs/{designId}/name',
      summary: 'Rename an owned design project',
      params: { designId: DesignId },
      body: RenameDesignRequest,
      response: DesignProject,
    }),
    duplicateDesign: designs({
      method: 'POST',
      path: '/designs/{designId}/duplicate',
      summary: 'Duplicate an owned design project into a fresh draft',
      params: { designId: DesignId },
      body: DuplicateDesignRequest,
      response: DesignProject,
    }),
    deleteDesign: designs({
      method: 'DELETE',
      path: '/designs/{designId}',
      summary: 'Delete (or archive if submitted) an owned design project',
      params: { designId: DesignId },
    }),
  },
})

/** Prefix of the part URLs of a staged upload sent through the API: `PUT {uploadParts(id)}{n}`. */
const uploadParts = (id: UploadId): string => `${base}/uploads/${segment(id)}/parts/`

/** The customer-facing storefront API, shared by the server routes and the HTTP clients. */
export const StorefrontApi = Object.assign(api, {
  OrderKeyHeader,
  uploadParts,
  uploadPart: (id: UploadId, part: PartNumber): string => uploadParts(id) + part,
  /** Authenticated download URL of an owned Design Studio photo. */
  designAssetDownload: (assetId: AssetId): string => `${base}/designs/assets/${segment(assetId)}`,
})
