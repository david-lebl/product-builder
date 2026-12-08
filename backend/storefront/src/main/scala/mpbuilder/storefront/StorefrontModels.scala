package mpbuilder.storefront

import mpbuilder.artwork.*
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.design.DesignError
import mpbuilder.identity.*
import mpbuilder.manufacturing.ManufacturingError
import mpbuilder.ordering.*
import mpbuilder.pricing.*
import mpbuilder.shared.*

// ── Errors ───────────────────────────────────────────────────────────────────

enum StorefrontError(val message: String):
  case CatalogFailure(error: CatalogError)             extends StorefrontError(error.message)
  case PricingFailure(error: PricingError)             extends StorefrontError(error.message)
  case CustomerFailure(error: CustomerError)           extends StorefrontError(error.message)
  case IdentityFailure(error: IdentityError)           extends StorefrontError(error.message)
  case ArtworkFailure(error: ArtworkError)             extends StorefrontError(error.message)
  case DesignFailure(error: DesignError)               extends StorefrontError(error.message)
  case OrderFailure(error: OrderError)                 extends StorefrontError(error.message)
  case ManufacturingFailure(error: ManufacturingError) extends StorefrontError(error.message)
  case PresetNotFound(categoryId: CategoryId, presetId: PresetId)
      extends StorefrontError(s"Preset '${presetId.value}' not found in category '${categoryId.value}'")
  case NotACustomerSession extends StorefrontError("This requires signing in with a customer account")
  case NotAShopperSession
      extends StorefrontError("Staff sessions cannot use the storefront; continue as a guest or sign in as a customer")
  case OrderNotOwned(orderId: OrderId)
      extends StorefrontError(s"Order '${orderId.value}' does not belong to the signed-in customer")
  case OrderAlreadyAcceptedForArtwork(orderId: OrderId, status: OrderStatus)
      extends StorefrontError(
        s"Artwork uploads are locked for order '${orderId.value}' because it is already in status $status"
      )
  case PaymentMethodNotAllowed(method: PaymentMethod, reason: String)
      extends StorefrontError(s"Payment method $method is not allowed: $reason")
  case UnsupportedCurrencyConversion(from: Currency, to: Currency)
      extends StorefrontError(s"Currency conversion from $from to $to is not supported")
  case DraftArtworkNotOwned(artworkId: ArtworkId)
      extends StorefrontError(s"Artwork '${artworkId.value}' is not a draft of this session")
  case CompanyLookupFailure(error: CompanyLookupError) extends StorefrontError(error.message)

/** Exchange rate quote returned by the storefront currency conversion service. */
final case class ExchangeRateQuote(
    from: Currency,
    to: Currency,
    rate: BigDecimal
)

// ── Artwork Upload Payload ───────────────────────────────────────────────────

/** Customer artwork submission (draft or order line): the staged uploads to claim (`file`, see
  * `StorefrontFacade.beginUpload`) plus the print specifications the client measured. The file's name, format and
  * size come from the verified upload, never from this payload.
  */
final case class ArtworkUploadPayload(
    file: FileUpload,
    resolutionDpi: Int = 300,
    bleedMm: Int = 3,
    colorSpace: ColorSpace = ColorSpace.CMYK,
    pageCount: Option[Int] = None,
    fontsEmbedded: Boolean = true,
    hasUnflattenedTransparency: Boolean = false,
    trimSizeOverride: Option[Dimension2D] = None,
    /** When attached from Design Studio, links this draft/order artwork to the source design. */
    designId: Option[DesignId] = None
):
  def extractedSpecs(trimSize: Dimension2D, pageCount: Int): ExtractedFileSpecs =
    ExtractedFileSpecs(
      resolutionDpi = resolutionDpi,
      trimSize = trimSize,
      bleed = NonNegativeMm.unsafe(bleedMm.max(0)),
      colorSpace = colorSpace,
      pageCount = pageCount,
      fontsEmbedded = fontsEmbedded,
      hasUnflattenedTransparency = hasUnflattenedTransparency
    )

