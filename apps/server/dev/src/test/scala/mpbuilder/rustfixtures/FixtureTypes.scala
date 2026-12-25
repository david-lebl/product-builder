package mpbuilder.rustfixtures

object SharedFixtures:
  import mpbuilder.shared.*
  import mpbuilder.json.DomainCodecs.given
  import AllSamples.given

  val all: List[FixtureType[?]] = List(
    FixtureType.opaque[CategoryId]("shared", "CategoryId"),
    FixtureType.opaque[MaterialId]("shared", "MaterialId"),
    FixtureType.opaque[FinishId]("shared", "FinishId"),
    FixtureType.opaque[PrintingMethodId]("shared", "PrintingMethodId"),
    FixtureType.opaque[StockFormatId]("shared", "StockFormatId"),
    FixtureType.opaque[PricelistId]("shared", "PricelistId"),
    FixtureType.opaque[QuoteId]("shared", "QuoteId"),
    FixtureType.opaque[CustomerId]("shared", "CustomerId"),
    FixtureType.opaque[GuestId]("shared", "GuestId"),
    FixtureType.opaque[OrderId]("shared", "OrderId"),
    FixtureType.opaque[ArtworkId]("shared", "ArtworkId"),
    FixtureType.opaque[DesignId]("shared", "DesignId"),
    FixtureType.opaque[DesignSnapshotId]("shared", "DesignSnapshotId"),
    FixtureType.opaque[DiscountCodeId]("shared", "DiscountCodeId"),
    FixtureType.opaque[JobId]("shared", "JobId"),
    FixtureType.opaque[EmployeeId]("shared", "EmployeeId"),
    FixtureType.opaque[MachineId]("shared", "MachineId"),
    FixtureType.opaque[ComponentKey]("shared", "ComponentKey"),
    FixtureType.opaque[NonEmptyString]("shared", "NonEmptyString"),
    FixtureType.opaque[EmailAddress]("shared", "EmailAddress"),
    FixtureType.opaque[Version]("shared", "Version"),
    FixtureType.cls[Language]("shared", "Language"),
    FixtureType.opaque[LocalizedString]("shared", "LocalizedString"),
    FixtureType.opaque[BigDecimal]("shared", "BigDecimal"),
    FixtureType.opaque[Money]("shared", "Money"),
    FixtureType.opaque[Percentage]("shared", "Percentage"),
    FixtureType.opaque[TaxRate]("shared", "TaxRate"),
    FixtureType.cls[Currency]("shared", "Currency"),
    FixtureType.opaque[PositiveMm]("shared", "PositiveMm"),
    FixtureType.opaque[NonNegativeMm]("shared", "NonNegativeMm"),
    FixtureType.opaque[SquareMeters]("shared", "SquareMeters"),
    FixtureType.opaque[Grams]("shared", "Grams"),
    FixtureType.opaque[PaperWeight]("shared", "PaperWeight"),
    FixtureType.opaque[Quantity]("shared", "Quantity"),
    FixtureType.opaque[VersionCount]("shared", "VersionCount"),
    FixtureType.cls[ManufacturingSpeed]("shared", "ManufacturingSpeed"),
    FixtureType.cls[CustomerTier]("shared", "CustomerTier"),
    FixtureType.cls[CustomerSegment]("shared", "CustomerSegment"),
    FixtureType.cls[Shopper]("shared", "Shopper"),
    FixtureType.cls[Address]("shared", "Address"),
    FixtureType.cls[Dimension2D]("shared", "Dimension2D"),
    FixtureType.opaque[BlobKey]("shared", "BlobKey"),
    FixtureType.opaque[MediaType]("shared", "MediaType"),
    FixtureType.opaque[Sha256Digest]("shared", "Sha256Digest"),
    FixtureType.opaque[ByteSize]("shared", "ByteSize"),
    FixtureType.cls[FileFormat]("shared", "FileFormat"),
    FixtureType.cls[TransferMethod]("shared", "TransferMethod"),
    FixtureType.cls[PresignedRequest]("shared", "PresignedRequest"),
    FixtureType.cls[ContentRejection]("shared", "ContentRejection"),
    FixtureType.cls[VerifiedContent]("shared", "VerifiedContent")
  )

