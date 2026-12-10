package mpbuilder.storefront
package http

import api.*
import api.StorefrontApi.Tags
import api.StorefrontApiCodecs.given
import api.StorefrontApiSchemas.given
import mpbuilder.api.{BeginUploadRequest, UploadInstruction, UploadReceipt}
import mpbuilder.artwork.{ArtworkSubmissionView, PartNumber, UploadId}
import mpbuilder.customers.{CustomerView, RegisteredCompany}
import mpbuilder.design.*
import zio.*
import zio.http.*
import zio.http.codec.*
import zio.http.endpoint.{AuthType, Endpoint}
import mpbuilder.api.server.ApiServer.*
import mpbuilder.api.server.ApiServer.Failure
import mpbuilder.api.server.ApiServer.given
import mpbuilder.catalog.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.shared.*

/** Inbound HTTP adapter: zio-http endpoints for `/api/v1/storefront`, bound to `StorefrontFacade`. */
final class StorefrontRoutes private[storefront] (
    facade: StorefrontFacade,
    /** Applied to the upload routes — announcing a file and receiving its parts (rate limiting). */
    uploadLimit: HandlerAspect[Any, Unit],
    /** Applied to guest-session creation (rate limiting). */
    sessionLimit: HandlerAspect[Any, Unit],
    /** Size of upload parts (`ArtworkStoragePolicy.uploadPartSize`): the most of a refused part's body read to drop. */
    uploadPartSize: ByteSize
):
  import StorefrontRoutes.*

  private val registry = RouteRegistry[StorefrontError]
  import registry.{route, withErrors}

  extension [P, I, O, A <: AuthType](ep: Endpoint[P, I, ZNothing, O, A])
    private def apiErrors: Endpoint[P, I, Failure[StorefrontError], O, A] = withErrors(ep)

  private def fail(e: StorefrontError): Failure[StorefrontError] = Failure.of(e, e.message)

  private def run[A](v: IO[StorefrontError, A]): IO[Failure[StorefrontError], A] = v.mapError(fail)

  private def ok[A](v: IO[StorefrontError, A]): IO[Failure[StorefrontError], A] = run(v)

  private def required(header: Option[String]): IO[Failure[StorefrontError], SessionToken] =
    ZIO.fromOption(bearerToken(header)).orElseFail(fail(StorefrontError.IdentityFailure(IdentityError.SessionNotFound)))

  /** Runs `f` with the caller's session (`Authorization: Bearer …`, 401 when missing). */
  private def authed[A](header: Option[String])(f: SessionToken => IO[StorefrontError, A]) =
    required(header).flatMap(tok => ok(f(tok)))

  /** A guest order link's key from its `X-Order-Key` header; a missing or malformed key is an unknown link. */
  private def parseOrderKey(header: Option[String]): IO[Failure[StorefrontError], OrderAccessKey] =
    ZIO
      .fromOption(header.flatMap(OrderAccessKey(_).toOption))
      .orElseFail(fail(StorefrontError.OrderFailure(OrderError.OrderLinkNotFound)))

  /** [[authed]] on the guest order a link opens. */
  private def linked[A](authorization: Option[String], orderKey: Option[String])(
      f: (SessionToken, OrderAccess) => IO[StorefrontError, A]
  ) =
    parseOrderKey(orderKey).flatMap(key => authed(authorization)(f(_, OrderAccess.Link(key))))

  /** Every storefront route; [[endpoints]] lists the documented ones (for OpenAPI). */
  lazy val routes: Routes[Any, Nothing] =
    (catalogRoutes ++ sessionRoutes ++ registryRoutes ++ cartRoutes ++ checkoutRoutes ++ accountRoutes ++
      orderLinkRoutes ++ uploadRoutes ++ draftArtworkRoutes ++ designRoutes).reduce(_ ++ _)

  def endpoints: List[Endpoint[?, ?, ?, ?, ?]] =
    val _ = routes
    registry.endpoints

  private def catalogRoutes: Seq[Routes[Any, Nothing]] = Seq(
    // ── Catalog & Product Builder
    route(
      Endpoint(Method.GET / base / "catalog")
        .out[ProductCatalog]
        .apiErrors
        .doc(Tags.Catalog, "Active product catalog")
    ) { _ =>
      ok(facade.getCatalog)
    },
    route(
      Endpoint(Method.GET / base / "showcases")
        .out[List[ShowcaseListing]]
        .apiErrors
        .doc(Tags.Catalog, "Showcase listings (sorted)")
    ) { _ =>
      ok(facade.listShowcaseListings)
    },
    route(
      Endpoint(Method.GET / base / "currency" / "rate" / cap[Currency]("from") / cap[Currency]("to"))
        .out[ExchangeRateQuote]
        .apiErrors
        .doc(Tags.Catalog, "Exchange rate between two currencies")
    ) { (from, to) =>
      ok(facade.getExchangeRate(from, to))
    },
    route(
      Endpoint(Method.POST / base / "builder" / "compatible-finishes")
        .in[CompatibleFinishesRequest]
        .out[List[Finish]]
        .apiErrors
        .doc(Tags.Catalog, "Finishes compatible with the selected component material/method")
    ) { body =>
      val r = body
      ok(
        facade.compatibleFinishes(
          r.categoryId,
          r.componentKey,
          r.materialId,
          r.printingMethodId,
          r.alreadySelectedFinishIds
        )
      )
    },
    route(
      Endpoint(Method.POST / base / "builder" / "finish-limits")
        .in[FinishLimitsRequest]
        .out[Map[FinishType, BigDecimal]]
        .apiErrors
        .doc(Tags.Catalog, "Rule-derived maxima for finish parameters")
    ) { body =>
      val r = body
      ok(facade.finishParameterLimits(r.categoryId, r.componentKey, r.materialId, r.printingMethodId))
    },
    route(
      Endpoint(Method.POST / base / "builder" / "quote")
        .header(authorizationHeader)
        .in[ConfigureAndQuoteRequest]
        .out[ProductBuilderQuoteResult]
        .apiErrors
        .doc(Tags.Catalog, "Configure a product and price it (B2B dual pricing when signed in)")
    ) { (authorization, body) =>
      val r = body
      ok(
        facade
          .configureAndQuote(r.cmd, r.currency, r.speed, bearerToken(authorization), r.promoCode, r.lang)
      )
    },
    route(
      Endpoint(Method.POST / base / "builder" / "preset-quote")
        .header(authorizationHeader)
        .in[PricePresetRequest]
        .out[ProductBuilderQuoteResult]
        .apiErrors
        .doc(Tags.Catalog, "Price a category preset")
    ) { (authorization, body) =>
      val r = body
      ok(
        facade.pricePreset(
          r.categoryId,
          r.presetId,
          r.currency,
          r.speed,
          r.specsOverride,
          bearerToken(authorization),
          r.lang
        )
      )
    },
    route(
      Endpoint(Method.POST / base / "builder" / "price-matrix")
        .header(authorizationHeader)
        .in[PriceMatrixRequest]
        .out[PriceMatrix]
        .apiErrors
        .doc(Tags.Catalog, "Quantity × speed price tier matrix for a configuration")
    ) { (authorization, body) =>
      val r = body
      ok(facade.quotePriceMatrix(r.cmd, r.quantities, r.currency, bearerToken(authorization), r.promoCode))
    }
  )

  private def sessionRoutes: Seq[Routes[Any, Nothing]] = Seq(
    // ── Session & authentication (every storefront client holds one session: guest until sign-in)
    (route(
      Endpoint(Method.POST / base / "session")
        .out[ShopperSession]
        .apiErrors
        .doc(Tags.Auth, "Start a guest session (send its token as `Authorization: Bearer` on every shopper call)")
    ) { _ =>
      ok(facade.startSession)
    }) @@ sessionLimit,
    route(
      Endpoint(Method.GET / base / "session")
        .header(authorizationHeader)
        .out[ShopperSession]
        .apiErrors
        .doc(Tags.Auth, "The caller's session and, when signed in, customer account (401 once expired)")
    ) { authorization =>
      authed(authorization)(facade.currentSession)
    },
    route(
      Endpoint(Method.POST / base / "auth" / "login")
        .header(authorizationHeader)
        .in[PasswordLoginRequest]
        .out[SignedIn]
        .apiErrors
        .doc(Tags.Auth, "Password sign-in; replaces the caller's session (guest drafts and cart move to the customer)")
    ) { (authorization, body) =>
      val r = body
      authed(authorization)(facade.loginWithPassword(_, r.email, r.password))
    },
    route(
      Endpoint(Method.POST / base / "auth" / "otp" / "request")
        .in[OtpRequest]
        .out[OtpChallengeView]
        .apiErrors
        .doc(Tags.Auth, "Request a passwordless one-time code (e-mail, IČO or DIČ)")
    ) { body =>
      ok(facade.requestCustomerOtp(body.identifier, body.language))
    },
    route(
      Endpoint(Method.POST / base / "auth" / "otp" / "verify")
        .header(authorizationHeader)
        .in[OtpVerifyRequest]
        .out[SignedIn]
        .apiErrors
        .doc(Tags.Auth, "Verify a one-time code; replaces the caller's session like password sign-in")
    ) { (authorization, body) =>
      val r = body
      authed(authorization)(facade.verifyOtp(_, r.challengeId, r.code))
    },
    route(
      Endpoint(Method.POST / base / "auth" / "logout")
        .header(authorizationHeader)
        .out[ShopperSession]
        .apiErrors
        .doc(Tags.Auth, "Revoke the session; returns a fresh guest session")
    ) { authorization =>
      authed(authorization)(facade.logout)
    }
  )

  private def registryRoutes: Seq[Routes[Any, Nothing]] = Seq(
    // ── Company registry (ARES autofill)
    route(
      Endpoint(Method.GET / base / "company-registry" / cap[String]("query"))
        .header(authorizationHeader)
        .out[RegisteredCompany]
        .apiErrors
        .doc(Tags.Registry, "Look a company up in ARES by IČO or legal-entity DIČ, to pre-fill company details")
    ) { (query, authorization) =>
      authed(authorization)(facade.lookupCompany(_, query))
    }
  )

  private def cartRoutes: Seq[Routes[Any, Nothing]] = Seq(
    // ── Cart (the session shopper's; created by the first add)
    route(
      Endpoint(Method.GET / base / "cart")
        .header(authorizationHeader)
        .out[CartResponse]
        .apiErrors
        .doc(Tags.Cart, "The session's cart (absent until something is added)")
    ) { authorization =>
      authed(authorization)(facade.getCart(_).map(CartResponse(_)))
    },
    route(
      Endpoint(Method.POST / base / "cart" / "lines")
        .header(authorizationHeader)
        .in[AddToCartRequest]
        .out[CartView]
        .apiErrors
        .doc(Tags.Cart, "Add a configured product to the cart")
    ) { (authorization, body) =>
      val r = body
      authed(authorization)(
        facade.addConfiguredProductToCart(_, r.cmd, r.currency, r.speed, r.copies, r.artworkIds, r.productionNote)
      )
    },
    route(
      Endpoint(Method.GET / base / "cart" / "lines" / cap[OrderLineId]("lineId") / "configuration")
        .header(authorizationHeader)
        .out[CartLineConfiguration]
        .apiErrors
        .doc(Tags.Cart, "A cart line's configuration, to re-open it in the configurator (edit / copy as alternative)")
    ) { (lineId, authorization) =>
      authed(authorization)(facade.getCartLineConfiguration(_, lineId))
    },
    route(
      Endpoint(Method.PUT / base / "cart" / "lines" / cap[OrderLineId]("lineId") / "configuration")
        .header(authorizationHeader)
        .in[UpdateCartLineRequest]
        .out[CartView]
        .apiErrors
        .doc(Tags.Cart, "Re-configure and re-price a cart line in place (artworks it no longer uses are deleted)")
    ) { (lineId, authorization, body) =>
      val r = body
      authed(authorization)(
        facade.updateCartLineConfiguration(
          _,
          lineId,
          r.cmd,
          r.currency,
          r.speed,
          r.artworkIds,
          r.productionNote
        )
      )
    },
    route(
      Endpoint(Method.PATCH / base / "cart" / "lines" / cap[OrderLineId]("lineId"))
        .header(authorizationHeader)
        .in[UpdateCopiesRequest]
        .out[CartView]
        .apiErrors
        .doc(Tags.Cart, "Change the number of copies of a cart line")
    ) { (lineId, authorization, body) =>
      authed(authorization)(facade.updateCartLineCopies(_, lineId, body.copies))
    },
    route(
      Endpoint(Method.DELETE / base / "cart" / "lines" / cap[OrderLineId]("lineId"))
        .header(authorizationHeader)
        .out[CartResponse]
        .apiErrors
        .doc(Tags.Cart, "Remove a cart line (the cart is gone once its last line is removed)")
    ) { (lineId, authorization) =>
      authed(authorization)(facade.removeCartLine(_, lineId).map(CartResponse(_)))
    },
    route(
      Endpoint(Method.DELETE / base / "cart" / "lines")
        .header(authorizationHeader)
        .out[Unit](Status.NoContent)
        .apiErrors
        .doc(Tags.Cart, "Empty the cart")
    ) { authorization =>
      required(authorization).flatMap(tok => run(facade.clearCart(tok)).unit)
    },
    route(
      Endpoint(Method.PUT / base / "cart" / "promo")
        .header(authorizationHeader)
        .in[ApplyPromoRequest]
        .out[CartView]
        .apiErrors
        .doc(Tags.Cart, "Apply a promo code")
    ) { (authorization, body) =>
      authed(authorization)(facade.applyCartPromo(_, body.code))
    },
    route(
      Endpoint(Method.DELETE / base / "cart" / "promo")
        .header(authorizationHeader)
        .out[CartResponse]
        .apiErrors
        .doc(Tags.Cart, "Remove the applied promo code")
    ) { authorization =>
      authed(authorization)(facade.removeCartPromo(_).map(CartResponse(_)))
    }
  )

  private def checkoutRoutes: Seq[Routes[Any, Nothing]] = Seq(
    // ── Checkout
    route(
      Endpoint(Method.POST / base / "checkout" / "options")
        .header(authorizationHeader)
        .in[CheckoutOptionsRequest]
        .out[CheckoutOptionsView]
        .apiErrors
        .doc(Tags.Checkout, "Delivery & payment options with prefill")
    ) { (authorization, body) =>
      val r = body
      authed(authorization)(facade.getCheckoutOptions(_, r.source, r.currency, r.promoCode))
    },
    route(
      Endpoint(Method.POST / base / "checkout" / "preview")
        .header(authorizationHeader)
        .in[CheckoutPreviewRequest]
        .out[CheckoutPreview]
        .apiErrors
        .doc(Tags.Checkout, "Totals preview for the selected delivery option")
    ) { (authorization, body) =>
      val r = body
      authed(authorization)(facade.previewCheckout(_, r.source, r.currency, r.deliveryChoice, r.promoCode))
    },
    route(
      Endpoint(Method.POST / base / "checkout")
        .header(authorizationHeader)
        .in[SubmitCheckoutCmd]
        .out[CheckoutConfirmation]
        .apiErrors
        .doc(Tags.Checkout, "Place the order")
    ) { (authorization, body) =>
      authed(authorization)(facade.submitCheckout(_, body))
    }
  )

  private def accountRoutes: Seq[Routes[Any, Nothing]] = Seq(
    // ── My account
    route(
      Endpoint(Method.GET / base / "me" / "orders")
        .header(authorizationHeader)
        .out[List[OrderView]]
        .apiErrors
        .doc(Tags.Me, "Order history of the signed-in customer")
    ) { authorization =>
      authed(authorization)(facade.listMyOrders)
    },
    route(
      Endpoint(Method.PUT / base / "me" / "addresses")
        .header(authorizationHeader)
        .in[UpdateAddressesRequest]
        .out[CustomerView]
        .apiErrors
        .doc(Tags.Me, "Update billing & shipping addresses")
    ) { (authorization, body) =>
      val r = body
      authed(authorization)(tok =>
        facade.updateMyAddresses(tok, r.billingAddress, r.shippingAddresses, r.defaultShippingIndex)
      )
    },
    route(
      Endpoint(Method.GET / base / "me" / "orders" / cap[OrderId]("orderId"))
        .header(authorizationHeader)
        .out[OrderView]
        .apiErrors
        .doc(Tags.Me, "One of my orders")
    ) { (orderId, authorization) =>
      authed(authorization)(facade.getOrder(_, mine(orderId)))
    },
    route(
      Endpoint(Method.GET / base / "me" / "orders" / cap[OrderId]("orderId") / "payment-instructions")
        .header(authorizationHeader)
        .out[PaymentInstructions]
        .apiErrors
        .doc(Tags.Me, "Bank transfer / QR payment instructions")
    ) { (orderId, authorization) =>
      authed(authorization)(facade.getOrderPaymentInstructions(_, mine(orderId)))
    },
    route(
      Endpoint(Method.GET / base / "me" / "orders" / cap[OrderId]("orderId") / "artwork")
        .header(authorizationHeader)
        .out[List[ArtworkSubmissionView]]
        .apiErrors
        .doc(Tags.Me, "Artwork attached to my order")
    ) { (orderId, authorization) =>
      authed(authorization)(facade.listOrderArtworks(_, mine(orderId)))
    },
    route(
      Endpoint(Method.POST / base / "me" / "orders" / cap[OrderId]("orderId") / "artwork")
        .header(authorizationHeader)
        .in[OrderLineArtworkRequest]
        .out[ArtworkSubmissionView]
        .apiErrors
        .doc(Tags.Me, "Claim staged uploads as an order line's artwork (or its new revision)")
    ) { (orderId, authorization, body) =>
      val r = body
      authed(authorization)(tok =>
        facade.uploadOrderLineArtwork(tok, mine(orderId), r.lineIndex, r.componentKey, r.payload)
      )
    },
    route(
      Endpoint(
        Method.PUT / base / "me" / "orders" / cap[OrderId]("orderId") / "lines" / cap[OrderLineId](
          "lineId"
        ) / "production-note"
      )
        .header(authorizationHeader)
        .in[ProductionNoteRequest]
        .out[OrderView]
        .apiErrors
        .doc(Tags.Me, "Set or clear an order line's production instructions (until the order is accepted)")
    ) { (orderId, lineId, authorization, body) =>
      authed(authorization)(tok => facade.updateOrderLineProductionNote(tok, mine(orderId), lineId, body.note))
    },
    route(
      Endpoint(
        Method.POST /
          base / "me" / "orders" / cap[OrderId]("orderId") / "artwork" / cap[ArtworkId]("artworkId") / "revisions"
      )
        .header(authorizationHeader)
        .in[ArtworkUploadPayload]
        .out[ArtworkSubmissionView]
        .apiErrors
        .doc(Tags.Me, "Claim staged uploads as a new revision of an order artwork")
    ) { (orderId, artworkId, authorization, body) =>
      authed(authorization)(tok => facade.reuploadOrderArtwork(tok, mine(orderId), artworkId, body))
    }
  )

  private def mine(orderId: OrderId): OrderAccess = OrderAccess.Mine(orderId)

  /** A guest order, opened by the secret of the link e-mailed with it (`X-Order-Key`), from any storefront session. */
  private def orderLinkRoutes: Seq[Routes[Any, Nothing]] = Seq(
    // ── Guest order link
    route(
      Endpoint(Method.GET / base / "order-link")
        .header(authorizationHeader)
        .header(orderKeyHeader)
        .out[OrderView]
        .apiErrors
        .doc(Tags.Link, "The guest order the link opens")
    ) { (authorization, orderKey) =>
      linked(authorization, orderKey)(facade.getOrder)
    },
    route(
      Endpoint(Method.GET / base / "order-link" / "payment-instructions")
        .header(authorizationHeader)
        .header(orderKeyHeader)
        .out[PaymentInstructions]
        .apiErrors
        .doc(Tags.Link, "Bank transfer / QR payment instructions of the linked order")
    ) { (authorization, orderKey) =>
      linked(authorization, orderKey)(facade.getOrderPaymentInstructions)
    },
    route(
      Endpoint(Method.GET / base / "order-link" / "artwork")
        .header(authorizationHeader)
        .header(orderKeyHeader)
        .out[List[ArtworkSubmissionView]]
        .apiErrors
        .doc(Tags.Link, "Artwork attached to the linked order")
    ) { (authorization, orderKey) =>
      linked(authorization, orderKey)(facade.listOrderArtworks)
    },
    route(
      Endpoint(Method.POST / base / "order-link" / "artwork")
        .header(authorizationHeader)
        .header(orderKeyHeader)
        .in[OrderLineArtworkRequest]
        .out[ArtworkSubmissionView]
        .apiErrors
        .doc(Tags.Link, "Claim staged uploads as a linked order line's artwork (or its new revision)")
    ) { (authorization, orderKey, body) =>
      val r = body
      linked(authorization, orderKey)(
        facade.uploadOrderLineArtwork(_, _, r.lineIndex, r.componentKey, r.payload)
      )
    },
    route(
      Endpoint(Method.PUT / base / "order-link" / "lines" / cap[OrderLineId]("lineId") / "production-note")
        .header(authorizationHeader)
        .header(orderKeyHeader)
        .in[ProductionNoteRequest]
        .out[OrderView]
        .apiErrors
        .doc(Tags.Link, "Set or clear a linked order line's production instructions (until the order is accepted)")
    ) { (lineId, authorization, orderKey, body) =>
      linked(authorization, orderKey)(
        facade.updateOrderLineProductionNote(_, _, lineId, body.note)
      )
    },
    route(
      Endpoint(Method.POST / base / "order-link" / "artwork" / cap[ArtworkId]("artworkId") / "revisions")
        .header(authorizationHeader)
        .header(orderKeyHeader)
        .in[ArtworkUploadPayload]
        .out[ArtworkSubmissionView]
        .apiErrors
        .doc(Tags.Link, "Claim staged uploads as a new revision of a linked order's artwork")
    ) { (artworkId, authorization, orderKey, body) =>
      linked(authorization, orderKey)(
        facade.reuploadOrderArtwork(_, _, artworkId, body)
      )
    },
    route(
      Endpoint(Method.POST / base / "order-link" / "claim")
        .header(authorizationHeader)
        .header(orderKeyHeader)
        .out[OrderView]
        .apiErrors
        .doc(Tags.Link, "Link the guest order to the signed-in customer's account and revoke its private link")
    ) { (authorization, orderKey) =>
      parseOrderKey(orderKey)
        .flatMap(key => authed(authorization)(facade.linkGuestOrderToAccount(_, key)))
    }
  )

  private def uploadRoutes: Seq[Routes[Any, Nothing]] = Seq(
    // ── File uploads (staged; claimed by the artwork routes)
    (route(
      Endpoint(Method.POST / base / "uploads")
        .header(authorizationHeader)
        .in[BeginUploadRequest]
        .out[UploadInstruction](Status.Created)
        .apiErrors
        .doc(
          Tags.Artwork,
          "Announce a file (exact size, checked against the caller's limit) and get where to send its bytes"
        )
    ) { (authorization, body) =>
      val r = body
      required(authorization).flatMap { tok =>
        run(facade.beginUpload(tok, r.purpose, r.fileName, r.sizeBytes))
          .map(ticket => (UploadInstruction.of(ticket, StorefrontApi.uploadParts)))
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
        authed(authorization)(
          facade.receiveUpload(_, uploadId, part, body).map(UploadReceipt.of)
        )
      }
    }) @@ uploadLimit
  )

  private def draftArtworkRoutes: Seq[Routes[Any, Nothing]] = Seq(
    // ── Draft artwork (product builder, before checkout), owned by the session's shopper
    route(
      Endpoint(Method.POST / base / "artwork" / "drafts")
        .header(authorizationHeader)
        .in[DraftArtworkRequest]
        .out[ArtworkSubmissionView]
        .apiErrors
        .doc(Tags.Artwork, "Claim staged uploads as a draft artwork, with automated preflight")
    ) { (authorization, body) =>
      val r = body
      authed(authorization)(
        facade.uploadDraftArtwork(_, r.componentKey, r.expectedTrimSize, r.expectedPageCount, r.payload)
      )
    },
    route(
      Endpoint(Method.DELETE / base / "artwork" / "drafts" / cap[ArtworkId]("artworkId"))
        .header(authorizationHeader)
        .out[Unit](Status.NoContent)
        .apiErrors
        .doc(Tags.Artwork, "Discard one of the session's draft artworks")
    ) { (artworkId, authorization) =>
      required(authorization)
        .flatMap(tok => run(facade.deleteDraftArtwork(tok, artworkId)).unit)
    }
  )

  private def designRoutes: Seq[Routes[Any, Nothing]] = Seq(
    route(
      Endpoint(Method.GET / base / "designs")
        .header(authorizationHeader)
        .out[List[DesignSummary]]
        .apiErrors
        .doc(Tags.Designs, "List the session shopper's saved designs")
    ) { authorization =>
      authed(authorization)(facade.listMyDesigns)
    },
    route(
      Endpoint(Method.POST / base / "designs")
        .header(authorizationHeader)
        .in[CreateDesignRequest]
        .out[DesignProject]
        .apiErrors
        .doc(Tags.Designs, "Create a new Design Studio project")
    ) { (authorization, body) =>
      val r = body
      authed(authorization)(facade.createDesign(_, r.id, r.name, r.document))
    },
    route(
      Endpoint(Method.POST / base / "designs" / "assets" / "check")
        .header(authorizationHeader)
        .in[CheckDesignAssetsRequest]
        .out[CheckDesignAssetsResponse]
        .apiErrors
        .doc(Tags.Designs, "Check which SHA-256 photo digests are already uploaded for this shopper")
    ) { (authorization, body) =>
      authed(authorization)(tok =>
        facade.checkDesignAssets(tok, body.sha256s).map(m => CheckDesignAssetsResponse(m.values.toList))
      )
    },
    route(
      Endpoint(Method.POST / base / "designs" / "assets")
        .header(authorizationHeader)
        .in[RegisterDesignAssetRequest]
        .out[DesignAssetRecord]
        .apiErrors
        .doc(Tags.Designs, "Claim a staged DesignAsset upload into private content-addressed storage")
    ) { (authorization, body) =>
      val r = body
      authed(authorization)(facade.registerDesignAsset(_, r.uploadId, r.pixelWidth, r.pixelHeight))
    },
    // Streamed download with per-file headers: a plain route (not part of the OpenAPI document).
    Routes(
      Method.GET / base / "designs" / "assets" / PathCodec.string("assetId") -> handler {
        (rawAssetId: String, req: Request) =>
          (for
            assetId           <- pathSegment(cap[AssetId]("assetId"), rawAssetId)
            (record, content) <- (for
              tok  <- required(req.headers.get("Authorization"))
              pair <- run(facade.openDesignAsset(tok, assetId))
            yield pair).mapError(errorResponse(_))
          yield
            val fileName = record.fileName.value.replaceAll("[^A-Za-z0-9._-]", "_")
            val inline   = record.format.inlineSafe
            download(
              content,
              "Content-Disposition"     -> s"""${if inline then "inline" else "attachment"}; filename="$fileName"""",
              "X-Content-Type-Options"  -> "nosniff",
              "Content-Security-Policy" -> "default-src 'none'; style-src 'unsafe-inline'; img-src data:; sandbox",
              "Cache-Control"           -> "private, max-age=3600"
            )
          ).merge
      }
    ),
    route(
      Endpoint(Method.GET / base / "designs" / cap[DesignId]("designId"))
        .header(authorizationHeader)
        .out[DesignProject]
        .apiErrors
        .doc(Tags.Designs, "Get one owned design project")
    ) { (designId, authorization) =>
      authed(authorization)(facade.getDesign(_, designId))
    },
    route(
      Endpoint(Method.PUT / base / "designs" / cap[DesignId]("designId"))
        .header(authorizationHeader)
        .in[SaveDesignRequest]
        .out[DesignProject]
        .apiErrors
        .doc(Tags.Designs, "Save a design project with optimistic concurrency (409 on revision conflict)")
    ) { (designId, authorization, body) =>
      val r = body
      authed(authorization)(
        facade.saveDesign(_, designId, r.expectedRevision, r.name, r.document)
      )
    },
    route(
      Endpoint(Method.PATCH / base / "designs" / cap[DesignId]("designId") / "name")
        .header(authorizationHeader)
        .in[RenameDesignRequest]
        .out[DesignProject]
        .apiErrors
        .doc(Tags.Designs, "Rename an owned design project")
    ) { (designId, authorization, body) =>
      authed(authorization)(facade.renameDesign(_, designId, body.name))
    },
    route(
      Endpoint(Method.POST / base / "designs" / cap[DesignId]("designId") / "duplicate")
        .header(authorizationHeader)
        .in[DuplicateDesignRequest]
        .out[DesignProject]
        .apiErrors
        .doc(Tags.Designs, "Duplicate an owned design project into a fresh draft")
    ) { (designId, authorization, body) =>
      authed(authorization)(facade.duplicateDesign(_, designId, body.name))
    },
    route(
      Endpoint(Method.DELETE / base / "designs" / cap[DesignId]("designId"))
        .header(authorizationHeader)
        .out[Unit](Status.NoContent)
        .apiErrors
        .doc(Tags.Designs, "Delete (or archive if submitted) an owned design project")
    ) { (designId, authorization) =>
      required(authorization)
        .flatMap(tok => run(facade.deleteDesign(tok, designId)).unit)
    }
  )

