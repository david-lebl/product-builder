import type {
  ArtworkSubmissionView,
  PartNumber,
  UploadId,
  UploadProgress,
  UploadPurpose,
  UploadTicket,
} from '@mpb/artwork-core'
import type {
  ConfigureProductCmd,
  Finish,
  FinishType,
  PresetId,
  ProductCatalog,
  ProductSpecs,
  ShowcaseListing,
} from '@mpb/catalog-core'
import type { CustomerView, RegisteredCompany } from '@mpb/customers-core'
import type { AssetId, DesignAssetRecord, DesignDocument, DesignProject, DesignSummary } from '@mpb/design-core'
import type { LoginIdentifier, OtpChallengeId, OtpChallengeView, OtpCode, SessionToken } from '@mpb/identity-core'
import type {
  CartView,
  DeliveryOptionChoice,
  OrderAccessKey,
  OrderLineId,
  OrderView,
  PaymentInstructions,
} from '@mpb/ordering-core'
import type {
  Address,
  ArtworkId,
  AsyncResult,
  BlobContent,
  ByteSize,
  ByteStream,
  CategoryId,
  ComponentKey,
  Currency,
  Decimal,
  DesignId,
  Dimension2D,
  EmailAddress,
  FinishId,
  Language,
  ManufacturingSpeed,
  MaterialId,
  NonEmptyString,
  PrintingMethodId,
  Quantity,
  Sha256Digest,
} from '@mpb/shared'
import type { StorefrontError } from './errors.ts'
import type {
  ArtworkUploadPayload,
  CartLineConfiguration,
  CheckoutConfirmation,
  CheckoutOptionsView,
  CheckoutPreview,
  CheckoutSource,
  ExchangeRateQuote,
  OrderAccess,
  ProductBuilderQuoteResult,
  ShopperSession,
  SignedIn,
  SubmitCheckoutCmd,
} from './models.ts'
import type { PriceMatrix } from './price-matrix.ts'

type Answer<A> = AsyncResult<A, StorefrontError>

/** Artwork chosen per component key. */
export type ArtworkIds = Readonly<Record<string, ArtworkId>>

