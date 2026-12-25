package mpbuilder.rustfixtures

object SharedSamples:
  import mpbuilder.shared.*
  import Sample.{*, given}

  given leaf_CategoryId: Sample[CategoryId] =
    of(CategoryId.unsafe("cat-business-cards"), CategoryId.unsafe("cat-flyers"))
  given leaf_MaterialId: Sample[MaterialId] = of(MaterialId.unsafe("mat-coated-300gsm"), MaterialId.unsafe("mat-kraft"))
  given leaf_FinishId: Sample[FinishId] = of(FinishId.unsafe("fin-matte-lamination"), FinishId.unsafe("fin-scoring"))
  given leaf_PrintingMethodId: Sample[PrintingMethodId] =
    of(PrintingMethodId.unsafe("pm-digital"), PrintingMethodId.unsafe("pm-offset"))
  given leaf_StockFormatId: Sample[StockFormatId] = of(StockFormatId.unsafe("fmt-sra3"))
  given leaf_PricelistId: Sample[PricelistId]     = of(PricelistId.unsafe("pl-czk-sheet"))
  given leaf_QuoteId: Sample[QuoteId]             = of(QuoteId.unsafe("quote-42"))
  given leaf_CustomerId: Sample[CustomerId]       =
    of(CustomerId.unsafe("cust-print-shop-pro"), CustomerId.unsafe("cust-mega-corp"))
  given leaf_GuestId: Sample[GuestId]     = of(GuestId.unsafe("guest-7"))
  given leaf_OrderId: Sample[OrderId]     = of(OrderId.unsafe("ord-seed-0901"), OrderId.unsafe("ord-17"))
  given leaf_ArtworkId: Sample[ArtworkId] = of(ArtworkId.unsafe("art-1"), ArtworkId.unsafe("art-seed-0902-main"))
  given leaf_DesignId: Sample[DesignId]   = of(DesignId.unsafe("design-e2e-sticker"))
  given leaf_DesignSnapshotId: Sample[DesignSnapshotId] = of(DesignSnapshotId.unsafe("dsnap-1"))
  given leaf_DiscountCodeId: Sample[DiscountCodeId]     = of(DiscountCodeId.unsafe("dc-save10"))
  given leaf_JobId: Sample[JobId]                       = of(JobId.unsafe("job-1"))
  given leaf_EmployeeId: Sample[EmployeeId]             = of(EmployeeId.unsafe("emp-1"), EmployeeId.unsafe("emp-3"))
  given leaf_MachineId: Sample[MachineId]               = of(MachineId.unsafe("mach-polar-78"))
  given leaf_ComponentKey: Sample[ComponentKey]         = of(ComponentKey.Main, ComponentKey.Cover)
  given leaf_NonEmptyString: Sample[NonEmptyString]     =
    of(NonEmptyString.unsafe("Příliš žluťoučký kůň"), NonEmptyString.unsafe("Line 1\nLine \"2\""))
  given leaf_EmailAddress: Sample[EmailAddress] =
    of(EmailAddress.unsafe("jan@printshoppro.cz"), EmailAddress.unsafe("anna.nova@example.com"))
  given leaf_Version: Sample[Version]                 = of(Version.unsafe("1"), Version.unsafe("2025.06-r3"))
  given shared_Language: Sample[Language]             = derived
  given leaf_LocalizedString: Sample[LocalizedString] =
    of(LocalizedString("Business cards", "Vizitky"), LocalizedString("English only"))
  given leaf_Money: Sample[Money]           = of(Money("1234.50"), Money("0"), Money("0.10"))
  given leaf_Percentage: Sample[Percentage] =
    of(Percentage.unsafe(BigDecimal("15")), Percentage.unsafe(BigDecimal("12.5")))
  given leaf_TaxRate: Sample[TaxRate]       = of(TaxRate.czStandard, TaxRate.unsafe(BigDecimal("12.00")))
  given shared_Currency: Sample[Currency]   = derived
  given leaf_PositiveMm: Sample[PositiveMm] =
    of(PositiveMm.unsafe(BigDecimal("90")), PositiveMm.unsafe(BigDecimal("210.5")))
  given leaf_NonNegativeMm: Sample[NonNegativeMm] =
    of(NonNegativeMm.unsafe(BigDecimal("3")), NonNegativeMm.unsafe(BigDecimal("0")))
  given leaf_SquareMeters: Sample[SquareMeters]               = of(SquareMeters.unsafe(BigDecimal("0.0045")))
  given leaf_Grams: Sample[Grams]                             = of(Grams.unsafe(BigDecimal("12.75")))
  given leaf_PaperWeight: Sample[PaperWeight]                 = of(PaperWeight.unsafe(300), PaperWeight.unsafe(80))
  given leaf_Quantity: Sample[Quantity]                       = of(Quantity.unsafe(500), Quantity.unsafe(1))
  given leaf_VersionCount: Sample[VersionCount]               = of(VersionCount.unsafe(1), VersionCount.unsafe(3))
  given shared_ManufacturingSpeed: Sample[ManufacturingSpeed] = derived
  given shared_CustomerTier: Sample[CustomerTier]             = derived
  given shared_CustomerSegment: Sample[CustomerSegment]       = derived
  given shared_Shopper: Sample[Shopper]                       = derived
  given shared_Address: Sample[Address]                       = derived
  given shared_Dimension2D: Sample[Dimension2D]               = derived
  given leaf_BlobKey: Sample[BlobKey]                         = of(
    BlobKey.unsafe("artwork/art-1/r1-flyer.pdf"),
    BlobKey.unsafe("designs/assets/0f343b0931126a20f133d67c2b018a3b5c9e3e0e5f0e1f7e7a0b0b8c3e0a6c41")
  )
  given leaf_MediaType: Sample[MediaType]                 = of(MediaType.Pdf, MediaType.Svg)
  given leaf_Sha256Digest: Sample[Sha256Digest]           = of(Sha256.digest("hello".getBytes("UTF-8")))
  given leaf_ByteSize: Sample[ByteSize]                   = of(ByteSize.fromBytes(2048L), ByteSize.fromBytes(8388608L))
  given leaf_FileFormat: Sample[FileFormat]               = derived
  given leaf_TransferMethod: Sample[TransferMethod]       = derived
  given shared_PresignedRequest: Sample[PresignedRequest] = derived
  given shared_ContentRejection: Sample[ContentRejection] = derived
  given shared_VerifiedContent: Sample[VerifiedContent]   = derived

