package mpbuilder.backoffice
package http

import api.*
import api.BackofficeApi.Tags
import api.BackofficeApiCodecs.given
import api.BackofficeApiSchemas.given
import zio.*
import zio.http.*
import zio.http.codec.*
import zio.http.endpoint.{AuthType, Endpoint}
import mpbuilder.api.ApiConventions
import mpbuilder.api.server.ApiServer.*
import mpbuilder.api.server.ApiServer.Failure
import mpbuilder.api.server.ApiServer.given
import mpbuilder.api.{BeginUploadRequest, UploadInstruction, UploadReceipt}
import mpbuilder.artwork.{ArtworkSubmissionView, PartNumber, UploadId}
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.pricing.*
import mpbuilder.shared.*

/** Inbound HTTP adapter: zio-http endpoints for `/api/v1/admin`, bound to `BackofficeFacade`.
  * Every route except login requires `Authorization: Bearer <staff SessionToken>`; role checks
  * (Operator / Prepress / Manager / Admin) are enforced by the facade.
  */
final class BackofficeRoutes private[backoffice] (
    f: BackofficeFacade,
    /** Applied to the upload routes — announcing a file and receiving its parts (rate limiting). */
    uploadLimit: HandlerAspect[Any, Unit],
    /** Size of upload parts (`ArtworkStoragePolicy.uploadPartSize`): the most of a refused part's body read to drop. */
    uploadPartSize: ByteSize
):
  import BackofficeRoutes.*

  private val registry = RouteRegistry[BackofficeError]
  import registry.{route, withErrors}

  extension [P, I, O, A <: AuthType](ep: Endpoint[P, I, ZNothing, O, A])
    private def apiErrors: Endpoint[P, I, Failure[BackofficeError], O, A] = withErrors(ep)

  private def fail(e: BackofficeError): Failure[BackofficeError] = Failure.of(e, e.message)

  private def run[A](v: IO[BackofficeError, A]): IO[Failure[BackofficeError], A] = v.mapError(fail)

  private def ok[A](v: IO[BackofficeError, A]): IO[Failure[BackofficeError], A] = run(v)

  /** Resolves the bearer token (401 `Unauthenticated` when absent) before running `f`. */
  private def authed[A](header: Option[String])(
      f: SessionToken => IO[Failure[BackofficeError], A]
  ): IO[Failure[BackofficeError], A] =
    bearerToken(header) match
      case Some(token) => f(token)
      case None        => ZIO.fail(fail(BackofficeError.Unauthenticated()))

  /** Every backoffice route; [[endpoints]] lists the documented ones (for OpenAPI). */
  lazy val routes: Routes[Any, Nothing] =
    (authRoutes ++ dashboardRoutes ++ ordersRoutes ++ uploadRoutes ++ artworkRoutes ++ productionRoutes ++
      catalogRoutes ++ pricingRoutes ++ customersRoutes ++ staffRoutes ++ settingsRoutes).reduce(_ ++ _)

  def endpoints: List[Endpoint[?, ?, ?, ?, ?]] =
    val _ = routes
    registry.endpoints

  private def authRoutes: Seq[Routes[Any, Nothing]] = Seq(
    route(
      Endpoint(Method.POST / base / "auth" / "login")
        .in[StaffLoginRequest]
        .out[StaffAuthResult]
        .apiErrors
        .doc(Tags.Auth, "Staff password login")
    ) { body =>
      ok(f.loginStaff(body.email, body.password))
    },
    route(
      Endpoint(Method.GET / base / "auth" / "session")
        .header(authorizationHeader)
        .out[StaffAuthResult]
        .apiErrors
        .doc(Tags.Auth, "Validate the staff session")
    ) { authorization =>
      authed(authorization)(t => ok(f.validateStaffSession(t)))
    },
    route(
      Endpoint(Method.POST / base / "auth" / "logout")
        .header(authorizationHeader)
        .out[Unit](Status.NoContent)
        .apiErrors
        .doc(Tags.Auth, "Revoke the staff session")
    ) { authorization =>
      authed(authorization)(t => run(f.logoutStaff(t)).unit)
    }
  )

  private def dashboardRoutes: Seq[Routes[Any, Nothing]] = Seq(
    route(
      Endpoint(Method.GET / base / "dashboard")
        .header(authorizationHeader)
        .out[BackofficeDashboardSummary]
        .apiErrors
        .doc(Tags.Dashboard, "Operations KPIs")
    ) { authorization =>
      authed(authorization)(t => ok(f.getDashboardSummary(t)))
    }
  )

  private def ordersRoutes: Seq[Routes[Any, Nothing]] = Seq(
    route(
      Endpoint(Method.POST / base / "orders" / "search")
        .header(authorizationHeader)
        .in[OrderFilter]
        .out[List[OrderView]]
        .apiErrors
        .doc(Tags.Orders, "Order intake queue (filtered)")
    ) { (authorization, body) =>
      authed(authorization)(t => ok(f.listOrders(t, body)))
    },
    route(
      Endpoint(Method.GET / base / "orders" / cap[OrderId]("orderId"))
        .header(authorizationHeader)
        .out[OrderView]
        .apiErrors
        .doc(Tags.Orders, "Order detail")
    ) { (orderId, authorization) =>
      authed(authorization)(t => ok(f.getOrder(t, orderId)))
    },
    route(
      Endpoint(Method.POST / base / "orders" / cap[OrderId]("orderId") / "accept")
        .header(authorizationHeader)
        .in[NoteRequest]
        .out[OrderView]
        .apiErrors
        .doc(Tags.Orders, "Accept an order for production")
    ) { (orderId, authorization, body) =>
      authed(authorization)(t => ok(f.acceptOrder(t, orderId, body.note)))
    },
    route(
      Endpoint(Method.POST / base / "orders" / cap[OrderId]("orderId") / "hold")
        .header(authorizationHeader)
        .in[ReasonRequest]
        .out[OrderView]
        .apiErrors
        .doc(Tags.Orders, "Put an order on hold")
    ) { (orderId, authorization, body) =>
      authed(authorization)(t => ok(f.putOrderOnHold(t, orderId, body.reason)))
    },
    route(
      Endpoint(Method.POST / base / "orders" / cap[OrderId]("orderId") / "resume")
        .header(authorizationHeader)
        .in[NoteRequest]
        .out[OrderView]
        .apiErrors
        .doc(Tags.Orders, "Resume an order from hold")
    ) { (orderId, authorization, body) =>
      authed(authorization)(t => ok(f.resumeOrderFromHold(t, orderId, body.note)))
    },
    route(
      Endpoint(Method.POST / base / "orders" / cap[OrderId]("orderId") / "advance")
        .header(authorizationHeader)
        .in[AdvanceStageRequest]
        .out[OrderView]
        .apiErrors
        .doc(Tags.Orders, "Advance the manual stage")
    ) { (orderId, authorization, body) =>
      authed(authorization)(t => ok(f.advanceOrderStage(t, orderId, body.target, body.note)))
    },
    route(
      Endpoint(Method.POST / base / "orders" / cap[OrderId]("orderId") / "payment" / "confirm")
        .header(authorizationHeader)
        .in[NoteRequest]
        .out[OrderView]
        .apiErrors
        .doc(Tags.Orders, "Confirm bank transfer")
    ) { (orderId, authorization, body) =>
      authed(authorization)(t => ok(f.confirmOrderPayment(t, orderId, body.note)))
    },
    route(
      Endpoint(Method.POST / base / "orders" / cap[OrderId]("orderId") / "payment" / "status")
        .header(authorizationHeader)
        .in[PaymentStatusRequest]
        .out[OrderView]
        .apiErrors
        .doc(Tags.Orders, "Set payment status")
    ) { (orderId, authorization, body) =>
      authed(authorization)(t => ok(f.markOrderPaymentStatus(t, orderId, body.status, body.note)))
    },
    route(
      Endpoint(Method.POST / base / "orders" / "line-edits")
        .header(authorizationHeader)
        .in[EditOrderLineCmd]
        .out[OrderView]
        .apiErrors
        .doc(Tags.Orders, "Edit an order line")
    ) { (authorization, body) =>
      authed(authorization)(t => ok(f.editOrderLine(t, body)))
    },
    route(
      Endpoint(Method.POST / base / "orders" / cap[OrderId]("orderId") / "cancel")
        .header(authorizationHeader)
        .in[ReasonRequest]
        .out[OrderView]
        .apiErrors
        .doc(Tags.Orders, "Cancel an order")
    ) { (orderId, authorization, body) =>
      authed(authorization)(t => ok(f.cancelOrder(t, orderId, body.reason)))
    },
    route(
      Endpoint(Method.POST / base / "orders" / cap[OrderId]("orderId") / "notes")
        .header(authorizationHeader)
        .in[TextRequest]
        .out[OrderView]
        .apiErrors
        .doc(Tags.Orders, "Add an internal staff note")
    ) { (orderId, authorization, body) =>
      authed(authorization)(t => ok(f.addOrderInternalNote(t, orderId, body.text)))
    }
  )

  private def uploadRoutes: Seq[Routes[Any, Nothing]] = Seq(
    (route(
      Endpoint(Method.POST / base / "uploads")
        .header(authorizationHeader)
        .in[BeginUploadRequest]
        .out[UploadInstruction](Status.Created)
        .apiErrors
        .doc(
          Tags.Artwork,
          "Announce a file (exact size, checked against the staff limit) and get where to send its bytes"
        )
    ) { (authorization, body) =>
      val r = body
      authed(authorization) { t =>
        run(f.beginUpload(t, r.purpose, r.fileName, r.sizeBytes))
          .map(ticket => (UploadInstruction.of(ticket, BackofficeApi.uploadParts)))
      }
    }) @@ uploadLimit,
    (route(
      Endpoint(Method.PUT / base / "uploads" / cap[UploadId]("uploadId") / "parts" / cap[PartNumber]("part"))
        .header(authorizationHeader)
        .inStream[Chunk[Byte]](using octets, summon)
        .out[UploadReceipt]
        .apiErrors
        .doc(
          Tags.Artwork,
          "Send one part (raw application/octet-stream bytes) of a staged upload; the last part completes and verifies it"
        )
    ) { (uploadId, part, authorization, body) =>
      consumingBody(body, uploadPartSize) { body =>
        authed(authorization)(t => ok(f.receiveUpload(t, uploadId, part, body).map(UploadReceipt.of)))
      }
    }) @@ uploadLimit
  )

  private def artworkRoutes: Seq[Routes[Any, Nothing]] = Seq(
    route(
      Endpoint(Method.GET / base / "orders" / cap[OrderId]("orderId") / "artwork")
        .header(authorizationHeader)
        .out[List[ArtworkSubmissionView]]
        .apiErrors
        .doc(Tags.Artwork, "Artwork of an order")
    ) { (orderId, authorization) =>
      authed(authorization)(t => ok(f.listOrderArtwork(t, orderId)))
    },
    route(
      Endpoint(Method.POST / base / "artwork" / cap[ArtworkId]("artworkId") / "approve")
        .header(authorizationHeader)
        .in[ApproveArtworkRequest]
        .out[ArtworkSubmissionView]
        .apiErrors
        .doc(Tags.Artwork, "Approve artwork (optionally overriding preflight failures)")
    ) { (artworkId, authorization, body) =>
      authed(authorization)(t => ok(f.approveArtwork(t, artworkId, body.overrideFailures)))
    },
    route(
      Endpoint(Method.POST / base / "artwork" / cap[ArtworkId]("artworkId") / "request-changes")
        .header(authorizationHeader)
        .in[TextRequest]
        .out[ArtworkSubmissionView]
        .apiErrors
        .doc(Tags.Artwork, "Request changes from the customer")
    ) { (artworkId, authorization, body) =>
      authed(authorization)(t => ok(f.requestArtworkChanges(t, artworkId, body.text)))
    },
    route(
      Endpoint(Method.POST / base / "artwork" / cap[ArtworkId]("artworkId") / "reject")
        .header(authorizationHeader)
        .in[ReasonRequest]
        .out[ArtworkSubmissionView]
        .apiErrors
        .doc(Tags.Artwork, "Reject artwork")
    ) { (artworkId, authorization, body) =>
      authed(authorization)(t => ok(f.rejectArtwork(t, artworkId, body.reason)))
    },
    route(
      Endpoint(
        Method.POST /
          base / "orders" / cap[OrderId]("orderId") / "artwork" / cap[ArtworkId]("artworkId") / "revisions"
      )
        .header(authorizationHeader)
        .in[StaffArtworkUploadPayload]
        .out[ArtworkSubmissionView]
        .apiErrors
        .doc(Tags.Artwork, "Claim staged uploads as a corrected revision on behalf of the customer")
    ) { (orderId, artworkId, authorization, body) =>
      authed(authorization)(t => ok(f.uploadStaffArtworkRevision(t, orderId, artworkId, body)))
    },
    route(
      Endpoint(Method.POST / base / "orders" / cap[OrderId]("orderId") / "artwork")
        .header(authorizationHeader)
        .in[StaffOrderLineArtworkRequest]
        .out[ArtworkSubmissionView]
        .apiErrors
        .doc(Tags.Artwork, "Claim staged uploads as an order line's artwork (or its new revision)")
    ) { (orderId, authorization, body) =>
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
    route(
      Endpoint(
        Method.POST /
          base / "orders" / cap[OrderId]("orderId") / "artwork" / cap[ArtworkId]("artworkId") / "preflight"
      )
        .header(authorizationHeader)
        .out[ArtworkSubmissionView]
        .apiErrors
        .doc(Tags.Artwork, "Re-run automated preflight")
    ) { (orderId, artworkId, authorization) =>
      authed(authorization)(t => ok(f.rerunArtworkPreflight(t, orderId, artworkId)))
    }
  )

  private def catalogRoutes: Seq[Routes[Any, Nothing]] = Seq(
    route(
      Endpoint(Method.GET / base / "catalog")
        .header(authorizationHeader)
        .out[ProductCatalog]
        .apiErrors
        .doc(Tags.Catalog, "Catalog (staff view)")
    ) { authorization =>
      authed(authorization)(t => ok(f.getCatalog(t)))
    },
    route(
      Endpoint(Method.GET / base / "catalog" / "ruleset")
        .header(authorizationHeader)
        .out[CompatibilityRuleset]
        .apiErrors
        .doc(Tags.Catalog, "Compatibility ruleset")
    ) { authorization =>
      authed(authorization)(t => ok(f.getRuleset(t)))
    },
    route(
      Endpoint(Method.PUT / base / "catalog" / "categories")
        .header(authorizationHeader)
        .in[ProductCategory]
        .out[ProductCatalog]
        .apiErrors
        .doc(Tags.Catalog, "Create/update a category")
    ) { (authorization, body) =>
      authed(authorization)(t => ok(f.upsertCategory(t, body)))
    },
    route(
      Endpoint(Method.DELETE / base / "catalog" / "categories" / cap[CategoryId]("id"))
        .header(authorizationHeader)
        .out[ProductCatalog]
        .apiErrors
        .doc(Tags.Catalog, "Delete a category")
    ) { (id, authorization) =>
      authed(authorization)(t => ok(f.deleteCategory(t, id)))
    },
    route(
      Endpoint(Method.PUT / base / "catalog" / "materials")
        .header(authorizationHeader)
        .in[Material]
        .out[ProductCatalog]
        .apiErrors
        .doc(Tags.Catalog, "Create/update a material")
    ) { (authorization, body) =>
      authed(authorization)(t => ok(f.upsertMaterial(t, body)))
    },
    route(
      Endpoint(Method.DELETE / base / "catalog" / "materials" / cap[MaterialId]("id"))
        .header(authorizationHeader)
        .out[ProductCatalog]
        .apiErrors
        .doc(Tags.Catalog, "Delete a material")
    ) { (id, authorization) =>
      authed(authorization)(t => ok(f.deleteMaterial(t, id)))
    },
    route(
      Endpoint(Method.PUT / base / "catalog" / "finishes")
        .header(authorizationHeader)
        .in[Finish]
        .out[ProductCatalog]
        .apiErrors
        .doc(Tags.Catalog, "Create/update a finish")
    ) { (authorization, body) =>
      authed(authorization)(t => ok(f.upsertFinish(t, body)))
    },
    route(
      Endpoint(Method.DELETE / base / "catalog" / "finishes" / cap[FinishId]("id"))
        .header(authorizationHeader)
        .out[ProductCatalog]
        .apiErrors
        .doc(Tags.Catalog, "Delete a finish")
    ) { (id, authorization) =>
      authed(authorization)(t => ok(f.deleteFinish(t, id)))
    },
    route(
      Endpoint(Method.PUT / base / "catalog" / "printing-methods")
        .header(authorizationHeader)
        .in[PrintingMethod]
        .out[ProductCatalog]
        .apiErrors
        .doc(Tags.Catalog, "Create/update a printing method")
    ) { (authorization, body) =>
      authed(authorization)(t => ok(f.upsertPrintingMethod(t, body)))
    },
    route(
      Endpoint(Method.DELETE / base / "catalog" / "printing-methods" / cap[PrintingMethodId]("id"))
        .header(authorizationHeader)
        .out[ProductCatalog]
        .apiErrors
        .doc(Tags.Catalog, "Delete a printing method")
    ) { (id, authorization) =>
      authed(authorization)(t => ok(f.deletePrintingMethod(t, id)))
    },
    route(
      Endpoint(Method.PUT / base / "catalog" / "showcases")
        .header(authorizationHeader)
        .in[ShowcaseListing]
        .out[ProductCatalog]
        .apiErrors
        .doc(Tags.Catalog, "Create/update a showcase listing")
    ) { (authorization, body) =>
      authed(authorization)(t => ok(f.upsertShowcaseListing(t, body)))
    },
    route(
      Endpoint(Method.DELETE / base / "catalog" / "showcases" / cap[CategoryId]("categoryId"))
        .header(authorizationHeader)
        .out[ProductCatalog]
        .apiErrors
        .doc(Tags.Catalog, "Delete a showcase listing")
    ) { (categoryId, authorization) =>
      authed(authorization)(t => ok(f.deleteShowcaseListing(t, categoryId)))
    },
    route(
      Endpoint(Method.PUT / base / "catalog" / "rules")
        .header(authorizationHeader)
        .in[CompatibilityRule]
        .out[CompatibilityRuleset]
        .apiErrors
        .doc(Tags.Catalog, "Create/update a rule")
    ) { (authorization, body) =>
      authed(authorization)(t => ok(f.upsertRule(t, body)))
    },
    route(
      Endpoint(Method.DELETE / base / "catalog" / "rules" / cap[RuleId]("id"))
        .header(authorizationHeader)
        .out[CompatibilityRuleset]
        .apiErrors
        .doc(Tags.Catalog, "Delete a rule")
    ) { (id, authorization) =>
      authed(authorization)(t => ok(f.deleteRule(t, id)))
    }
  )

  private def pricingRoutes: Seq[Routes[Any, Nothing]] = Seq(
    route(
      Endpoint(Method.GET / base / "pricing" / "pricelists")
        .header(authorizationHeader)
        .out[List[Pricelist]]
        .apiErrors
        .doc(Tags.Pricing, "Pricelists")
    ) { authorization =>
      authed(authorization)(t => ok(f.listPricelists(t)))
    },
    route(
      Endpoint(Method.PUT / base / "pricing" / "pricelists")
        .header(authorizationHeader)
        .in[Pricelist]
        .out[Pricelist]
        .apiErrors
        .doc(Tags.Pricing, "Save a pricelist")
    ) { (authorization, body) =>
      authed(authorization)(t => ok(f.savePricelist(t, body)))
    },
    route(
      Endpoint(Method.GET / base / "pricing" / "agreements")
        .header(authorizationHeader)
        .out[List[CustomerPriceAgreement]]
        .apiErrors
        .doc(Tags.Pricing, "B2B agreements")
    ) { authorization =>
      authed(authorization)(t => ok(f.listAgreements(t)))
    },
    route(
      Endpoint(Method.PUT / base / "pricing" / "agreements")
        .header(authorizationHeader)
        .in[CustomerPriceAgreement]
        .out[CustomerPriceAgreement]
        .apiErrors
        .doc(Tags.Pricing, "Save an agreement")
    ) { (authorization, body) =>
      authed(authorization)(t => ok(f.saveAgreement(t, body)))
    },
    route(
      Endpoint(Method.POST / base / "pricing" / "agreements" / "delete")
        .header(authorizationHeader)
        .in[DeleteAgreementRequest]
        .out[Unit](Status.NoContent)
        .apiErrors
        .doc(Tags.Pricing, "Delete an agreement")
    ) { (authorization, body) =>
      authed(authorization)(t => run(f.deleteAgreement(t, body.target, body.currency)).unit)
    },
    route(
      Endpoint(Method.GET / base / "pricing" / "promo-codes")
        .header(authorizationHeader)
        .out[List[PromoCode]]
        .apiErrors
        .doc(Tags.Pricing, "Promo codes")
    ) { authorization =>
      authed(authorization)(t => ok(f.listPromoCodes(t)))
    },
    route(
      Endpoint(Method.PUT / base / "pricing" / "promo-codes")
        .header(authorizationHeader)
        .in[PromoCode]
        .out[PromoCode]
        .apiErrors
        .doc(Tags.Pricing, "Save a promo code")
    ) { (authorization, body) =>
      authed(authorization)(t => ok(f.savePromoCode(t, body)))
    },
    route(
      Endpoint(Method.POST / base / "pricing" / "promo-codes" / cap[DiscountCodeId]("id") / "active")
        .header(authorizationHeader)
        .in[ActiveRequest]
        .out[PromoCode]
        .apiErrors
        .doc(Tags.Pricing, "Activate/deactivate a promo code")
    ) { (id, authorization, body) =>
      authed(authorization)(t => ok(f.setPromoCodeActive(t, id, body.active)))
    },
    route(
      Endpoint(Method.DELETE / base / "pricing" / "promo-codes" / cap[DiscountCodeId]("id"))
        .header(authorizationHeader)
        .out[Unit](Status.NoContent)
        .apiErrors
        .doc(Tags.Pricing, "Delete a promo code")
    ) { (id, authorization) =>
      authed(authorization)(t => run(f.deletePromoCode(t, id)).unit)
    },
    route(
      Endpoint(Method.GET / base / "pricing" / "cost-sheets")
        .header(authorizationHeader)
        .out[List[ProductionCostSheet]]
        .apiErrors
        .doc(Tags.Pricing, "Production cost sheets")
    ) { authorization =>
      authed(authorization)(t => ok(f.listCostSheets(t)))
    },
    route(
      Endpoint(Method.PUT / base / "pricing" / "cost-sheets")
        .header(authorizationHeader)
        .in[ProductionCostSheet]
        .out[ProductionCostSheet]
        .apiErrors
        .doc(Tags.Pricing, "Save a cost sheet")
    ) { (authorization, body) =>
      authed(authorization)(t => ok(f.saveCostSheet(t, body)))
    },
    route(
      Endpoint(Method.POST / base / "pricing" / "margin-simulation")
        .header(authorizationHeader)
        .in[MarginSimulationCmd]
        .out[MarginSimulationResult]
        .apiErrors
        .doc(Tags.Pricing, "Live margin simulation")
    ) { (authorization, body) =>
      authed(authorization)(t => ok(f.simulateMargin(t, body)))
    }
  )

  private def customersRoutes: Seq[Routes[Any, Nothing]] = Seq(
    route(
      Endpoint(Method.POST / base / "customers" / "search")
        .header(authorizationHeader)
        .in[CustomerFilter]
        .out[List[CustomerView]]
        .apiErrors
        .doc(Tags.Customers, "Customer directory (filtered)")
    ) { (authorization, body) =>
      authed(authorization)(t => ok(f.listCustomers(t, body)))
    },
    route(
      Endpoint(Method.GET / base / "customers" / cap[CustomerId]("customerId"))
        .header(authorizationHeader)
        .out[CustomerDetailView]
        .apiErrors
        .doc(Tags.Customers, "Customer detail with orders & artwork")
    ) { (customerId, authorization) =>
      authed(authorization)(t => ok(f.getCustomerDetail(t, customerId)))
    },
    route(
      Endpoint(Method.GET / base / "company-registry" / cap[String]("query"))
        .header(authorizationHeader)
        .out[RegisteredCompany]
        .apiErrors
        .doc(Tags.Customers, "Look a company up in ARES by IČO or legal-entity DIČ (any staff role)")
    ) { (query, authorization) =>
      authed(authorization)(t => ok(f.lookupCompany(t, query)))
    },
    route(
      Endpoint(Method.POST / base / "customers")
        .header(authorizationHeader)
        .in[RegisterCustomerCmd]
        .out[CustomerView]
        .apiErrors
        .doc(Tags.Customers, "Register a customer")
    ) { (authorization, body) =>
      authed(authorization)(t => ok(f.registerCustomer(t, body)))
    },
    route(
      Endpoint(Method.POST / base / "customers" / cap[CustomerId]("customerId") / "approve")
        .header(authorizationHeader)
        .out[CustomerView]
        .apiErrors
        .doc(Tags.Customers, "Approve a pending B2B account")
    ) { (customerId, authorization) =>
      authed(authorization)(t => ok(f.approveCustomer(t, customerId)))
    },
    route(
      Endpoint(Method.POST / base / "customers" / cap[CustomerId]("customerId") / "suspend")
        .header(authorizationHeader)
        .in[ReasonRequest]
        .out[CustomerView]
        .apiErrors
        .doc(Tags.Customers, "Suspend an account")
    ) { (customerId, authorization, body) =>
      authed(authorization)(t => ok(f.suspendCustomer(t, customerId, body.reason)))
    },
    route(
      Endpoint(Method.POST / base / "customers" / cap[CustomerId]("customerId") / "deactivate")
        .header(authorizationHeader)
        .in[ReasonRequest]
        .out[CustomerView]
        .apiErrors
        .doc(Tags.Customers, "Deactivate an account")
    ) { (customerId, authorization, body) =>
      authed(authorization)(t => ok(f.deactivateCustomer(t, customerId, body.reason)))
    },
    route(
      Endpoint(Method.POST / base / "customers" / cap[CustomerId]("customerId") / "tier")
        .header(authorizationHeader)
        .in[TierRequest]
        .out[CustomerView]
        .apiErrors
        .doc(Tags.Customers, "Change the commercial tier")
    ) { (customerId, authorization, body) =>
      authed(authorization)(t => ok(f.changeCustomerTier(t, customerId, body.tier)))
    },
    route(
      Endpoint(Method.POST / base / "customers" / cap[CustomerId]("customerId") / "payment-terms")
        .header(authorizationHeader)
        .in[PaymentTerms]
        .out[CustomerView]
        .apiErrors
        .doc(Tags.Customers, "Grant net-invoice credit terms")
    ) { (customerId, authorization, body) =>
      authed(authorization)(t => ok(f.grantCustomerPaymentTerms(t, customerId, body)))
    },
    route(
      Endpoint(Method.PUT / base / "customers" / "profile")
        .header(authorizationHeader)
        .in[UpdateCustomerProfileCmd]
        .out[CustomerView]
        .apiErrors
        .doc(Tags.Customers, "Update a customer profile")
    ) { (authorization, body) =>
      authed(authorization)(t => ok(f.updateCustomerProfile(t, body)))
    },
    route(
      Endpoint(Method.POST / base / "customers" / cap[CustomerId]("customerId") / "notes")
        .header(authorizationHeader)
        .in[TextRequest]
        .out[CustomerView]
        .apiErrors
        .doc(Tags.Customers, "Add an account note")
    ) { (customerId, authorization, body) =>
      authed(authorization)(t => ok(f.addCustomerNote(t, customerId, body.text)))
    }
  )

  private def staffRoutes: Seq[Routes[Any, Nothing]] = Seq(
    route(
      Endpoint(Method.GET / base / "staff")
        .header(authorizationHeader)
        .out[List[StaffMemberView]]
        .apiErrors
        .doc(Tags.Staff, "Staff directory")
    ) { authorization =>
      authed(authorization)(t => ok(f.listStaffMembers(t)))
    },
    route(
      Endpoint(Method.POST / base / "staff")
        .header(authorizationHeader)
        .in[CreateStaffCmd]
        .out[StaffMemberView]
        .apiErrors
        .doc(Tags.Staff, "Create a staff account")
    ) { (authorization, body) =>
      authed(authorization)(t => ok(f.createStaffMember(t, body)))
    },
    route(
      Endpoint(Method.PUT / base / "staff" / cap[EmployeeId]("employeeId") / "roles")
        .header(authorizationHeader)
        .in[RolesRequest]
        .out[StaffMemberView]
        .apiErrors
        .doc(Tags.Staff, "Change staff roles")
    ) { (employeeId, authorization, body) =>
      authed(authorization)(t => ok(f.updateStaffRoles(t, employeeId, body.roles)))
    },
    route(
      Endpoint(Method.POST / base / "staff" / cap[EmployeeId]("employeeId") / "active")
        .header(authorizationHeader)
        .in[ActiveRequest]
        .out[StaffMemberView]
        .apiErrors
        .doc(Tags.Staff, "Activate/deactivate staff")
    ) { (employeeId, authorization, body) =>
      authed(authorization)(t => ok(f.setStaffActive(t, employeeId, body.active)))
    },
    route(
      Endpoint(Method.POST / base / "staff" / "password-reset")
        .header(authorizationHeader)
        .in[PasswordResetRequest]
        .out[Unit](Status.NoContent)
        .apiErrors
        .doc(Tags.Staff, "Reset a staff password")
    ) { (authorization, body) =>
      authed(authorization)(t => run(f.resetStaffPassword(t, body.email, body.newPassword)).unit)
    }
  )

  private def settingsRoutes: Seq[Routes[Any, Nothing]] = Seq(
    route(
      Endpoint(Method.GET / base / "settings" / "delivery")
        .header(authorizationHeader)
        .out[StoreDeliverySettingsView]
        .apiErrors
        .doc(Tags.Settings, "Delivery & bank settings")
    ) { authorization =>
      authed(authorization)(t => ok(f.getStoreDeliverySettings(t)))
    },
    route(
      Endpoint(Method.PUT / base / "settings" / "pickup-locations")
        .header(authorizationHeader)
        .in[ShopPickupLocation]
        .out[List[ShopPickupLocation]]
        .apiErrors
        .doc(Tags.Settings, "Save a pickup location")
    ) { (authorization, body) =>
      authed(authorization)(t => ok(f.upsertPickupLocation(t, body)))
    },
    route(
      Endpoint(Method.DELETE / base / "settings" / "pickup-locations" / cap[DeliveryOptionId]("id"))
        .header(authorizationHeader)
        .out[List[ShopPickupLocation]]
        .apiErrors
        .doc(Tags.Settings, "Delete a pickup location")
    ) { (id, authorization) =>
      authed(authorization)(t => ok(f.deletePickupLocation(t, id)))
    },
    route(
      Endpoint(Method.PUT / base / "settings" / "couriers")
        .header(authorizationHeader)
        .in[CourierServiceOption]
        .out[List[CourierServiceOption]]
        .apiErrors
        .doc(Tags.Settings, "Save a courier option")
    ) { (authorization, body) =>
      authed(authorization)(t => ok(f.upsertCourierOption(t, body)))
    },
    route(
      Endpoint(Method.DELETE / base / "settings" / "couriers" / cap[Currency]("currency") / cap[DeliveryOptionId]("id"))
        .header(authorizationHeader)
        .out[List[CourierServiceOption]]
        .apiErrors
        .doc(Tags.Settings, "Delete a courier option")
    ) { (currency, id, authorization) =>
      authed(authorization)(t => ok(f.deleteCourierOption(t, currency, id)))
    },
    route(
      Endpoint(Method.PUT / base / "settings" / "bank-accounts" / cap[Currency]("currency"))
        .header(authorizationHeader)
        .in[BankAccountConfig]
        .out[Map[Currency, BankAccountConfig]]
        .apiErrors
        .doc(Tags.Settings, "Save the bank account for a currency")
    ) { (currency, authorization, body) =>
      authed(authorization)(t => ok(f.upsertBankAccount(t, currency, body)))
    }
  )

  private def productionRoutes: Seq[Routes[Any, Nothing]] = Seq(
    route(
      Endpoint(Method.GET / base / "production-profiles")
        .header(authorizationHeader)
        .out[List[ProductionProfile]]
        .apiErrors
        .doc(Tags.Production, "List available multi-RIP manufacturing output profiles")
    ) { authorization =>
      authed(authorization)(t => ok(f.listProductionProfiles(t)))
    },
    route(
      Endpoint(Method.GET / base / "orders" / cap[OrderId]("orderId") / "design-snapshots")
        .header(authorizationHeader)
        .out[List[DesignSnapshot]]
        .apiErrors
        .doc(Tags.Production, "List frozen Design Studio snapshots attached to an order")
    ) { (orderId, authorization) =>
      authed(authorization)(t => ok(f.listOrderDesignSnapshots(t, orderId)))
    },
    route(
      Endpoint(Method.GET / base / "orders" / cap[OrderId]("orderId") / "production-outputs")
        .header(authorizationHeader)
        .out[List[ProductionOutput]]
        .apiErrors
        .doc(Tags.Production, "List generated manufacturing PDF outputs for an order")
    ) { (orderId, authorization) =>
      authed(authorization)(t => ok(f.listOrderProductionOutputs(t, orderId)))
    },
    route(
      Endpoint(Method.POST / base / "orders" / cap[OrderId]("orderId") / "production-outputs")
        .header(authorizationHeader)
        .in[GenerateProductionPdfRequest]
        .out[ProductionOutput]
        .apiErrors
        .doc(
          Tags.Production,
          "Generate manufacturing PDF(s) for a frozen order design snapshot using a target RIP profile"
        )
    ) { (orderId, authorization, body) =>
      val r = body
      authed(authorization)(t => ok(f.generateProductionPdf(t, orderId, r.snapshotId, r.profileId)))
    },
    // Streamed download with per-file headers: a plain route (not part of the OpenAPI document).
    Routes(
      Method.GET / base / "production-outputs" / PathCodec.string("outputId") / "files" /
        PathCodec.string("role") -> handler { (rawOutputId: String, rawRole: String, req: Request) =>
          (for
            outputId <- pathSegment(cap[ProductionOutputId]("outputId"), rawOutputId)
            role     <- pathSegment(cap[ProductionFileRole]("role"), rawRole)
            response <- authed(req.headers.get("Authorization")) { t =>
              run(f.downloadProductionFile(t, outputId, role)).map { case (file, content) =>
                val fileName = file.fileName.value.replaceAll("[^A-Za-z0-9._-]", "_")
                download(
                  content,
                  "Content-Disposition"    -> s"""attachment; filename="$fileName"""",
                  "X-Content-Type-Options" -> "nosniff",
                  "Cache-Control"          -> "private, no-store"
                )
              }
            }.catchAll(e => ZIO.succeed(errorResponse(e)))
          yield response).merge
        }
    )
  )

object BackofficeRoutes:
  private[http] val base: PathCodec[Unit] = api / "admin"

  /** Path segments by type. */
  private trait Segment[A]:
    def codec(name: String): PathCodec[A]

  private def segment[A](decode: String => zio.prelude.Validation[String, A], encode: A => String): Segment[A] =
    name => opaque(name)(decode, encode)

  private def cap[A](name: String)(using s: Segment[A]): PathCodec[A] = s.codec(name)

  private given Segment[String]             = PathCodec.string(_)
  private given Segment[OrderId]            = segment(OrderId(_), _.value)
  private given Segment[ArtworkId]          = segment(ArtworkId(_), _.value)
  private given Segment[UploadId]           = segment(UploadId(_), _.value)
  private given Segment[PartNumber]         = segment(PartNumber.parse, _.value.toString)
  private given Segment[CategoryId]         = segment(CategoryId(_), _.value)
  private given Segment[MaterialId]         = segment(MaterialId(_), _.value)
  private given Segment[FinishId]           = segment(FinishId(_), _.value)
  private given Segment[PrintingMethodId]   = segment(PrintingMethodId(_), _.value)
  private given Segment[RuleId]             = segment(RuleId(_), _.value)
  private given Segment[DiscountCodeId]     = segment(DiscountCodeId(_), _.value)
  private given Segment[CustomerId]         = segment(CustomerId(_), _.value)
  private given Segment[EmployeeId]         = segment(EmployeeId(_), _.value)
  private given Segment[DeliveryOptionId]   = segment(DeliveryOptionId(_), _.value)
  private given Segment[ProductionOutputId] = segment(ProductionOutputId(_), _.value)
  private given Segment[ProductionFileRole] = enumSegment(_, ProductionFileRole.values)
  private given Segment[Currency]           = enumSegment(_, Currency.values)

  /** Public constructor for composition roots: routes over any `BackofficeFacade`. */
  def apply(
      facade: BackofficeFacade,
      uploadLimit: HandlerAspect[Any, Unit],
      uploadPartSize: ByteSize
  ): BackofficeRoutes =
    new BackofficeRoutes(facade, uploadLimit, uploadPartSize)