object CatalogFixtures:
  import mpbuilder.catalog.*
  import mpbuilder.shared.*
  import mpbuilder.json.DomainCodecs.given
  import AllSamples.given

  val all: List[FixtureType[?]] = List(
    FixtureType.cls[MaterialFamily]("catalog", "MaterialFamily"),
    FixtureType.cls[SurfaceCoating]("catalog", "SurfaceCoating"),
    FixtureType.cls[MaterialProperty]("catalog", "MaterialProperty"),
    FixtureType.cls[MaterialWeight]("catalog", "MaterialWeight"),
    FixtureType.cls[PrintingProcessType]("catalog", "PrintingProcessType"),
    FixtureType.cls[ProcessInk]("catalog", "ProcessInk"),
    FixtureType.cls[SpecialInk]("catalog", "SpecialInk"),
    FixtureType.cls[FinishCategory]("catalog", "FinishCategory"),
    FixtureType.cls[FinishSide]("catalog", "FinishSide"),
    FixtureType.cls[FinishSidePolicy]("catalog", "FinishSidePolicy"),
    FixtureType.cls[FoilColor]("catalog", "FoilColor"),
    FixtureType.cls[FinishParamSchema]("catalog", "FinishParamSchema"),
    FixtureType.cls[FinishParams]("catalog", "FinishParams"),
    FixtureType.cls[Orientation]("catalog", "Orientation"),
    FixtureType.cls[FoldType]("catalog", "FoldType"),
    FixtureType.cls[BindingMethod]("catalog", "BindingMethod"),
    FixtureType.cls[ProductDimensions]("catalog", "ProductDimensions"),
    FixtureType.cls[DeliveryFormat]("catalog", "DeliveryFormat"),
    FixtureType.cls[CatalogGroup]("catalog", "CatalogGroup"),
    FixtureType.cls[RuleSeverity]("catalog", "RuleSeverity"),
    FixtureType.cls[RuleScope]("catalog", "RuleScope"),
    FixtureType.cls[ImpositionResult]("catalog", "ImpositionResult"),
    FixtureType.opaque[RuleId]("catalog", "RuleId"),
    FixtureType.opaque[PresetId]("catalog", "PresetId"),
    FixtureType.opaque[ConfigurationId]("catalog", "ConfigurationId"),
    FixtureType.cls[FinishType]("catalog", "FinishType"),
    FixtureType.cls[MediaFormat]("catalog", "MediaFormat"),
    FixtureType.cls[ComponentPreset]("catalog", "ComponentPreset"),
    FixtureType.cls[ComponentWeight]("catalog", "ComponentWeight"),
    FixtureType.cls[ComponentTemplate]("catalog", "ComponentTemplate"),
    FixtureType.cls[ComponentSelection]("catalog", "ComponentSelection"),
    FixtureType.cls[ConfiguredComponent]("catalog", "ConfiguredComponent"),
    FixtureType.cls[Material]("catalog", "Material"),
    FixtureType.cls[Finish]("catalog", "Finish"),
    FixtureType.cls[PrintingMethod]("catalog", "PrintingMethod"),
    FixtureType.cls[ProductSpecs]("catalog", "ProductSpecs"),
    FixtureType.cls[ProductCategory]("catalog", "ProductCategory"),
    FixtureType.cls[ShowcaseListing]("catalog", "ShowcaseListing"),
    FixtureType.cls[ProductCatalog]("catalog", "ProductCatalog"),
    FixtureType.cls[ComponentPredicate]("catalog", "ComponentPredicate"),
    FixtureType.cls[DimensionPredicate]("catalog", "DimensionPredicate"),
    FixtureType.cls[QuantityPredicate]("catalog", "QuantityPredicate"),
    FixtureType.cls[BindingPredicate]("catalog", "BindingPredicate"),
    FixtureType.cls[FoldPredicate]("catalog", "FoldPredicate"),
    FixtureType.cls[ConfigPredicate]("catalog", "ConfigPredicate"),
    FixtureType.cls[CompatibilityRule]("catalog", "CompatibilityRule"),
    FixtureType.cls[CompatibilityRuleset]("catalog", "CompatibilityRuleset"),
    FixtureType.cls[ConfigureProductCmd]("catalog", "ConfigureProductCmd"),
    FixtureType.cls[ConfiguredProduct]("catalog", "ConfiguredProduct"),
    FixtureType.cls[ConfigurationResult]("catalog", "ConfigurationResult"),
    FixtureType.cls[CatalogError]("catalog", "CatalogError")
  )