object CatalogSamples:
  import mpbuilder.catalog.*
  import mpbuilder.shared.*
  import Sample.{*, given}
  import SharedSamples.given

  given catalog_MaterialFamily: Sample[MaterialFamily]             = derived
  given catalog_SurfaceCoating: Sample[SurfaceCoating]             = derived
  given catalog_MaterialProperty: Sample[MaterialProperty]         = derived
  given catalog_MaterialWeight: Sample[MaterialWeight]             = derived
  given catalog_PrintingProcessType: Sample[PrintingProcessType]   = derived
  given catalog_ProcessInk: Sample[ProcessInk]                     = derived
  given catalog_SpecialInk: Sample[SpecialInk]                     = derived
  given catalog_FinishCategory: Sample[FinishCategory]             = derived
  given catalog_FinishSide: Sample[FinishSide]                     = derived
  given catalog_FinishSidePolicy: Sample[FinishSidePolicy]         = derived
  given catalog_FoilColor: Sample[FoilColor]                       = derived
  given catalog_FinishParamSchema: Sample[FinishParamSchema]       = derived
  given catalog_FinishParams: Sample[FinishParams]                 = derived
  given catalog_Orientation: Sample[Orientation]                   = derived
  given catalog_FoldType: Sample[FoldType]                         = derived
  given catalog_BindingMethod: Sample[BindingMethod]               = derived
  given catalog_ProductDimensions: Sample[ProductDimensions]       = derived
  given catalog_DeliveryFormat: Sample[DeliveryFormat]             = derived
  given catalog_CatalogGroup: Sample[CatalogGroup]                 = derived
  given catalog_RuleSeverity: Sample[RuleSeverity]                 = derived
  given catalog_RuleScope: Sample[RuleScope]                       = derived
  given catalog_ImpositionResult: Sample[ImpositionResult]         = derived
  given leaf_RuleId: Sample[RuleId]                                = of(RuleId.unsafe("rule-bc-min-weight"))
  given leaf_PresetId: Sample[PresetId]                            = of(PresetId.unsafe("preset-bc-basic"))
  given leaf_ConfigurationId: Sample[ConfigurationId]              = of(ConfigurationId.unsafe("cfg-flyers-500"))
  given catalog_FinishType: Sample[FinishType]                     = derived
  given catalog_MediaFormat: Sample[MediaFormat]                   = derived
  given catalog_ComponentPreset: Sample[ComponentPreset]           = derived
  given catalog_ComponentWeight: Sample[ComponentWeight]           = derived
  given catalog_ComponentTemplate: Sample[ComponentTemplate]       = derived
  given catalog_ComponentSelection: Sample[ComponentSelection]     = derived
  given catalog_ConfiguredComponent: Sample[ConfiguredComponent]   = derived
  given catalog_Material: Sample[Material]                         = derived
  given catalog_Finish: Sample[Finish]                             = derived
  given catalog_PrintingMethod: Sample[PrintingMethod]             = derived
  given catalog_ProductSpecs: Sample[ProductSpecs]                 = derived
  given catalog_ProductCategory: Sample[ProductCategory]           = derived
  given catalog_ShowcaseListing: Sample[ShowcaseListing]           = derived
  given catalog_ProductCatalog: Sample[ProductCatalog]             = derived
  given catalog_ComponentPredicate: Sample[ComponentPredicate]     = derived
  given catalog_DimensionPredicate: Sample[DimensionPredicate]     = derived
  given catalog_QuantityPredicate: Sample[QuantityPredicate]       = derived
  given catalog_BindingPredicate: Sample[BindingPredicate]         = derived
  given catalog_FoldPredicate: Sample[FoldPredicate]               = derived
  given catalog_ConfigPredicate: Sample[ConfigPredicate]           = derived
  given catalog_CompatibilityRule: Sample[CompatibilityRule]       = derived
  given catalog_CompatibilityRuleset: Sample[CompatibilityRuleset] = derived
  given catalog_ConfigureProductCmd: Sample[ConfigureProductCmd]   = derived
  given catalog_ConfiguredProduct: Sample[ConfiguredProduct]       = derived
  given catalog_ConfigurationResult: Sample[ConfigurationResult]   = derived
  given catalog_CatalogError: Sample[CatalogError]                 = derived

