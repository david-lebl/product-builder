package mpbuilder.storefront
package http.api

import mpbuilder.artwork.UploadId
import mpbuilder.catalog.*
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.shared.*

// ── Storefront request bodies ────────────────────────────────────────────────

final case class CompatibleFinishesRequest(
    categoryId: CategoryId,
    componentKey: ComponentKey,
    materialId: MaterialId,
    printingMethodId: Option[PrintingMethodId] = None,
    alreadySelectedFinishIds: Set[FinishId] = Set.empty
)

final case class FinishLimitsRequest(
    categoryId: CategoryId,
    componentKey: ComponentKey,
    materialId: MaterialId,
    printingMethodId: Option[PrintingMethodId] = None
)

final case class ConfigureAndQuoteRequest(
    cmd: ConfigureProductCmd,
    currency: Currency,
    speed: ManufacturingSpeed = ManufacturingSpeed.Standard,
    promoCode: Option[String] = None,
    lang: Language = Language.En
)

final case class PricePresetRequest(
    categoryId: CategoryId,
    presetId: PresetId,
    currency: Currency,
    speed: ManufacturingSpeed = ManufacturingSpeed.Standard,
    specsOverride: Option[ProductSpecs] = None,
    lang: Language = Language.En
)

final case class PriceMatrixRequest(
    cmd: ConfigureProductCmd,
    quantities: List[Quantity],
    currency: Currency,
    promoCode: Option[String] = None
)

final case class PasswordLoginRequest(email: EmailAddress, password: NonEmptyString)
final case class OtpRequest(identifier: LoginIdentifier, language: Language = Language.En)
final case class OtpVerifyRequest(challengeId: OtpChallengeId, code: OtpCode)

final case class AddToCartRequest(
    cmd: ConfigureProductCmd,
    currency: Currency,
    speed: ManufacturingSpeed = ManufacturingSpeed.Standard,
    copies: Quantity = Quantity.one,
    artworkIds: Map[ComponentKey, ArtworkId] = Map.empty,
    productionNote: Option[String] = None
)

/** Re-configures a cart line in place (its copies stay). */
final case class UpdateCartLineRequest(
    cmd: ConfigureProductCmd,
    currency: Currency,
    speed: ManufacturingSpeed = ManufacturingSpeed.Standard,
    artworkIds: Map[ComponentKey, ArtworkId] = Map.empty,
    productionNote: Option[String] = None
)

final case class UpdateCopiesRequest(copies: Quantity)

/** Sets (or clears, with `None` / blank) a cart or order line's production instructions. */
final case class ProductionNoteRequest(note: Option[String] = None)
final case class ApplyPromoRequest(code: String)

/** The session's cart, absent while the shopper has none (a cart exists only while it has lines). */
final case class CartResponse(cart: Option[CartView])

final case class CheckoutOptionsRequest(
    source: CheckoutSource,
    currency: Currency,
    promoCode: Option[String] = None
)

final case class CheckoutPreviewRequest(
    source: CheckoutSource,
    currency: Currency,
    deliveryChoice: Option[DeliveryOptionChoice],
    promoCode: Option[String] = None
)

final case class UpdateAddressesRequest(
    billingAddress: Address,
    shippingAddresses: List[Address],
    defaultShippingIndex: Option[Int]
)

final case class DraftArtworkRequest(
    componentKey: ComponentKey,
    expectedTrimSize: Dimension2D,
    expectedPageCount: Option[Int] = None,
    payload: ArtworkUploadPayload
)

final case class OrderLineArtworkRequest(
    lineIndex: Int,
    componentKey: ComponentKey,
    payload: ArtworkUploadPayload
)

// ── Design Studio request / response bodies ──────────────────────────────────

final case class CreateDesignRequest(
    id: DesignId,
    name: String,
    document: DesignDocument
)

final case class SaveDesignRequest(
    expectedRevision: Long,
    name: String,
    document: DesignDocument
)

final case class RenameDesignRequest(name: String)

final case class DuplicateDesignRequest(name: String)

final case class CheckDesignAssetsRequest(sha256s: List[Sha256Digest])

final case class CheckDesignAssetsResponse(assets: List[DesignAssetRecord])

final case class RegisterDesignAssetRequest(
    uploadId: UploadId,
    pixelWidth: Int,
    pixelHeight: Int
)