object PricingFixtures:
  import mpbuilder.shared.*
  import mpbuilder.pricing.*
  import mpbuilder.json.DomainCodecs.given
  import AllSamples.given

  val all: List[FixtureType[?]] = List(
    FixtureType.cls[AreaTierBasis]("pricing", "AreaTierBasis"),
    FixtureType.cls[RateModel]("pricing", "RateModel"),
    FixtureType.cls[ChargePhase]("pricing", "ChargePhase"),
    FixtureType.cls[PricingTarget]("pricing", "PricingTarget"),
    FixtureType.cls[VolumeBasis]("pricing", "VolumeBasis"),
    FixtureType.cls[PromoBenefit]("pricing", "PromoBenefit"),
    FixtureType.cls[PromoLifecycleStatus]("pricing", "PromoLifecycleStatus"),
    FixtureType.cls[ChargeKind]("pricing", "ChargeKind"),
    FixtureType.cls[MarginWarning]("pricing", "MarginWarning"),
    FixtureType.opaque[PriceEntryId]("pricing", "PriceEntryId"),
    FixtureType.cls[AreaTier]("pricing", "AreaTier"),
    FixtureType.cls[VolumeTier]("pricing", "VolumeTier"),
    FixtureType.cls[ComponentQuote]("pricing", "ComponentQuote"),
    FixtureType.cls[PricingComponent]("pricing", "PricingComponent"),
    FixtureType.cls[Pricelist]("pricing", "Pricelist"),
    FixtureType.cls[AgreementTarget]("pricing", "AgreementTarget"),
    FixtureType.cls[CustomerPriceAgreement]("pricing", "CustomerPriceAgreement"),
    FixtureType.cls[PromoCode]("pricing", "PromoCode"),
    FixtureType.cls[ProductionCostSheet]("pricing", "ProductionCostSheet"),
    FixtureType.cls[DynamicPricingContext]("pricing", "DynamicPricingContext"),
    FixtureType.cls[PricingSubject]("pricing", "PricingSubject"),
    FixtureType.cls[PriceQuote]("pricing", "PriceQuote"),
    FixtureType.cls[MarginAnalysis]("pricing", "MarginAnalysis"),
    FixtureType.cls[PricingError]("pricing", "PricingError")
  )

object CustomersFixtures:
  import mpbuilder.customers.*
  import mpbuilder.shared.*
  import mpbuilder.json.DomainCodecs.given
  import AllSamples.given

  val all: List[FixtureType[?]] = List(
    FixtureType.cls[CustomerActor]("customers", "CustomerActor"),
    FixtureType.cls[CustomerStatus]("customers", "CustomerStatus"),
    FixtureType.cls[CompanyProfile]("customers", "CompanyProfile"),
    FixtureType.cls[ContactPerson]("customers", "ContactPerson"),
    FixtureType.cls[PaymentTerms]("customers", "PaymentTerms"),
    FixtureType.cls[CustomerAuditEntry]("customers", "CustomerAuditEntry"),
    FixtureType.cls[AccountNote]("customers", "AccountNote"),
    FixtureType.cls[CustomerView]("customers", "CustomerView"),
    FixtureType.cls[CustomerFilter]("customers", "CustomerFilter"),
    FixtureType.cls[RegisterCustomerCmd]("customers", "RegisterCustomerCmd"),
    FixtureType.cls[UpdateCustomerProfileCmd]("customers", "UpdateCustomerProfileCmd"),
    FixtureType.cls[UpdateCustomerAddressesCmd]("customers", "UpdateCustomerAddressesCmd"),
    FixtureType.cls[CustomerIdentifier]("customers", "CustomerIdentifier"),
    FixtureType.cls[CustomerError]("customers", "CustomerError"),
    FixtureType.cls[RegisteredCompany]("customers", "RegisteredCompany"),
    FixtureType.cls[CompanyLookupError]("customers", "CompanyLookupError")
  )

object IdentityFixtures:
  import mpbuilder.identity.*
  import mpbuilder.shared.*
  import mpbuilder.json.DomainCodecs.given
  import AllSamples.given

  val all: List[FixtureType[?]] = List(
    FixtureType.cls[SessionSubject]("identity", "SessionSubject"),
    FixtureType.opaque[SessionToken]("identity", "SessionToken"),
    FixtureType.opaque[OtpChallengeId]("identity", "OtpChallengeId"),
    FixtureType.opaque[OtpCode]("identity", "OtpCode"),
    FixtureType.cls[EmployeeRole]("identity", "EmployeeRole"),
    FixtureType.cls[Principal]("identity", "Principal"),
    FixtureType.cls[LoginIdentifier]("identity", "LoginIdentifier"),
    FixtureType.cls[AuthMethod]("identity", "AuthMethod"),
    FixtureType.cls[AuthSession]("identity", "AuthSession"),
    FixtureType.cls[OtpChallengeView]("identity", "OtpChallengeView"),
    FixtureType.cls[StaffMemberView]("identity", "StaffMemberView"),
    FixtureType.cls[CreateStaffCmd]("identity", "CreateStaffCmd"),
    FixtureType.cls[IdentityError]("identity", "IdentityError")
  )