// ── Product Builder & Dual-Pricing Models ────────────────────────────────────

/** Speed tier option rendered as a card in the Product Builder form. */
final case class SpeedTierOption(
    speed: ManufacturingSpeed,
    available: Boolean,
    unavailableReason: Option[String],
    baseMultiplier: BigDecimal,
    effectiveMultiplier: BigDecimal,
    surchargePercent: BigDecimal
)

/** Effective quote + optional walk-in comparison quote so logged-in B2B customers see their savings. */
final case class DualPriceQuote(
    effectiveQuote: PriceQuote,
    walkInBaseQuote: Option[PriceQuote],
    savingsNet: Option[Money],
    savingsPercent: Option[BigDecimal]
)

/** Localized presentation line derived from language-independent `ChargeKind` + `ProductCatalog`. */
final case class LocalizedChargeLine(
    label: String,
    componentKey: Option[ComponentKey],
    unitPrice: Money,
    quantity: BigDecimal,
    total: Money
)

final case class ProductBuilderQuoteResult(
    configuration: ConfigurationResult,
    pricing: DualPriceQuote,
    speedOptions: List[SpeedTierOption],
    localizedBreakdown: List[LocalizedChargeLine]
)

// ── Quantity & Speed Price Matrix (Tier Table) ───────────────────────────────

/** One (quantity, speed) cell inside the Quantity & Speed Price Matrix. */
final case class PriceMatrixCell(
    speed: ManufacturingSpeed,
    available: Boolean,
    unavailableReason: Option[String],
    netTotal: Money,
    grossTotal: Money,
    unitNet: Money,
    unitGross: Money
)

/** One quantity tier row in the Price Matrix, with cells for each manufacturing speed
  * and the volume savings percentage relative to the smallest tier's per-piece net price.
  */
final case class PriceMatrixRow(
    quantity: Quantity,
    cells: List[PriceMatrixCell],
    volumeMultiplier: BigDecimal,
    savingsVsSmallestPercent: Option[BigDecimal]
)

/** Quantity × ManufacturingSpeed price comparison table for a product configuration. */
final case class PriceMatrix(
    currency: Currency,
    speeds: List[ManufacturingSpeed],
    rows: List[PriceMatrixRow]
)

object PriceMatrixTiers:

  /** Canonical print-run ladder spanning single-piece large-format runs through high-volume offset runs. */
  val Ladder: List[Int] = List(1, 2, 5, 10, 25, 50, 100, 250, 500, 1000, 2500, 5000, 10000)

  /** Picks 5 stable quantity tiers suited to a product's typical run size (`anchorQty`).
    *
    *   - Sheet print (100–1,000 pcs): `100 / 250 / 500 / 1,000 / 2,500`
    *   - Single-unit / large-format (1–5 pcs): `1 / 2 / 5 / 10 / 25`
    *   - Other anchors: 5 ladder values nearest the anchor in log space, sorted ascending
    */
  def forAnchor(anchorQty: Int): List[Quantity] =
    val clamped         = anchorQty.max(1)
    val ints: List[Int] =
      if clamped >= 100 && clamped <= 1000 then List(100, 250, 500, 1000, 2500)
      else if clamped <= 5 then List(1, 2, 5, 10, 25)
      else
        def dist(q: Int): Double = math.abs(math.log(q.toDouble) - math.log(clamped.toDouble))
        (clamped :: Ladder).distinct.sortBy(dist).take(5).sorted
    ints.map(Quantity.unsafe)

// ── Auth Models ──────────────────────────────────────────────────────────────

/** The caller's storefront session (guest or signed-in customer) and, when signed in, their customer account. */
final case class ShopperSession(
    session: AuthSession,
    customer: Option[CustomerView]
):
  def token: SessionToken = session.token
  def isSignedIn: Boolean = customer.isDefined

  /** The signed-in person's name; empty for a guest. */
  def displayName: String = session.displayName.fold("")(_.value)

