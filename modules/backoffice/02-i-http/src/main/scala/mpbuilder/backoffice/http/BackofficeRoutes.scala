package mpbuilder.backoffice
package http

import api.*
import api.BackofficeApi.Tags
import api.BackofficeApiCodecs.given
import cats.data.EitherT
import cats.effect.IO
import mpbuilder.api.{ApiConventions, BeginUploadRequest, UploadInstruction, UploadReceipt}
import mpbuilder.api.server.ApiSchemas.given
import mpbuilder.api.server.ApiServer.*
import mpbuilder.artwork.{ArtworkSubmissionView, PartNumber, UploadId}
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.pricing.*
import mpbuilder.shared.*
import BackofficeApiSchemas.given
import sttp.capabilities.fs2.Fs2Streams
import sttp.model.{Header, StatusCode}
import sttp.tapir.*
import sttp.tapir.generic.auto.*
import sttp.tapir.json.circe.*
import sttp.tapir.server.ServerEndpoint

/** Inbound HTTP adapter: Tapir endpoints for `/api/v1/admin`, bound to `BackofficeFacade`.
  * Every endpoint except login requires `Authorization: Bearer <staff SessionToken>`; role checks
  * (Operator / Prepress / Manager / Admin) are enforced by the facade.
  */
final class BackofficeRoutes private[backoffice] (
    f: BackofficeFacade,
    /** Size of upload parts (`ArtworkStoragePolicy.uploadPartSize`): the most of a refused part's body read to drop. */
    uploadPartSize: ByteSize
):
  import BackofficeRoutes.{given, *}

  private type Out[A] = IO[Either[Failure[BackofficeError], A]]

  private def run[A](v: EitherT[IO, BackofficeError, A]): Out[A] = v.leftMap(e => failure(e, e.message)).value

  private def ok[A](v: EitherT[IO, BackofficeError, A]): Out[A] = run(v)
  private def ok[A](v: IO[A]): Out[A]                           = v.map(Right(_))

  /** Resolves the bearer token (401 `Unauthenticated` when absent) before running `f`. */
  private def authed[A](header: Option[String])(f: SessionToken => Out[A]): Out[A] =
    bearerToken(header) match
      case Some(token) => f(token)
      case None        =>
        val e = BackofficeError.Unauthenticated()
        IO.pure(Left(failure(e, e.message)))

  val endpoints: List[ServerEndpoint[Fs2Streams[IO], IO]] = List(
    endpoint.post
      .in(base / "auth" / "login")
      .in(jsonBody[StaffLoginRequest])
      .out(jsonBody[StaffAuthResult])
      .errorOut(failures)
      .tag(Tags.Auth)
      .summary("Staff password login")
      .serverLogic { body =>
        ok(f.loginStaff(body.email, body.password))
      },
    endpoint.get
      .in(base / "auth" / "session")
      .in(authorization)
      .out(jsonBody[StaffAuthResult])
      .errorOut(failures)
      .tag(Tags.Auth)
      .summary("Validate the staff session")
      .serverLogic { authorization =>
        authed(authorization)(t => ok(f.validateStaffSession(t)))
      },
    endpoint.post
      .in(base / "auth" / "logout")
      .in(authorization)
      .out(statusCode(StatusCode.NoContent))
      .errorOut(failures)
      .tag(Tags.Auth)
      .summary("Revoke the staff session")
      .serverLogic { authorization =>
        authed(authorization)(t => ok(f.logoutStaff(t)))
      },
    endpoint.get
      .in(base / "dashboard")
      .in(authorization)
      .out(jsonBody[BackofficeDashboardSummary])
      .errorOut(failures)
      .tag(Tags.Dashboard)
      .summary("Operations KPIs")
      .serverLogic { authorization =>
        authed(authorization)(t => ok(f.getDashboardSummary(t)))
      },
    endpoint.post
      .in(base / "orders" / "search")
      .in(authorization)
      .in(jsonBody[OrderFilter])
      .out(jsonBody[List[OrderView]])
      .errorOut(failures)
      .tag(Tags.Orders)
      .summary("Order intake queue (filtered)")
      .serverLogic { (authorization, body) =>
        authed(authorization)(t => ok(f.listOrders(t, body)))
      },
    endpoint.get
      .in(base / "orders" / path[OrderId]("orderId"))
      .in(authorization)
      .out(jsonBody[OrderView])
      .errorOut(failures)
      .tag(Tags.Orders)
      .summary("Order detail")
      .serverLogic { (orderId, authorization) =>
        authed(authorization)(t => ok(f.getOrder(t, orderId)))
      },
    endpoint.post
      .in(base / "orders" / path[OrderId]("orderId") / "accept")
      .in(authorization)
      .in(jsonBody[NoteRequest])
      .out(jsonBody[OrderView])
      .errorOut(failures)
      .tag(Tags.Orders)
      .summary("Accept an order for production")
      .serverLogic { (orderId, authorization, body) =>
        authed(authorization)(t => ok(f.acceptOrder(t, orderId, body.note)))
      },
    endpoint.post
      .in(base / "orders" / path[OrderId]("orderId") / "hold")
      .in(authorization)
      .in(jsonBody[ReasonRequest])
      .out(jsonBody[OrderView])
      .errorOut(failures)
      .tag(Tags.Orders)
      .summary("Put an order on hold")
      .serverLogic { (orderId, authorization, body) =>
        authed(authorization)(t => ok(f.putOrderOnHold(t, orderId, body.reason)))
      },
    endpoint.post
      .in(base / "orders" / path[OrderId]("orderId") / "resume")
      .in(authorization)
      .in(jsonBody[NoteRequest])
      .out(jsonBody[OrderView])
      .errorOut(failures)
      .tag(Tags.Orders)
      .summary("Resume an order from hold")
      .serverLogic { (orderId, authorization, body) =>
        authed(authorization)(t => ok(f.resumeOrderFromHold(t, orderId, body.note)))
      },
    endpoint.post
      .in(base / "orders" / path[OrderId]("orderId") / "advance")
      .in(authorization)
      .in(jsonBody[AdvanceStageRequest])
      .out(jsonBody[OrderView])
      .errorOut(failures)
      .tag(Tags.Orders)
      .summary("Advance the manual stage")
      .serverLogic { (orderId, authorization, body) =>
        authed(authorization)(t => ok(f.advanceOrderStage(t, orderId, body.target, body.note)))
      },
    endpoint.post
      .in(base / "orders" / path[OrderId]("orderId") / "payment" / "confirm")
      .in(authorization)
      .in(jsonBody[NoteRequest])
      .out(jsonBody[OrderView])
      .errorOut(failures)
      .tag(Tags.Orders)
      .summary("Confirm bank transfer")
      .serverLogic { (orderId, authorization, body) =>
        authed(authorization)(t => ok(f.confirmOrderPayment(t, orderId, body.note)))
      },
    endpoint.post
      .in(base / "orders" / path[OrderId]("orderId") / "payment" / "status")
      .in(authorization)
      .in(jsonBody[PaymentStatusRequest])
      .out(jsonBody[OrderView])
      .errorOut(failures)
      .tag(Tags.Orders)
      .summary("Set payment status")
      .serverLogic { (orderId, authorization, body) =>
        authed(authorization)(t => ok(f.markOrderPaymentStatus(t, orderId, body.status, body.note)))
      },
    endpoint.post
      .in(base / "orders" / "line-edits")
      .in(authorization)
      .in(jsonBody[EditOrderLineCmd])
      .out(jsonBody[OrderView])
      .errorOut(failures)
      .tag(Tags.Orders)
      .summary("Edit an order line")
      .serverLogic { (authorization, body) =>
        authed(authorization)(t => ok(f.editOrderLine(t, body)))
      },
    endpoint.post
      .in(base / "orders" / path[OrderId]("orderId") / "cancel")
      .in(authorization)
      .in(jsonBody[ReasonRequest])
      .out(jsonBody[OrderView])
      .errorOut(failures)
      .tag(Tags.Orders)
      .summary("Cancel an order")
      .serverLogic { (orderId, authorization, body) =>
        authed(authorization)(t => ok(f.cancelOrder(t, orderId, body.reason)))
      },
    endpoint.post
      .in(base / "orders" / path[OrderId]("orderId") / "notes")
      .in(authorization)
      .in(jsonBody[TextRequest])
      .out(jsonBody[OrderView])
      .errorOut(failures)
      .tag(Tags.Orders)
      .summary("Add an internal staff note")
      .serverLogic { (orderId, authorization, body) =>
        authed(authorization)(t => ok(f.addOrderInternalNote(t, orderId, body.text)))
      },
    endpoint.post
      .in(base / "uploads")
      .in(authorization)
      .in(jsonBody[BeginUploadRequest])
      .out(statusCode(StatusCode.Created))
      .out(jsonBody[UploadInstruction])
      .errorOut(failures)
      .tag(Tags.Artwork)
      .summary("Announce a file (exact size, checked against the staff limit) and get where to send its bytes")
      .serverLogic { (authorization, body) =>
        authed(authorization)(t =>
          run(
            f.beginUpload(t, body.purpose, body.fileName, body.sizeBytes)
              .map(UploadInstruction.of(_, BackofficeApi.uploadParts))
          )
        )
      },
    endpoint.put
      .in(base / "uploads" / path[UploadId]("uploadId") / "parts" / path[PartNumber]("part"))
      .in(authorization)
      .in(contentLength)
      .in(octets)
      .out(jsonBody[UploadReceipt])
      .errorOut(failures)
      .tag(Tags.Artwork)
      .summary(
        "Send one part (raw application/octet-stream bytes) of a staged upload; the last part completes and verifies it"
      )
      .serverLogic { (uploadId, part, authorization, length, body) =>
        consumingBody(body, length, uploadPartSize)(b =>
          authed(authorization)(t => ok(f.receiveUpload(t, uploadId, part, b).map(UploadReceipt.of)))
        )
      },
    endpoint.get
      .in(base / "orders" / path[OrderId]("orderId") / "artwork")
      .in(authorization)
      .out(jsonBody[List[ArtworkSubmissionView]])
      .errorOut(failures)
      .tag(Tags.Artwork)
      .summary("Artwork of an order")
      .serverLogic { (orderId, authorization) =>
        authed(authorization)(t => ok(f.listOrderArtwork(t, orderId)))
      },
    endpoint.post
      .in(base / "artwork" / path[ArtworkId]("artworkId") / "approve")
      .in(authorization)
      .in(jsonBody[ApproveArtworkRequest])
      .out(jsonBody[ArtworkSubmissionView])
      .errorOut(failures)
      .tag(Tags.Artwork)
      .summary("Approve artwork (optionally overriding preflight failures)")
      .serverLogic { (artworkId, authorization, body) =>
        authed(authorization)(t => ok(f.approveArtwork(t, artworkId, body.overrideFailures)))
      },
    endpoint.post
      .in(base / "artwork" / path[ArtworkId]("artworkId") / "request-changes")
      .in(authorization)
      .in(jsonBody[TextRequest])
      .out(jsonBody[ArtworkSubmissionView])
      .errorOut(failures)
      .tag(Tags.Artwork)
      .summary("Request changes from the customer")
      .serverLogic { (artworkId, authorization, body) =>
        authed(authorization)(t => ok(f.requestArtworkChanges(t, artworkId, body.text)))
      },
    endpoint.post
      .in(base / "artwork" / path[ArtworkId]("artworkId") / "reject")
      .in(authorization)
      .in(jsonBody[ReasonRequest])
      .out(jsonBody[ArtworkSubmissionView])
      .errorOut(failures)
      .tag(Tags.Artwork)
      .summary("Reject artwork")
      .serverLogic { (artworkId, authorization, body) =>
        authed(authorization)(t => ok(f.rejectArtwork(t, artworkId, body.reason)))
      },
    endpoint.post
      .in(base / "orders" / path[OrderId]("orderId") / "artwork" / path[ArtworkId]("artworkId") / "revisions")
      .in(authorization)
      .in(jsonBody[StaffArtworkUploadPayload])
      .out(jsonBody[ArtworkSubmissionView])
      .errorOut(failures)
      .tag(Tags.Artwork)
      .summary("Claim staged uploads as a corrected revision on behalf of the customer")
      .serverLogic { (orderId, artworkId, authorization, body) =>
        authed(authorization)(t => ok(f.uploadStaffArtworkRevision(t, orderId, artworkId, body)))
      },
    endpoint.post
      .in(base / "orders" / path[OrderId]("orderId") / "artwork")
      .in(authorization)
      .in(jsonBody[StaffOrderLineArtworkRequest])
      .out(jsonBody[ArtworkSubmissionView])
      .errorOut(failures)
      .tag(Tags.Artwork)
      .summary("Claim staged uploads as an order line's artwork (or its new revision)")
      .serverLogic { (orderId, authorization, body) =>
        authed(authorization)(t =>
          ok(
            f.uploadStaffOrderLineArtwork(
              t,
              orderId,
              body.lineIndex,
              body.componentKey,
              body.payload
            )
          )
        )
      },
    endpoint.post
      .in(base / "orders" / path[OrderId]("orderId") / "artwork" / path[ArtworkId]("artworkId") / "preflight")
      .in(authorization)
      .out(jsonBody[ArtworkSubmissionView])
      .errorOut(failures)
      .tag(Tags.Artwork)
      .summary("Re-run automated preflight")
      .serverLogic { (orderId, artworkId, authorization) =>
        authed(authorization)(t => ok(f.rerunArtworkPreflight(t, orderId, artworkId)))
      },
    endpoint.get
      .in(base / "catalog")
      .in(authorization)
      .out(jsonBody[ProductCatalog])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Catalog (staff view)")
      .serverLogic { authorization =>
        authed(authorization)(t => ok(f.getCatalog(t)))
      },
    endpoint.get
      .in(base / "catalog" / "ruleset")
      .in(authorization)
      .out(jsonBody[CompatibilityRuleset])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Compatibility ruleset")
      .serverLogic { authorization =>
        authed(authorization)(t => ok(f.getRuleset(t)))
      },
    endpoint.put
      .in(base / "catalog" / "categories")
      .in(authorization)
      .in(jsonBody[ProductCategory])
      .out(jsonBody[ProductCatalog])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Create/update a category")
      .serverLogic { (authorization, body) =>
        authed(authorization)(t => ok(f.upsertCategory(t, body)))
      },
    endpoint.delete
      .in(base / "catalog" / "categories" / path[CategoryId]("id"))
      .in(authorization)
      .out(jsonBody[ProductCatalog])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Delete a category")
      .serverLogic { (id, authorization) =>
        authed(authorization)(t => ok(f.deleteCategory(t, id)))
      },
    endpoint.put
      .in(base / "catalog" / "materials")
      .in(authorization)
      .in(jsonBody[Material])
      .out(jsonBody[ProductCatalog])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Create/update a material")
      .serverLogic { (authorization, body) =>
        authed(authorization)(t => ok(f.upsertMaterial(t, body)))
      },
    endpoint.delete
      .in(base / "catalog" / "materials" / path[MaterialId]("id"))
      .in(authorization)
      .out(jsonBody[ProductCatalog])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Delete a material")
      .serverLogic { (id, authorization) =>
        authed(authorization)(t => ok(f.deleteMaterial(t, id)))
      },
    endpoint.put
      .in(base / "catalog" / "finishes")
      .in(authorization)
      .in(jsonBody[Finish])
      .out(jsonBody[ProductCatalog])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Create/update a finish")
      .serverLogic { (authorization, body) =>
        authed(authorization)(t => ok(f.upsertFinish(t, body)))
      },
    endpoint.delete
      .in(base / "catalog" / "finishes" / path[FinishId]("id"))
      .in(authorization)
      .out(jsonBody[ProductCatalog])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Delete a finish")
      .serverLogic { (id, authorization) =>
        authed(authorization)(t => ok(f.deleteFinish(t, id)))
      },
    endpoint.put
      .in(base / "catalog" / "printing-methods")
      .in(authorization)
      .in(jsonBody[PrintingMethod])
      .out(jsonBody[ProductCatalog])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Create/update a printing method")
      .serverLogic { (authorization, body) =>
        authed(authorization)(t => ok(f.upsertPrintingMethod(t, body)))
      },
    endpoint.delete
      .in(base / "catalog" / "printing-methods" / path[PrintingMethodId]("id"))
      .in(authorization)
      .out(jsonBody[ProductCatalog])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Delete a printing method")
      .serverLogic { (id, authorization) =>
        authed(authorization)(t => ok(f.deletePrintingMethod(t, id)))
      },
    endpoint.put
      .in(base / "catalog" / "showcases")
      .in(authorization)
      .in(jsonBody[ShowcaseListing])
      .out(jsonBody[ProductCatalog])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Create/update a showcase listing")
      .serverLogic { (authorization, body) =>
        authed(authorization)(t => ok(f.upsertShowcaseListing(t, body)))
      },
    endpoint.delete
      .in(base / "catalog" / "showcases" / path[CategoryId]("categoryId"))
      .in(authorization)
      .out(jsonBody[ProductCatalog])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Delete a showcase listing")
      .serverLogic { (categoryId, authorization) =>
        authed(authorization)(t => ok(f.deleteShowcaseListing(t, categoryId)))
      },
    endpoint.put
      .in(base / "catalog" / "rules")
      .in(authorization)
      .in(jsonBody[CompatibilityRule])
      .out(jsonBody[CompatibilityRuleset])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Create/update a rule")
      .serverLogic { (authorization, body) =>
        authed(authorization)(t => ok(f.upsertRule(t, body)))
      },
    endpoint.delete
      .in(base / "catalog" / "rules" / path[RuleId]("id"))
      .in(authorization)
      .out(jsonBody[CompatibilityRuleset])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Delete a rule")
      .serverLogic { (id, authorization) =>
        authed(authorization)(t => ok(f.deleteRule(t, id)))
      },
    endpoint.get
      .in(base / "pricing" / "pricelists")
      .in(authorization)
      .out(jsonBody[List[Pricelist]])
      .errorOut(failures)
      .tag(Tags.Pricing)
      .summary("Pricelists")
      .serverLogic { authorization =>
        authed(authorization)(t => ok(f.listPricelists(t)))
      },
    endpoint.put
      .in(base / "pricing" / "pricelists")
      .in(authorization)
      .in(jsonBody[Pricelist])
      .out(jsonBody[Pricelist])
      .errorOut(failures)
      .tag(Tags.Pricing)
      .summary("Save a pricelist")
      .serverLogic { (authorization, body) =>
        authed(authorization)(t => ok(f.savePricelist(t, body)))
      },
    endpoint.get
      .in(base / "pricing" / "agreements")
      .in(authorization)
      .out(jsonBody[List[CustomerPriceAgreement]])
      .errorOut(failures)
      .tag(Tags.Pricing)
      .summary("B2B agreements")
      .serverLogic { authorization =>
        authed(authorization)(t => ok(f.listAgreements(t)))
      },
    endpoint.put
      .in(base / "pricing" / "agreements")
      .in(authorization)
      .in(jsonBody[CustomerPriceAgreement])
      .out(jsonBody[CustomerPriceAgreement])
      .errorOut(failures)
      .tag(Tags.Pricing)
      .summary("Save an agreement")
      .serverLogic { (authorization, body) =>
        authed(authorization)(t => ok(f.saveAgreement(t, body)))
      },
    endpoint.post
      .in(base / "pricing" / "agreements" / "delete")
      .in(authorization)
      .in(jsonBody[DeleteAgreementRequest])
      .out(statusCode(StatusCode.NoContent))
      .errorOut(failures)
      .tag(Tags.Pricing)
      .summary("Delete an agreement")
      .serverLogic { (authorization, body) =>
        authed(authorization)(t => run(f.deleteAgreement(t, body.target, body.currency)))
      },
    endpoint.get
      .in(base / "pricing" / "promo-codes")
      .in(authorization)
      .out(jsonBody[List[PromoCode]])
      .errorOut(failures)
      .tag(Tags.Pricing)
      .summary("Promo codes")
      .serverLogic { authorization =>
        authed(authorization)(t => ok(f.listPromoCodes(t)))
      },
    endpoint.put
      .in(base / "pricing" / "promo-codes")
      .in(authorization)
      .in(jsonBody[PromoCode])
      .out(jsonBody[PromoCode])
      .errorOut(failures)
      .tag(Tags.Pricing)
      .summary("Save a promo code")
      .serverLogic { (authorization, body) =>
        authed(authorization)(t => ok(f.savePromoCode(t, body)))
      },
    endpoint.post
      .in(base / "pricing" / "promo-codes" / path[DiscountCodeId]("id") / "active")
      .in(authorization)
      .in(jsonBody[ActiveRequest])
      .out(jsonBody[PromoCode])
      .errorOut(failures)
      .tag(Tags.Pricing)
      .summary("Activate/deactivate a promo code")
      .serverLogic { (id, authorization, body) =>
        authed(authorization)(t => ok(f.setPromoCodeActive(t, id, body.active)))
      },
    endpoint.delete
      .in(base / "pricing" / "promo-codes" / path[DiscountCodeId]("id"))
      .in(authorization)
      .out(statusCode(StatusCode.NoContent))
      .errorOut(failures)
      .tag(Tags.Pricing)
      .summary("Delete a promo code")
      .serverLogic { (id, authorization) =>
        authed(authorization)(t => run(f.deletePromoCode(t, id)))
      },
    endpoint.get
      .in(base / "pricing" / "cost-sheets")
      .in(authorization)
      .out(jsonBody[List[ProductionCostSheet]])
      .errorOut(failures)
      .tag(Tags.Pricing)
      .summary("Production cost sheets")
      .serverLogic { authorization =>
        authed(authorization)(t => ok(f.listCostSheets(t)))
      },
    endpoint.put
      .in(base / "pricing" / "cost-sheets")
      .in(authorization)
      .in(jsonBody[ProductionCostSheet])
      .out(jsonBody[ProductionCostSheet])
      .errorOut(failures)
      .tag(Tags.Pricing)
      .summary("Save a cost sheet")
      .serverLogic { (authorization, body) =>
        authed(authorization)(t => ok(f.saveCostSheet(t, body)))
      },
    endpoint.post
      .in(base / "pricing" / "margin-simulation")
      .in(authorization)
      .in(jsonBody[MarginSimulationCmd])
      .out(jsonBody[MarginSimulationResult])
      .errorOut(failures)
      .tag(Tags.Pricing)
      .summary("Live margin simulation")
      .serverLogic { (authorization, body) =>
        authed(authorization)(t => ok(f.simulateMargin(t, body)))
      },
    endpoint.post
      .in(base / "customers" / "search")
      .in(authorization)
      .in(jsonBody[CustomerFilter])
      .out(jsonBody[List[CustomerView]])
      .errorOut(failures)
      .tag(Tags.Customers)
      .summary("Customer directory (filtered)")
      .serverLogic { (authorization, body) =>
        authed(authorization)(t => ok(f.listCustomers(t, body)))
      },
    endpoint.get
      .in(base / "customers" / path[CustomerId]("customerId"))
      .in(authorization)
      .out(jsonBody[CustomerDetailView])
      .errorOut(failures)
      .tag(Tags.Customers)
      .summary("Customer detail with orders & artwork")
      .serverLogic { (customerId, authorization) =>
        authed(authorization)(t => ok(f.getCustomerDetail(t, customerId)))
      },
    endpoint.get
      .in(base / "company-registry" / path[String]("query"))
      .in(authorization)
      .out(jsonBody[RegisteredCompany])
      .errorOut(failures)
      .tag(Tags.Customers)
      .summary("Look a company up in ARES by IČO or legal-entity DIČ (any staff role)")
      .serverLogic { (query, authorization) =>
        authed(authorization)(t => ok(f.lookupCompany(t, query)))
      },
    endpoint.post
      .in(base / "customers")
      .in(authorization)
      .in(jsonBody[RegisterCustomerCmd])
      .out(jsonBody[CustomerView])
      .errorOut(failures)
      .tag(Tags.Customers)
      .summary("Register a customer")
      .serverLogic { (authorization, body) =>
        authed(authorization)(t => ok(f.registerCustomer(t, body)))
      },
    endpoint.post
      .in(base / "customers" / path[CustomerId]("customerId") / "approve")
      .in(authorization)
      .out(jsonBody[CustomerView])
      .errorOut(failures)
      .tag(Tags.Customers)
      .summary("Approve a pending B2B account")
      .serverLogic { (customerId, authorization) =>
        authed(authorization)(t => ok(f.approveCustomer(t, customerId)))
      },
    endpoint.post
      .in(base / "customers" / path[CustomerId]("customerId") / "suspend")
      .in(authorization)
      .in(jsonBody[ReasonRequest])
      .out(jsonBody[CustomerView])
      .errorOut(failures)
      .tag(Tags.Customers)
      .summary("Suspend an account")
      .serverLogic { (customerId, authorization, body) =>
        authed(authorization)(t => ok(f.suspendCustomer(t, customerId, body.reason)))
      },
    endpoint.post
      .in(base / "customers" / path[CustomerId]("customerId") / "deactivate")
      .in(authorization)
      .in(jsonBody[ReasonRequest])
      .out(jsonBody[CustomerView])
      .errorOut(failures)
      .tag(Tags.Customers)
      .summary("Deactivate an account")
      .serverLogic { (customerId, authorization, body) =>
        authed(authorization)(t => ok(f.deactivateCustomer(t, customerId, body.reason)))
      },
    endpoint.post
      .in(base / "customers" / path[CustomerId]("customerId") / "tier")
      .in(authorization)
      .in(jsonBody[TierRequest])
      .out(jsonBody[CustomerView])
      .errorOut(failures)
      .tag(Tags.Customers)
      .summary("Change the commercial tier")
      .serverLogic { (customerId, authorization, body) =>
        authed(authorization)(t => ok(f.changeCustomerTier(t, customerId, body.tier)))
      },
    endpoint.post
      .in(base / "customers" / path[CustomerId]("customerId") / "payment-terms")
      .in(authorization)
      .in(jsonBody[PaymentTerms])
      .out(jsonBody[CustomerView])
      .errorOut(failures)
      .tag(Tags.Customers)
      .summary("Grant net-invoice credit terms")
      .serverLogic { (customerId, authorization, body) =>
        authed(authorization)(t => ok(f.grantCustomerPaymentTerms(t, customerId, body)))
      },
    endpoint.put
      .in(base / "customers" / "profile")
      .in(authorization)
      .in(jsonBody[UpdateCustomerProfileCmd])
      .out(jsonBody[CustomerView])
      .errorOut(failures)
      .tag(Tags.Customers)
      .summary("Update a customer profile")
      .serverLogic { (authorization, body) =>
        authed(authorization)(t => ok(f.updateCustomerProfile(t, body)))
      },
    endpoint.post
      .in(base / "customers" / path[CustomerId]("customerId") / "notes")
      .in(authorization)
      .in(jsonBody[TextRequest])
      .out(jsonBody[CustomerView])
      .errorOut(failures)
      .tag(Tags.Customers)
      .summary("Add an account note")
      .serverLogic { (customerId, authorization, body) =>
        authed(authorization)(t => ok(f.addCustomerNote(t, customerId, body.text)))
      },
    endpoint.get
      .in(base / "staff")
      .in(authorization)
      .out(jsonBody[List[StaffMemberView]])
      .errorOut(failures)
      .tag(Tags.Staff)
      .summary("Staff directory")
      .serverLogic { authorization =>
        authed(authorization)(t => ok(f.listStaffMembers(t)))
      },
    endpoint.post
      .in(base / "staff")
      .in(authorization)
      .in(jsonBody[CreateStaffCmd])
      .out(jsonBody[StaffMemberView])
      .errorOut(failures)
      .tag(Tags.Staff)
      .summary("Create a staff account")
      .serverLogic { (authorization, body) =>
        authed(authorization)(t => ok(f.createStaffMember(t, body)))
      },
    endpoint.put
      .in(base / "staff" / path[EmployeeId]("employeeId") / "roles")
      .in(authorization)
      .in(jsonBody[RolesRequest])
      .out(jsonBody[StaffMemberView])
      .errorOut(failures)
      .tag(Tags.Staff)
      .summary("Change staff roles")
      .serverLogic { (employeeId, authorization, body) =>
        authed(authorization)(t => ok(f.updateStaffRoles(t, employeeId, body.roles)))
      },
    endpoint.post
      .in(base / "staff" / path[EmployeeId]("employeeId") / "active")
      .in(authorization)
      .in(jsonBody[ActiveRequest])
      .out(jsonBody[StaffMemberView])
      .errorOut(failures)
      .tag(Tags.Staff)
      .summary("Activate/deactivate staff")
      .serverLogic { (employeeId, authorization, body) =>
        authed(authorization)(t => ok(f.setStaffActive(t, employeeId, body.active)))
      },
    endpoint.post
      .in(base / "staff" / "password-reset")
      .in(authorization)
      .in(jsonBody[PasswordResetRequest])
      .out(statusCode(StatusCode.NoContent))
      .errorOut(failures)
      .tag(Tags.Staff)
      .summary("Reset a staff password")
      .serverLogic { (authorization, body) =>
        authed(authorization)(t => run(f.resetStaffPassword(t, body.email, body.newPassword)))
      },
    endpoint.get
      .in(base / "settings" / "delivery")
      .in(authorization)
      .out(jsonBody[StoreDeliverySettingsView])
      .errorOut(failures)
      .tag(Tags.Settings)
      .summary("Delivery & bank settings")
      .serverLogic { authorization =>
        authed(authorization)(t => ok(f.getStoreDeliverySettings(t)))
      },
    endpoint.put
      .in(base / "settings" / "pickup-locations")
      .in(authorization)
      .in(jsonBody[ShopPickupLocation])
      .out(jsonBody[List[ShopPickupLocation]])
      .errorOut(failures)
      .tag(Tags.Settings)
      .summary("Save a pickup location")
      .serverLogic { (authorization, body) =>
        authed(authorization)(t => ok(f.upsertPickupLocation(t, body)))
      },
    endpoint.delete
      .in(base / "settings" / "pickup-locations" / path[DeliveryOptionId]("id"))
      .in(authorization)
      .out(jsonBody[List[ShopPickupLocation]])
      .errorOut(failures)
      .tag(Tags.Settings)
      .summary("Delete a pickup location")
      .serverLogic { (id, authorization) =>
        authed(authorization)(t => ok(f.deletePickupLocation(t, id)))
      },
    endpoint.put
      .in(base / "settings" / "couriers")
      .in(authorization)
      .in(jsonBody[CourierServiceOption])
      .out(jsonBody[List[CourierServiceOption]])
      .errorOut(failures)
      .tag(Tags.Settings)
      .summary("Save a courier option")
      .serverLogic { (authorization, body) =>
        authed(authorization)(t => ok(f.upsertCourierOption(t, body)))
      },
    endpoint.delete
      .in(base / "settings" / "couriers" / path[Currency]("currency") / path[DeliveryOptionId]("id"))
      .in(authorization)
      .out(jsonBody[List[CourierServiceOption]])
      .errorOut(failures)
      .tag(Tags.Settings)
      .summary("Delete a courier option")
      .serverLogic { (currency, id, authorization) =>
        authed(authorization)(t => ok(f.deleteCourierOption(t, currency, id)))
      },
    endpoint.put
      .in(base / "settings" / "bank-accounts" / path[Currency]("currency"))
      .in(authorization)
      .in(jsonBody[BankAccountConfig])
      .out(jsonBody[Map[Currency, BankAccountConfig]])
      .errorOut(failures)
      .tag(Tags.Settings)
      .summary("Save the bank account for a currency")
      .serverLogic { (currency, authorization, body) =>
        authed(authorization)(t => ok(f.upsertBankAccount(t, currency, body)))
      },
    endpoint.get
      .in(base / "production-profiles")
      .in(authorization)
      .out(jsonBody[List[ProductionProfile]])
      .errorOut(failures)
      .tag(Tags.Production)
      .summary("List available multi-RIP manufacturing output profiles")
      .serverLogic { authorization =>
        authed(authorization)(t => ok(f.listProductionProfiles(t)))
      },
    endpoint.get
      .in(base / "orders" / path[OrderId]("orderId") / "design-snapshots")
      .in(authorization)
      .out(jsonBody[List[DesignSnapshot]])
      .errorOut(failures)
      .tag(Tags.Production)
      .summary("List frozen Design Studio snapshots attached to an order")
      .serverLogic { (orderId, authorization) =>
        authed(authorization)(t => ok(f.listOrderDesignSnapshots(t, orderId)))
      },
    endpoint.get
      .in(base / "orders" / path[OrderId]("orderId") / "production-outputs")
      .in(authorization)
      .out(jsonBody[List[ProductionOutput]])
      .errorOut(failures)
      .tag(Tags.Production)
      .summary("List generated manufacturing PDF outputs for an order")
      .serverLogic { (orderId, authorization) =>
        authed(authorization)(t => ok(f.listOrderProductionOutputs(t, orderId)))
      },
    endpoint.post
      .in(base / "orders" / path[OrderId]("orderId") / "production-outputs")
      .in(authorization)
      .in(jsonBody[GenerateProductionPdfRequest])
      .out(jsonBody[ProductionOutput])
      .errorOut(failures)
      .tag(Tags.Production)
      .summary("Generate manufacturing PDF(s) for a frozen order design snapshot using a target RIP profile")
      .serverLogic { (orderId, authorization, body) =>
        val r = body
        authed(authorization)(t => ok(f.generateProductionPdf(t, orderId, r.snapshotId, r.profileId)))
      },
    endpoint.get
      .in(
        base / "production-outputs" / path[ProductionOutputId]("outputId") / "files" / path[ProductionFileRole]("role")
      )
      .in(authorization)
      .out(headers)
      .out(octets)
      .errorOut(failures)
      .tag(Tags.Production)
      .summary("Download a generated manufacturing PDF file (staff-only, authenticated)")
      .serverLogic { (outputId, role, authorization) =>
        authed(authorization)(t =>
          run(f.downloadProductionFile(t, outputId, role).map { case (file, content) =>
            val fileName = file.fileName.value.replaceAll("[^A-Za-z0-9._-]", "_")
            val headers  = List(
              Header("Content-Type", content.info.contentType.value),
              Header("Content-Disposition", s"""attachment; filename="$fileName""""),
              Header("X-Content-Type-Options", "nosniff"),
              Header("Cache-Control", "private, no-store")
            )
            (headers, content.body)
          })
        )
      }
  )

object BackofficeRoutes:
  private[http] val base: EndpointInput[Unit] = api / "admin"

  private val failures = errorOutput[BackofficeError]

  private type PathCodec[A] = Codec[String, A, CodecFormat.TextPlain]
  private given PathCodec[OrderId]            = opaqueCodec(OrderId(_), _.value)
  private given PathCodec[ArtworkId]          = opaqueCodec(ArtworkId(_), _.value)
  private given PathCodec[UploadId]           = opaqueCodec(UploadId(_), _.value)
  private given PathCodec[PartNumber]         = opaqueCodec(PartNumber.parse, _.value.toString)
  private given PathCodec[CategoryId]         = opaqueCodec(CategoryId(_), _.value)
  private given PathCodec[MaterialId]         = opaqueCodec(MaterialId(_), _.value)
  private given PathCodec[FinishId]           = opaqueCodec(FinishId(_), _.value)
  private given PathCodec[PrintingMethodId]   = opaqueCodec(PrintingMethodId(_), _.value)
  private given PathCodec[RuleId]             = opaqueCodec(RuleId(_), _.value)
  private given PathCodec[DiscountCodeId]     = opaqueCodec(DiscountCodeId(_), _.value)
  private given PathCodec[CustomerId]         = opaqueCodec(CustomerId(_), _.value)
  private given PathCodec[EmployeeId]         = opaqueCodec(EmployeeId(_), _.value)
  private given PathCodec[DeliveryOptionId]   = opaqueCodec(DeliveryOptionId(_), _.value)
  private given PathCodec[ProductionOutputId] = opaqueCodec(ProductionOutputId(_), _.value)
  private given PathCodec[ProductionFileRole] = enumCodec(ProductionFileRole.values)
  private given PathCodec[Currency]           = enumCodec(Currency.values)

  /** Public constructor for composition roots: endpoints over any `BackofficeFacade`. */
  def apply(facade: BackofficeFacade, uploadPartSize: ByteSize): BackofficeRoutes =
    new BackofficeRoutes(facade, uploadPartSize)