object PricingSamples:
  import mpbuilder.shared.*
  import mpbuilder.pricing.*
  import Sample.{*, given}
  import SharedSamples.given
  import CatalogSamples.given

  given pricing_AreaTierBasis: Sample[AreaTierBasis]                   = derived
  given pricing_RateModel: Sample[RateModel]                           = derived
  given pricing_ChargePhase: Sample[ChargePhase]                       = derived
  given pricing_PricingTarget: Sample[PricingTarget]                   = derived
  given pricing_VolumeBasis: Sample[VolumeBasis]                       = derived
  given pricing_PromoBenefit: Sample[PromoBenefit]                     = derived
  given pricing_PromoLifecycleStatus: Sample[PromoLifecycleStatus]     = derived
  given pricing_ChargeKind: Sample[ChargeKind]                         = derived
  given pricing_MarginWarning: Sample[MarginWarning]                   = derived
  given leaf_PriceEntryId: Sample[PriceEntryId]                        = of(PriceEntryId.unsafe("pe-1"))
  given pricing_AreaTier: Sample[AreaTier]                             = derived
  given pricing_VolumeTier: Sample[VolumeTier]                         = derived
  given pricing_ComponentQuote: Sample[ComponentQuote]                 = derived
  given pricing_PricingComponent: Sample[PricingComponent]             = derived
  given pricing_Pricelist: Sample[Pricelist]                           = derived
  given pricing_AgreementTarget: Sample[AgreementTarget]               = derived
  given pricing_CustomerPriceAgreement: Sample[CustomerPriceAgreement] = derived
  given pricing_PromoCode: Sample[PromoCode]                           = derived
  given pricing_ProductionCostSheet: Sample[ProductionCostSheet]       = derived
  given pricing_DynamicPricingContext: Sample[DynamicPricingContext]   = derived
  given pricing_PricingSubject: Sample[PricingSubject]                 = derived
  given pricing_PriceQuote: Sample[PriceQuote]                         = derived
  given pricing_MarginAnalysis: Sample[MarginAnalysis]                 = derived
  given pricing_PricingError: Sample[PricingError]                     = derived

object CustomersSamples:
  import mpbuilder.customers.*
  import mpbuilder.shared.*
  import Sample.{*, given}
  import SharedSamples.given
  import CatalogSamples.given
  import PricingSamples.given

  given customers_CustomerActor: Sample[CustomerActor]                           = derived
  given customers_CustomerStatus: Sample[CustomerStatus]                         = derived
  given customers_CompanyProfile: Sample[CompanyProfile]                         = derived
  given customers_ContactPerson: Sample[ContactPerson]                           = derived
  given customers_PaymentTerms: Sample[PaymentTerms]                             = derived
  given customers_CustomerAuditEntry: Sample[CustomerAuditEntry]                 = derived
  given customers_AccountNote: Sample[AccountNote]                               = derived
  given customers_CustomerView: Sample[CustomerView]                             = derived
  given customers_CustomerFilter: Sample[CustomerFilter]                         = derived
  given customers_RegisterCustomerCmd: Sample[RegisterCustomerCmd]               = derived
  given customers_UpdateCustomerProfileCmd: Sample[UpdateCustomerProfileCmd]     = derived
  given customers_UpdateCustomerAddressesCmd: Sample[UpdateCustomerAddressesCmd] = derived
  given customers_CustomerIdentifier: Sample[CustomerIdentifier]                 = derived
  given customers_CustomerError: Sample[CustomerError]                           = derived
  given customers_RegisteredCompany: Sample[RegisteredCompany]                   = derived
  given customers_CompanyLookupError: Sample[CompanyLookupError]                 = derived