/** A successful sign-in: the customer's session, and the guest cart lines that could not join the customer's cart
  * because it is in another currency (normally none).
  */
final case class SignedIn(session: ShopperSession, droppedCartLines: List[CartLine])

/** A cart line re-opened in the configurator ("Edit" / "Copy as alternative"): the configuration that reproduces
  * its frozen product, plus its speed, copies, attached artworks and production note.
  */
final case class CartLineConfiguration(
    lineId: OrderLineId,
    cmd: ConfigureProductCmd,
    speed: ManufacturingSpeed,
    copies: Quantity,
    artworks: Map[ComponentKey, ArtworkSubmissionView],
    productionNote: Option[String]
)

// ── Checkout & Order History Models ──────────────────────────────────────────

/** A single "buy now" item. Carries only the configuration — never a price.
  * The facade re-configures and re-prices it server-side on every options / preview / submit call,
  * so a client cannot tamper with the line price or product snapshot.
  */
final case class QuickOrderItem(
    cmd: ConfigureProductCmd,
    currency: Currency,
    speed: ManufacturingSpeed = ManufacturingSpeed.Standard,
    copies: Quantity = Quantity.one,
    artworkIds: Map[ComponentKey, ArtworkId] = Map.empty,
    productionNote: Option[String] = None
)

/** Checkout either consumes the session shopper's cart (clearing it on submit) or orders a single quick item. */
enum CheckoutSource:
  case FromCart
  case QuickSingleLine(item: QuickOrderItem)

final case class CheckoutPrefill(
    customer: Option[CustomerView],
    billingAddress: Option[Address],
    shippingAddresses: List[Address],
    invoiceApproved: Boolean,
    invoiceDueDays: Option[Int]
)

final case class CheckoutOptionsView(
    prefill: CheckoutPrefill,
    deliveryOptions: List[DeliveryOptionQuote],
    paymentOptions: List[PaymentOption]
)

final case class CheckoutPreview(
    lines: List[CartLine],
    currency: Currency,
    itemsNetTotal: Money,
    promoDiscountNet: Money,
    appliedPromo: Option[AppliedPromoSnapshot],
    delivery: Option[DeliverySelection],
    shippingNet: Money,
    taxTotal: Money,
    grandTotalGross: Money,
    totalWeightGrams: Option[BigDecimal]
)

final case class SubmitCheckoutCmd(
    source: CheckoutSource,
    customer: OrderCustomerSnapshot,
    billingAddress: Address,
    deliveryChoice: DeliveryOptionChoice,
    paymentMethod: PaymentMethod,
    promoCode: Option[String] = None,
    customerNote: Option[String] = None
)

/** How a storefront caller reaches one placed order: as the signed-in customer who placed it, or — a guest order —
  * through the secret key of the link e-mailed with it. The link is the credential: any storefront session holding it
  * may follow the order and supply its artwork, without signing in. Guest orders are never attached to an account
  * by e-mail address (an unverified address must not unlock order history).
  */
enum OrderAccess derives CanEqual:
  case Mine(orderId: OrderId)
  case Link(key: OrderAccessKey)

final case class CheckoutConfirmation(
    order: OrderView,
    paymentInstructions: PaymentInstructions
)

// ── Pure Localized Charge Formatter (BFF Presentation Layer) ─────────────────