/** Storefront BFF: orchestrates the public services of the bounded contexts for the customer-facing frontend. */
export type StorefrontFacade = {
  // ── Catalog & product builder ──────────────────────────────────────────────

  getCatalog(): Promise<ProductCatalog>
  /** Enabled showcases, sorted. */
  listShowcaseListings(): Promise<ShowcaseListing[]>
  getExchangeRate(from: Currency, to: Currency): Answer<ExchangeRateQuote>

  compatibleFinishes(
    categoryId: CategoryId,
    componentKey: ComponentKey,
    materialId: MaterialId,
    printingMethodId: PrintingMethodId | undefined,
    alreadySelectedFinishIds?: readonly FinishId[],
  ): Answer<Finish[]>

  finishParameterLimits(
    categoryId: CategoryId,
    componentKey: ComponentKey,
    materialId: MaterialId,
    printingMethodId?: PrintingMethodId,
  ): Answer<Partial<Record<FinishType, Decimal>>>

  /** Defaults: `Standard` speed, English labels. */
  configureAndQuote(
    cmd: ConfigureProductCmd,
    currency: Currency,
    speed?: ManufacturingSpeed,
    sessionToken?: SessionToken,
    promoCode?: string,
    lang?: Language,
  ): Answer<ProductBuilderQuoteResult>

  pricePreset(
    categoryId: CategoryId,
    presetId: PresetId,
    currency: Currency,
    speed?: ManufacturingSpeed,
    specsOverride?: ProductSpecs,
    sessionToken?: SessionToken,
    lang?: Language,
  ): Answer<ProductBuilderQuoteResult>

  quotePriceMatrix(
    cmd: ConfigureProductCmd,
    quantities: readonly Quantity[],
    currency: Currency,
    sessionToken?: SessionToken,
    promoCode?: string,
  ): Answer<PriceMatrix>

  // ── Authentication & session ───────────────────────────────────────────────

  /** Starts a guest session. Every storefront client holds exactly one session; signing in upgrades it. */
  startSession(): Promise<ShopperSession>
  /** The caller's session and account. Fails when the session expired or was revoked (the client starts a new one). */
  currentSession(sessionToken: SessionToken): Answer<ShopperSession>
  /** Signs the session in: issues a customer session, moves the guest's cart and drafts to the customer and revokes the
   * previous session (so a token captured before sign-in stops working).
   */
  loginWithPassword(sessionToken: SessionToken, email: EmailAddress, rawPassword: NonEmptyString): Answer<SignedIn>
  requestCustomerOtp(identifier: LoginIdentifier, language?: Language): Answer<OtpChallengeView>
  /** OTP variant of [[loginWithPassword]]. */
  verifyOtp(sessionToken: SessionToken, challengeId: OtpChallengeId, code: OtpCode): Answer<SignedIn>
  /** Ends the session and returns a fresh guest session. */
  logout(sessionToken: SessionToken): Promise<ShopperSession>

  // ── Company registry (ARES) ────────────────────────────────────────────────

  /** Looks a company up in the public business registry by IČO or legal-entity DIČ, to pre-fill company details. Needs a
   * valid storefront session (guest or customer) so the registry proxy is not an open relay.
   */
  lookupCompany(sessionToken: SessionToken, query: string): Answer<RegisteredCompany>

  // ── Shopping cart (one per shopper, created by the first add) ──────────────

  /** `undefined` while the shopper has no cart (a cart exists only while it has lines). */
  getCart(sessionToken: SessionToken): Answer<CartView | undefined>

  /** `artworkIds` must be drafts of the session's shopper, uploaded for the component they are attached to. An artwork
   * that already backs another line of the cart (a line copied as an alternative) is copied for the new line.
   */
  addConfiguredProductToCart(
    sessionToken: SessionToken,
    cmd: ConfigureProductCmd,
    currency: Currency,
    speed?: ManufacturingSpeed,
    copies?: Quantity,
    artworkIds?: ArtworkIds,
    productionNote?: string,
  ): Answer<CartView>

  /** The configuration of a cart line, to re-open it in the configurator ("Edit" / "Copy as alternative"). */
  getCartLineConfiguration(sessionToken: SessionToken, lineId: OrderLineId): Answer<CartLineConfiguration>

  /** Re-configures and re-prices a cart line in place (same line id, position and copies). Artworks follow the rules of
   * [[addConfiguredProductToCart]]; the line's previous artworks it no longer uses are deleted.
   */
  updateCartLineConfiguration(
    sessionToken: SessionToken,
    lineId: OrderLineId,
    cmd: ConfigureProductCmd,
    currency: Currency,
    speed?: ManufacturingSpeed,
    artworkIds?: ArtworkIds,
    productionNote?: string,
  ): Answer<CartView>

  updateCartLineCopies(sessionToken: SessionToken, lineId: OrderLineId, copies: Quantity): Answer<CartView>
  /** `undefined` when the removed line was the last one. */
  removeCartLine(sessionToken: SessionToken, lineId: OrderLineId): Answer<CartView | undefined>
  clearCart(sessionToken: SessionToken): Answer<void>
  applyCartPromo(sessionToken: SessionToken, promoCode: string): Answer<CartView>
  removeCartPromo(sessionToken: SessionToken): Answer<CartView | undefined>

  // ── Checkout & order history ───────────────────────────────────────────────

  getCheckoutOptions(
    sessionToken: SessionToken,
    source: CheckoutSource,
    currency: Currency,
    promoCode?: string,
  ): Answer<CheckoutOptionsView>
  previewCheckout(
    sessionToken: SessionToken,
    source: CheckoutSource,
    currency: Currency,
    deliveryChoice: DeliveryOptionChoice | undefined,
    promoCode?: string,
  ): Answer<CheckoutPreview>
  submitCheckout(sessionToken: SessionToken, cmd: SubmitCheckoutCmd): Answer<CheckoutConfirmation>
  listMyOrders(sessionToken: SessionToken): Answer<OrderView[]>

  updateMyAddresses(
    sessionToken: SessionToken,
    billingAddress: Address,
    shippingAddresses: readonly Address[],
    defaultShippingIndex: number | undefined,
  ): Answer<CustomerView>

  // ── Order self-service (own orders when signed in; guest orders by their e-mailed link) ──

  /** One order the caller can open (see [[OrderAccess]]); an unknown link fails with `OrderLinkNotFound`. */
  getOrder(sessionToken: SessionToken, access: OrderAccess): Answer<OrderView>
  /** Links the guest order opened by `key` to the signed-in customer's account, revoking its bearer link. Fails with
   * `NotACustomerSession` for a guest session, or `OrderLinkNotFound` for an unknown / already-linked key.
   */
  linkGuestOrderToAccount(sessionToken: SessionToken, key: OrderAccessKey): Answer<OrderView>
  getOrderPaymentInstructions(sessionToken: SessionToken, access: OrderAccess): Answer<PaymentInstructions>

  /** Stages an upload of exactly `size` bytes owned by the session's shopper and says where to send them; the size is
   * checked against the shopper's limit (B2B limits for signed-in active B2B customers) before any byte is sent.
   */
  beginUpload(
    sessionToken: SessionToken,
    purpose: UploadPurpose,
    fileName: NonEmptyString,
    size: ByteSize,
  ): Answer<UploadTicket>
  /** Receives `part` of one of the session shopper's staged uploads (see `ArtworkService.receiveUpload`: parts in order,
   * each of its exact size; the last one assembles and verifies the whole file).
   */
  receiveUpload(
    sessionToken: SessionToken,
    uploadId: UploadId,
    part: PartNumber,
    body: ByteStream,
  ): Answer<UploadProgress>

  /** Claims `payload.file`'s staged uploads as a draft artwork of the session's shopper. */
  uploadDraftArtwork(
    sessionToken: SessionToken,
    componentKey: ComponentKey,
    expectedTrimSize: Dimension2D,
    expectedPageCount: number | undefined,
    payload: ArtworkUploadPayload,
  ): Answer<ArtworkSubmissionView>
  /** Discards one of the session shopper's drafts. A draft still attached to a cart line is kept (the configurator
   * re-opening that line only lets go of it); editing the line deletes it once it is replaced.
   */
  deleteDraftArtwork(sessionToken: SessionToken, artworkId: ArtworkId): Answer<void>

  listOrderArtworks(sessionToken: SessionToken, access: OrderAccess): Answer<ArtworkSubmissionView[]>
  /** Claims `payload.file`'s staged uploads (the session's own) as an order line's artwork — a new revision when the
   * component already has one. Until the order is accepted, or later when prepress asked for a corrected file.
   */
  uploadOrderLineArtwork(
    sessionToken: SessionToken,
    access: OrderAccess,
    lineIndex: number,
    componentKey: ComponentKey,
    payload: ArtworkUploadPayload,
  ): Answer<ArtworkSubmissionView>
  /** Sets or clears the production instructions of one of the order's lines (until the order is accepted). */
  updateOrderLineProductionNote(
    sessionToken: SessionToken,
    access: OrderAccess,
    lineId: OrderLineId,
    note: string | undefined,
  ): Answer<OrderView>
  /** Claims `payload.file`'s staged uploads (the session's own) as a new revision of one of the order's artworks. */
  reuploadOrderArtwork(
    sessionToken: SessionToken,
    access: OrderAccess,
    artworkId: ArtworkId,
    payload: ArtworkUploadPayload,
  ): Answer<ArtworkSubmissionView>

  // ── Design Studio (session-owned persistence & private asset sync; no manufacturing PDF access) ──

  listMyDesigns(sessionToken: SessionToken): Answer<DesignSummary[]>
  getDesign(sessionToken: SessionToken, id: DesignId): Answer<DesignProject>
  createDesign(sessionToken: SessionToken, id: DesignId, name: string, document: DesignDocument): Answer<DesignProject>
  saveDesign(
    sessionToken: SessionToken,
    id: DesignId,
    expectedRevision: number,
    name: string,
    document: DesignDocument,
  ): Answer<DesignProject>
  renameDesign(sessionToken: SessionToken, id: DesignId, name: string): Answer<DesignProject>
  duplicateDesign(sessionToken: SessionToken, id: DesignId, name: string): Answer<DesignProject>
  deleteDesign(sessionToken: SessionToken, id: DesignId): Answer<void>
  /** Which SHA-256 digests are already uploaded for this shopper (content-addressed dedup). */
  checkDesignAssets(
    sessionToken: SessionToken,
    sha256s: readonly Sha256Digest[],
  ): Answer<Record<Sha256Digest, DesignAssetRecord>>
  /** Claims a staged `DesignAsset` upload into `designs/assets/<sha256>` and records its metadata. */
  registerDesignAsset(
    sessionToken: SessionToken,
    uploadId: UploadId,
    pixelWidth: number,
    pixelHeight: number,
  ): Answer<DesignAssetRecord>
  /** Opens an owned photo original for cross-device editing (never exposed via the public blob URLs). */
  openDesignAsset(sessionToken: SessionToken, assetId: AssetId): Answer<[DesignAssetRecord, BlobContent]>
}