object IdentitySamples:
  import mpbuilder.identity.*
  import mpbuilder.shared.*
  import Sample.{*, given}
  import SharedSamples.given
  import CatalogSamples.given
  import PricingSamples.given
  import CustomersSamples.given

  given identity_SessionSubject: Sample[SessionSubject]   = derived
  given leaf_SessionToken: Sample[SessionToken]           = of(SessionToken.unsafe("3f1c0a9e5b7d4e2f8a6c1b0d9e8f7a6b"))
  given leaf_OtpChallengeId: Sample[OtpChallengeId]       = of(OtpChallengeId.unsafe("otp-1"))
  given leaf_OtpCode: Sample[OtpCode]                     = of(OtpCode.unsafe("123456"))
  given identity_EmployeeRole: Sample[EmployeeRole]       = derived
  given identity_Principal: Sample[Principal]             = derived
  given identity_LoginIdentifier: Sample[LoginIdentifier] = derived
  given identity_AuthMethod: Sample[AuthMethod]           = derived
  given identity_AuthSession: Sample[AuthSession]         = derived
  given identity_OtpChallengeView: Sample[OtpChallengeView] = derived
  given identity_StaffMemberView: Sample[StaffMemberView]   = derived
  given identity_CreateStaffCmd: Sample[CreateStaffCmd]     = derived
  given identity_IdentityError: Sample[IdentityError]       = derived

object ArtworkSamples:
  import mpbuilder.artwork.*
  import mpbuilder.shared.*
  import Sample.{*, given}
  import SharedSamples.given
  import CatalogSamples.given
  import PricingSamples.given
  import CustomersSamples.given
  import IdentitySamples.given

  given artwork_PreflightCheckKind: Sample[PreflightCheckKind] = derived
  given artwork_CheckOutcome: Sample[CheckOutcome]             = derived
  given artwork_ArtworkOwner: Sample[ArtworkOwner]             = derived
  given artwork_ColorSpace: Sample[ColorSpace]                 = derived
  given leaf_UploadId: Sample[UploadId]                = of(UploadId.unsafe("upl_0123456789abcdef0123456789abcdef"))
  given artwork_UploadOwner: Sample[UploadOwner]       = derived
  given artwork_UploadPurpose: Sample[UploadPurpose]   = derived
  given leaf_PartNumber: Sample[PartNumber]            = of(PartNumber.First, PartNumber(2).toOption.get)
  given artwork_UploadTarget: Sample[UploadTarget]     = derived
  given artwork_UploadTicket: Sample[UploadTicket]     = derived
  given artwork_ReceivedUpload: Sample[ReceivedUpload] = derived
  given artwork_FileUpload: Sample[FileUpload]         = derived
  given artwork_StoredFile: Sample[StoredFile]         = derived
  given artwork_AssetFileMetadata: Sample[AssetFileMetadata]         = derived
  given artwork_ExtractedFileSpecs: Sample[ExtractedFileSpecs]       = derived
  given artwork_PreflightRequirement: Sample[PreflightRequirement]   = derived
  given artwork_PreflightReport: Sample[PreflightReport]             = derived
  given artwork_ArtworkStatus: Sample[ArtworkStatus]                 = derived
  given artwork_ArtworkSource: Sample[ArtworkSource]                 = derived
  given artwork_ArtworkRevision: Sample[ArtworkRevision]             = derived
  given artwork_ArtworkSubmissionView: Sample[ArtworkSubmissionView] = derived
  given artwork_ArtworkError: Sample[ArtworkError]                   = derived