object ChargeFormatter:

  def formatQuote(
      quote: PriceQuote,
      catalog: ProductCatalog,
      lang: Language
  ): List[LocalizedChargeLine] =
    val compLines = quote.componentQuotes.toList.flatMap { cq =>
      val lines = List(cq.materialLine) ++ cq.cuttingLine.toList ++ cq.inkLine.toList ++ cq.finishLines
      lines.map(toLocalized(_, catalog, lang))
    }
    val orderLines = quote.orderCharges.map(toLocalized(_, catalog, lang))
    val speedLines = quote.speedAdjustment.toList.map(toLocalized(_, catalog, lang))
    val setupLines = quote.setupFees.map(toLocalized(_, catalog, lang))
    val minLines   = quote.minimumAdjustment.toList.map(toLocalized(_, catalog, lang))
    val promoLines = quote.promoDiscount.toList.map(toLocalized(_, catalog, lang))

    compLines ++ orderLines ++ speedLines ++ setupLines ++ minLines ++ promoLines

  def toLocalized(line: ChargeLine, catalog: ProductCatalog, lang: Language): LocalizedChargeLine =
    LocalizedChargeLine(
      label = labelFor(line.kind, catalog, lang),
      componentKey = line.componentKey,
      unitPrice = line.unitPrice,
      quantity = line.quantity,
      total = line.total
    )

  def labelFor(kind: ChargeKind, catalog: ProductCatalog, lang: Language): String =
    val isCs = lang == Language.Cs
    kind match
      case ChargeKind.MaterialCharge(matId, _) =>
        catalog.materials.get(matId).map(_.name(lang)).getOrElse(matId.value)
      case ChargeKind.CuttingCharge(cuts) =>
        if isCs then s"Řezání ($cuts řezů/arch)" else s"Guillotine cutting ($cuts cuts/sheet)"
      case ChargeKind.InkCharge(pmId, inkKey) =>
        val pm = catalog.printingMethods.get(pmId).map(_.name(lang)).getOrElse(pmId.value)
        if isCs then s"Tisk $pm (${inkKey.notation})" else s"$pm ink (${inkKey.notation})"
      case ChargeKind.FinishCharge(finId, finTypeKey) =>
        catalog.finishes.get(finId).map(_.name(lang)).getOrElse(finTypeKey)
      case ChargeKind.PrintingMethodCharge(pmId) =>
        catalog.printingMethods.get(pmId).map(_.name(lang)).getOrElse(pmId.value)
      case ChargeKind.PrintingProcessCharge(procKey) =>
        if isCs then s"Tiskový proces ($procKey)" else s"Printing process ($procKey)"
      case ChargeKind.CategoryCharge(catId) =>
        catalog.categories.get(catId).map(_.name(lang)).getOrElse(catId.value)
      case ChargeKind.FoldCharge(foldKey) =>
        if isCs then s"Skládání ($foldKey)" else s"Folding ($foldKey)"
      case ChargeKind.BindingCharge(bindingKey) =>
        if isCs then s"Vazba ($bindingKey)" else s"Binding ($bindingKey)"
      case ChargeKind.VersionChangeCharge(extra) =>
        if isCs then s"Změna grafické verze (+$extra)" else s"Artwork version change (+$extra)"
      case ChargeKind.SpeedAdjustment(speed, mult) =>
        val pct  = ((mult - BigDecimal(1)) * BigDecimal(100)).setScale(0, BigDecimal.RoundingMode.HALF_UP)
        val sign = if pct >= 0 then s"+$pct%" else s"$pct%"
        if isCs then s"Rychlost výroby ($speed, $sign)" else s"Production speed ($speed, $sign)"
      case ChargeKind.SetupFee(target) =>
        val targetLabel = target match
          case PricingTarget.FinishRate(fid, _)    => catalog.finishes.get(fid).map(_.name(lang)).getOrElse(fid.value)
          case PricingTarget.FinishTypeRate(ft, _) => ft
          case PricingTarget.PrintingMethodRate(pmId) =>
            catalog.printingMethods.get(pmId).map(_.name(lang)).getOrElse(pmId.value)
          case PricingTarget.FoldRate(fk)    => fk
          case PricingTarget.BindingRate(bk) => bk
          case other                         => other.toString
        if isCs then s"Příprava výroby — $targetLabel" else s"Setup fee — $targetLabel"
      case ChargeKind.MinimumOrderAdjustment(floor, _) =>
        if isCs then s"Dorovnání minimální objednávky ($floor)" else s"Minimum order adjustment ($floor)"
      case ChargeKind.PromoDiscount(_, code) =>
        if isCs then s"Slevový kód $code" else s"Promo code $code"