object ArtworkFixtures:
  import mpbuilder.artwork.*
  import mpbuilder.shared.*
  import mpbuilder.json.DomainCodecs.given
  import AllSamples.given

  val all: List[FixtureType[?]] = List(
    FixtureType.cls[PreflightCheckKind]("artwork", "PreflightCheckKind"),
    FixtureType.cls[CheckOutcome]("artwork", "CheckOutcome"),
    FixtureType.cls[ArtworkOwner]("artwork", "ArtworkOwner"),
    FixtureType.cls[ColorSpace]("artwork", "ColorSpace"),
    FixtureType.opaque[UploadId]("artwork", "UploadId"),
    FixtureType.cls[UploadOwner]("artwork", "UploadOwner"),
    FixtureType.cls[UploadPurpose]("artwork", "UploadPurpose"),
    FixtureType.opaque[PartNumber]("artwork", "PartNumber"),
    FixtureType.cls[UploadTarget]("artwork", "UploadTarget"),
    FixtureType.cls[UploadTicket]("artwork", "UploadTicket"),
    FixtureType.cls[ReceivedUpload]("artwork", "ReceivedUpload"),
    FixtureType.cls[FileUpload]("artwork", "FileUpload"),
    FixtureType.cls[StoredFile]("artwork", "StoredFile"),
    FixtureType.cls[AssetFileMetadata]("artwork", "AssetFileMetadata"),
    FixtureType.cls[ExtractedFileSpecs]("artwork", "ExtractedFileSpecs"),
    FixtureType.cls[PreflightRequirement]("artwork", "PreflightRequirement"),
    FixtureType.cls[PreflightReport]("artwork", "PreflightReport"),
    FixtureType.cls[ArtworkStatus]("artwork", "ArtworkStatus"),
    FixtureType.cls[ArtworkSource]("artwork", "ArtworkSource"),
    FixtureType.cls[ArtworkRevision]("artwork", "ArtworkRevision"),
    FixtureType.cls[ArtworkSubmissionView]("artwork", "ArtworkSubmissionView"),
    FixtureType.cls[ArtworkError]("artwork", "ArtworkError")
  )

object OrderingFixtures:
  import mpbuilder.shared.*
  import mpbuilder.ordering.*
  import mpbuilder.json.DomainCodecs.given
  import AllSamples.given

  val all: List[FixtureType[?]] = List(
    FixtureType.cls[FinishSnapshot.Side]("ordering", "FinishSnapshot.Side"),
    FixtureType.cls[FinishSnapshot.FoilColor]("ordering", "FinishSnapshot.FoilColor"),
    FixtureType.cls[FinishSnapshot.Params]("ordering", "FinishSnapshot.Params"),
    FixtureType.cls[SideInkSnapshot.Process]("ordering", "SideInkSnapshot.Process"),
    FixtureType.cls[SideInkSnapshot.SpecialInk]("ordering", "SideInkSnapshot.SpecialInk"),
    FixtureType.cls[ProductSpecSnapshot.Orientation]("ordering", "ProductSpecSnapshot.Orientation"),
    FixtureType.cls[ProductSpecSnapshot.FoldType]("ordering", "ProductSpecSnapshot.FoldType"),
    FixtureType.cls[ProductSpecSnapshot.Dimensions]("ordering", "ProductSpecSnapshot.Dimensions"),
    FixtureType.cls[ProductSpecSnapshot.BindingMethod]("ordering", "ProductSpecSnapshot.BindingMethod"),
    FixtureType.cls[ProductSpecSnapshot.DeliveryFormat]("ordering", "ProductSpecSnapshot.DeliveryFormat"),
    FixtureType.opaque[OrderLineId]("ordering", "OrderLineId"),
    FixtureType.opaque[OrderNumber]("ordering", "OrderNumber"),
    FixtureType.opaque[OrderAccessKey]("ordering", "OrderAccessKey"),
    FixtureType.opaque[DeliveryOptionId]("ordering", "DeliveryOptionId"),
    FixtureType.cls[OrderPriority]("ordering", "OrderPriority"),
    FixtureType.cls[ComponentSnapshot]("ordering", "ComponentSnapshot"),
    FixtureType.cls[ProductSnapshot]("ordering", "ProductSnapshot"),
    FixtureType.cls[LinePriceSnapshot]("ordering", "LinePriceSnapshot"),
    FixtureType.cls[AppliedPromoSnapshot]("ordering", "AppliedPromoSnapshot"),
    FixtureType.cls[ShopPickupLocation]("ordering", "ShopPickupLocation"),
    FixtureType.cls[CourierServiceOption]("ordering", "CourierServiceOption"),
    FixtureType.cls[BankAccountConfig]("ordering", "BankAccountConfig"),
    FixtureType.cls[DeliveryOptionChoice]("ordering", "DeliveryOptionChoice"),
    FixtureType.cls[DeliveryOptionQuote]("ordering", "DeliveryOptionQuote"),
    FixtureType.cls[PaymentOption]("ordering", "PaymentOption"),
    FixtureType.cls[PaymentInstructions]("ordering", "PaymentInstructions"),
    FixtureType.cls[CartLine]("ordering", "CartLine"),
    FixtureType.cls[CartView]("ordering", "CartView"),
    FixtureType.cls[OrderCustomerSnapshot]("ordering", "OrderCustomerSnapshot"),
    FixtureType.cls[DeliverySelection]("ordering", "DeliverySelection"),
    FixtureType.cls[PaymentMethod]("ordering", "PaymentMethod"),
    FixtureType.cls[PaymentStatus]("ordering", "PaymentStatus"),
    FixtureType.cls[PaymentRecord]("ordering", "PaymentRecord"),
    FixtureType.cls[OrderStatus]("ordering", "OrderStatus"),
    FixtureType.cls[OrderStatusKind]("ordering", "OrderStatusKind"),
    FixtureType.cls[OrderActor]("ordering", "OrderActor"),
    FixtureType.cls[OrderStatusEvent]("ordering", "OrderStatusEvent"),
    FixtureType.cls[OrderInternalNote]("ordering", "OrderInternalNote"),
    FixtureType.cls[OrderFilter]("ordering", "OrderFilter"),
    FixtureType.cls[OrderLine]("ordering", "OrderLine"),
    FixtureType.cls[OrderTotals]("ordering", "OrderTotals"),
    FixtureType.cls[OrderView]("ordering", "OrderView"),
    FixtureType.cls[PlaceOrderCmd]("ordering", "PlaceOrderCmd"),
    FixtureType.cls[EditOrderLineCmd]("ordering", "EditOrderLineCmd"),
    FixtureType.cls[OrderError]("ordering", "OrderError")
  )