object OrderingSamples:
  import mpbuilder.shared.*
  import mpbuilder.ordering.*
  import Sample.{*, given}
  import SharedSamples.given
  import CatalogSamples.given
  import PricingSamples.given
  import CustomersSamples.given
  import IdentitySamples.given
  import ArtworkSamples.given

  given ordering_FinishSnapshot_Side: Sample[FinishSnapshot.Side]                               = derived
  given ordering_FinishSnapshot_FoilColor: Sample[FinishSnapshot.FoilColor]                     = derived
  given ordering_FinishSnapshot_Params: Sample[FinishSnapshot.Params]                           = derived
  given ordering_SideInkSnapshot_Process: Sample[SideInkSnapshot.Process]                       = derived
  given ordering_SideInkSnapshot_SpecialInk: Sample[SideInkSnapshot.SpecialInk]                 = derived
  given ordering_ProductSpecSnapshot_Orientation: Sample[ProductSpecSnapshot.Orientation]       = derived
  given ordering_ProductSpecSnapshot_FoldType: Sample[ProductSpecSnapshot.FoldType]             = derived
  given ordering_ProductSpecSnapshot_Dimensions: Sample[ProductSpecSnapshot.Dimensions]         = derived
  given ordering_ProductSpecSnapshot_BindingMethod: Sample[ProductSpecSnapshot.BindingMethod]   = derived
  given ordering_ProductSpecSnapshot_DeliveryFormat: Sample[ProductSpecSnapshot.DeliveryFormat] = derived
  given leaf_OrderLineId: Sample[OrderLineId]           = of(OrderLineId.unsafe("line-1"))
  given leaf_OrderNumber: Sample[OrderNumber]           = of(OrderNumber.unsafe("ORD-2025-0001"))
  given leaf_OrderAccessKey: Sample[OrderAccessKey]     = of(OrderAccessKey.unsafe("demo-guest-order-0901"))
  given leaf_DeliveryOptionId: Sample[DeliveryOptionId] =
    of(DeliveryOptionId.unsafe("shop-prague"), DeliveryOptionId.unsafe("courier-standard"))
  given ordering_OrderPriority: Sample[OrderPriority]                 = derived
  given ordering_ComponentSnapshot: Sample[ComponentSnapshot]         = derived
  given ordering_ProductSnapshot: Sample[ProductSnapshot]             = derived
  given ordering_LinePriceSnapshot: Sample[LinePriceSnapshot]         = derived
  given ordering_AppliedPromoSnapshot: Sample[AppliedPromoSnapshot]   = derived
  given ordering_ShopPickupLocation: Sample[ShopPickupLocation]       = derived
  given ordering_CourierServiceOption: Sample[CourierServiceOption]   = derived
  given ordering_BankAccountConfig: Sample[BankAccountConfig]         = derived
  given ordering_DeliveryOptionChoice: Sample[DeliveryOptionChoice]   = derived
  given ordering_DeliveryOptionQuote: Sample[DeliveryOptionQuote]     = derived
  given ordering_PaymentOption: Sample[PaymentOption]                 = derived
  given ordering_PaymentInstructions: Sample[PaymentInstructions]     = derived
  given ordering_CartLine: Sample[CartLine]                           = derived
  given ordering_CartView: Sample[CartView]                           = derived
  given ordering_OrderCustomerSnapshot: Sample[OrderCustomerSnapshot] = derived
  given ordering_DeliverySelection: Sample[DeliverySelection]         = derived
  given ordering_PaymentMethod: Sample[PaymentMethod]                 = derived
  given ordering_PaymentStatus: Sample[PaymentStatus]                 = derived
  given ordering_PaymentRecord: Sample[PaymentRecord]                 = derived
  given ordering_OrderStatus: Sample[OrderStatus]                     = derived
  given ordering_OrderStatusKind: Sample[OrderStatusKind]             = derived
  given ordering_OrderActor: Sample[OrderActor]                       = derived
  given ordering_OrderStatusEvent: Sample[OrderStatusEvent]           = derived
  given ordering_OrderInternalNote: Sample[OrderInternalNote]         = derived
  given ordering_OrderFilter: Sample[OrderFilter]                     = derived
  given ordering_OrderLine: Sample[OrderLine]                         = derived
  given ordering_OrderTotals: Sample[OrderTotals]                     = derived
  given ordering_OrderView: Sample[OrderView]                         = derived
  given ordering_PlaceOrderCmd: Sample[PlaceOrderCmd]                 = derived
  given ordering_EditOrderLineCmd: Sample[EditOrderLineCmd]           = derived
  given ordering_OrderError: Sample[OrderError]                       = derived

object ManufacturingSamples:
  import mpbuilder.shared.*
  import mpbuilder.manufacturing.*
  import Sample.{*, given}
  import SharedSamples.given
  import CatalogSamples.given
  import PricingSamples.given
  import CustomersSamples.given
  import IdentitySamples.given
  import ArtworkSamples.given
  import OrderingSamples.given

  given manufacturing_StationType: Sample[StationType]               = derived
  given manufacturing_MachineStatus: Sample[MachineStatus]           = derived
  given manufacturing_PrintStationKind: Sample[PrintStationKind]     = derived
  given manufacturing_FinishingOperation: Sample[FinishingOperation] = derived
  given manufacturing_StepStatus: Sample[StepStatus]                 = derived
  given manufacturing_WorkflowStatus: Sample[WorkflowStatus]         = derived
  given manufacturing_Priority: Sample[Priority]                     = derived
  given manufacturing_PackagingType: Sample[PackagingType]           = derived
  given leaf_WorkflowId: Sample[WorkflowId]                          = of(WorkflowId.unsafe("wf-1"))
  given leaf_StepId: Sample[StepId]                                  = of(StepId.unsafe("step-1"))
  given manufacturing_ManufacturingError: Sample[ManufacturingError] = derived

