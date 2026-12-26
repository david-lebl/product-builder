package mpbuilder.backoffice
package http.api

import mpbuilder.api.{BeginUploadRequest, UploadInstruction, UploadReceipt}
import mpbuilder.api.ApiEndpoints.*
import mpbuilder.api.ApiKernelCodecs.given
import mpbuilder.api.ApiSchemas.given
import mpbuilder.artwork.{ArtworkSubmissionView, PartNumber, UploadId}
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.pricing.*
import mpbuilder.shared.*
import BackofficeApi.Tags
import BackofficeApiCodecs.given
import BackofficeApiSchemas.given
import sttp.model.{Header, StatusCode}
import sttp.tapir.*
import sttp.tapir.json.jsoniter.*

/** Cross-compiled Tapir endpoint definitions for `/api/v1/admin`, shared by the http4s server routes
  * (`modules/backoffice/02-i-http`), OpenAPI generation, and the HTTP clients (`ui/http-client` JVM + JS).
  */
object BackofficeEndpoints:

  val base: EndpointInput[Unit] = api / "admin"

  val failures: EndpointOutput[Failure[BackofficeError]] = errorOutput[BackofficeError]

  private type PathCodec[A] = Codec[String, A, CodecFormat.TextPlain]
  given PathCodec[OrderId]            = opaqueCodec(OrderId(_), _.value)
  given PathCodec[ArtworkId]          = opaqueCodec(ArtworkId(_), _.value)
  given PathCodec[UploadId]           = opaqueCodec(UploadId(_), _.value)
  given PathCodec[PartNumber]         = opaqueCodec(PartNumber.parse, _.value.toString)
  given PathCodec[CategoryId]         = opaqueCodec(CategoryId(_), _.value)
  given PathCodec[MaterialId]         = opaqueCodec(MaterialId(_), _.value)
  given PathCodec[FinishId]           = opaqueCodec(FinishId(_), _.value)
  given PathCodec[PrintingMethodId]   = opaqueCodec(PrintingMethodId(_), _.value)
  given PathCodec[RuleId]             = opaqueCodec(RuleId(_), _.value)
  given PathCodec[DiscountCodeId]     = opaqueCodec(DiscountCodeId(_), _.value)
  given PathCodec[CustomerId]         = opaqueCodec(CustomerId(_), _.value)
  given PathCodec[EmployeeId]         = opaqueCodec(EmployeeId(_), _.value)
  given PathCodec[DeliveryOptionId]   = opaqueCodec(DeliveryOptionId(_), _.value)
  given PathCodec[ProductionOutputId] = opaqueCodec(ProductionOutputId(_), _.value)
  given PathCodec[ProductionFileRole] = enumCodec(ProductionFileRole.values)
  given PathCodec[Currency]           = enumCodec(Currency.values)

  // ── Auth ───────────────────────────────────────────────────────────────────

  val loginStaff: PublicEndpoint[StaffLoginRequest, Failure[BackofficeError], StaffAuthResult, Any] =
    endpoint.post
      .in(base / "auth" / "login")
      .in(jsonBody[StaffLoginRequest])
      .out(jsonBody[StaffAuthResult])
      .errorOut(failures)
      .tag(Tags.Auth)
      .summary("Staff password login")

  val validateStaffSession: PublicEndpoint[Option[SessionToken], Failure[BackofficeError], StaffAuthResult, Any] =
    endpoint.get
      .in(base / "auth" / "session")
      .in(authorization)
      .out(jsonBody[StaffAuthResult])
      .errorOut(failures)
      .tag(Tags.Auth)
      .summary("Validate the staff session")

  val logoutStaff: PublicEndpoint[Option[SessionToken], Failure[BackofficeError], Unit, Any] =
    endpoint.post
      .in(base / "auth" / "logout")
      .in(authorization)
      .out(statusCode(StatusCode.NoContent))
      .errorOut(failures)
      .tag(Tags.Auth)
      .summary("Revoke the staff session")

  // ── Dashboard ──────────────────────────────────────────────────────────────

  val getDashboardSummary
      : PublicEndpoint[Option[SessionToken], Failure[BackofficeError], BackofficeDashboardSummary, Any] =
    endpoint.get
      .in(base / "dashboard")
      .in(authorization)
      .out(jsonBody[BackofficeDashboardSummary])
      .errorOut(failures)
      .tag(Tags.Dashboard)
      .summary("Operations KPIs")

  // ── Order Intake ───────────────────────────────────────────────────────────

  val listOrders: PublicEndpoint[(Option[SessionToken], OrderFilter), Failure[BackofficeError], List[OrderView], Any] =
    endpoint.post
      .in(base / "orders" / "search")
      .in(authorization)
      .in(jsonBody[OrderFilter])
      .out(jsonBody[List[OrderView]])
      .errorOut(failures)
      .tag(Tags.Orders)
      .summary("Order intake queue (filtered)")

  val getOrder: PublicEndpoint[(OrderId, Option[SessionToken]), Failure[BackofficeError], OrderView, Any] =
    endpoint.get
      .in(base / "orders" / path[OrderId]("orderId"))
      .in(authorization)
      .out(jsonBody[OrderView])
      .errorOut(failures)
      .tag(Tags.Orders)
      .summary("Order detail")

  val acceptOrder
      : PublicEndpoint[(OrderId, Option[SessionToken], NoteRequest), Failure[BackofficeError], OrderView, Any] =
    endpoint.post
      .in(base / "orders" / path[OrderId]("orderId") / "accept")
      .in(authorization)
      .in(jsonBody[NoteRequest])
      .out(jsonBody[OrderView])
      .errorOut(failures)
      .tag(Tags.Orders)
      .summary("Accept an order for production")

  val putOrderOnHold
      : PublicEndpoint[(OrderId, Option[SessionToken], ReasonRequest), Failure[BackofficeError], OrderView, Any] =
    endpoint.post
      .in(base / "orders" / path[OrderId]("orderId") / "hold")
      .in(authorization)
      .in(jsonBody[ReasonRequest])
      .out(jsonBody[OrderView])
      .errorOut(failures)
      .tag(Tags.Orders)
      .summary("Put an order on hold")

  val resumeOrderFromHold
      : PublicEndpoint[(OrderId, Option[SessionToken], NoteRequest), Failure[BackofficeError], OrderView, Any] =
    endpoint.post
      .in(base / "orders" / path[OrderId]("orderId") / "resume")
      .in(authorization)
      .in(jsonBody[NoteRequest])
      .out(jsonBody[OrderView])
      .errorOut(failures)
      .tag(Tags.Orders)
      .summary("Resume an order from hold")

  val advanceOrderStage
      : PublicEndpoint[(OrderId, Option[SessionToken], AdvanceStageRequest), Failure[BackofficeError], OrderView, Any] =
    endpoint.post
      .in(base / "orders" / path[OrderId]("orderId") / "advance")
      .in(authorization)
      .in(jsonBody[AdvanceStageRequest])
      .out(jsonBody[OrderView])
      .errorOut(failures)
      .tag(Tags.Orders)
      .summary("Advance the manual stage")

  val confirmOrderPayment
      : PublicEndpoint[(OrderId, Option[SessionToken], NoteRequest), Failure[BackofficeError], OrderView, Any] =
    endpoint.post
      .in(base / "orders" / path[OrderId]("orderId") / "payment" / "confirm")
      .in(authorization)
      .in(jsonBody[NoteRequest])
      .out(jsonBody[OrderView])
      .errorOut(failures)
      .tag(Tags.Orders)
      .summary("Confirm bank transfer")

  val markOrderPaymentStatus: PublicEndpoint[
    (OrderId, Option[SessionToken], PaymentStatusRequest),
    Failure[BackofficeError],
    OrderView,
    Any
  ] =
    endpoint.post
      .in(base / "orders" / path[OrderId]("orderId") / "payment" / "status")
      .in(authorization)
      .in(jsonBody[PaymentStatusRequest])
      .out(jsonBody[OrderView])
      .errorOut(failures)
      .tag(Tags.Orders)
      .summary("Set payment status")

  val editOrderLine
      : PublicEndpoint[(Option[SessionToken], EditOrderLineCmd), Failure[BackofficeError], OrderView, Any] =
    endpoint.post
      .in(base / "orders" / "line-edits")
      .in(authorization)
      .in(jsonBody[EditOrderLineCmd])
      .out(jsonBody[OrderView])
      .errorOut(failures)
      .tag(Tags.Orders)
      .summary("Edit an order line")

  val cancelOrder
      : PublicEndpoint[(OrderId, Option[SessionToken], ReasonRequest), Failure[BackofficeError], OrderView, Any] =
    endpoint.post
      .in(base / "orders" / path[OrderId]("orderId") / "cancel")
      .in(authorization)
      .in(jsonBody[ReasonRequest])
      .out(jsonBody[OrderView])
      .errorOut(failures)
      .tag(Tags.Orders)
      .summary("Cancel an order")

  val addOrderInternalNote
      : PublicEndpoint[(OrderId, Option[SessionToken], TextRequest), Failure[BackofficeError], OrderView, Any] =
    endpoint.post
      .in(base / "orders" / path[OrderId]("orderId") / "notes")
      .in(authorization)
      .in(jsonBody[TextRequest])
      .out(jsonBody[OrderView])
      .errorOut(failures)
      .tag(Tags.Orders)
      .summary("Add an internal staff note")

  // ── Staged Uploads & Artwork Review ────────────────────────────────────────

  val beginUpload
      : PublicEndpoint[(Option[SessionToken], BeginUploadRequest), Failure[BackofficeError], UploadInstruction, Any] =
    endpoint.post
      .in(base / "uploads")
      .in(authorization)
      .in(jsonBody[BeginUploadRequest])
      .out(statusCode(StatusCode.Created))
      .out(jsonBody[UploadInstruction])
      .errorOut(failures)
      .tag(Tags.Artwork)
      .summary("Announce a file (exact size, checked against the staff limit) and get where to send its bytes")

  /** Shared upload-part endpoint without the binary body: the server adds `contentLength` + streamed `octets`, while
    * the HTTP client adds `byteArrayBody` so parts go out with an exact `Content-Length`.
    */
  val receiveUploadBase
      : PublicEndpoint[(UploadId, PartNumber, Option[SessionToken]), Failure[BackofficeError], UploadReceipt, Any] =
    endpoint.put
      .in(base / "uploads" / path[UploadId]("uploadId") / "parts" / path[PartNumber]("part"))
      .in(authorization)
      .out(jsonBody[UploadReceipt])
      .errorOut(failures)
      .tag(Tags.Artwork)
      .summary(
        "Send one part (raw application/octet-stream bytes) of a staged upload; the last part completes and verifies it"
      )

  val listOrderArtwork
      : PublicEndpoint[(OrderId, Option[SessionToken]), Failure[BackofficeError], List[ArtworkSubmissionView], Any] =
    endpoint.get
      .in(base / "orders" / path[OrderId]("orderId") / "artwork")
      .in(authorization)
      .out(jsonBody[List[ArtworkSubmissionView]])
      .errorOut(failures)
      .tag(Tags.Artwork)
      .summary("Artwork of an order")

  val approveArtwork: PublicEndpoint[
    (ArtworkId, Option[SessionToken], ApproveArtworkRequest),
    Failure[BackofficeError],
    ArtworkSubmissionView,
    Any
  ] =
    endpoint.post
      .in(base / "artwork" / path[ArtworkId]("artworkId") / "approve")
      .in(authorization)
      .in(jsonBody[ApproveArtworkRequest])
      .out(jsonBody[ArtworkSubmissionView])
      .errorOut(failures)
      .tag(Tags.Artwork)
      .summary("Approve artwork (optionally overriding preflight failures)")

  val requestArtworkChanges: PublicEndpoint[
    (ArtworkId, Option[SessionToken], TextRequest),
    Failure[BackofficeError],
    ArtworkSubmissionView,
    Any
  ] =
    endpoint.post
      .in(base / "artwork" / path[ArtworkId]("artworkId") / "request-changes")
      .in(authorization)
      .in(jsonBody[TextRequest])
      .out(jsonBody[ArtworkSubmissionView])
      .errorOut(failures)
      .tag(Tags.Artwork)
      .summary("Request changes from the customer")

  val rejectArtwork: PublicEndpoint[
    (ArtworkId, Option[SessionToken], ReasonRequest),
    Failure[BackofficeError],
    ArtworkSubmissionView,
    Any
  ] =
    endpoint.post
      .in(base / "artwork" / path[ArtworkId]("artworkId") / "reject")
      .in(authorization)
      .in(jsonBody[ReasonRequest])
      .out(jsonBody[ArtworkSubmissionView])
      .errorOut(failures)
      .tag(Tags.Artwork)
      .summary("Reject artwork")

  val uploadStaffArtworkRevision: PublicEndpoint[
    (OrderId, ArtworkId, Option[SessionToken], StaffArtworkUploadPayload),
    Failure[BackofficeError],
    ArtworkSubmissionView,
    Any
  ] =
    endpoint.post
      .in(base / "orders" / path[OrderId]("orderId") / "artwork" / path[ArtworkId]("artworkId") / "revisions")
      .in(authorization)
      .in(jsonBody[StaffArtworkUploadPayload])
      .out(jsonBody[ArtworkSubmissionView])
      .errorOut(failures)
      .tag(Tags.Artwork)
      .summary("Claim staged uploads as a corrected revision on behalf of the customer")

  val uploadStaffOrderLineArtwork: PublicEndpoint[
    (OrderId, Option[SessionToken], StaffOrderLineArtworkRequest),
    Failure[BackofficeError],
    ArtworkSubmissionView,
    Any
  ] =
    endpoint.post
      .in(base / "orders" / path[OrderId]("orderId") / "artwork")
      .in(authorization)
      .in(jsonBody[StaffOrderLineArtworkRequest])
      .out(jsonBody[ArtworkSubmissionView])
      .errorOut(failures)
      .tag(Tags.Artwork)
      .summary("Claim staged uploads as an order line's artwork (or its new revision)")

  val rerunArtworkPreflight: PublicEndpoint[
    (OrderId, ArtworkId, Option[SessionToken]),
    Failure[BackofficeError],
    ArtworkSubmissionView,
    Any
  ] =
    endpoint.post
      .in(base / "orders" / path[OrderId]("orderId") / "artwork" / path[ArtworkId]("artworkId") / "preflight")
      .in(authorization)
      .out(jsonBody[ArtworkSubmissionView])
      .errorOut(failures)
      .tag(Tags.Artwork)
      .summary("Re-run automated preflight")

  // ── Catalog Manager ────────────────────────────────────────────────────────

  val getCatalog: PublicEndpoint[Option[SessionToken], Failure[BackofficeError], ProductCatalog, Any] =
    endpoint.get
      .in(base / "catalog")
      .in(authorization)
      .out(jsonBody[ProductCatalog])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Catalog (staff view)")

  val getRuleset: PublicEndpoint[Option[SessionToken], Failure[BackofficeError], CompatibilityRuleset, Any] =
    endpoint.get
      .in(base / "catalog" / "ruleset")
      .in(authorization)
      .out(jsonBody[CompatibilityRuleset])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Compatibility ruleset")

  val upsertCategory
      : PublicEndpoint[(Option[SessionToken], ProductCategory), Failure[BackofficeError], ProductCatalog, Any] =
    endpoint.put
      .in(base / "catalog" / "categories")
      .in(authorization)
      .in(jsonBody[ProductCategory])
      .out(jsonBody[ProductCatalog])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Create/update a category")

  val deleteCategory
      : PublicEndpoint[(CategoryId, Option[SessionToken]), Failure[BackofficeError], ProductCatalog, Any] =
    endpoint.delete
      .in(base / "catalog" / "categories" / path[CategoryId]("id"))
      .in(authorization)
      .out(jsonBody[ProductCatalog])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Delete a category")

  val upsertMaterial: PublicEndpoint[(Option[SessionToken], Material), Failure[BackofficeError], ProductCatalog, Any] =
    endpoint.put
      .in(base / "catalog" / "materials")
      .in(authorization)
      .in(jsonBody[Material])
      .out(jsonBody[ProductCatalog])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Create/update a material")

  val deleteMaterial
      : PublicEndpoint[(MaterialId, Option[SessionToken]), Failure[BackofficeError], ProductCatalog, Any] =
    endpoint.delete
      .in(base / "catalog" / "materials" / path[MaterialId]("id"))
      .in(authorization)
      .out(jsonBody[ProductCatalog])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Delete a material")

  val upsertFinish: PublicEndpoint[(Option[SessionToken], Finish), Failure[BackofficeError], ProductCatalog, Any] =
    endpoint.put
      .in(base / "catalog" / "finishes")
      .in(authorization)
      .in(jsonBody[Finish])
      .out(jsonBody[ProductCatalog])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Create/update a finish")

  val deleteFinish: PublicEndpoint[(FinishId, Option[SessionToken]), Failure[BackofficeError], ProductCatalog, Any] =
    endpoint.delete
      .in(base / "catalog" / "finishes" / path[FinishId]("id"))
      .in(authorization)
      .out(jsonBody[ProductCatalog])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Delete a finish")

  val upsertPrintingMethod
      : PublicEndpoint[(Option[SessionToken], PrintingMethod), Failure[BackofficeError], ProductCatalog, Any] =
    endpoint.put
      .in(base / "catalog" / "printing-methods")
      .in(authorization)
      .in(jsonBody[PrintingMethod])
      .out(jsonBody[ProductCatalog])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Create/update a printing method")

  val deletePrintingMethod
      : PublicEndpoint[(PrintingMethodId, Option[SessionToken]), Failure[BackofficeError], ProductCatalog, Any] =
    endpoint.delete
      .in(base / "catalog" / "printing-methods" / path[PrintingMethodId]("id"))
      .in(authorization)
      .out(jsonBody[ProductCatalog])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Delete a printing method")

  val upsertShowcaseListing
      : PublicEndpoint[(Option[SessionToken], ShowcaseListing), Failure[BackofficeError], ProductCatalog, Any] =
    endpoint.put
      .in(base / "catalog" / "showcases")
      .in(authorization)
      .in(jsonBody[ShowcaseListing])
      .out(jsonBody[ProductCatalog])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Create/update a showcase listing")

  val deleteShowcaseListing
      : PublicEndpoint[(CategoryId, Option[SessionToken]), Failure[BackofficeError], ProductCatalog, Any] =
    endpoint.delete
      .in(base / "catalog" / "showcases" / path[CategoryId]("categoryId"))
      .in(authorization)
      .out(jsonBody[ProductCatalog])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Delete a showcase listing")

  val upsertRule
      : PublicEndpoint[(Option[SessionToken], CompatibilityRule), Failure[BackofficeError], CompatibilityRuleset, Any] =
    endpoint.put
      .in(base / "catalog" / "rules")
      .in(authorization)
      .in(jsonBody[CompatibilityRule])
      .out(jsonBody[CompatibilityRuleset])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Create/update a rule")

  val deleteRule: PublicEndpoint[(RuleId, Option[SessionToken]), Failure[BackofficeError], CompatibilityRuleset, Any] =
    endpoint.delete
      .in(base / "catalog" / "rules" / path[RuleId]("id"))
      .in(authorization)
      .out(jsonBody[CompatibilityRuleset])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Delete a rule")

  // ── Pricing Manager ────────────────────────────────────────────────────────

  val listPricelists: PublicEndpoint[Option[SessionToken], Failure[BackofficeError], List[Pricelist], Any] =
    endpoint.get
      .in(base / "pricing" / "pricelists")
      .in(authorization)
      .out(jsonBody[List[Pricelist]])
      .errorOut(failures)
      .tag(Tags.Pricing)
      .summary("Pricelists")

  val savePricelist: PublicEndpoint[(Option[SessionToken], Pricelist), Failure[BackofficeError], Pricelist, Any] =
    endpoint.put
      .in(base / "pricing" / "pricelists")
      .in(authorization)
      .in(jsonBody[Pricelist])
      .out(jsonBody[Pricelist])
      .errorOut(failures)
      .tag(Tags.Pricing)
      .summary("Save a pricelist")

  val listAgreements
      : PublicEndpoint[Option[SessionToken], Failure[BackofficeError], List[CustomerPriceAgreement], Any] =
    endpoint.get
      .in(base / "pricing" / "agreements")
      .in(authorization)
      .out(jsonBody[List[CustomerPriceAgreement]])
      .errorOut(failures)
      .tag(Tags.Pricing)
      .summary("B2B agreements")

  val saveAgreement: PublicEndpoint[
    (Option[SessionToken], CustomerPriceAgreement),
    Failure[BackofficeError],
    CustomerPriceAgreement,
    Any
  ] =
    endpoint.put
      .in(base / "pricing" / "agreements")
      .in(authorization)
      .in(jsonBody[CustomerPriceAgreement])
      .out(jsonBody[CustomerPriceAgreement])
      .errorOut(failures)
      .tag(Tags.Pricing)
      .summary("Save an agreement")

  val deleteAgreement
      : PublicEndpoint[(Option[SessionToken], DeleteAgreementRequest), Failure[BackofficeError], Unit, Any] =
    endpoint.post
      .in(base / "pricing" / "agreements" / "delete")
      .in(authorization)
      .in(jsonBody[DeleteAgreementRequest])
      .out(statusCode(StatusCode.NoContent))
      .errorOut(failures)
      .tag(Tags.Pricing)
      .summary("Delete an agreement")

  val listPromoCodes: PublicEndpoint[Option[SessionToken], Failure[BackofficeError], List[PromoCode], Any] =
    endpoint.get
      .in(base / "pricing" / "promo-codes")
      .in(authorization)
      .out(jsonBody[List[PromoCode]])
      .errorOut(failures)
      .tag(Tags.Pricing)
      .summary("Promo codes")

  val savePromoCode: PublicEndpoint[(Option[SessionToken], PromoCode), Failure[BackofficeError], PromoCode, Any] =
    endpoint.put
      .in(base / "pricing" / "promo-codes")
      .in(authorization)
      .in(jsonBody[PromoCode])
      .out(jsonBody[PromoCode])
      .errorOut(failures)
      .tag(Tags.Pricing)
      .summary("Save a promo code")

  val setPromoCodeActive: PublicEndpoint[
    (DiscountCodeId, Option[SessionToken], ActiveRequest),
    Failure[BackofficeError],
    PromoCode,
    Any
  ] =
    endpoint.post
      .in(base / "pricing" / "promo-codes" / path[DiscountCodeId]("id") / "active")
      .in(authorization)
      .in(jsonBody[ActiveRequest])
      .out(jsonBody[PromoCode])
      .errorOut(failures)
      .tag(Tags.Pricing)
      .summary("Activate/deactivate a promo code")

  val deletePromoCode: PublicEndpoint[(DiscountCodeId, Option[SessionToken]), Failure[BackofficeError], Unit, Any] =
    endpoint.delete
      .in(base / "pricing" / "promo-codes" / path[DiscountCodeId]("id"))
      .in(authorization)
      .out(statusCode(StatusCode.NoContent))
      .errorOut(failures)
      .tag(Tags.Pricing)
      .summary("Delete a promo code")

  val listCostSheets: PublicEndpoint[Option[SessionToken], Failure[BackofficeError], List[ProductionCostSheet], Any] =
    endpoint.get
      .in(base / "pricing" / "cost-sheets")
      .in(authorization)
      .out(jsonBody[List[ProductionCostSheet]])
      .errorOut(failures)
      .tag(Tags.Pricing)
      .summary("Production cost sheets")

  val saveCostSheet: PublicEndpoint[(Option[SessionToken], ProductionCostSheet), Failure[
    BackofficeError
  ], ProductionCostSheet, Any] =
    endpoint.put
      .in(base / "pricing" / "cost-sheets")
      .in(authorization)
      .in(jsonBody[ProductionCostSheet])
      .out(jsonBody[ProductionCostSheet])
      .errorOut(failures)
      .tag(Tags.Pricing)
      .summary("Save a cost sheet")

  val simulateMargin: PublicEndpoint[
    (Option[SessionToken], MarginSimulationCmd),
    Failure[BackofficeError],
    MarginSimulationResult,
    Any
  ] =
    endpoint.post
      .in(base / "pricing" / "margin-simulation")
      .in(authorization)
      .in(jsonBody[MarginSimulationCmd])
      .out(jsonBody[MarginSimulationResult])
      .errorOut(failures)
      .tag(Tags.Pricing)
      .summary("Live margin simulation")

  // ── Customers ──────────────────────────────────────────────────────────────

  val listCustomers
      : PublicEndpoint[(Option[SessionToken], CustomerFilter), Failure[BackofficeError], List[CustomerView], Any] =
    endpoint.post
      .in(base / "customers" / "search")
      .in(authorization)
      .in(jsonBody[CustomerFilter])
      .out(jsonBody[List[CustomerView]])
      .errorOut(failures)
      .tag(Tags.Customers)
      .summary("Customer directory (filtered)")

  val getCustomerDetail
      : PublicEndpoint[(CustomerId, Option[SessionToken]), Failure[BackofficeError], CustomerDetailView, Any] =
    endpoint.get
      .in(base / "customers" / path[CustomerId]("customerId"))
      .in(authorization)
      .out(jsonBody[CustomerDetailView])
      .errorOut(failures)
      .tag(Tags.Customers)
      .summary("Customer detail with orders & artwork")

  val lookupCompany: PublicEndpoint[(String, Option[SessionToken]), Failure[BackofficeError], RegisteredCompany, Any] =
    endpoint.get
      .in(base / "company-registry" / path[String]("query"))
      .in(authorization)
      .out(jsonBody[RegisteredCompany])
      .errorOut(failures)
      .tag(Tags.Customers)
      .summary("Look a company up in ARES by IČO or legal-entity DIČ (any staff role)")

  val registerCustomer
      : PublicEndpoint[(Option[SessionToken], RegisterCustomerCmd), Failure[BackofficeError], CustomerView, Any] =
    endpoint.post
      .in(base / "customers")
      .in(authorization)
      .in(jsonBody[RegisterCustomerCmd])
      .out(jsonBody[CustomerView])
      .errorOut(failures)
      .tag(Tags.Customers)
      .summary("Register a customer")

  val approveCustomer: PublicEndpoint[(CustomerId, Option[SessionToken]), Failure[BackofficeError], CustomerView, Any] =
    endpoint.post
      .in(base / "customers" / path[CustomerId]("customerId") / "approve")
      .in(authorization)
      .out(jsonBody[CustomerView])
      .errorOut(failures)
      .tag(Tags.Customers)
      .summary("Approve a pending B2B account")

  val suspendCustomer
      : PublicEndpoint[(CustomerId, Option[SessionToken], ReasonRequest), Failure[BackofficeError], CustomerView, Any] =
    endpoint.post
      .in(base / "customers" / path[CustomerId]("customerId") / "suspend")
      .in(authorization)
      .in(jsonBody[ReasonRequest])
      .out(jsonBody[CustomerView])
      .errorOut(failures)
      .tag(Tags.Customers)
      .summary("Suspend an account")

  val deactivateCustomer
      : PublicEndpoint[(CustomerId, Option[SessionToken], ReasonRequest), Failure[BackofficeError], CustomerView, Any] =
    endpoint.post
      .in(base / "customers" / path[CustomerId]("customerId") / "deactivate")
      .in(authorization)
      .in(jsonBody[ReasonRequest])
      .out(jsonBody[CustomerView])
      .errorOut(failures)
      .tag(Tags.Customers)
      .summary("Deactivate an account")

  val changeCustomerTier
      : PublicEndpoint[(CustomerId, Option[SessionToken], TierRequest), Failure[BackofficeError], CustomerView, Any] =
    endpoint.post
      .in(base / "customers" / path[CustomerId]("customerId") / "tier")
      .in(authorization)
      .in(jsonBody[TierRequest])
      .out(jsonBody[CustomerView])
      .errorOut(failures)
      .tag(Tags.Customers)
      .summary("Change the commercial tier")

  val grantCustomerPaymentTerms
      : PublicEndpoint[(CustomerId, Option[SessionToken], PaymentTerms), Failure[BackofficeError], CustomerView, Any] =
    endpoint.post
      .in(base / "customers" / path[CustomerId]("customerId") / "payment-terms")
      .in(authorization)
      .in(jsonBody[PaymentTerms])
      .out(jsonBody[CustomerView])
      .errorOut(failures)
      .tag(Tags.Customers)
      .summary("Grant net-invoice credit terms")

  val updateCustomerProfile
      : PublicEndpoint[(Option[SessionToken], UpdateCustomerProfileCmd), Failure[BackofficeError], CustomerView, Any] =
    endpoint.put
      .in(base / "customers" / "profile")
      .in(authorization)
      .in(jsonBody[UpdateCustomerProfileCmd])
      .out(jsonBody[CustomerView])
      .errorOut(failures)
      .tag(Tags.Customers)
      .summary("Update a customer profile")

  val addCustomerNote
      : PublicEndpoint[(CustomerId, Option[SessionToken], TextRequest), Failure[BackofficeError], CustomerView, Any] =
    endpoint.post
      .in(base / "customers" / path[CustomerId]("customerId") / "notes")
      .in(authorization)
      .in(jsonBody[TextRequest])
      .out(jsonBody[CustomerView])
      .errorOut(failures)
      .tag(Tags.Customers)
      .summary("Add an account note")

  // ── Staff Directory ────────────────────────────────────────────────────────

  val listStaffMembers: PublicEndpoint[Option[SessionToken], Failure[BackofficeError], List[StaffMemberView], Any] =
    endpoint.get
      .in(base / "staff")
      .in(authorization)
      .out(jsonBody[List[StaffMemberView]])
      .errorOut(failures)
      .tag(Tags.Staff)
      .summary("Staff directory")

  val createStaffMember
      : PublicEndpoint[(Option[SessionToken], CreateStaffCmd), Failure[BackofficeError], StaffMemberView, Any] =
    endpoint.post
      .in(base / "staff")
      .in(authorization)
      .in(jsonBody[CreateStaffCmd])
      .out(jsonBody[StaffMemberView])
      .errorOut(failures)
      .tag(Tags.Staff)
      .summary("Create a staff account")

  val updateStaffRoles: PublicEndpoint[
    (EmployeeId, Option[SessionToken], RolesRequest),
    Failure[BackofficeError],
    StaffMemberView,
    Any
  ] =
    endpoint.put
      .in(base / "staff" / path[EmployeeId]("employeeId") / "roles")
      .in(authorization)
      .in(jsonBody[RolesRequest])
      .out(jsonBody[StaffMemberView])
      .errorOut(failures)
      .tag(Tags.Staff)
      .summary("Change staff roles")

  val setStaffActive: PublicEndpoint[
    (EmployeeId, Option[SessionToken], ActiveRequest),
    Failure[BackofficeError],
    StaffMemberView,
    Any
  ] =
    endpoint.post
      .in(base / "staff" / path[EmployeeId]("employeeId") / "active")
      .in(authorization)
      .in(jsonBody[ActiveRequest])
      .out(jsonBody[StaffMemberView])
      .errorOut(failures)
      .tag(Tags.Staff)
      .summary("Activate/deactivate staff")

  val resetStaffPassword
      : PublicEndpoint[(Option[SessionToken], PasswordResetRequest), Failure[BackofficeError], Unit, Any] =
    endpoint.post
      .in(base / "staff" / "password-reset")
      .in(authorization)
      .in(jsonBody[PasswordResetRequest])
      .out(statusCode(StatusCode.NoContent))
      .errorOut(failures)
      .tag(Tags.Staff)
      .summary("Reset a staff password")

  // ── Store Settings ─────────────────────────────────────────────────────────

  val getStoreDeliverySettings
      : PublicEndpoint[Option[SessionToken], Failure[BackofficeError], StoreDeliverySettingsView, Any] =
    endpoint.get
      .in(base / "settings" / "delivery")
      .in(authorization)
      .out(jsonBody[StoreDeliverySettingsView])
      .errorOut(failures)
      .tag(Tags.Settings)
      .summary("Delivery & bank settings")

  val upsertPickupLocation: PublicEndpoint[
    (Option[SessionToken], ShopPickupLocation),
    Failure[BackofficeError],
    List[ShopPickupLocation],
    Any
  ] =
    endpoint.put
      .in(base / "settings" / "pickup-locations")
      .in(authorization)
      .in(jsonBody[ShopPickupLocation])
      .out(jsonBody[List[ShopPickupLocation]])
      .errorOut(failures)
      .tag(Tags.Settings)
      .summary("Save a pickup location")

  val deletePickupLocation: PublicEndpoint[
    (DeliveryOptionId, Option[SessionToken]),
    Failure[BackofficeError],
    List[ShopPickupLocation],
    Any
  ] =
    endpoint.delete
      .in(base / "settings" / "pickup-locations" / path[DeliveryOptionId]("id"))
      .in(authorization)
      .out(jsonBody[List[ShopPickupLocation]])
      .errorOut(failures)
      .tag(Tags.Settings)
      .summary("Delete a pickup location")

  val upsertCourierOption: PublicEndpoint[
    (Option[SessionToken], CourierServiceOption),
    Failure[BackofficeError],
    List[CourierServiceOption],
    Any
  ] =
    endpoint.put
      .in(base / "settings" / "couriers")
      .in(authorization)
      .in(jsonBody[CourierServiceOption])
      .out(jsonBody[List[CourierServiceOption]])
      .errorOut(failures)
      .tag(Tags.Settings)
      .summary("Save a courier option")

  val deleteCourierOption: PublicEndpoint[
    (Currency, DeliveryOptionId, Option[SessionToken]),
    Failure[BackofficeError],
    List[CourierServiceOption],
    Any
  ] =
    endpoint.delete
      .in(base / "settings" / "couriers" / path[Currency]("currency") / path[DeliveryOptionId]("id"))
      .in(authorization)
      .out(jsonBody[List[CourierServiceOption]])
      .errorOut(failures)
      .tag(Tags.Settings)
      .summary("Delete a courier option")

  val upsertBankAccount: PublicEndpoint[
    (Currency, Option[SessionToken], BankAccountConfig),
    Failure[BackofficeError],
    Map[Currency, BankAccountConfig],
    Any
  ] =
    endpoint.put
      .in(base / "settings" / "bank-accounts" / path[Currency]("currency"))
      .in(authorization)
      .in(jsonBody[BankAccountConfig])
      .out(jsonBody[Map[Currency, BankAccountConfig]])
      .errorOut(failures)
      .tag(Tags.Settings)
      .summary("Save the bank account for a currency")

  // ── Manufacturing PDFs ─────────────────────────────────────────────────────

  val listProductionProfiles
      : PublicEndpoint[Option[SessionToken], Failure[BackofficeError], List[ProductionProfile], Any] =
    endpoint.get
      .in(base / "production-profiles")
      .in(authorization)
      .out(jsonBody[List[ProductionProfile]])
      .errorOut(failures)
      .tag(Tags.Production)
      .summary("List available multi-RIP manufacturing output profiles")

  val listOrderDesignSnapshots
      : PublicEndpoint[(OrderId, Option[SessionToken]), Failure[BackofficeError], List[DesignSnapshot], Any] =
    endpoint.get
      .in(base / "orders" / path[OrderId]("orderId") / "design-snapshots")
      .in(authorization)
      .out(jsonBody[List[DesignSnapshot]])
      .errorOut(failures)
      .tag(Tags.Production)
      .summary("List frozen Design Studio snapshots attached to an order")

  val listOrderProductionOutputs
      : PublicEndpoint[(OrderId, Option[SessionToken]), Failure[BackofficeError], List[ProductionOutput], Any] =
    endpoint.get
      .in(base / "orders" / path[OrderId]("orderId") / "production-outputs")
      .in(authorization)
      .out(jsonBody[List[ProductionOutput]])
      .errorOut(failures)
      .tag(Tags.Production)
      .summary("List generated manufacturing PDF outputs for an order")

  val generateProductionPdf: PublicEndpoint[
    (OrderId, Option[SessionToken], GenerateProductionPdfRequest),
    Failure[BackofficeError],
    ProductionOutput,
    Any
  ] =
    endpoint.post
      .in(base / "orders" / path[OrderId]("orderId") / "production-outputs")
      .in(authorization)
      .in(jsonBody[GenerateProductionPdfRequest])
      .out(jsonBody[ProductionOutput])
      .errorOut(failures)
      .tag(Tags.Production)
      .summary("Generate manufacturing PDF(s) for a frozen order design snapshot using a target RIP profile")

  /** Shared manufacturing-PDF download endpoint without the binary body: the server adds streamed `octets`, while
    * the HTTP client adds `byteArrayBody`.
    */
  val downloadProductionFileBase: PublicEndpoint[
    (ProductionOutputId, ProductionFileRole, Option[SessionToken]),
    Failure[BackofficeError],
    List[Header],
    Any
  ] =
    endpoint.get
      .in(
        base / "production-outputs" / path[ProductionOutputId]("outputId") / "files" / path[ProductionFileRole]("role")
      )
      .in(authorization)
      .out(headers)
      .errorOut(failures)
      .tag(Tags.Production)
      .summary("Download a generated manufacturing PDF file (staff-only, authenticated)")