object ManufacturingFixtures:
  import mpbuilder.shared.*
  import mpbuilder.manufacturing.*
  import mpbuilder.json.DomainCodecs.given
  import AllSamples.given

  val all: List[FixtureType[?]] = List(
    FixtureType.cls[StationType]("manufacturing", "StationType"),
    FixtureType.cls[MachineStatus]("manufacturing", "MachineStatus"),
    FixtureType.cls[PrintStationKind]("manufacturing", "PrintStationKind"),
    FixtureType.cls[FinishingOperation]("manufacturing", "FinishingOperation"),
    FixtureType.cls[StepStatus]("manufacturing", "StepStatus"),
    FixtureType.cls[WorkflowStatus]("manufacturing", "WorkflowStatus"),
    FixtureType.cls[Priority]("manufacturing", "Priority"),
    FixtureType.cls[PackagingType]("manufacturing", "PackagingType"),
    FixtureType.opaque[WorkflowId]("manufacturing", "WorkflowId"),
    FixtureType.opaque[StepId]("manufacturing", "StepId"),
    FixtureType.cls[ManufacturingError]("manufacturing", "ManufacturingError")
  )

object DesignFixtures:
  import mpbuilder.design.*
  import mpbuilder.shared.*
  import mpbuilder.json.DomainCodecs.given
  import AllSamples.given

  val all: List[FixtureType[?]] = List(
    FixtureType.cls[IssueSeverity]("design", "IssueSeverity"),
    FixtureType.cls[IssueKind]("design", "IssueKind"),
    FixtureType.opaque[ElementId]("design", "ElementId"),
    FixtureType.opaque[PageId]("design", "PageId"),
    FixtureType.opaque[AssetId]("design", "AssetId"),
    FixtureType.opaque[DesignColor]("design", "DesignColor"),
    FixtureType.cls[ProductionFileRole]("design", "ProductionFileRole"),
    FixtureType.cls[Fill]("design", "Fill"),
    FixtureType.cls[StrokeDash]("design", "StrokeDash"),
    FixtureType.cls[Stroke]("design", "Stroke"),
    FixtureType.cls[Point]("design", "Point"),
    FixtureType.cls[PathSegment]("design", "PathSegment"),
    FixtureType.cls[VectorContour]("design", "VectorContour"),
    FixtureType.cls[VectorPath]("design", "VectorPath"),
    FixtureType.cls[CutKind]("design", "CutKind"),
    FixtureType.cls[ContourSource]("design", "ContourSource"),
    FixtureType.cls[BorderFill]("design", "BorderFill"),
    FixtureType.cls[CutShape]("design", "CutShape"),
    FixtureType.cls[CutSpec]("design", "CutSpec"),
    FixtureType.cls[Placement]("design", "Placement"),
    FixtureType.cls[TextHAlign]("design", "TextHAlign"),
    FixtureType.cls[TextVAlign]("design", "TextVAlign"),
    FixtureType.cls[TextStyle]("design", "TextStyle"),
    FixtureType.cls[ImageFit]("design", "ImageFit"),
    FixtureType.cls[ImageFilter]("design", "ImageFilter"),
    FixtureType.cls[ImageCrop]("design", "ImageCrop"),
    FixtureType.cls[ShapeKind]("design", "ShapeKind"),
    FixtureType.cls[ClipartKind]("design", "ClipartKind"),
    FixtureType.cls[WeekStart]("design", "WeekStart"),
    FixtureType.cls[HolidaySet]("design", "HolidaySet"),
    FixtureType.cls[CalendarSpec]("design", "CalendarSpec"),
    FixtureType.cls[ElementContent]("design", "ElementContent"),
    FixtureType.cls[DesignElement]("design", "DesignElement"),
    FixtureType.cls[PageRole]("design", "PageRole"),
    FixtureType.cls[DesignPage]("design", "DesignPage"),
    FixtureType.cls[BindingEdge]("design", "BindingEdge"),
    FixtureType.cls[BindingGuide]("design", "BindingGuide"),
    FixtureType.cls[DesignFormat]("design", "DesignFormat"),
    FixtureType.cls[PagePolicy]("design", "PagePolicy"),
    FixtureType.cls[DesignProductKind]("design", "DesignProductKind"),
    FixtureType.cls[ProductBinding]("design", "ProductBinding"),
    FixtureType.cls[AssetStorage]("design", "AssetStorage"),
    FixtureType.cls[ImageAsset]("design", "ImageAsset"),
    FixtureType.cls[DesignDocument]("design", "DesignDocument"),
    FixtureType.cls[DesignStatus]("design", "DesignStatus"),
    FixtureType.cls[DesignProject]("design", "DesignProject"),
    FixtureType.cls[DesignSummary]("design", "DesignSummary"),
    FixtureType.cls[DesignAssetRecord]("design", "DesignAssetRecord"),
    FixtureType.cls[DesignSnapshot]("design", "DesignSnapshot"),
    FixtureType.opaque[ProductionProfileId]("design", "ProductionProfileId"),
    FixtureType.opaque[ProductionOutputId]("design", "ProductionOutputId"),
    FixtureType.cls[RipProvider]("design", "RipProvider"),
    FixtureType.cls[PdfStandard]("design", "PdfStandard"),
    FixtureType.cls[ColorProfile]("design", "ColorProfile"),
    FixtureType.cls[OutputPackaging]("design", "OutputPackaging"),
    FixtureType.cls[CutRole]("design", "CutRole"),
    FixtureType.cls[SpecialInkRole]("design", "SpecialInkRole"),
    FixtureType.cls[CmykPreview]("design", "CmykPreview"),
    FixtureType.cls[SpotLayerSpec]("design", "SpotLayerSpec"),
    FixtureType.cls[ProductionMarks]("design", "ProductionMarks"),
    FixtureType.cls[ProductionProfile]("design", "ProductionProfile"),
    FixtureType.cls[ProductionFile]("design", "ProductionFile"),
    FixtureType.cls[ProductionOutputStatus]("design", "ProductionOutputStatus"),
    FixtureType.cls[ProductionOutput]("design", "ProductionOutput"),
    FixtureType.cls[DesignError]("design", "DesignError")
  )