object DesignSamples:
  import mpbuilder.design.*
  import mpbuilder.shared.*
  import Sample.{*, given}
  import SharedSamples.given
  import CatalogSamples.given
  import PricingSamples.given
  import CustomersSamples.given
  import IdentitySamples.given
  import ArtworkSamples.given
  import OrderingSamples.given
  import ManufacturingSamples.given

  given design_IssueSeverity: Sample[IssueSeverity] = derived
  given design_IssueKind: Sample[IssueKind]         = derived
  given leaf_ElementId: Sample[ElementId]           = of(ElementId.unsafe("el-1"))
  given leaf_PageId: Sample[PageId]                 = of(PageId.unsafe("page-1"))
  given leaf_AssetId: Sample[AssetId]               = of(AssetId.unsafe("asset-1"))
  given leaf_DesignColor: Sample[DesignColor]       = of(DesignColor.unsafe("#1a2b3c"), DesignColor.unsafe("#ffffff"))
  given design_ProductionFileRole: Sample[ProductionFileRole]         = derived
  given design_Fill: Sample[Fill]                                     = derived
  given design_StrokeDash: Sample[StrokeDash]                         = derived
  given design_Stroke: Sample[Stroke]                                 = derived
  given design_Point: Sample[Point]                                   = derived
  given design_PathSegment: Sample[PathSegment]                       = derived
  given design_VectorContour: Sample[VectorContour]                   = derived
  given design_VectorPath: Sample[VectorPath]                         = derived
  given design_CutKind: Sample[CutKind]                               = derived
  given design_ContourSource: Sample[ContourSource]                   = derived
  given design_BorderFill: Sample[BorderFill]                         = derived
  given design_CutShape: Sample[CutShape]                             = derived
  given design_CutSpec: Sample[CutSpec]                               = derived
  given design_Placement: Sample[Placement]                           = derived
  given design_TextHAlign: Sample[TextHAlign]                         = derived
  given design_TextVAlign: Sample[TextVAlign]                         = derived
  given design_TextStyle: Sample[TextStyle]                           = derived
  given design_ImageFit: Sample[ImageFit]                             = derived
  given design_ImageFilter: Sample[ImageFilter]                       = derived
  given design_ImageCrop: Sample[ImageCrop]                           = derived
  given design_ShapeKind: Sample[ShapeKind]                           = derived
  given design_ClipartKind: Sample[ClipartKind]                       = derived
  given design_WeekStart: Sample[WeekStart]                           = derived
  given design_HolidaySet: Sample[HolidaySet]                         = derived
  given design_CalendarSpec: Sample[CalendarSpec]                     = derived
  given design_ElementContent: Sample[ElementContent]                 = derived
  given design_DesignElement: Sample[DesignElement]                   = derived
  given design_PageRole: Sample[PageRole]                             = derived
  given design_DesignPage: Sample[DesignPage]                         = derived
  given design_BindingEdge: Sample[BindingEdge]                       = derived
  given design_BindingGuide: Sample[BindingGuide]                     = derived
  given design_DesignFormat: Sample[DesignFormat]                     = derived
  given design_PagePolicy: Sample[PagePolicy]                         = derived
  given design_DesignProductKind: Sample[DesignProductKind]           = derived
  given design_ProductBinding: Sample[ProductBinding]                 = derived
  given design_AssetStorage: Sample[AssetStorage]                     = derived
  given design_ImageAsset: Sample[ImageAsset]                         = derived
  given design_DesignDocument: Sample[DesignDocument]                 = derived
  given design_DesignStatus: Sample[DesignStatus]                     = derived
  given design_DesignProject: Sample[DesignProject]                   = derived
  given design_DesignSummary: Sample[DesignSummary]                   = derived
  given design_DesignAssetRecord: Sample[DesignAssetRecord]           = derived
  given design_DesignSnapshot: Sample[DesignSnapshot]                 = derived
  given leaf_ProductionProfileId: Sample[ProductionProfileId]         = of(ProductionProfileId.unsafe("rasterlink"))
  given leaf_ProductionOutputId: Sample[ProductionOutputId]           = of(ProductionOutputId.unsafe("out-1"))
  given design_RipProvider: Sample[RipProvider]                       = derived
  given design_PdfStandard: Sample[PdfStandard]                       = derived
  given design_ColorProfile: Sample[ColorProfile]                     = derived
  given design_OutputPackaging: Sample[OutputPackaging]               = derived
  given design_CutRole: Sample[CutRole]                               = derived
  given design_SpecialInkRole: Sample[SpecialInkRole]                 = derived
  given design_CmykPreview: Sample[CmykPreview]                       = derived
  given design_SpotLayerSpec: Sample[SpotLayerSpec]                   = derived
  given design_ProductionMarks: Sample[ProductionMarks]               = derived
  given design_ProductionProfile: Sample[ProductionProfile]           = derived
  given design_ProductionFile: Sample[ProductionFile]                 = derived
  given design_ProductionOutputStatus: Sample[ProductionOutputStatus] = derived
  given design_ProductionOutput: Sample[ProductionOutput]             = derived
  given design_DesignError: Sample[DesignError]                       = derived