object StorefrontRoutes:
  private[http] val base: PathCodec[Unit] = api / "storefront"

  /** The optional `X-Order-Key` header (a guest order link's secret). */
  private val orderKeyHeader: HeaderCodec[Option[String]] =
    HeaderCodec.headerAs[String](StorefrontApi.OrderKeyHeader).optional

  /** Path segments by type. */
  private trait Segment[A]:
    def codec(name: String): PathCodec[A]

  private def segment[A](decode: String => zio.prelude.Validation[String, A], encode: A => String): Segment[A] =
    name => opaque(name)(decode, encode)

  private def cap[A](name: String)(using s: Segment[A]): PathCodec[A] = s.codec(name)

  private given Segment[String]      = PathCodec.string(_)
  private given Segment[OrderId]     = segment(OrderId(_), _.value)
  private given Segment[OrderLineId] = segment(OrderLineId(_), _.value)
  private given Segment[ArtworkId]   = segment(ArtworkId(_), _.value)
  private given Segment[DesignId]    = segment(DesignId(_), _.value)
  private given Segment[AssetId]     = segment(AssetId(_), _.value)
  private given Segment[UploadId]    = segment(UploadId(_), _.value)
  private given Segment[PartNumber]  = segment(PartNumber.parse, _.value.toString)
  private given Segment[Currency]    = enumSegment(_, Currency.values)

  /** Public constructor for composition roots: routes over any `StorefrontFacade`. */
  def apply(
      facade: StorefrontFacade,
      uploadLimit: HandlerAspect[Any, Unit],
      sessionLimit: HandlerAspect[Any, Unit],
      uploadPartSize: ByteSize
  ): StorefrontRoutes =
    new StorefrontRoutes(facade, uploadLimit, sessionLimit, uploadPartSize)