object NotificationsFixtures:
  import mpbuilder.notifications.*
  import mpbuilder.json.DomainCodecs.given
  import AllSamples.given

  val all: List[FixtureType[?]] = List(
    FixtureType.cls[OrderPage]("notifications", "OrderPage"),
    FixtureType.cls[DeliveryInfo]("notifications", "DeliveryInfo"),
    FixtureType.cls[PaymentInfo]("notifications", "PaymentInfo"),
    FixtureType.cls[NotificationContent]("notifications", "NotificationContent"),
    FixtureType.cls[NotificationError]("notifications", "NotificationError"),
    FixtureType.opaque[NotificationId]("notifications", "NotificationId"),
    FixtureType.cls[NotificationChannel]("notifications", "NotificationChannel"),
    FixtureType.cls[NotificationKind]("notifications", "NotificationKind"),
    FixtureType.cls[DeliveryStatus]("notifications", "DeliveryStatus"),
    FixtureType.cls[RecipientAddress]("notifications", "RecipientAddress"),
    FixtureType.cls[Recipient]("notifications", "Recipient"),
    FixtureType.cls[RenderedMessage]("notifications", "RenderedMessage")
  )

object ApiKernelFixtures:
  import mpbuilder.api.*
  import mpbuilder.artwork.*
  import mpbuilder.shared.*
  import mpbuilder.api.ApiKernelCodecs.given
  import AllSamples.given

  val all: List[FixtureType[?]] = List(
    FixtureType.cls[HealthStatus]("api-kernel", "HealthStatus"),
    FixtureType.cls[BeginUploadRequest]("api-kernel", "BeginUploadRequest"),
    FixtureType.cls[UploadInstruction]("api-kernel", "UploadInstruction"),
    FixtureType.cls[UploadReceipt]("api-kernel", "UploadReceipt")
  )