object NotificationsSamples:
  import mpbuilder.notifications.*
  import Sample.{*, given}
  import SharedSamples.given
  import CatalogSamples.given
  import PricingSamples.given
  import CustomersSamples.given
  import IdentitySamples.given
  import ArtworkSamples.given
  import OrderingSamples.given
  import ManufacturingSamples.given
  import DesignSamples.given

  given notifications_OrderPage: Sample[OrderPage]                     = derived
  given notifications_DeliveryInfo: Sample[DeliveryInfo]               = derived
  given notifications_PaymentInfo: Sample[PaymentInfo]                 = derived
  given notifications_NotificationContent: Sample[NotificationContent] = derived
  given notifications_NotificationError: Sample[NotificationError]     = derived
  given leaf_NotificationId: Sample[NotificationId]                    = of(NotificationId.unsafe("ntf-1"))
  given notifications_NotificationChannel: Sample[NotificationChannel] = derived
  given notifications_NotificationKind: Sample[NotificationKind]       = derived
  given notifications_DeliveryStatus: Sample[DeliveryStatus]           = derived
  given notifications_RecipientAddress: Sample[RecipientAddress]       = derived
  given notifications_Recipient: Sample[Recipient]                     = derived
  given notifications_RenderedMessage: Sample[RenderedMessage]         = derived

object ApiKernelSamples:
  import mpbuilder.api.*
  import mpbuilder.artwork.*
  import mpbuilder.shared.*
  import Sample.{*, given}
  import SharedSamples.given
  import CatalogSamples.given
  import PricingSamples.given
  import CustomersSamples.given
  import IdentitySamples.given
  import ArtworkSamples.given
  import OrderingSamples.given
  import ManufacturingSamples.given
  import DesignSamples.given
  import NotificationsSamples.given

  given api_kernel_HealthStatus: Sample[HealthStatus]             = derived
  given api_kernel_BeginUploadRequest: Sample[BeginUploadRequest] = derived
  given api_kernel_UploadInstruction: Sample[UploadInstruction]   = derived
  given api_kernel_UploadReceipt: Sample[UploadReceipt]           = derived

object StorefrontSamples:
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
  import Sample.{*, given}
  import SharedSamples.given
  import CatalogSamples.given
  import PricingSamples.given
  import CustomersSamples.given
  import IdentitySamples.given
  import ArtworkSamples.given
  import OrderingSamples.given
  import ManufacturingSamples.given
  import DesignSamples.given
  import NotificationsSamples.given
  import ApiKernelSamples.given

  given storefront_StorefrontError: Sample[StorefrontError]                       = derived
  given storefront_ExchangeRateQuote: Sample[ExchangeRateQuote]                   = derived
  given storefront_ArtworkUploadPayload: Sample[ArtworkUploadPayload]             = derived
  given storefront_ProductBuilderQuoteResult: Sample[ProductBuilderQuoteResult]   = derived
  given storefront_PriceMatrix: Sample[PriceMatrix]                               = derived
  given storefront_PriceMatrixRequest: Sample[PriceMatrixRequest]                 = derived
  given storefront_ShopperSession: Sample[ShopperSession]                         = derived
  given storefront_SignedIn: Sample[SignedIn]                                     = derived
  given storefront_CheckoutSource: Sample[CheckoutSource]                         = derived
  given storefront_CheckoutOptionsView: Sample[CheckoutOptionsView]               = derived
  given storefront_CheckoutPreview: Sample[CheckoutPreview]                       = derived
  given storefront_SubmitCheckoutCmd: Sample[SubmitCheckoutCmd]                   = derived
  given storefront_CheckoutConfirmation: Sample[CheckoutConfirmation]             = derived
  given storefront_CompatibleFinishesRequest: Sample[CompatibleFinishesRequest]   = derived
  given storefront_FinishLimitsRequest: Sample[FinishLimitsRequest]               = derived
  given storefront_ConfigureAndQuoteRequest: Sample[ConfigureAndQuoteRequest]     = derived
  given storefront_PricePresetRequest: Sample[PricePresetRequest]                 = derived
  given storefront_PasswordLoginRequest: Sample[PasswordLoginRequest]             = derived
  given storefront_OtpRequest: Sample[OtpRequest]                                 = derived
  given storefront_OtpVerifyRequest: Sample[OtpVerifyRequest]                     = derived
  given storefront_AddToCartRequest: Sample[AddToCartRequest]                     = derived
  given storefront_UpdateCartLineRequest: Sample[UpdateCartLineRequest]           = derived
  given storefront_CartLineConfiguration: Sample[CartLineConfiguration]           = derived
  given storefront_UpdateCopiesRequest: Sample[UpdateCopiesRequest]               = derived
  given storefront_ProductionNoteRequest: Sample[ProductionNoteRequest]           = derived
  given storefront_ApplyPromoRequest: Sample[ApplyPromoRequest]                   = derived
  given storefront_CartResponse: Sample[CartResponse]                             = derived
  given storefront_CheckoutOptionsRequest: Sample[CheckoutOptionsRequest]         = derived
  given storefront_CheckoutPreviewRequest: Sample[CheckoutPreviewRequest]         = derived
  given storefront_UpdateAddressesRequest: Sample[UpdateAddressesRequest]         = derived
  given storefront_DraftArtworkRequest: Sample[DraftArtworkRequest]               = derived
  given storefront_OrderLineArtworkRequest: Sample[OrderLineArtworkRequest]       = derived
  given storefront_CreateDesignRequest: Sample[CreateDesignRequest]               = derived
  given storefront_SaveDesignRequest: Sample[SaveDesignRequest]                   = derived
  given storefront_RenameDesignRequest: Sample[RenameDesignRequest]               = derived
  given storefront_DuplicateDesignRequest: Sample[DuplicateDesignRequest]         = derived
  given storefront_CheckDesignAssetsRequest: Sample[CheckDesignAssetsRequest]     = derived
  given storefront_CheckDesignAssetsResponse: Sample[CheckDesignAssetsResponse]   = derived
  given storefront_RegisterDesignAssetRequest: Sample[RegisterDesignAssetRequest] = derived

