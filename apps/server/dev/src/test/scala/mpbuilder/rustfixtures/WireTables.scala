package mpbuilder.rustfixtures

import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec
import mpbuilder.api.{UploadInstruction, UploadReceipt}
import mpbuilder.artwork.*
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.pricing.*
import mpbuilder.shared.*

/** How a facade result goes on the wire: the codec of the HTTP route's response body and the mapping the route
  * applies first (`Option[CartView]` → `CartResponse`, `UploadTicket` → `UploadInstruction`, …).
  */
final class Wire(val codec: JsonValueCodec[Any], val toWire: Any => Any, val onWire: Boolean = true)

object Wire:
  def of[A](using c: JsonValueCodec[A]): Wire = Wire(c.asInstanceOf[JsonValueCodec[Any]], identity)

  def mapped[A, W](f: A => W)(using c: JsonValueCodec[W]): Wire =
    Wire(c.asInstanceOf[JsonValueCodec[Any]], a => f(a.asInstanceOf[A]))

  /** Not a JSON body on the wire (a download's metadata): only harvested for the type fixtures. */
  def harvestOnly[A, W](f: A => W)(using c: JsonValueCodec[W]): Wire =
    Wire(c.asInstanceOf[JsonValueCodec[Any]], a => f(a.asInstanceOf[A]), onWire = false)

/** `StorefrontFacade` method → wire body (codecs of `StorefrontRoutes`). Methods answering `204` are absent. */
object StorefrontWire:
  import mpbuilder.storefront.*
  import mpbuilder.storefront.http.api.*
  import mpbuilder.storefront.http.api.StorefrontApiCodecs.given

  val byMethod: Map[String, Wire] = Map(
    "getCatalog"                  -> Wire.of[ProductCatalog],
    "listShowcaseListings"        -> Wire.of[List[ShowcaseListing]],
    "getExchangeRate"             -> Wire.of[ExchangeRateQuote],
    "compatibleFinishes"          -> Wire.of[List[Finish]],
    "finishParameterLimits"       -> Wire.of[Map[FinishType, BigDecimal]],
    "configureAndQuote"           -> Wire.of[ProductBuilderQuoteResult],
    "pricePreset"                 -> Wire.of[ProductBuilderQuoteResult],
    "quotePriceMatrix"            -> Wire.of[PriceMatrix],
    "startSession"                -> Wire.of[ShopperSession],
    "currentSession"              -> Wire.of[ShopperSession],
    "loginWithPassword"           -> Wire.of[SignedIn],
    "requestCustomerOtp"          -> Wire.of[OtpChallengeView],
    "verifyOtp"                   -> Wire.of[SignedIn],
    "logout"                      -> Wire.of[ShopperSession],
    "lookupCompany"               -> Wire.of[RegisteredCompany],
    "getCart"                     -> Wire.mapped[Option[CartView], CartResponse](CartResponse(_)),
    "addConfiguredProductToCart"  -> Wire.of[CartView],
    "getCartLineConfiguration"    -> Wire.of[CartLineConfiguration],
    "updateCartLineConfiguration" -> Wire.of[CartView],
    "updateCartLineCopies"        -> Wire.of[CartView],
    "removeCartLine"              -> Wire.mapped[Option[CartView], CartResponse](CartResponse(_)),
    "applyCartPromo"              -> Wire.of[CartView],
    "removeCartPromo"             -> Wire.mapped[Option[CartView], CartResponse](CartResponse(_)),
    "getCheckoutOptions"          -> Wire.of[CheckoutOptionsView],
    "previewCheckout"             -> Wire.of[CheckoutPreview],
    "submitCheckout"              -> Wire.of[CheckoutConfirmation],
    "listMyOrders"                -> Wire.of[List[OrderView]],
    "updateMyAddresses"           -> Wire.of[CustomerView],
    "getOrder"                    -> Wire.of[OrderView],
    "linkGuestOrderToAccount"     -> Wire.of[OrderView],
    "getOrderPaymentInstructions" -> Wire.of[PaymentInstructions],
    "beginUpload"                 -> Wire.mapped[UploadTicket, UploadInstruction](
      UploadInstruction.of(_, StorefrontApi.uploadParts)
    ),
    "receiveUpload"                 -> Wire.mapped[UploadProgress, UploadReceipt](UploadReceipt.of),
    "uploadDraftArtwork"            -> Wire.of[ArtworkSubmissionView],
    "listOrderArtworks"             -> Wire.of[List[ArtworkSubmissionView]],
    "uploadOrderLineArtwork"        -> Wire.of[ArtworkSubmissionView],
    "updateOrderLineProductionNote" -> Wire.of[OrderView],
    "reuploadOrderArtwork"          -> Wire.of[ArtworkSubmissionView],
    "listMyDesigns"                 -> Wire.of[List[DesignSummary]],
    "getDesign"                     -> Wire.of[DesignProject],
    "createDesign"                  -> Wire.of[DesignProject],
    "saveDesign"                    -> Wire.of[DesignProject],
    "renameDesign"                  -> Wire.of[DesignProject],
    "duplicateDesign"               -> Wire.of[DesignProject],
    "checkDesignAssets"             -> Wire.mapped[Map[Sha256Digest, DesignAssetRecord], CheckDesignAssetsResponse](m =>
      CheckDesignAssetsResponse(m.values.toList)
    ),
    "registerDesignAsset" -> Wire.of[DesignAssetRecord],
    "openDesignAsset"     -> Wire.harvestOnly[(DesignAssetRecord, BlobContent), DesignAssetRecord](_._1)
  )

  val errorCodec: JsonValueCodec[StorefrontError]                            = summon[JsonValueCodec[StorefrontError]]
  val apiErrorCodec: JsonValueCodec[mpbuilder.api.ApiError[StorefrontError]] =
    summon[JsonValueCodec[mpbuilder.api.ApiError[StorefrontError]]]