object StorefrontFixtures:
  import mpbuilder.storefront.*
  import mpbuilder.storefront.http.api.*
  import mpbuilder.artwork.*
  import mpbuilder.catalog.*
  import mpbuilder.customers.*
  import mpbuilder.design.*
  import mpbuilder.identity.*
  import mpbuilder.ordering.*
  import mpbuilder.pricing.*
  import mpbuilder.shared.*
  import mpbuilder.storefront.http.api.StorefrontApiCodecs.given
  import AllSamples.given

  val all: List[FixtureType[?]] = List(
    FixtureType.cls[StorefrontError]("storefront", "StorefrontError"),
    FixtureType.cls[ExchangeRateQuote]("storefront", "ExchangeRateQuote"),
    FixtureType.cls[ArtworkUploadPayload]("storefront", "ArtworkUploadPayload"),
    FixtureType.cls[ProductBuilderQuoteResult]("storefront", "ProductBuilderQuoteResult"),
    FixtureType.cls[PriceMatrix]("storefront", "PriceMatrix"),
    FixtureType.cls[PriceMatrixRequest]("storefront", "PriceMatrixRequest"),
    FixtureType.cls[ShopperSession]("storefront", "ShopperSession"),
    FixtureType.cls[SignedIn]("storefront", "SignedIn"),
    FixtureType.cls[CheckoutSource]("storefront", "CheckoutSource"),
    FixtureType.cls[CheckoutOptionsView]("storefront", "CheckoutOptionsView"),
    FixtureType.cls[CheckoutPreview]("storefront", "CheckoutPreview"),
    FixtureType.cls[SubmitCheckoutCmd]("storefront", "SubmitCheckoutCmd"),
    FixtureType.cls[CheckoutConfirmation]("storefront", "CheckoutConfirmation"),
    FixtureType.cls[CompatibleFinishesRequest]("storefront", "CompatibleFinishesRequest"),
    FixtureType.cls[FinishLimitsRequest]("storefront", "FinishLimitsRequest"),
    FixtureType.cls[ConfigureAndQuoteRequest]("storefront", "ConfigureAndQuoteRequest"),
    FixtureType.cls[PricePresetRequest]("storefront", "PricePresetRequest"),
    FixtureType.cls[PasswordLoginRequest]("storefront", "PasswordLoginRequest"),
    FixtureType.cls[OtpRequest]("storefront", "OtpRequest"),
    FixtureType.cls[OtpVerifyRequest]("storefront", "OtpVerifyRequest"),
    FixtureType.cls[AddToCartRequest]("storefront", "AddToCartRequest"),
    FixtureType.cls[UpdateCartLineRequest]("storefront", "UpdateCartLineRequest"),
    FixtureType.cls[CartLineConfiguration]("storefront", "CartLineConfiguration"),
    FixtureType.cls[UpdateCopiesRequest]("storefront", "UpdateCopiesRequest"),
    FixtureType.cls[ProductionNoteRequest]("storefront", "ProductionNoteRequest"),
    FixtureType.cls[ApplyPromoRequest]("storefront", "ApplyPromoRequest"),
    FixtureType.cls[CartResponse]("storefront", "CartResponse"),
    FixtureType.cls[CheckoutOptionsRequest]("storefront", "CheckoutOptionsRequest"),
    FixtureType.cls[CheckoutPreviewRequest]("storefront", "CheckoutPreviewRequest"),
    FixtureType.cls[UpdateAddressesRequest]("storefront", "UpdateAddressesRequest"),
    FixtureType.cls[DraftArtworkRequest]("storefront", "DraftArtworkRequest"),
    FixtureType.cls[OrderLineArtworkRequest]("storefront", "OrderLineArtworkRequest"),
    FixtureType.cls[CreateDesignRequest]("storefront", "CreateDesignRequest"),
    FixtureType.cls[SaveDesignRequest]("storefront", "SaveDesignRequest"),
    FixtureType.cls[RenameDesignRequest]("storefront", "RenameDesignRequest"),
    FixtureType.cls[DuplicateDesignRequest]("storefront", "DuplicateDesignRequest"),
    FixtureType.cls[CheckDesignAssetsRequest]("storefront", "CheckDesignAssetsRequest"),
    FixtureType.cls[CheckDesignAssetsResponse]("storefront", "CheckDesignAssetsResponse"),
    FixtureType.cls[RegisterDesignAssetRequest]("storefront", "RegisterDesignAssetRequest"),
    FixtureType.collection[List[ArtworkSubmissionView]]("storefront", "List-ArtworkSubmissionView"),
    FixtureType.collection[List[DesignSummary]]("storefront", "List-DesignSummary"),
    FixtureType.collection[List[Finish]]("storefront", "List-Finish"),
    FixtureType.collection[List[OrderView]]("storefront", "List-OrderView"),
    FixtureType.collection[List[ShowcaseListing]]("storefront", "List-ShowcaseListing"),
    FixtureType.collection[Map[FinishType, BigDecimal]]("storefront", "Map-FinishType-BigDecimal")
  )

