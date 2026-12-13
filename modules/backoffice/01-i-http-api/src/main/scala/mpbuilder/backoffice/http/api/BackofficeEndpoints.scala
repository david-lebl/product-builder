package mpbuilder.backoffice
package http.api

import mpbuilder.api.{BeginUploadRequest, UploadInstruction, UploadReceipt}
import mpbuilder.api.ApiTapir.*
import mpbuilder.artwork.{ArtworkSubmissionView, PartNumber, UploadId}
import mpbuilder.backoffice.http.api.BackofficeApi.Tags
import mpbuilder.backoffice.http.api.BackofficeApiCodecs.given
import mpbuilder.backoffice.http.api.BackofficeApiSchemas.given
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.pricing.*
import mpbuilder.shared.*
import sttp.model.StatusCode
import sttp.tapir.*

/** Shared Tapir endpoint definitions for the staff Backoffice BFF (`/api/v1/admin`).
  *
  * Reused by the JVM server routes (`02-i-http`), the HTTP clients (`ui/http-client`, JVM + Scala.js),
  * and OpenAPI documentation generation.
  */
object BackofficeEndpoints:

  private val base: PublicEndpoint[Unit, ApiFailure[BackofficeError], Unit, Any] =
    api.in("admin").errorOut(apiErrorOut[BackofficeError])

  // ── Path segment codecs ────────────────────────────────────────────────────
  given Codec.PlainCodec[OrderId]            = opaqueCodec(OrderId(_), _.value)
  given Codec.PlainCodec[ArtworkId]          = opaqueCodec(ArtworkId(_), _.value)
  given Codec.PlainCodec[UploadId]           = opaqueCodec(UploadId(_), _.value)
  given Codec.PlainCodec[PartNumber]         = opaqueCodec(PartNumber.parse, _.value.toString)
  given Codec.PlainCodec[CategoryId]         = opaqueCodec(CategoryId(_), _.value)
  given Codec.PlainCodec[MaterialId]         = opaqueCodec(MaterialId(_), _.value)
  given Codec.PlainCodec[FinishId]           = opaqueCodec(FinishId(_), _.value)
  given Codec.PlainCodec[PrintingMethodId]   = opaqueCodec(PrintingMethodId(_), _.value)
  given Codec.PlainCodec[RuleId]             = opaqueCodec(RuleId(_), _.value)
  given Codec.PlainCodec[DiscountCodeId]     = opaqueCodec(DiscountCodeId(_), _.value)
  given Codec.PlainCodec[CustomerId]         = opaqueCodec(CustomerId(_), _.value)
  given Codec.PlainCodec[EmployeeId]         = opaqueCodec(EmployeeId(_), _.value)
  given Codec.PlainCodec[DeliveryOptionId]   = opaqueCodec(DeliveryOptionId(_), _.value)
  given Codec.PlainCodec[Currency]           = enumCodec(Currency.values)
  given Codec.PlainCodec[ProductionOutputId] = opaqueCodec(ProductionOutputId(_), _.value)
  given Codec.PlainCodec[ProductionFileRole] = enumCodec(ProductionFileRole.values)

  // ── Auth ───────────────────────────────────────────────────────────────────

  val loginStaff: PublicEndpoint[StaffLoginRequest, ApiFailure[BackofficeError], StaffAuthResult, Any] =
    base.post
      .in("auth" / "login")
      .in(jsonBody[StaffLoginRequest])
      .out(jsonBody[StaffAuthResult])
      .tag(Tags.Auth)
      .summary("Staff password login")

  val validateStaffSession: PublicEndpoint[Option[String], ApiFailure[BackofficeError], StaffAuthResult, Any] =
    base.get
      .in("auth" / "session")
      .in(authorizationHeader)
      .out(jsonBody[StaffAuthResult])
      .tag(Tags.Auth)
      .summary("Validate the staff session")

  val logoutStaff: PublicEndpoint[Option[String], ApiFailure[BackofficeError], Unit, Any] =
    base.post
      .in("auth" / "logout")
      .in(authorizationHeader)
      .out(statusCode(StatusCode.NoContent))
      .tag(Tags.Auth)
      .summary("Revoke the staff session")

  // ── Dashboard ──────────────────────────────────────────────────────────────

  val getDashboardSummary
      : PublicEndpoint[Option[String], ApiFailure[BackofficeError], BackofficeDashboardSummary, Any] =
    base.get
      .in("dashboard")
      .in(authorizationHeader)
      .out(jsonBody[BackofficeDashboardSummary])
      .tag(Tags.Dashboard)
      .summary("Operations KPIs")

  // ── Orders ─────────────────────────────────────────────────────────────────

  val listOrders: PublicEndpoint[(Option[String], OrderFilter), ApiFailure[BackofficeError], List[OrderView], Any] =
    base.post
      .in("orders" / "search")
      .in(authorizationHeader)
      .in(jsonBody[OrderFilter])
      .out(jsonBody[List[OrderView]])
      .tag(Tags.Orders)
      .summary("Order intake queue (filtered)")

  val editOrderLine: PublicEndpoint[(Option[String], EditOrderLineCmd), ApiFailure[BackofficeError], OrderView, Any] =
    base.post
      .in("orders" / "line-edits")
      .in(authorizationHeader)
      .in(jsonBody[EditOrderLineCmd])
      .out(jsonBody[OrderView])
      .tag(Tags.Orders)
      .summary("Edit an order line")

  val getOrder: PublicEndpoint[(OrderId, Option[String]), ApiFailure[BackofficeError], OrderView, Any] =
    base.get
      .in("orders" / path[OrderId]("orderId"))
      .in(authorizationHeader)
      .out(jsonBody[OrderView])
      .tag(Tags.Orders)
      .summary("Order detail")

  val acceptOrder: PublicEndpoint[(OrderId, Option[String], NoteRequest), ApiFailure[BackofficeError], OrderView, Any] =
    base.post
      .in("orders" / path[OrderId]("orderId") / "accept")
      .in(authorizationHeader)
      .in(jsonBody[NoteRequest])
      .out(jsonBody[OrderView])
      .tag(Tags.Orders)
      .summary("Accept an order for production")

  val putOrderOnHold
      : PublicEndpoint[(OrderId, Option[String], ReasonRequest), ApiFailure[BackofficeError], OrderView, Any] =
    base.post
      .in("orders" / path[OrderId]("orderId") / "hold")
      .in(authorizationHeader)
      .in(jsonBody[ReasonRequest])
      .out(jsonBody[OrderView])
      .tag(Tags.Orders)
      .summary("Put an order on hold")

  val resumeOrderFromHold
      : PublicEndpoint[(OrderId, Option[String], NoteRequest), ApiFailure[BackofficeError], OrderView, Any] =
    base.post
      .in("orders" / path[OrderId]("orderId") / "resume")
      .in(authorizationHeader)
      .in(jsonBody[NoteRequest])
      .out(jsonBody[OrderView])
      .tag(Tags.Orders)
      .summary("Resume an order from hold")

  val advanceOrderStage
      : PublicEndpoint[(OrderId, Option[String], AdvanceStageRequest), ApiFailure[BackofficeError], OrderView, Any] =
    base.post
      .in("orders" / path[OrderId]("orderId") / "advance")
      .in(authorizationHeader)
      .in(jsonBody[AdvanceStageRequest])
      .out(jsonBody[OrderView])
      .tag(Tags.Orders)
      .summary("Advance the manual stage")

  val confirmOrderPayment
      : PublicEndpoint[(OrderId, Option[String], NoteRequest), ApiFailure[BackofficeError], OrderView, Any] =
    base.post
      .in("orders" / path[OrderId]("orderId") / "payment" / "confirm")
      .in(authorizationHeader)
      .in(jsonBody[NoteRequest])
      .out(jsonBody[OrderView])
      .tag(Tags.Orders)
      .summary("Confirm bank transfer")

  val markOrderPaymentStatus
      : PublicEndpoint[(OrderId, Option[String], PaymentStatusRequest), ApiFailure[BackofficeError], OrderView, Any] =
    base.post
      .in("orders" / path[OrderId]("orderId") / "payment" / "status")
      .in(authorizationHeader)
      .in(jsonBody[PaymentStatusRequest])
      .out(jsonBody[OrderView])
      .tag(Tags.Orders)
      .summary("Set payment status")

  val cancelOrder
      : PublicEndpoint[(OrderId, Option[String], ReasonRequest), ApiFailure[BackofficeError], OrderView, Any] =
    base.post
      .in("orders" / path[OrderId]("orderId") / "cancel")
      .in(authorizationHeader)
      .in(jsonBody[ReasonRequest])
      .out(jsonBody[OrderView])
      .tag(Tags.Orders)
      .summary("Cancel an order")

  val addOrderInternalNote
      : PublicEndpoint[(OrderId, Option[String], TextRequest), ApiFailure[BackofficeError], OrderView, Any] =
    base.post
      .in("orders" / path[OrderId]("orderId") / "notes")
      .in(authorizationHeader)
      .in(jsonBody[TextRequest])
      .out(jsonBody[OrderView])
      .tag(Tags.Orders)
      .summary("Add an internal staff note")

  // ── Staged Uploads ─────────────────────────────────────────────────────────

  val beginUpload
      : PublicEndpoint[(Option[String], BeginUploadRequest), ApiFailure[BackofficeError], UploadInstruction, Any] =
    base.post
      .in("uploads")
      .in(authorizationHeader)
      .in(jsonBody[BeginUploadRequest])
      .out(statusCode(StatusCode.Created))
      .out(jsonBody[UploadInstruction])
      .tag(Tags.Artwork)
      .summary("Announce a file (exact size, checked against the staff limit) and get where to send its bytes")

  val receiveUpload: PublicEndpoint[
    (UploadId, PartNumber, Option[String], Array[Byte]),
    ApiFailure[BackofficeError],
    UploadReceipt,
    Any
  ] =
    base.put
      .in("uploads" / path[UploadId]("uploadId") / "parts" / path[PartNumber]("part"))
      .in(authorizationHeader)
      .in(byteArrayBody)
      .out(jsonBody[UploadReceipt])
      .tag(Tags.Artwork)
      .summary(
        "Send one part (raw application/octet-stream bytes) of a staged upload; the last part completes and verifies it"
      )

  // ── Artwork ────────────────────────────────────────────────────────────────

  val listOrderArtwork
      : PublicEndpoint[(OrderId, Option[String]), ApiFailure[BackofficeError], List[ArtworkSubmissionView], Any] =
    base.get
      .in("orders" / path[OrderId]("orderId") / "artwork")
      .in(authorizationHeader)
      .out(jsonBody[List[ArtworkSubmissionView]])
      .tag(Tags.Artwork)
      .summary("Artwork of an order")

  val approveArtwork: PublicEndpoint[
    (ArtworkId, Option[String], ApproveArtworkRequest),
    ApiFailure[BackofficeError],
    ArtworkSubmissionView,
    Any
  ] =
    base.post
      .in("artwork" / path[ArtworkId]("artworkId") / "approve")
      .in(authorizationHeader)
      .in(jsonBody[ApproveArtworkRequest])
      .out(jsonBody[ArtworkSubmissionView])
      .tag(Tags.Artwork)
      .summary("Approve artwork (optionally overriding preflight failures)")

  val requestArtworkChanges: PublicEndpoint[
    (ArtworkId, Option[String], TextRequest),
    ApiFailure[BackofficeError],
    ArtworkSubmissionView,
    Any
  ] =
    base.post
      .in("artwork" / path[ArtworkId]("artworkId") / "request-changes")
      .in(authorizationHeader)
      .in(jsonBody[TextRequest])
      .out(jsonBody[ArtworkSubmissionView])
      .tag(Tags.Artwork)
      .summary("Request changes from the customer")

  val rejectArtwork: PublicEndpoint[
    (ArtworkId, Option[String], ReasonRequest),
    ApiFailure[BackofficeError],
    ArtworkSubmissionView,
    Any
  ] =
    base.post
      .in("artwork" / path[ArtworkId]("artworkId") / "reject")
      .in(authorizationHeader)
      .in(jsonBody[ReasonRequest])
      .out(jsonBody[ArtworkSubmissionView])
      .tag(Tags.Artwork)
      .summary("Reject artwork")

  val uploadStaffArtworkRevision: PublicEndpoint[
    (OrderId, ArtworkId, Option[String], StaffArtworkUploadPayload),
    ApiFailure[BackofficeError],
    ArtworkSubmissionView,
    Any
  ] =
    base.post
      .in("orders" / path[OrderId]("orderId") / "artwork" / path[ArtworkId]("artworkId") / "revisions")
      .in(authorizationHeader)
      .in(jsonBody[StaffArtworkUploadPayload])
      .out(jsonBody[ArtworkSubmissionView])
      .tag(Tags.Artwork)
      .summary("Claim staged uploads as a corrected revision on behalf of the customer")

  val uploadStaffOrderLineArtwork: PublicEndpoint[
    (OrderId, Option[String], StaffOrderLineArtworkRequest),
    ApiFailure[BackofficeError],
    ArtworkSubmissionView,
    Any
  ] =
    base.post
      .in("orders" / path[OrderId]("orderId") / "artwork")
      .in(authorizationHeader)
      .in(jsonBody[StaffOrderLineArtworkRequest])
      .out(jsonBody[ArtworkSubmissionView])
      .tag(Tags.Artwork)
      .summary("Claim staged uploads as an order line's artwork (or its new revision)")

  val rerunArtworkPreflight
      : PublicEndpoint[(OrderId, ArtworkId, Option[String]), ApiFailure[BackofficeError], ArtworkSubmissionView, Any] =
    base.post
      .in("orders" / path[OrderId]("orderId") / "artwork" / path[ArtworkId]("artworkId") / "preflight")
      .in(authorizationHeader)
      .out(jsonBody[ArtworkSubmissionView])
      .tag(Tags.Artwork)
      .summary("Re-run automated preflight")

  // ── Production / Multi-RIP PDFs ────────────────────────────────────────────

  val listProductionProfiles
      : PublicEndpoint[Option[String], ApiFailure[BackofficeError], List[ProductionProfile], Any] =
    base.get
      .in("production-profiles")
      .in(authorizationHeader)
      .out(jsonBody[List[ProductionProfile]])
      .tag(Tags.Production)
      .summary("List available multi-RIP manufacturing output profiles")

  val listOrderDesignSnapshots
      : PublicEndpoint[(OrderId, Option[String]), ApiFailure[BackofficeError], List[DesignSnapshot], Any] =
    base.get
      .in("orders" / path[OrderId]("orderId") / "design-snapshots")
      .in(authorizationHeader)
      .out(jsonBody[List[DesignSnapshot]])
      .tag(Tags.Production)
      .summary("List frozen Design Studio snapshots attached to an order")

  val listOrderProductionOutputs
      : PublicEndpoint[(OrderId, Option[String]), ApiFailure[BackofficeError], List[ProductionOutput], Any] =
    base.get
      .in("orders" / path[OrderId]("orderId") / "production-outputs")
      .in(authorizationHeader)
      .out(jsonBody[List[ProductionOutput]])
      .tag(Tags.Production)
      .summary("List generated manufacturing PDF outputs for an order")

  val generateProductionPdf: PublicEndpoint[
    (OrderId, Option[String], GenerateProductionPdfRequest),
    ApiFailure[BackofficeError],
    ProductionOutput,
    Any
  ] =
    base.post
      .in("orders" / path[OrderId]("orderId") / "production-outputs")
      .in(authorizationHeader)
      .in(jsonBody[GenerateProductionPdfRequest])
      .out(jsonBody[ProductionOutput])
      .tag(Tags.Production)
      .summary("Generate manufacturing PDF(s) for a frozen order design snapshot using a target RIP profile")

  val downloadProductionFile: PublicEndpoint[
    (ProductionOutputId, ProductionFileRole, Option[String]),
    ApiFailure[BackofficeError],
    (Array[Byte], Option[String], Option[String], Option[String], Option[String]),
    Any
  ] =
    base.get
      .in("production-outputs" / path[ProductionOutputId]("outputId") / "files" / path[ProductionFileRole]("role"))
      .in(authorizationHeader)
      .out(byteArrayBody)
      .out(header[Option[String]]("Content-Type"))
      .out(header[Option[String]]("Content-Disposition"))
      .out(header[Option[String]]("X-Content-Type-Options"))
      .out(header[Option[String]]("Cache-Control"))
      .tag(Tags.Production)
      .summary("Download a generated manufacturing PDF file")

  // ── Catalog ────────────────────────────────────────────────────────────────

  val getCatalog: PublicEndpoint[Option[String], ApiFailure[BackofficeError], ProductCatalog, Any] =
    base.get
      .in("catalog")
      .in(authorizationHeader)
      .out(jsonBody[ProductCatalog])
      .tag(Tags.Catalog)
      .summary("Catalog (staff view)")

  val getRuleset: PublicEndpoint[Option[String], ApiFailure[BackofficeError], CompatibilityRuleset, Any] =
    base.get
      .in("catalog" / "ruleset")
      .in(authorizationHeader)
      .out(jsonBody[CompatibilityRuleset])
      .tag(Tags.Catalog)
      .summary("Compatibility ruleset")

  val upsertCategory
      : PublicEndpoint[(Option[String], ProductCategory), ApiFailure[BackofficeError], ProductCatalog, Any] =
    base.put
      .in("catalog" / "categories")
      .in(authorizationHeader)
      .in(jsonBody[ProductCategory])
      .out(jsonBody[ProductCatalog])
      .tag(Tags.Catalog)
      .summary("Create/update a category")

  val deleteCategory: PublicEndpoint[(CategoryId, Option[String]), ApiFailure[BackofficeError], ProductCatalog, Any] =
    base.delete
      .in("catalog" / "categories" / path[CategoryId]("id"))
      .in(authorizationHeader)
      .out(jsonBody[ProductCatalog])
      .tag(Tags.Catalog)
      .summary("Delete a category")

  val upsertMaterial: PublicEndpoint[(Option[String], Material), ApiFailure[BackofficeError], ProductCatalog, Any] =
    base.put
      .in("catalog" / "materials")
      .in(authorizationHeader)
      .in(jsonBody[Material])
      .out(jsonBody[ProductCatalog])
      .tag(Tags.Catalog)
      .summary("Create/update a material")

  val deleteMaterial: PublicEndpoint[(MaterialId, Option[String]), ApiFailure[BackofficeError], ProductCatalog, Any] =
    base.delete
      .in("catalog" / "materials" / path[MaterialId]("id"))
      .in(authorizationHeader)
      .out(jsonBody[ProductCatalog])
      .tag(Tags.Catalog)
      .summary("Delete a material")

  val upsertFinish: PublicEndpoint[(Option[String], Finish), ApiFailure[BackofficeError], ProductCatalog, Any] =
    base.put
      .in("catalog" / "finishes")
      .in(authorizationHeader)
      .in(jsonBody[Finish])
      .out(jsonBody[ProductCatalog])
      .tag(Tags.Catalog)
      .summary("Create/update a finish")

  val deleteFinish: PublicEndpoint[(FinishId, Option[String]), ApiFailure[BackofficeError], ProductCatalog, Any] =
    base.delete
      .in("catalog" / "finishes" / path[FinishId]("id"))
      .in(authorizationHeader)
      .out(jsonBody[ProductCatalog])
      .tag(Tags.Catalog)
      .summary("Delete a finish")

  val upsertPrintingMethod
      : PublicEndpoint[(Option[String], PrintingMethod), ApiFailure[BackofficeError], ProductCatalog, Any] =
    base.put
      .in("catalog" / "printing-methods")
      .in(authorizationHeader)
      .in(jsonBody[PrintingMethod])
      .out(jsonBody[ProductCatalog])
      .tag(Tags.Catalog)
      .summary("Create/update a printing method")

  val deletePrintingMethod
      : PublicEndpoint[(PrintingMethodId, Option[String]), ApiFailure[BackofficeError], ProductCatalog, Any] =
    base.delete
      .in("catalog" / "printing-methods" / path[PrintingMethodId]("id"))
      .in(authorizationHeader)
      .out(jsonBody[ProductCatalog])
      .tag(Tags.Catalog)
      .summary("Delete a printing method")

  val upsertShowcaseListing
      : PublicEndpoint[(Option[String], ShowcaseListing), ApiFailure[BackofficeError], ProductCatalog, Any] =
    base.put
      .in("catalog" / "showcases")
      .in(authorizationHeader)
      .in(jsonBody[ShowcaseListing])
      .out(jsonBody[ProductCatalog])
      .tag(Tags.Catalog)
      .summary("Create/update a showcase listing")

  val deleteShowcaseListing
      : PublicEndpoint[(CategoryId, Option[String]), ApiFailure[BackofficeError], ProductCatalog, Any] =
    base.delete
      .in("catalog" / "showcases" / path[CategoryId]("categoryId"))
      .in(authorizationHeader)
      .out(jsonBody[ProductCatalog])
      .tag(Tags.Catalog)
      .summary("Delete a showcase listing")

  val upsertRule
      : PublicEndpoint[(Option[String], CompatibilityRule), ApiFailure[BackofficeError], CompatibilityRuleset, Any] =
    base.put
      .in("catalog" / "rules")
      .in(authorizationHeader)
      .in(jsonBody[CompatibilityRule])
      .out(jsonBody[CompatibilityRuleset])
      .tag(Tags.Catalog)
      .summary("Create/update a rule")

  val deleteRule: PublicEndpoint[(RuleId, Option[String]), ApiFailure[BackofficeError], CompatibilityRuleset, Any] =
    base.delete
      .in("catalog" / "rules" / path[RuleId]("id"))
      .in(authorizationHeader)
      .out(jsonBody[CompatibilityRuleset])
      .tag(Tags.Catalog)
      .summary("Delete a rule")

  // ── Pricing ────────────────────────────────────────────────────────────────

  val listPricelists: PublicEndpoint[Option[String], ApiFailure[BackofficeError], List[Pricelist], Any] =
    base.get
      .in("pricing" / "pricelists")
      .in(authorizationHeader)
      .out(jsonBody[List[Pricelist]])
      .tag(Tags.Pricing)
      .summary("Pricelists")

  val savePricelist: PublicEndpoint[(Option[String], Pricelist), ApiFailure[BackofficeError], Pricelist, Any] =
    base.put
      .in("pricing" / "pricelists")
      .in(authorizationHeader)
      .in(jsonBody[Pricelist])
      .out(jsonBody[Pricelist])
      .tag(Tags.Pricing)
      .summary("Save a pricelist")

  val listAgreements: PublicEndpoint[Option[String], ApiFailure[BackofficeError], List[CustomerPriceAgreement], Any] =
    base.get
      .in("pricing" / "agreements")
      .in(authorizationHeader)
      .out(jsonBody[List[CustomerPriceAgreement]])
      .tag(Tags.Pricing)
      .summary("B2B agreements")

  val saveAgreement: PublicEndpoint[
    (Option[String], CustomerPriceAgreement),
    ApiFailure[BackofficeError],
    CustomerPriceAgreement,
    Any
  ] =
    base.put
      .in("pricing" / "agreements")
      .in(authorizationHeader)
      .in(jsonBody[CustomerPriceAgreement])
      .out(jsonBody[CustomerPriceAgreement])
      .tag(Tags.Pricing)
      .summary("Save an agreement")

  val deleteAgreement
      : PublicEndpoint[(Option[String], DeleteAgreementRequest), ApiFailure[BackofficeError], Unit, Any] =
    base.post
      .in("pricing" / "agreements" / "delete")
      .in(authorizationHeader)
      .in(jsonBody[DeleteAgreementRequest])
      .out(statusCode(StatusCode.NoContent))
      .tag(Tags.Pricing)
      .summary("Delete an agreement")

  val listPromoCodes: PublicEndpoint[Option[String], ApiFailure[BackofficeError], List[PromoCode], Any] =
    base.get
      .in("pricing" / "promo-codes")
      .in(authorizationHeader)
      .out(jsonBody[List[PromoCode]])
      .tag(Tags.Pricing)
      .summary("Promo codes")

  val savePromoCode: PublicEndpoint[(Option[String], PromoCode), ApiFailure[BackofficeError], PromoCode, Any] =
    base.put
      .in("pricing" / "promo-codes")
      .in(authorizationHeader)
      .in(jsonBody[PromoCode])
      .out(jsonBody[PromoCode])
      .tag(Tags.Pricing)
      .summary("Save a promo code")

  val setPromoCodeActive
      : PublicEndpoint[(DiscountCodeId, Option[String], ActiveRequest), ApiFailure[BackofficeError], PromoCode, Any] =
    base.post
      .in("pricing" / "promo-codes" / path[DiscountCodeId]("id") / "active")
      .in(authorizationHeader)
      .in(jsonBody[ActiveRequest])
      .out(jsonBody[PromoCode])
      .tag(Tags.Pricing)
      .summary("Activate/deactivate a promo code")

  val deletePromoCode: PublicEndpoint[(DiscountCodeId, Option[String]), ApiFailure[BackofficeError], Unit, Any] =
    base.delete
      .in("pricing" / "promo-codes" / path[DiscountCodeId]("id"))
      .in(authorizationHeader)
      .out(statusCode(StatusCode.NoContent))
      .tag(Tags.Pricing)
      .summary("Delete a promo code")

  val listCostSheets: PublicEndpoint[Option[String], ApiFailure[BackofficeError], List[ProductionCostSheet], Any] =
    base.get
      .in("pricing" / "cost-sheets")
      .in(authorizationHeader)
      .out(jsonBody[List[ProductionCostSheet]])
      .tag(Tags.Pricing)
      .summary("Production cost sheets")

  val saveCostSheet
      : PublicEndpoint[(Option[String], ProductionCostSheet), ApiFailure[BackofficeError], ProductionCostSheet, Any] =
    base.put
      .in("pricing" / "cost-sheets")
      .in(authorizationHeader)
      .in(jsonBody[ProductionCostSheet])
      .out(jsonBody[ProductionCostSheet])
      .tag(Tags.Pricing)
      .summary("Save a cost sheet")

  val simulateMargin: PublicEndpoint[(Option[String], MarginSimulationCmd), ApiFailure[
    BackofficeError
  ], MarginSimulationResult, Any] =
    base.post
      .in("pricing" / "margin-simulation")
      .in(authorizationHeader)
      .in(jsonBody[MarginSimulationCmd])
      .out(jsonBody[MarginSimulationResult])
      .tag(Tags.Pricing)
      .summary("Live margin simulation")

  // ── Customers ──────────────────────────────────────────────────────────────

  val listCustomers
      : PublicEndpoint[(Option[String], CustomerFilter), ApiFailure[BackofficeError], List[CustomerView], Any] =
    base.post
      .in("customers" / "search")
      .in(authorizationHeader)
      .in(jsonBody[CustomerFilter])
      .out(jsonBody[List[CustomerView]])
      .tag(Tags.Customers)
      .summary("Customer directory (filtered)")

  val updateCustomerProfile
      : PublicEndpoint[(Option[String], UpdateCustomerProfileCmd), ApiFailure[BackofficeError], CustomerView, Any] =
    base.put
      .in("customers" / "profile")
      .in(authorizationHeader)
      .in(jsonBody[UpdateCustomerProfileCmd])
      .out(jsonBody[CustomerView])
      .tag(Tags.Customers)
      .summary("Update a customer profile")

  val getCustomerDetail
      : PublicEndpoint[(CustomerId, Option[String]), ApiFailure[BackofficeError], CustomerDetailView, Any] =
    base.get
      .in("customers" / path[CustomerId]("customerId"))
      .in(authorizationHeader)
      .out(jsonBody[CustomerDetailView])
      .tag(Tags.Customers)
      .summary("Customer detail with orders & artwork")

  val lookupCompany: PublicEndpoint[(String, Option[String]), ApiFailure[BackofficeError], RegisteredCompany, Any] =
    base.get
      .in("company-registry" / path[String]("query"))
      .in(authorizationHeader)
      .out(jsonBody[RegisteredCompany])
      .tag(Tags.Customers)
      .summary("Look a company up in ARES by IČO or legal-entity DIČ (any staff role)")

  val registerCustomer
      : PublicEndpoint[(Option[String], RegisterCustomerCmd), ApiFailure[BackofficeError], CustomerView, Any] =
    base.post
      .in("customers")
      .in(authorizationHeader)
      .in(jsonBody[RegisterCustomerCmd])
      .out(jsonBody[CustomerView])
      .tag(Tags.Customers)
      .summary("Register a customer")

  val approveCustomer: PublicEndpoint[(CustomerId, Option[String]), ApiFailure[BackofficeError], CustomerView, Any] =
    base.post
      .in("customers" / path[CustomerId]("customerId") / "approve")
      .in(authorizationHeader)
      .out(jsonBody[CustomerView])
      .tag(Tags.Customers)
      .summary("Approve a pending B2B account")

  val suspendCustomer
      : PublicEndpoint[(CustomerId, Option[String], ReasonRequest), ApiFailure[BackofficeError], CustomerView, Any] =
    base.post
      .in("customers" / path[CustomerId]("customerId") / "suspend")
      .in(authorizationHeader)
      .in(jsonBody[ReasonRequest])
      .out(jsonBody[CustomerView])
      .tag(Tags.Customers)
      .summary("Suspend an account")

  val deactivateCustomer
      : PublicEndpoint[(CustomerId, Option[String], ReasonRequest), ApiFailure[BackofficeError], CustomerView, Any] =
    base.post
      .in("customers" / path[CustomerId]("customerId") / "deactivate")
      .in(authorizationHeader)
      .in(jsonBody[ReasonRequest])
      .out(jsonBody[CustomerView])
      .tag(Tags.Customers)
      .summary("Deactivate an account")

  val changeCustomerTier
      : PublicEndpoint[(CustomerId, Option[String], TierRequest), ApiFailure[BackofficeError], CustomerView, Any] =
    base.post
      .in("customers" / path[CustomerId]("customerId") / "tier")
      .in(authorizationHeader)
      .in(jsonBody[TierRequest])
      .out(jsonBody[CustomerView])
      .tag(Tags.Customers)
      .summary("Change the commercial tier")

  val grantCustomerPaymentTerms
      : PublicEndpoint[(CustomerId, Option[String], PaymentTerms), ApiFailure[BackofficeError], CustomerView, Any] =
    base.post
      .in("customers" / path[CustomerId]("customerId") / "payment-terms")
      .in(authorizationHeader)
      .in(jsonBody[PaymentTerms])
      .out(jsonBody[CustomerView])
      .tag(Tags.Customers)
      .summary("Grant net-invoice credit terms")

  val addCustomerNote
      : PublicEndpoint[(CustomerId, Option[String], TextRequest), ApiFailure[BackofficeError], CustomerView, Any] =
    base.post
      .in("customers" / path[CustomerId]("customerId") / "notes")
      .in(authorizationHeader)
      .in(jsonBody[TextRequest])
      .out(jsonBody[CustomerView])
      .tag(Tags.Customers)
      .summary("Add an account note")

  // ── Staff ──────────────────────────────────────────────────────────────────

  val listStaffMembers: PublicEndpoint[Option[String], ApiFailure[BackofficeError], List[StaffMemberView], Any] =
    base.get
      .in("staff")
      .in(authorizationHeader)
      .out(jsonBody[List[StaffMemberView]])
      .tag(Tags.Staff)
      .summary("Staff directory")

  val createStaffMember
      : PublicEndpoint[(Option[String], CreateStaffCmd), ApiFailure[BackofficeError], StaffMemberView, Any] =
    base.post
      .in("staff")
      .in(authorizationHeader)
      .in(jsonBody[CreateStaffCmd])
      .out(jsonBody[StaffMemberView])
      .tag(Tags.Staff)
      .summary("Create a staff account")

  val resetStaffPassword
      : PublicEndpoint[(Option[String], PasswordResetRequest), ApiFailure[BackofficeError], Unit, Any] =
    base.post
      .in("staff" / "password-reset")
      .in(authorizationHeader)
      .in(jsonBody[PasswordResetRequest])
      .out(statusCode(StatusCode.NoContent))
      .tag(Tags.Staff)
      .summary("Reset a staff password")

  val updateStaffRoles
      : PublicEndpoint[(EmployeeId, Option[String], RolesRequest), ApiFailure[BackofficeError], StaffMemberView, Any] =
    base.put
      .in("staff" / path[EmployeeId]("employeeId") / "roles")
      .in(authorizationHeader)
      .in(jsonBody[RolesRequest])
      .out(jsonBody[StaffMemberView])
      .tag(Tags.Staff)
      .summary("Change staff roles")

  val setStaffActive
      : PublicEndpoint[(EmployeeId, Option[String], ActiveRequest), ApiFailure[BackofficeError], StaffMemberView, Any] =
    base.post
      .in("staff" / path[EmployeeId]("employeeId") / "active")
      .in(authorizationHeader)
      .in(jsonBody[ActiveRequest])
      .out(jsonBody[StaffMemberView])
      .tag(Tags.Staff)
      .summary("Activate/deactivate staff")

  // ── Settings ───────────────────────────────────────────────────────────────

  val getStoreDeliverySettings
      : PublicEndpoint[Option[String], ApiFailure[BackofficeError], StoreDeliverySettingsView, Any] =
    base.get
      .in("settings" / "delivery")
      .in(authorizationHeader)
      .out(jsonBody[StoreDeliverySettingsView])
      .tag(Tags.Settings)
      .summary("Delivery & bank settings")

  val upsertPickupLocation: PublicEndpoint[
    (Option[String], ShopPickupLocation),
    ApiFailure[BackofficeError],
    List[ShopPickupLocation],
    Any
  ] =
    base.put
      .in("settings" / "pickup-locations")
      .in(authorizationHeader)
      .in(jsonBody[ShopPickupLocation])
      .out(jsonBody[List[ShopPickupLocation]])
      .tag(Tags.Settings)
      .summary("Save a pickup location")

  val deletePickupLocation
      : PublicEndpoint[(DeliveryOptionId, Option[String]), ApiFailure[BackofficeError], List[ShopPickupLocation], Any] =
    base.delete
      .in("settings" / "pickup-locations" / path[DeliveryOptionId]("id"))
      .in(authorizationHeader)
      .out(jsonBody[List[ShopPickupLocation]])
      .tag(Tags.Settings)
      .summary("Delete a pickup location")

  val upsertCourierOption: PublicEndpoint[
    (Option[String], CourierServiceOption),
    ApiFailure[BackofficeError],
    List[CourierServiceOption],
    Any
  ] =
    base.put
      .in("settings" / "couriers")
      .in(authorizationHeader)
      .in(jsonBody[CourierServiceOption])
      .out(jsonBody[List[CourierServiceOption]])
      .tag(Tags.Settings)
      .summary("Save a courier option")

  val deleteCourierOption: PublicEndpoint[
    (Currency, DeliveryOptionId, Option[String]),
    ApiFailure[BackofficeError],
    List[CourierServiceOption],
    Any
  ] =
    base.delete
      .in("settings" / "couriers" / path[Currency]("currency") / path[DeliveryOptionId]("id"))
      .in(authorizationHeader)
      .out(jsonBody[List[CourierServiceOption]])
      .tag(Tags.Settings)
      .summary("Delete a courier option")

  val upsertBankAccount: PublicEndpoint[
    (Currency, Option[String], BankAccountConfig),
    ApiFailure[BackofficeError],
    Map[Currency, BankAccountConfig],
    Any
  ] =
    base.put
      .in("settings" / "bank-accounts" / path[Currency]("currency"))
      .in(authorizationHeader)
      .in(jsonBody[BankAccountConfig])
      .out(jsonBody[Map[Currency, BankAccountConfig]])
      .tag(Tags.Settings)
      .summary("Save the bank account for a currency")

  /** Every Backoffice endpoint (used for OpenAPI generation). */
  val all: List[AnyEndpoint] = List(
    loginStaff,
    validateStaffSession,
    logoutStaff,
    getDashboardSummary,
    listOrders,
    editOrderLine,
    getOrder,
    acceptOrder,
    putOrderOnHold,
    resumeOrderFromHold,
    advanceOrderStage,
    confirmOrderPayment,
    markOrderPaymentStatus,
    cancelOrder,
    addOrderInternalNote,
    beginUpload,
    receiveUpload,
    listOrderArtwork,
    approveArtwork,
    requestArtworkChanges,
    rejectArtwork,
    uploadStaffArtworkRevision,
    uploadStaffOrderLineArtwork,
    rerunArtworkPreflight,
    listProductionProfiles,
    listOrderDesignSnapshots,
    listOrderProductionOutputs,
    generateProductionPdf,
    downloadProductionFile,
    getCatalog,
    getRuleset,
    upsertCategory,
    deleteCategory,
    upsertMaterial,
    deleteMaterial,
    upsertFinish,
    deleteFinish,
    upsertPrintingMethod,
    deletePrintingMethod,
    upsertShowcaseListing,
    deleteShowcaseListing,
    upsertRule,
    deleteRule,
    listPricelists,
    savePricelist,
    listAgreements,
    saveAgreement,
    deleteAgreement,
    listPromoCodes,
    savePromoCode,
    setPromoCodeActive,
    deletePromoCode,
    listCostSheets,
    saveCostSheet,
    simulateMargin,
    listCustomers,
    updateCustomerProfile,
    getCustomerDetail,
    lookupCompany,
    registerCustomer,
    approveCustomer,
    suspendCustomer,
    deactivateCustomer,
    changeCustomerTier,
    grantCustomerPaymentTerms,
    addCustomerNote,
    listStaffMembers,
    createStaffMember,
    resetStaffPassword,
    updateStaffRoles,
    setStaffActive,
    getStoreDeliverySettings,
    upsertPickupLocation,
    deletePickupLocation,
    upsertCourierOption,
    deleteCourierOption,
    upsertBankAccount
  )