/** `BackofficeFacade` method → wire body (codecs of `BackofficeRoutes`). Methods answering `204` are absent. */
object BackofficeWire:
  import mpbuilder.backoffice.*
  import mpbuilder.backoffice.http.api.*
  import mpbuilder.backoffice.http.api.BackofficeApiCodecs.given

  val byMethod: Map[String, Wire] = Map(
    "loginStaff"             -> Wire.of[StaffAuthResult],
    "validateStaffSession"   -> Wire.of[StaffAuthResult],
    "getDashboardSummary"    -> Wire.of[BackofficeDashboardSummary],
    "listOrders"             -> Wire.of[List[OrderView]],
    "getOrder"               -> Wire.of[OrderView],
    "acceptOrder"            -> Wire.of[OrderView],
    "putOrderOnHold"         -> Wire.of[OrderView],
    "resumeOrderFromHold"    -> Wire.of[OrderView],
    "advanceOrderStage"      -> Wire.of[OrderView],
    "confirmOrderPayment"    -> Wire.of[OrderView],
    "markOrderPaymentStatus" -> Wire.of[OrderView],
    "editOrderLine"          -> Wire.of[OrderView],
    "cancelOrder"            -> Wire.of[OrderView],
    "addOrderInternalNote"   -> Wire.of[OrderView],
    "listOrderArtwork"       -> Wire.of[List[ArtworkSubmissionView]],
    "approveArtwork"         -> Wire.of[ArtworkSubmissionView],
    "requestArtworkChanges"  -> Wire.of[ArtworkSubmissionView],
    "rejectArtwork"          -> Wire.of[ArtworkSubmissionView],
    "beginUpload"            -> Wire.mapped[UploadTicket, UploadInstruction](
      UploadInstruction.of(_, BackofficeApi.uploadParts)
    ),
    "receiveUpload"               -> Wire.mapped[UploadProgress, UploadReceipt](UploadReceipt.of),
    "uploadStaffArtworkRevision"  -> Wire.of[ArtworkSubmissionView],
    "uploadStaffOrderLineArtwork" -> Wire.of[ArtworkSubmissionView],
    "rerunArtworkPreflight"       -> Wire.of[ArtworkSubmissionView],
    "listProductionProfiles"      -> Wire.of[List[ProductionProfile]],
    "listOrderDesignSnapshots"    -> Wire.of[List[DesignSnapshot]],
    "listOrderProductionOutputs"  -> Wire.of[List[ProductionOutput]],
    "generateProductionPdf"       -> Wire.of[ProductionOutput],
    "downloadProductionFile"      -> Wire.harvestOnly[(ProductionFile, BlobContent), ProductionFile](_._1),
    "getCatalog"                  -> Wire.of[ProductCatalog],
    "getRuleset"                  -> Wire.of[CompatibilityRuleset],
    "upsertCategory"              -> Wire.of[ProductCatalog],
    "deleteCategory"              -> Wire.of[ProductCatalog],
    "upsertMaterial"              -> Wire.of[ProductCatalog],
    "deleteMaterial"              -> Wire.of[ProductCatalog],
    "upsertFinish"                -> Wire.of[ProductCatalog],
    "deleteFinish"                -> Wire.of[ProductCatalog],
    "upsertPrintingMethod"        -> Wire.of[ProductCatalog],
    "deletePrintingMethod"        -> Wire.of[ProductCatalog],
    "upsertShowcaseListing"       -> Wire.of[ProductCatalog],
    "deleteShowcaseListing"       -> Wire.of[ProductCatalog],
    "upsertRule"                  -> Wire.of[CompatibilityRuleset],
    "deleteRule"                  -> Wire.of[CompatibilityRuleset],
    "listPricelists"              -> Wire.of[List[Pricelist]],
    "savePricelist"               -> Wire.of[Pricelist],
    "listAgreements"              -> Wire.of[List[CustomerPriceAgreement]],
    "saveAgreement"               -> Wire.of[CustomerPriceAgreement],
    "listPromoCodes"              -> Wire.of[List[PromoCode]],
    "savePromoCode"               -> Wire.of[PromoCode],
    "setPromoCodeActive"          -> Wire.of[PromoCode],
    "listCostSheets"              -> Wire.of[List[ProductionCostSheet]],
    "saveCostSheet"               -> Wire.of[ProductionCostSheet],
    "simulateMargin"              -> Wire.of[MarginSimulationResult],
    "listCustomers"               -> Wire.of[List[CustomerView]],
    "getCustomerDetail"           -> Wire.of[CustomerDetailView],
    "registerCustomer"            -> Wire.of[CustomerView],
    "approveCustomer"             -> Wire.of[CustomerView],
    "suspendCustomer"             -> Wire.of[CustomerView],
    "deactivateCustomer"          -> Wire.of[CustomerView],
    "changeCustomerTier"          -> Wire.of[CustomerView],
    "grantCustomerPaymentTerms"   -> Wire.of[CustomerView],
    "updateCustomerProfile"       -> Wire.of[CustomerView],
    "addCustomerNote"             -> Wire.of[CustomerView],
    "lookupCompany"               -> Wire.of[RegisteredCompany],
    "listStaffMembers"            -> Wire.of[List[StaffMemberView]],
    "createStaffMember"           -> Wire.of[StaffMemberView],
    "updateStaffRoles"            -> Wire.of[StaffMemberView],
    "setStaffActive"              -> Wire.of[StaffMemberView],
    "getStoreDeliverySettings"    -> Wire.of[StoreDeliverySettingsView],
    "upsertPickupLocation"        -> Wire.of[List[ShopPickupLocation]],
    "deletePickupLocation"        -> Wire.of[List[ShopPickupLocation]],
    "upsertCourierOption"         -> Wire.of[List[CourierServiceOption]],
    "deleteCourierOption"         -> Wire.of[List[CourierServiceOption]],
    "upsertBankAccount"           -> Wire.of[Map[Currency, BankAccountConfig]]
  )

  val errorCodec: JsonValueCodec[BackofficeError]                            = summon[JsonValueCodec[BackofficeError]]
  val apiErrorCodec: JsonValueCodec[mpbuilder.api.ApiError[BackofficeError]] =
    summon[JsonValueCodec[mpbuilder.api.ApiError[BackofficeError]]]