object BackofficeFixtures:
  import mpbuilder.backoffice.*
  import mpbuilder.backoffice.http.api.*
  import mpbuilder.artwork.*
  import mpbuilder.catalog.*
  import mpbuilder.customers.*
  import mpbuilder.design.*
  import mpbuilder.identity.*
  import mpbuilder.ordering.*
  import mpbuilder.pricing.*
  import mpbuilder.shared.*
  import mpbuilder.backoffice.http.api.BackofficeApiCodecs.given
  import AllSamples.given

  val all: List[FixtureType[?]] = List(
    FixtureType.cls[BackofficeError]("backoffice", "BackofficeError"),
    FixtureType.cls[StaffArtworkUploadPayload]("backoffice", "StaffArtworkUploadPayload"),
    FixtureType.cls[StaffAuthResult]("backoffice", "StaffAuthResult"),
    FixtureType.cls[BackofficeDashboardSummary]("backoffice", "BackofficeDashboardSummary"),
    FixtureType.cls[CustomerDetailView]("backoffice", "CustomerDetailView"),
    FixtureType.cls[MarginSimulationCmd]("backoffice", "MarginSimulationCmd"),
    FixtureType.cls[MarginSimulationResult]("backoffice", "MarginSimulationResult"),
    FixtureType.cls[StoreDeliverySettingsView]("backoffice", "StoreDeliverySettingsView"),
    FixtureType.cls[StaffLoginRequest]("backoffice", "StaffLoginRequest"),
    FixtureType.cls[NoteRequest]("backoffice", "NoteRequest"),
    FixtureType.cls[ReasonRequest]("backoffice", "ReasonRequest"),
    FixtureType.cls[TextRequest]("backoffice", "TextRequest"),
    FixtureType.cls[AdvanceStageRequest]("backoffice", "AdvanceStageRequest"),
    FixtureType.cls[PaymentStatusRequest]("backoffice", "PaymentStatusRequest"),
    FixtureType.cls[ApproveArtworkRequest]("backoffice", "ApproveArtworkRequest"),
    FixtureType.cls[StaffOrderLineArtworkRequest]("backoffice", "StaffOrderLineArtworkRequest"),
    FixtureType.cls[DeleteAgreementRequest]("backoffice", "DeleteAgreementRequest"),
    FixtureType.cls[ActiveRequest]("backoffice", "ActiveRequest"),
    FixtureType.cls[TierRequest]("backoffice", "TierRequest"),
    FixtureType.cls[RolesRequest]("backoffice", "RolesRequest"),
    FixtureType.cls[PasswordResetRequest]("backoffice", "PasswordResetRequest"),
    FixtureType.cls[GenerateProductionPdfRequest]("backoffice", "GenerateProductionPdfRequest"),
    FixtureType.collection[List[ArtworkSubmissionView]]("backoffice", "List-ArtworkSubmissionView"),
    FixtureType.collection[List[CourierServiceOption]]("backoffice", "List-CourierServiceOption"),
    FixtureType.collection[List[CustomerPriceAgreement]]("backoffice", "List-CustomerPriceAgreement"),
    FixtureType.collection[List[CustomerView]]("backoffice", "List-CustomerView"),
    FixtureType.collection[List[DesignSnapshot]]("backoffice", "List-DesignSnapshot"),
    FixtureType.collection[List[OrderView]]("backoffice", "List-OrderView"),
    FixtureType.collection[List[Pricelist]]("backoffice", "List-Pricelist"),
    FixtureType.collection[List[ProductionCostSheet]]("backoffice", "List-ProductionCostSheet"),
    FixtureType.collection[List[ProductionOutput]]("backoffice", "List-ProductionOutput"),
    FixtureType.collection[List[ProductionProfile]]("backoffice", "List-ProductionProfile"),
    FixtureType.collection[List[PromoCode]]("backoffice", "List-PromoCode"),
    FixtureType.collection[List[ShopPickupLocation]]("backoffice", "List-ShopPickupLocation"),
    FixtureType.collection[List[StaffMemberView]]("backoffice", "List-StaffMemberView"),
    FixtureType.collection[Map[Currency, BankAccountConfig]]("backoffice", "Map-Currency-BankAccountConfig")
  )

object AllFixtures:
  val all: List[FixtureType[?]] =
    SharedFixtures.all ++
      CatalogFixtures.all ++
      PricingFixtures.all ++
      CustomersFixtures.all ++
      IdentityFixtures.all ++
      ArtworkFixtures.all ++
      OrderingFixtures.all ++
      ManufacturingFixtures.all ++
      DesignFixtures.all ++
      NotificationsFixtures.all ++
      ApiKernelFixtures.all ++
      StorefrontFixtures.all ++
      BackofficeFixtures.all
