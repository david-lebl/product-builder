package mpbuilder.api

import sttp.tapir.Schema
import sttp.tapir.generic.auto.*
import mpbuilder.artwork.*
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.manufacturing.*
import mpbuilder.notifications.*
import mpbuilder.ordering.*
import mpbuilder.pricing.*
import mpbuilder.shared.*

/** Tapir `Schema`s (OpenAPI descriptions only — the JSON itself is jsoniter-scala, `modules/json`) for the types the automatic
  * derivation (`sttp.tapir.generic.auto`) cannot see into: opaque values, `BigDecimal` / `Money` (JSON strings),
  * id-keyed maps (JSON objects) and `NonEmptyChunk`. Generated from the jsoniter-scala codec declarations, one per opaque
  * codec there.
  *
  * Sum types are described as `oneOf` their cases; jsoniter-scala wraps each case in an object keyed by the case name
  * (`{"Email":{…}}`), which the generated document does not show.
  */
object ApiSchemas:
  given bigDecimalSchema: Schema[BigDecimal]                     = Schema.string.as[BigDecimal]
  given intKeyMapSchema[V: Schema]: Schema[Map[Int, V]]          = Schema.schemaForMap[Int, V](_.toString)
  given Schema[LocalizedString]                                  = Schema.schemaForMap[String].as[LocalizedString]
  given nonEmptyChunkSchema[A: Schema]: Schema[NonEmptyChunk[A]] =
    Schema.schemaForIterable[A, List].as[NonEmptyChunk[A]]

  // Recursive types (the catalog rule predicates) are described as plain objects: a semi-automatic given that refers
  // to itself while it is being initialised (through `NonEmptyChunk[ConfigPredicate]`) waits forever — Scala 3 lazy
  // vals park a re-entrant initialiser instead of failing — and the automatic derivation cannot reach them either.
  private def recursive[T](name: String): Schema[T] =
    Schema.anyObject[T].name(Schema.SName(name)).description(s"$name (recursive; see the domain model)")
  given Schema[ComponentPredicate] = recursive("ComponentPredicate")
  given Schema[DimensionPredicate] = recursive("DimensionPredicate")
  given Schema[QuantityPredicate]  = recursive("QuantityPredicate")
  given Schema[BindingPredicate]   = recursive("BindingPredicate")
  given Schema[FoldPredicate]      = recursive("FoldPredicate")
  given Schema[ConfigPredicate]    = recursive("ConfigPredicate")
  // The validation errors that nest themselves: their nested lists are described loosely, which breaks the cycle.
  given catalogErrorsSchema: Schema[NonEmptyChunk[CatalogError]] = recursive("CatalogError list")
  given pricingErrorsSchema: Schema[NonEmptyChunk[PricingError]] = recursive("PricingError list")

  //
  // One semi-automatic schema per derived jsoniter-scala codec (modules/json, ApiKernelCodecs), so every type the JSON
  // covers is described once and the automatic derivation never has to look through an id-keyed map.
  given Schema[ArtworkOwner]                                                     = Schema.derived
  given Schema[ColorSpace]                                                       = Schema.derived
  given Schema[UploadOwner]                                                      = Schema.derived
  given Schema[UploadPurpose]                                                    = Schema.derived
  given Schema[UploadTarget]                                                     = Schema.derived
  given Schema[UploadTicket]                                                     = Schema.derived
  given Schema[ReceivedUpload]                                                   = Schema.derived
  given Schema[FileUpload]                                                       = Schema.derived
  given Schema[StoredFile]                                                       = Schema.derived
  given Schema[AssetFileMetadata]                                                = Schema.derived
  given Schema[ExtractedFileSpecs]                                               = Schema.derived
  given Schema[PreflightRequirement]                                             = Schema.derived
  given Schema[PreflightCheckKind]                                               = Schema.derived
  given Schema[CheckOutcome]                                                     = Schema.derived
  given Schema[PreflightCheckResult]                                             = Schema.derived
  given Schema[PreflightReport]                                                  = Schema.derived
  given Schema[ArtworkStatus]                                                    = Schema.derived
  given Schema[ArtworkSource]                                                    = Schema.derived
  given Schema[ArtworkRevision]                                                  = Schema.derived
  given Schema[ArtworkSubmissionView]                                            = Schema.derived
  given Schema[ArtworkError]                                                     = Schema.derived
  given Schema[FinishType]                                                       = Schema.derived
  given Schema[MaterialFamily]                                                   = Schema.derived
  given Schema[SurfaceCoating]                                                   = Schema.derived
  given Schema[MaterialWeight]                                                   = Schema.derived
  given Schema[MediaFormat]                                                      = Schema.derived
  given Schema[Material]                                                         = Schema.derived
  given Schema[FinishSide]                                                       = Schema.derived
  given Schema[FinishSidePolicy]                                                 = Schema.derived
  given Schema[FoilColor]                                                        = Schema.derived
  given Schema[FinishParamSchema]                                                = Schema.derived
  given Schema[Finish]                                                           = Schema.derived
  given Schema[PrintingProcessType]                                              = Schema.derived
  given Schema[PrintingMethod]                                                   = Schema.derived
  given Schema[FoldType]                                                         = Schema.derived
  given Schema[ProductDimensions]                                                = Schema.derived
  given Schema[Orientation]                                                      = Schema.derived
  given Schema[BindingMethod]                                                    = Schema.derived
  given Schema[BindingSpec]                                                      = Schema.derived
  given Schema[ComponentTemplate]                                                = Schema.derived
  given Schema[DeliveryFormat]                                                   = Schema.derived
  given Schema[ProductSpecs]                                                     = Schema.derived
  given Schema[ProcessInk]                                                       = Schema.derived
  given Schema[SpecRequirements]                                                 = Schema.derived
  given Schema[FinishParams]                                                     = Schema.derived
  given Schema[FinishSelection]                                                  = Schema.derived
  given Schema[ComponentPreset]                                                  = Schema.derived
  given Schema[SideInk]                                                          = Schema.derived
  given Schema[InkConfiguration]                                                 = Schema.derived
  given Schema[PrintSpec]                                                        = Schema.derived
  given Schema[ComponentWeight]                                                  = Schema.derived
  given Schema[SelectedFinish]                                                   = Schema.derived
  given Schema[ImpositionResult]                                                 = Schema.derived
  given Schema[ComponentGeometry]                                                = Schema.derived
  given Schema[ConfiguredComponent]                                              = Schema.derived
  given Schema[ComponentSelection]                                               = Schema.derived
  given Schema[CategoryPreset]                                                   = Schema.derived
  given Schema[ProductCategory]                                                  = Schema.derived
  given Schema[CatalogGroup]                                                     = Schema.derived
  given Schema[ShowcaseListing]                                                  = Schema.derived
  given Schema[ProductCatalog]                                                   = Schema.derived
  given Schema[MaterialProperty]                                                 = Schema.derived
  given Schema[FinishCategory]                                                   = Schema.derived
  given Schema[RuleScope]                                                        = Schema.derived
  given Schema[RuleSeverity]                                                     = Schema.derived
  given Schema[CompatibilityRule]                                                = Schema.derived
  given Schema[CompatibilityRuleset]                                             = Schema.derived
  given Schema[ConfigureProductCmd]                                              = Schema.derived
  given Schema[WeightSummary]                                                    = Schema.derived
  given Schema[ConfiguredProduct]                                                = Schema.derived
  given Schema[ConfigurationWarning]                                             = Schema.derived
  given Schema[ConfigurationResult]                                              = Schema.derived
  given Schema[SpecialInk]                                                       = Schema.derived
  given Schema[CatalogError]                                                     = Schema.derived
  given Schema[CustomerStatus]                                                   = Schema.derived
  given Schema[CompanyProfile]                                                   = Schema.derived
  given Schema[ContactPerson]                                                    = Schema.derived
  given Schema[PaymentTerms]                                                     = Schema.derived
  given Schema[CustomerActor]                                                    = Schema.derived
  given Schema[CustomerAuditEntry]                                               = Schema.derived
  given Schema[AccountNote]                                                      = Schema.derived
  given Schema[CustomerView]                                                     = Schema.derived
  given Schema[CustomerFilter]                                                   = Schema.derived
  given Schema[RegisterCustomerCmd]                                              = Schema.derived
  given Schema[UpdateCustomerProfileCmd]                                         = Schema.derived
  given Schema[UpdateCustomerAddressesCmd]                                       = Schema.derived
  given Schema[CustomerIdentifier]                                               = Schema.derived
  given Schema[CustomerError]                                                    = Schema.derived
  given Schema[RegisteredCompany]                                                = Schema.derived
  given Schema[CompanyLookupError]                                               = Schema.derived
  given Schema[Fill]                                                             = Schema.derived
  given Schema[StrokeDash]                                                       = Schema.derived
  given Schema[Stroke]                                                           = Schema.derived
  given Schema[Point]                                                            = Schema.derived
  given Schema[PathSegment]                                                      = Schema.derived
  given Schema[VectorContour]                                                    = Schema.derived
  given Schema[VectorPath]                                                       = Schema.derived
  given Schema[CutKind]                                                          = Schema.derived
  given Schema[ContourSource]                                                    = Schema.derived
  given Schema[BorderFill]                                                       = Schema.derived
  given Schema[CutShape]                                                         = Schema.derived
  given Schema[CutSpec]                                                          = Schema.derived
  given Schema[Placement]                                                        = Schema.derived
  given Schema[TextHAlign]                                                       = Schema.derived
  given Schema[TextVAlign]                                                       = Schema.derived
  given Schema[TextStyle]                                                        = Schema.derived
  given Schema[ImageFit]                                                         = Schema.derived
  given Schema[ImageFilter]                                                      = Schema.derived
  given Schema[ImageCrop]                                                        = Schema.derived
  given Schema[ShapeKind]                                                        = Schema.derived
  given Schema[ClipartKind]                                                      = Schema.derived
  given Schema[WeekStart]                                                        = Schema.derived
  given Schema[HolidaySet]                                                       = Schema.derived
  given Schema[CalendarSpec]                                                     = Schema.derived
  given Schema[ElementContent]                                                   = Schema.derived
  given Schema[DesignElement]                                                    = Schema.derived
  given Schema[PageRole]                                                         = Schema.derived
  given Schema[DesignPage]                                                       = Schema.derived
  given Schema[BindingEdge]                                                      = Schema.derived
  given Schema[BindingGuide]                                                     = Schema.derived
  given Schema[DesignFormat]                                                     = Schema.derived
  given Schema[PagePolicy]                                                       = Schema.derived
  given Schema[DesignProductKind]                                                = Schema.derived
  given Schema[ProductBinding]                                                   = Schema.derived
  given Schema[AssetStorage]                                                     = Schema.derived
  given Schema[ImageAsset]                                                       = Schema.derived
  given Schema[DesignDocument]                                                   = Schema.derived
  given Schema[DesignStatus]                                                     = Schema.derived
  given Schema[DesignProject]                                                    = Schema.derived
  given Schema[DesignSummary]                                                    = Schema.derived
  given Schema[DesignAssetRecord]                                                = Schema.derived
  given Schema[DesignSnapshot]                                                   = Schema.derived
  given Schema[RipProvider]                                                      = Schema.derived
  given Schema[PdfStandard]                                                      = Schema.derived
  given Schema[ColorProfile]                                                     = Schema.derived
  given Schema[OutputPackaging]                                                  = Schema.derived
  given Schema[CutRole]                                                          = Schema.derived
  given Schema[SpecialInkRole]                                                   = Schema.derived
  given Schema[CmykPreview]                                                      = Schema.derived
  given Schema[SpotLayerSpec]                                                    = Schema.derived
  given Schema[ProductionMarks]                                                  = Schema.derived
  given Schema[ProductionProfile]                                                = Schema.derived
  given Schema[ProductionFileRole]                                               = Schema.derived
  given Schema[ProductionFile]                                                   = Schema.derived
  given Schema[ProductionOutputStatus]                                           = Schema.derived
  given Schema[ProductionOutput]                                                 = Schema.derived
  given Schema[DesignError]                                                      = Schema.derived
  given Schema[EmployeeRole]                                                     = Schema.derived
  given Schema[Principal]                                                        = Schema.derived
  given employeePrincipalSchema: Schema[Principal.Employee]                      = Schema.derived
  given Schema[LoginIdentifier]                                                  = Schema.derived
  given Schema[AuthMethod]                                                       = Schema.derived
  given Schema[SessionSubject]                                                   = Schema.derived
  given Schema[AuthSession]                                                      = Schema.derived
  given Schema[OtpChallengeView]                                                 = Schema.derived
  given Schema[StaffMemberView]                                                  = Schema.derived
  given Schema[CreateStaffCmd]                                                   = Schema.derived
  given Schema[IdentityError]                                                    = Schema.derived
  given Schema[StepStatus]                                                       = Schema.derived
  given Schema[StationType]                                                      = Schema.derived
  given Schema[MachineStatus]                                                    = Schema.derived
  given Schema[ManufacturingError]                                               = Schema.derived
  given Schema[NotificationChannel]                                              = Schema.derived
  given Schema[NotificationKind]                                                 = Schema.derived
  given Schema[DeliveryStatus]                                                   = Schema.derived
  given Schema[RecipientAddress]                                                 = Schema.derived
  given Schema[Recipient]                                                        = Schema.derived
  given Schema[RenderedMessage]                                                  = Schema.derived
  given sideInkProcessSchema: Schema[SideInkSnapshot.Process]                    = Schema.derived
  given sideInkSpecialInkSchema: Schema[SideInkSnapshot.SpecialInk]              = Schema.derived
  given finishSideSchema: Schema[FinishSnapshot.Side]                            = Schema.derived
  given finishFoilColorSchema: Schema[FinishSnapshot.FoilColor]                  = Schema.derived
  given finishParamsSchema: Schema[FinishSnapshot.Params]                        = Schema.derived
  given Schema[SideInkSnapshot]                                                  = Schema.derived
  given Schema[InkSnapshot]                                                      = Schema.derived
  given Schema[FinishSnapshot]                                                   = Schema.derived
  given Schema[ComponentSnapshot]                                                = Schema.derived
  given snapshotDimensionsSchema: Schema[ProductSpecSnapshot.Dimensions]         = Schema.derived
  given snapshotOrientationSchema: Schema[ProductSpecSnapshot.Orientation]       = Schema.derived
  given snapshotFoldTypeSchema: Schema[ProductSpecSnapshot.FoldType]             = Schema.derived
  given snapshotBindingMethodSchema: Schema[ProductSpecSnapshot.BindingMethod]   = Schema.derived
  given snapshotBindingSchema: Schema[ProductSpecSnapshot.Binding]               = Schema.derived
  given snapshotDeliveryFormatSchema: Schema[ProductSpecSnapshot.DeliveryFormat] = Schema.derived
  given Schema[ProductSpecSnapshot]                                              = Schema.derived
  given Schema[ProductSnapshot]                                                  = Schema.derived
  given Schema[LinePriceSnapshot]                                                = Schema.derived
  given Schema[AppliedPromoSnapshot]                                             = Schema.derived
  given Schema[ShopPickupLocation]                                               = Schema.derived
  given Schema[CourierServiceOption]                                             = Schema.derived
  given Schema[BankAccountConfig]                                                = Schema.derived
  given Schema[DeliveryOptionChoice]                                             = Schema.derived
  given Schema[DeliveryOptionQuote]                                              = Schema.derived
  given Schema[PaymentOption]                                                    = Schema.derived
  given Schema[PaymentInstructions]                                              = Schema.derived
  given Schema[CartLine]                                                         = Schema.derived
  given Schema[CartView]                                                         = Schema.derived
  given Schema[OrderCustomerSnapshot]                                            = Schema.derived
  given Schema[DeliverySelection]                                                = Schema.derived
  given Schema[PaymentMethod]                                                    = Schema.derived
  given Schema[PaymentStatus]                                                    = Schema.derived
  given Schema[PaymentRecord]                                                    = Schema.derived
  given Schema[OrderStatus]                                                      = Schema.derived
  given Schema[OrderStatusKind]                                                  = Schema.derived
  given Schema[OrderActor]                                                       = Schema.derived
  given Schema[OrderStatusEvent]                                                 = Schema.derived
  given Schema[OrderInternalNote]                                                = Schema.derived
  given Schema[OrderFilter]                                                      = Schema.derived
  given Schema[OrderPriority]                                                    = Schema.derived
  given Schema[OrderLine]                                                        = Schema.derived
  given Schema[OrderTotals]                                                      = Schema.derived
  given Schema[OrderView]                                                        = Schema.derived
  given Schema[PlaceOrderCmd]                                                    = Schema.derived
  given Schema[EditOrderLineCmd]                                                 = Schema.derived
  given Schema[OrderError]                                                       = Schema.derived
  given Schema[InkBillingKey]                                                    = Schema.derived
  given Schema[PricingTarget]                                                    = Schema.derived
  given Schema[PricingScope]                                                     = Schema.derived
  given Schema[ChargePhase]                                                      = Schema.derived
  given Schema[PriceEntry]                                                       = Schema.derived
  given Schema[VolumeBasis]                                                      = Schema.derived
  given Schema[VolumeCurve]                                                      = Schema.derived
  given Schema[VolumeTier]                                                       = Schema.derived
  given Schema[QueueThreshold]                                                   = Schema.derived
  given Schema[SpeedSurchargePolicy]                                             = Schema.derived
  given Schema[TaxPolicy]                                                        = Schema.derived
  given Schema[Pricelist]                                                        = Schema.derived
  given Schema[AgreementTarget]                                                  = Schema.derived
  given Schema[CustomerPriceAgreement]                                           = Schema.derived
  given Schema[PromoBenefit]                                                     = Schema.derived
  given Schema[PromoConstraints]                                                 = Schema.derived
  given Schema[PromoCode]                                                        = Schema.derived
  given Schema[AreaTier]                                                         = Schema.derived
  given Schema[ChargeKind]                                                       = Schema.derived
  given Schema[ChargeLine]                                                       = Schema.derived
  given Schema[ComponentQuote]                                                   = Schema.derived
  given Schema[PricingFinish]                                                    = Schema.derived
  given Schema[PricingComponent]                                                 = Schema.derived
  given Schema[AreaTierBasis]                                                    = Schema.derived
  given Schema[RateModel]                                                        = Schema.derived
  given Schema[CostEntry]                                                        = Schema.derived
  given Schema[ProductionCostSheet]                                              = Schema.derived
  given Schema[BusyPeriodMultiplier]                                             = Schema.derived
  given Schema[DynamicPricingContext]                                            = Schema.derived
  given Schema[PricingSubject]                                                   = Schema.derived
  given Schema[TaxSummary]                                                       = Schema.derived
  given Schema[PriceQuote]                                                       = Schema.derived
  given Schema[MarginWarning]                                                    = Schema.derived
  given Schema[MarginAnalysis]                                                   = Schema.derived
  given Schema[PricingError]                                                     = Schema.derived
  given Schema[Language]                                                         = Schema.derived
  given Schema[Currency]                                                         = Schema.derived
  given Schema[ManufacturingSpeed]                                               = Schema.derived
  given Schema[CustomerTier]                                                     = Schema.derived
  given Schema[CustomerSegment]                                                  = Schema.derived
  given Schema[Shopper]                                                          = Schema.derived
  given Schema[Address]                                                          = Schema.derived
  given Schema[Dimension3D]                                                      = Schema.derived
  given Schema[Price]                                                            = Schema.derived
  given Schema[Dimension2D]                                                      = Schema.derived
  given Schema[PresignedRequest]                                                 = Schema.derived
  given Schema[ContentRejection]                                                 = Schema.derived
  given Schema[VerifiedContent]                                                  = Schema.derived
  given Schema[HealthStatus]                                                     = Schema.derived
  given Schema[BeginUploadRequest]                                               = Schema.derived
  given Schema[UploadInstruction]                                                = Schema.derived
  given Schema[UploadReceipt]                                                    = Schema.derived
  given apiErrorSchema[E: Schema]: Schema[ApiError[E]]                           = Schema.derived
  given Schema[UploadId]                                                         = Schema.string.as[UploadId]
  given Schema[PartNumber]                                                       = Schema.schemaForInt.as[PartNumber]
  given Schema[RuleId]                                                           = Schema.string.as[RuleId]
  given Schema[PresetId]                                                         = Schema.string.as[PresetId]
  given Schema[ConfigurationId]                                                  = Schema.string.as[ConfigurationId]
  given finishTypeMapSchema[V: Schema]: Schema[Map[FinishType, V]] = Schema.schemaForMap[FinishType, V](_.toString)
  given Schema[ElementId]                                          = Schema.string.as[ElementId]
  given Schema[PageId]                                             = Schema.string.as[PageId]
  given Schema[AssetId]                                            = Schema.string.as[AssetId]
  given Schema[DesignColor]                                        = Schema.string.as[DesignColor]
  given Schema[ProductionProfileId]                                = Schema.string.as[ProductionProfileId]
  given Schema[ProductionOutputId]                                 = Schema.string.as[ProductionOutputId]
  given cutRoleMapSchema[V: Schema]: Schema[Map[CutRole, V]]       = Schema.schemaForMap[CutRole, V](_.toString)
  given specialInkRoleMapSchema[V: Schema]: Schema[Map[SpecialInkRole, V]] =
    Schema.schemaForMap[SpecialInkRole, V](_.toString)
  given Schema[SessionToken]                                       = Schema.string.as[SessionToken]
  given Schema[OtpChallengeId]                                     = Schema.string.as[OtpChallengeId]
  given Schema[OtpCode]                                            = Schema.string.as[OtpCode]
  given Schema[WorkflowId]                                         = Schema.string.as[WorkflowId]
  given Schema[StepId]                                             = Schema.string.as[StepId]
  given Schema[NotificationId]                                     = Schema.string.as[NotificationId]
  given Schema[OrderLineId]                                        = Schema.string.as[OrderLineId]
  given Schema[OrderNumber]                                        = Schema.string.as[OrderNumber]
  given Schema[OrderAccessKey]                                     = Schema.string.as[OrderAccessKey]
  given Schema[DeliveryOptionId]                                   = Schema.string.as[DeliveryOptionId]
  given Schema[PriceEntryId]                                       = Schema.string.as[PriceEntryId]
  given Schema[CategoryId]                                         = Schema.string.as[CategoryId]
  given Schema[MaterialId]                                         = Schema.string.as[MaterialId]
  given Schema[FinishId]                                           = Schema.string.as[FinishId]
  given Schema[PrintingMethodId]                                   = Schema.string.as[PrintingMethodId]
  given Schema[StockFormatId]                                      = Schema.string.as[StockFormatId]
  given Schema[PricelistId]                                        = Schema.string.as[PricelistId]
  given Schema[QuoteId]                                            = Schema.string.as[QuoteId]
  given Schema[CustomerId]                                         = Schema.string.as[CustomerId]
  given Schema[GuestId]                                            = Schema.string.as[GuestId]
  given Schema[OrderId]                                            = Schema.string.as[OrderId]
  given Schema[ArtworkId]                                          = Schema.string.as[ArtworkId]
  given Schema[DesignId]                                           = Schema.string.as[DesignId]
  given Schema[DesignSnapshotId]                                   = Schema.string.as[DesignSnapshotId]
  given Schema[DiscountCodeId]                                     = Schema.string.as[DiscountCodeId]
  given Schema[JobId]                                              = Schema.string.as[JobId]
  given Schema[EmployeeId]                                         = Schema.string.as[EmployeeId]
  given Schema[MachineId]                                          = Schema.string.as[MachineId]
  given Schema[ComponentKey]                                       = Schema.string.as[ComponentKey]
  given Schema[NonEmptyString]                                     = Schema.string.as[NonEmptyString]
  given Schema[EmailAddress]                                       = Schema.string.as[EmailAddress]
  given Schema[Version]                                            = Schema.string.as[Version]
  given Schema[Money]                                              = Schema.string.as[Money]
  given Schema[Percentage]                                         = Schema.string.as[Percentage]
  given Schema[TaxRate]                                            = Schema.string.as[TaxRate]
  given Schema[PositiveMm]                                         = Schema.string.as[PositiveMm]
  given Schema[NonNegativeMm]                                      = Schema.string.as[NonNegativeMm]
  given Schema[SquareMeters]                                       = Schema.string.as[SquareMeters]
  given Schema[Grams]                                              = Schema.string.as[Grams]
  given Schema[PaperWeight]                                        = Schema.schemaForInt.as[PaperWeight]
  given Schema[Quantity]                                           = Schema.schemaForInt.as[Quantity]
  given Schema[VersionCount]                                       = Schema.schemaForInt.as[VersionCount]
  given Schema[BlobKey]                                            = Schema.string.as[BlobKey]
  given Schema[MediaType]                                          = Schema.string.as[MediaType]
  given Schema[Sha256Digest]                                       = Schema.string.as[Sha256Digest]
  given Schema[ByteSize]                                           = Schema.schemaForLong.as[ByteSize]
  given Schema[FileFormat]                                         = Schema.string.as[FileFormat]
  given Schema[TransferMethod]                                     = Schema.string.as[TransferMethod]
  given categoryIdMapSchema[V: Schema]: Schema[Map[CategoryId, V]] = Schema.schemaForMap[CategoryId, V](_.toString)
  given materialIdMapSchema[V: Schema]: Schema[Map[MaterialId, V]] = Schema.schemaForMap[MaterialId, V](_.toString)
  given finishIdMapSchema[V: Schema]: Schema[Map[FinishId, V]]     = Schema.schemaForMap[FinishId, V](_.toString)
  given printingMethodIdMapSchema[V: Schema]: Schema[Map[PrintingMethodId, V]] =
    Schema.schemaForMap[PrintingMethodId, V](_.toString)
  given componentKeyMapSchema[V: Schema]: Schema[Map[ComponentKey, V]] =
    Schema.schemaForMap[ComponentKey, V](_.toString)
  given customerIdMapSchema[V: Schema]: Schema[Map[CustomerId, V]]    = Schema.schemaForMap[CustomerId, V](_.toString)
  given languageMapSchema[V: Schema]: Schema[Map[Language, V]]        = Schema.schemaForMap[Language, V](_.toString)
  given currencyMapSchema[V: Schema]: Schema[Map[Currency, V]]        = Schema.schemaForMap[Currency, V](_.toString)
  given speedMapSchema[V: Schema]: Schema[Map[ManufacturingSpeed, V]] =
    Schema.schemaForMap[ManufacturingSpeed, V](_.toString)
  given tierMapSchema[V: Schema]: Schema[Map[CustomerTier, V]] = Schema.schemaForMap[CustomerTier, V](_.toString)