object BackofficeSamples:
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
  import Sample.{*, given}
  import SharedSamples.given
  import CatalogSamples.given
  import PricingSamples.given
  import CustomersSamples.given
  import IdentitySamples.given
  import ArtworkSamples.given
  import OrderingSamples.given
  import ManufacturingSamples.given
  import DesignSamples.given
  import NotificationsSamples.given
  import ApiKernelSamples.given
  import StorefrontSamples.given

  given backoffice_BackofficeError: Sample[BackofficeError]                           = derived
  given backoffice_StaffArtworkUploadPayload: Sample[StaffArtworkUploadPayload]       = derived
  given backoffice_StaffAuthResult: Sample[StaffAuthResult]                           = derived
  given backoffice_BackofficeDashboardSummary: Sample[BackofficeDashboardSummary]     = derived
  given backoffice_CustomerDetailView: Sample[CustomerDetailView]                     = derived
  given backoffice_MarginSimulationCmd: Sample[MarginSimulationCmd]                   = derived
  given backoffice_MarginSimulationResult: Sample[MarginSimulationResult]             = derived
  given backoffice_StoreDeliverySettingsView: Sample[StoreDeliverySettingsView]       = derived
  given backoffice_StaffLoginRequest: Sample[StaffLoginRequest]                       = derived
  given backoffice_NoteRequest: Sample[NoteRequest]                                   = derived
  given backoffice_ReasonRequest: Sample[ReasonRequest]                               = derived
  given backoffice_TextRequest: Sample[TextRequest]                                   = derived
  given backoffice_AdvanceStageRequest: Sample[AdvanceStageRequest]                   = derived
  given backoffice_PaymentStatusRequest: Sample[PaymentStatusRequest]                 = derived
  given backoffice_ApproveArtworkRequest: Sample[ApproveArtworkRequest]               = derived
  given backoffice_StaffOrderLineArtworkRequest: Sample[StaffOrderLineArtworkRequest] = derived
  given backoffice_DeleteAgreementRequest: Sample[DeleteAgreementRequest]             = derived
  given backoffice_ActiveRequest: Sample[ActiveRequest]                               = derived
  given backoffice_TierRequest: Sample[TierRequest]                                   = derived
  given backoffice_RolesRequest: Sample[RolesRequest]                                 = derived
  given backoffice_PasswordResetRequest: Sample[PasswordResetRequest]                 = derived
  given backoffice_GenerateProductionPdfRequest: Sample[GenerateProductionPdfRequest] = derived

object AllSamples:
  export SharedSamples.given
  export CatalogSamples.given
  export PricingSamples.given
  export CustomersSamples.given
  export IdentitySamples.given
  export ArtworkSamples.given
  export OrderingSamples.given
  export ManufacturingSamples.given
  export DesignSamples.given
  export NotificationsSamples.given
  export ApiKernelSamples.given
  export StorefrontSamples.given
  export BackofficeSamples.given
