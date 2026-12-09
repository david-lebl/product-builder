package mpbuilder.storefront
package http

import api.*
import api.StorefrontApi.Tags
import api.StorefrontApiCodecs.given
import mpbuilder.api.{BeginUploadRequest, UploadInstruction, UploadReceipt}
import mpbuilder.artwork.{ArtworkSubmissionView, PartNumber, UploadId}
import mpbuilder.customers.{CustomerView, RegisteredCompany}
import mpbuilder.design.*
import kyo.*
import mpbuilder.api.server.ApiServer.*
import mpbuilder.catalog.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.shared.*

/** Inbound HTTP adapter: kyo-http routes for `/api/v1/storefront`, bound to `StorefrontFacade`. */
final class StorefrontRoutes private[storefront] (
    facade: StorefrontFacade,
    /** Applied to the upload routes — announcing a file and receiving its parts (rate limiting). */
    uploadFilter: HttpFilter.Passthrough[Nothing],
    /** Applied to guest-session creation (rate limiting). */
    sessionFilter: HttpFilter.Passthrough[Nothing],
    /** Size of upload parts (`ArtworkStoragePolicy.uploadPartSize`): the most of a refused part's body read to drop. */
    uploadPartSize: ByteSize
):
  import StorefrontRoutes.{given, *}

  private def run[A](v: => A < (Async & Abort[StorefrontError]))(using Frame): A < (Async & Abort[Failure]) =
    Abort.runPartial[StorefrontError](v).map {
      case Result.Success(a) => a
      case Result.Failure(e) => Abort.fail(Failure(e))
    }

  private def ok[A: Schema](v: => A < (Async & Abort[StorefrontError]))(using Frame) =
    run(v).map(HttpResponse.ok(_))

  private def required(header: Maybe[String])(using Frame): SessionToken < Abort[Failure] =
    bearerToken(header) match
      case Some(token) => token
      case None        => Abort.fail(Failure(StorefrontError.IdentityFailure(IdentityError.SessionNotFound)))

  /** Runs `f` with the caller's session (`Authorization: Bearer …`, 401 when missing) and answers 200 with its result. */
  private def authed[A: Schema](header: Maybe[String])(f: SessionToken => A < (Async & Abort[StorefrontError]))(using
      Frame
  ) =
    required(header).map(tok => ok(f(tok)))

  /** A guest order link's key from its `X-Order-Key` header; a missing or malformed key is an unknown link. */
  private def parseOrderKey(header: Maybe[String])(using Frame): OrderAccessKey < Abort[Failure] =
    header.toOption.flatMap(OrderAccessKey(_).toOption) match
      case Some(key) => key
      case None      => Abort.fail(Failure(StorefrontError.OrderFailure(OrderError.OrderLinkNotFound)))

  /** [[authed]] on the guest order a link opens. */
  private def linked[A: Schema](authorization: Maybe[String], orderKey: Maybe[String])(
      f: (SessionToken, OrderAccess) => A < (Async & Abort[StorefrontError])
  )(using Frame) =
    parseOrderKey(orderKey).map(key => authed(authorization)(f(_, OrderAccess.Link(key))))

  val handlers: Seq[HttpHandler[?, ?, ?]] =
    catalogRoutes ++ sessionRoutes ++ registryRoutes ++ cartRoutes ++ checkoutRoutes ++ accountRoutes ++
      orderLinkRoutes ++ uploadRoutes ++ draftArtworkRoutes ++ designRoutes

  private def catalogRoutes: Seq[HttpHandler[?, ?, ?]] = Seq(
    // ── Catalog & Product Builder
    HttpRoute
      .getRaw(base / "catalog")
      .response(_.bodyJson[ProductCatalog])
      .apiErrors
      .doc(Tags.Catalog, "Active product catalog")
      .handler(_ => ok(facade.getCatalog)),
    HttpRoute
      .getRaw(base / "showcases")
      .response(_.bodyJson[List[ShowcaseListing]])
      .apiErrors
      .doc(Tags.Catalog, "Showcase listings (sorted)")
      .handler(_ => ok(facade.listShowcaseListings)),
    HttpRoute
      .getRaw(base / "currency" / "rate" / Capture[Currency]("from") / Capture[Currency]("to"))
      .response(_.bodyJson[ExchangeRateQuote])
      .apiErrors
      .doc(Tags.Catalog, "Exchange rate between two currencies")
      .handler(req => ok(facade.getExchangeRate(req.fields.from, req.fields.to))),
    HttpRoute
      .postRaw(base / "builder" / "compatible-finishes")
      .request(_.bodyJson[CompatibleFinishesRequest])
      .response(_.bodyJson[List[Finish]])
      .apiErrors
      .doc(Tags.Catalog, "Finishes compatible with the selected component material/method")
      .handler { req =>
        val r = req.fields.body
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
    HttpRoute
      .postRaw(base / "builder" / "finish-limits")
      .request(_.bodyJson[FinishLimitsRequest])
      .response(_.bodyJson[Map[FinishType, BigDecimal]])
      .apiErrors
      .doc(Tags.Catalog, "Rule-derived maxima for finish parameters")
      .handler { req =>
        val r = req.fields.body
        ok(facade.finishParameterLimits(r.categoryId, r.componentKey, r.materialId, r.printingMethodId))
      },
    HttpRoute
      .postRaw(base / "builder" / "quote")
      .authorization
      .request(_.bodyJson[ConfigureAndQuoteRequest])
      .response(_.bodyJson[ProductBuilderQuoteResult])
      .apiErrors
      .doc(Tags.Catalog, "Configure a product and price it (B2B dual pricing when signed in)")
      .handler { req =>
        val r = req.fields.body
        ok(
          facade
            .configureAndQuote(r.cmd, r.currency, r.speed, bearerToken(req.fields.authorization), r.promoCode, r.lang)
        )
      },
    HttpRoute
      .postRaw(base / "builder" / "preset-quote")
      .authorization
      .request(_.bodyJson[PricePresetRequest])
      .response(_.bodyJson[ProductBuilderQuoteResult])
      .apiErrors
      .doc(Tags.Catalog, "Price a category preset")
      .handler { req =>
        val r = req.fields.body
        ok(
          facade.pricePreset(
            r.categoryId,
            r.presetId,
            r.currency,
            r.speed,
            r.specsOverride,
            bearerToken(req.fields.authorization),
            r.lang
          )
        )
      },
    HttpRoute
      .postRaw(base / "builder" / "price-matrix")
      .authorization
      .request(_.bodyJson[PriceMatrixRequest])
      .response(_.bodyJson[PriceMatrix])
      .apiErrors
      .doc(Tags.Catalog, "Quantity × speed price tier matrix for a configuration")
      .handler { req =>
        val r = req.fields.body
        ok(facade.quotePriceMatrix(r.cmd, r.quantities, r.currency, bearerToken(req.fields.authorization), r.promoCode))
      }
  )

  private def sessionRoutes: Seq[HttpHandler[?, ?, ?]] = Seq(
    // ── Session & authentication (every storefront client holds one session: guest until sign-in)
    HttpRoute
      .postRaw(base / "session")
      .filter(sessionFilter)
      .response(_.bodyJson[ShopperSession])
      .apiErrors
      .doc(Tags.Auth, "Start a guest session (send its token as `Authorization: Bearer` on every shopper call)")
      .handler(_ => ok(facade.startSession)),
    HttpRoute
      .getRaw(base / "session")
      .authorization
      .response(_.bodyJson[ShopperSession])
      .apiErrors
      .doc(Tags.Auth, "The caller's session and, when signed in, customer account (401 once expired)")
      .handler(req => authed(req.fields.authorization)(facade.currentSession)),
    HttpRoute
      .postRaw(base / "auth" / "login")
      .authorization
      .request(_.bodyJson[PasswordLoginRequest])
      .response(_.bodyJson[SignedIn])
      .apiErrors
      .doc(Tags.Auth, "Password sign-in; replaces the caller's session (guest drafts and cart move to the customer)")
      .handler { req =>
        val r = req.fields.body
        authed(req.fields.authorization)(facade.loginWithPassword(_, r.email, r.password))
      },
    HttpRoute
      .postRaw(base / "auth" / "otp" / "request")
      .request(_.bodyJson[OtpRequest])
      .response(_.bodyJson[OtpChallengeView])
      .apiErrors
      .doc(Tags.Auth, "Request a passwordless one-time code (e-mail, IČO or DIČ)")
      .handler(req => ok(facade.requestCustomerOtp(req.fields.body.identifier, req.fields.body.language))),
    HttpRoute
      .postRaw(base / "auth" / "otp" / "verify")
      .authorization
      .request(_.bodyJson[OtpVerifyRequest])
      .response(_.bodyJson[SignedIn])
      .apiErrors
      .doc(Tags.Auth, "Verify a one-time code; replaces the caller's session like password sign-in")
      .handler { req =>
        val r = req.fields.body
        authed(req.fields.authorization)(facade.verifyOtp(_, r.challengeId, r.code))
      },
    HttpRoute
      .postRaw(base / "auth" / "logout")
      .authorization
      .response(_.bodyJson[ShopperSession])
      .apiErrors
      .doc(Tags.Auth, "Revoke the session; returns a fresh guest session")
      .handler(req => authed(req.fields.authorization)(facade.logout))
  )

  private def registryRoutes: Seq[HttpHandler[?, ?, ?]] = Seq(
    // ── Company registry (ARES autofill)
    HttpRoute
      .getRaw(base / "company-registry" / Capture[String]("query"))
      .authorization
      .response(_.bodyJson[RegisteredCompany])
      .apiErrors
      .doc(Tags.Registry, "Look a company up in ARES by IČO or legal-entity DIČ, to pre-fill company details")
      .handler(req => authed(req.fields.authorization)(facade.lookupCompany(_, req.fields.query)))
  )

  private def cartRoutes: Seq[HttpHandler[?, ?, ?]] = Seq(
    // ── Cart (the session shopper's; created by the first add)
    HttpRoute
      .getRaw(base / "cart")
      .authorization
      .response(_.bodyJson[CartResponse])
      .apiErrors
      .doc(Tags.Cart, "The session's cart (absent until something is added)")
      .handler(req => authed(req.fields.authorization)(facade.getCart(_).map(CartResponse(_)))),
    HttpRoute
      .postRaw(base / "cart" / "lines")
      .authorization
      .request(_.bodyJson[AddToCartRequest])
      .response(_.bodyJson[CartView])
      .apiErrors
      .doc(Tags.Cart, "Add a configured product to the cart")
      .handler { req =>
        val r = req.fields.body
        authed(req.fields.authorization)(
          facade.addConfiguredProductToCart(_, r.cmd, r.currency, r.speed, r.copies, r.artworkIds, r.productionNote)
        )
      },
    HttpRoute
      .getRaw(base / "cart" / "lines" / Capture[OrderLineId]("lineId") / "configuration")
      .authorization
      .response(_.bodyJson[CartLineConfiguration])
      .apiErrors
      .doc(Tags.Cart, "A cart line's configuration, to re-open it in the configurator (edit / copy as alternative)")
      .handler(req => authed(req.fields.authorization)(facade.getCartLineConfiguration(_, req.fields.lineId))),
    HttpRoute
      .putRaw(base / "cart" / "lines" / Capture[OrderLineId]("lineId") / "configuration")
      .authorization
      .request(_.bodyJson[UpdateCartLineRequest])
      .response(_.bodyJson[CartView])
      .apiErrors
      .doc(Tags.Cart, "Re-configure and re-price a cart line in place (artworks it no longer uses are deleted)")
      .handler { req =>
        val r = req.fields.body
        authed(req.fields.authorization)(
          facade.updateCartLineConfiguration(
            _,
            req.fields.lineId,
            r.cmd,
            r.currency,
            r.speed,
            r.artworkIds,
            r.productionNote
          )
        )
      },
    HttpRoute
      .patchRaw(base / "cart" / "lines" / Capture[OrderLineId]("lineId"))
      .authorization
      .request(_.bodyJson[UpdateCopiesRequest])
      .response(_.bodyJson[CartView])
      .apiErrors
      .doc(Tags.Cart, "Change the number of copies of a cart line")
      .handler(req =>
        authed(req.fields.authorization)(facade.updateCartLineCopies(_, req.fields.lineId, req.fields.body.copies))
      ),
    HttpRoute
      .deleteRaw(base / "cart" / "lines" / Capture[OrderLineId]("lineId"))
      .authorization
      .response(_.bodyJson[CartResponse])
      .apiErrors
      .doc(Tags.Cart, "Remove a cart line (the cart is gone once its last line is removed)")
      .handler(req =>
        authed(req.fields.authorization)(facade.removeCartLine(_, req.fields.lineId).map(CartResponse(_)))
      ),
    HttpRoute
      .deleteRaw(base / "cart" / "lines")
      .authorization
      .response(_.status(HttpStatus.NoContent))
      .apiErrors
      .doc(Tags.Cart, "Empty the cart")
      .handler(req =>
        required(req.fields.authorization).map(tok => run(facade.clearCart(tok)).andThen(HttpResponse.noContent))
      ),
    HttpRoute
      .putRaw(base / "cart" / "promo")
      .authorization
      .request(_.bodyJson[ApplyPromoRequest])
      .response(_.bodyJson[CartView])
      .apiErrors
      .doc(Tags.Cart, "Apply a promo code")
      .handler(req => authed(req.fields.authorization)(facade.applyCartPromo(_, req.fields.body.code))),
    HttpRoute
      .deleteRaw(base / "cart" / "promo")
      .authorization
      .response(_.bodyJson[CartResponse])
      .apiErrors
      .doc(Tags.Cart, "Remove the applied promo code")
      .handler(req => authed(req.fields.authorization)(facade.removeCartPromo(_).map(CartResponse(_))))
  )

  private def checkoutRoutes: Seq[HttpHandler[?, ?, ?]] = Seq(
    // ── Checkout
    HttpRoute
      .postRaw(base / "checkout" / "options")
      .authorization
      .request(_.bodyJson[CheckoutOptionsRequest])
      .response(_.bodyJson[CheckoutOptionsView])
      .apiErrors
      .doc(Tags.Checkout, "Delivery & payment options with prefill")
      .handler { req =>
        val r = req.fields.body
        authed(req.fields.authorization)(facade.getCheckoutOptions(_, r.source, r.currency, r.promoCode))
      },
    HttpRoute
      .postRaw(base / "checkout" / "preview")
      .authorization
      .request(_.bodyJson[CheckoutPreviewRequest])
      .response(_.bodyJson[CheckoutPreview])
      .apiErrors
      .doc(Tags.Checkout, "Totals preview for the selected delivery option")
      .handler { req =>
        val r = req.fields.body
        authed(req.fields.authorization)(facade.previewCheckout(_, r.source, r.currency, r.deliveryChoice, r.promoCode))
      },
    HttpRoute
      .postRaw(base / "checkout")
      .authorization
      .request(_.bodyJson[SubmitCheckoutCmd])
      .response(_.bodyJson[CheckoutConfirmation])
      .apiErrors
      .doc(Tags.Checkout, "Place the order")
      .handler(req => authed(req.fields.authorization)(facade.submitCheckout(_, req.fields.body)))
  )

  private def accountRoutes: Seq[HttpHandler[?, ?, ?]] = Seq(
    // ── My account
    HttpRoute
      .getRaw(base / "me" / "orders")
      .authorization
      .response(_.bodyJson[List[OrderView]])
      .apiErrors
      .doc(Tags.Me, "Order history of the signed-in customer")
      .handler(req => authed(req.fields.authorization)(facade.listMyOrders)),
    HttpRoute
      .putRaw(base / "me" / "addresses")
      .authorization
      .request(_.bodyJson[UpdateAddressesRequest])
      .response(_.bodyJson[CustomerView])
      .apiErrors
      .doc(Tags.Me, "Update billing & shipping addresses")
      .handler { req =>
        val r = req.fields.body
        authed(req.fields.authorization)(tok =>
          facade.updateMyAddresses(tok, r.billingAddress, r.shippingAddresses, r.defaultShippingIndex)
        )
      },
    HttpRoute
      .getRaw(base / "me" / "orders" / Capture[OrderId]("orderId"))
      .authorization
      .response(_.bodyJson[OrderView])
      .apiErrors
      .doc(Tags.Me, "One of my orders")
      .handler(req => authed(req.fields.authorization)(facade.getOrder(_, mine(req.fields.orderId)))),
    HttpRoute
      .getRaw(base / "me" / "orders" / Capture[OrderId]("orderId") / "payment-instructions")
      .authorization
      .response(_.bodyJson[PaymentInstructions])
      .apiErrors
      .doc(Tags.Me, "Bank transfer / QR payment instructions")
      .handler(req =>
        authed(req.fields.authorization)(facade.getOrderPaymentInstructions(_, mine(req.fields.orderId)))
      ),
    HttpRoute
      .getRaw(base / "me" / "orders" / Capture[OrderId]("orderId") / "artwork")
      .authorization
      .response(_.bodyJson[List[ArtworkSubmissionView]])
      .apiErrors
      .doc(Tags.Me, "Artwork attached to my order")
      .handler(req => authed(req.fields.authorization)(facade.listOrderArtworks(_, mine(req.fields.orderId)))),
    HttpRoute
      .postRaw(base / "me" / "orders" / Capture[OrderId]("orderId") / "artwork")
      .authorization
      .request(_.bodyJson[OrderLineArtworkRequest])
      .response(_.bodyJson[ArtworkSubmissionView])
      .apiErrors
      .doc(Tags.Me, "Claim staged uploads as an order line's artwork (or its new revision)")
      .handler { req =>
        val r = req.fields.body
        authed(req.fields.authorization)(tok =>
          facade.uploadOrderLineArtwork(tok, mine(req.fields.orderId), r.lineIndex, r.componentKey, r.payload)
        )
      },
    HttpRoute
      .putRaw(
        base / "me" / "orders" / Capture[OrderId]("orderId") / "lines" / Capture[OrderLineId](
          "lineId"
        ) / "production-note"
      )
      .authorization
      .request(_.bodyJson[ProductionNoteRequest])
      .response(_.bodyJson[OrderView])
      .apiErrors
      .doc(Tags.Me, "Set or clear an order line's production instructions (until the order is accepted)")
      .handler { req =>
        authed(req.fields.authorization)(tok =>
          facade.updateOrderLineProductionNote(tok, mine(req.fields.orderId), req.fields.lineId, req.fields.body.note)
        )
      },
    HttpRoute
      .postRaw(
        base / "me" / "orders" / Capture[OrderId]("orderId") / "artwork" / Capture[ArtworkId]("artworkId") / "revisions"
      )
      .authorization
      .request(_.bodyJson[ArtworkUploadPayload])
      .response(_.bodyJson[ArtworkSubmissionView])
      .apiErrors
      .doc(Tags.Me, "Claim staged uploads as a new revision of an order artwork")
      .handler { req =>
        authed(req.fields.authorization)(tok =>
          facade.reuploadOrderArtwork(tok, mine(req.fields.orderId), req.fields.artworkId, req.fields.body)
        )
      }
  )

  private def mine(orderId: OrderId): OrderAccess = OrderAccess.Mine(orderId)

  /** A guest order, opened by the secret of the link e-mailed with it (`X-Order-Key`), from any storefront session. */
  private def orderLinkRoutes: Seq[HttpHandler[?, ?, ?]] = Seq(
    // ── Guest order link
    HttpRoute
      .getRaw(base / "order-link")
      .authorization
      .orderKey
      .response(_.bodyJson[OrderView])
      .apiErrors
      .doc(Tags.Link, "The guest order the link opens")
      .handler(req => linked(req.fields.authorization, req.fields.orderKey)(facade.getOrder)),
    HttpRoute
      .getRaw(base / "order-link" / "payment-instructions")
      .authorization
      .orderKey
      .response(_.bodyJson[PaymentInstructions])
      .apiErrors
      .doc(Tags.Link, "Bank transfer / QR payment instructions of the linked order")
      .handler(req => linked(req.fields.authorization, req.fields.orderKey)(facade.getOrderPaymentInstructions)),
    HttpRoute
      .getRaw(base / "order-link" / "artwork")
      .authorization
      .orderKey
      .response(_.bodyJson[List[ArtworkSubmissionView]])
      .apiErrors
      .doc(Tags.Link, "Artwork attached to the linked order")
      .handler(req => linked(req.fields.authorization, req.fields.orderKey)(facade.listOrderArtworks)),
    HttpRoute
      .postRaw(base / "order-link" / "artwork")
      .authorization
      .orderKey
      .request(_.bodyJson[OrderLineArtworkRequest])
      .response(_.bodyJson[ArtworkSubmissionView])
      .apiErrors
      .doc(Tags.Link, "Claim staged uploads as a linked order line's artwork (or its new revision)")
      .handler { req =>
        val r = req.fields.body
        linked(req.fields.authorization, req.fields.orderKey)(
          facade.uploadOrderLineArtwork(_, _, r.lineIndex, r.componentKey, r.payload)
        )
      },
    HttpRoute
      .putRaw(base / "order-link" / "lines" / Capture[OrderLineId]("lineId") / "production-note")
      .authorization
      .orderKey
      .request(_.bodyJson[ProductionNoteRequest])
      .response(_.bodyJson[OrderView])
      .apiErrors
      .doc(Tags.Link, "Set or clear a linked order line's production instructions (until the order is accepted)")
      .handler { req =>
        linked(req.fields.authorization, req.fields.orderKey)(
          facade.updateOrderLineProductionNote(_, _, req.fields.lineId, req.fields.body.note)
        )
      },
    HttpRoute
      .postRaw(base / "order-link" / "artwork" / Capture[ArtworkId]("artworkId") / "revisions")
      .authorization
      .orderKey
      .request(_.bodyJson[ArtworkUploadPayload])
      .response(_.bodyJson[ArtworkSubmissionView])
      .apiErrors
      .doc(Tags.Link, "Claim staged uploads as a new revision of a linked order's artwork")
      .handler { req =>
        linked(req.fields.authorization, req.fields.orderKey)(
          facade.reuploadOrderArtwork(_, _, req.fields.artworkId, req.fields.body)
        )
      },
    HttpRoute
      .postRaw(base / "order-link" / "claim")
      .authorization
      .orderKey
      .response(_.bodyJson[OrderView])
      .apiErrors
      .doc(Tags.Link, "Link the guest order to the signed-in customer's account and revoke its private link")
      .handler { req =>
        parseOrderKey(req.fields.orderKey)
          .map(key => authed(req.fields.authorization)(facade.linkGuestOrderToAccount(_, key)))
      }
  )

  private def uploadRoutes: Seq[HttpHandler[?, ?, ?]] = Seq(
    // ── File uploads (staged; claimed by the artwork routes)
    HttpRoute
      .postRaw(base / "uploads")
      .authorization
      .request(_.bodyJson[BeginUploadRequest])
      .filter(uploadFilter)
      .response(_.bodyJson[UploadInstruction].status(HttpStatus.Created))
      .apiErrors
      .doc(
        Tags.Artwork,
        "Announce a file (exact size, checked against the caller's limit) and get where to send its bytes"
      )
      .handler { req =>
        val r = req.fields.body
        required(req.fields.authorization).map { tok =>
          run(facade.beginUpload(tok, r.purpose, r.fileName, r.sizeBytes))
            .map(ticket => HttpResponse.created(UploadInstruction.of(ticket, StorefrontApi.uploadParts)))
        }
      },
    HttpRoute
      .putRaw(base / "uploads" / Capture[UploadId]("uploadId") / "parts" / Capture[PartNumber]("part"))
      .authorization
      .request(_.bodyStream)
      .filter(uploadFilter)
      .response(_.bodyJson[UploadReceipt])
      .apiErrors
      .doc(
        Tags.Artwork,
        "Send one part (raw application/octet-stream bytes) of a staged upload; the last part completes and verifies it"
      )
      .handler { req =>
        consumingBody(req.fields.body, uploadPartSize) { body =>
          authed(req.fields.authorization)(
            facade.receiveUpload(_, req.fields.uploadId, req.fields.part, body).map(UploadReceipt.of)
          )
        }
      }
  )

  private def draftArtworkRoutes: Seq[HttpHandler[?, ?, ?]] = Seq(
    // ── Draft artwork (product builder, before checkout), owned by the session's shopper
    HttpRoute
      .postRaw(base / "artwork" / "drafts")
      .authorization
      .request(_.bodyJson[DraftArtworkRequest])
      .response(_.bodyJson[ArtworkSubmissionView])
      .apiErrors
      .doc(Tags.Artwork, "Claim staged uploads as a draft artwork, with automated preflight")
      .handler { req =>
        val r = req.fields.body
        authed(req.fields.authorization)(
          facade.uploadDraftArtwork(_, r.componentKey, r.expectedTrimSize, r.expectedPageCount, r.payload)
        )
      },
    HttpRoute
      .deleteRaw(base / "artwork" / "drafts" / Capture[ArtworkId]("artworkId"))
      .authorization
      .response(_.status(HttpStatus.NoContent))
      .apiErrors
      .doc(Tags.Artwork, "Discard one of the session's draft artworks")
      .handler(req =>
        required(req.fields.authorization)
          .map(tok => run(facade.deleteDraftArtwork(tok, req.fields.artworkId)).andThen(HttpResponse.noContent))
      )
  )

  private def designRoutes: Seq[HttpHandler[?, ?, ?]] = Seq(
    HttpRoute
      .getRaw(base / "designs")
      .authorization
      .response(_.bodyJson[List[DesignSummary]])
      .apiErrors
      .doc(Tags.Designs, "List the session shopper's saved designs")
      .handler(req => authed(req.fields.authorization)(facade.listMyDesigns)),
    HttpRoute
      .postRaw(base / "designs")
      .authorization
      .request(_.bodyJson[CreateDesignRequest])
      .response(_.bodyJson[DesignProject])
      .apiErrors
      .doc(Tags.Designs, "Create a new Design Studio project")
      .handler { req =>
        val r = req.fields.body
        authed(req.fields.authorization)(facade.createDesign(_, r.id, r.name, r.document))
      },
    HttpRoute
      .postRaw(base / "designs" / "assets" / "check")
      .authorization
      .request(_.bodyJson[CheckDesignAssetsRequest])
      .response(_.bodyJson[CheckDesignAssetsResponse])
      .apiErrors
      .doc(Tags.Designs, "Check which SHA-256 photo digests are already uploaded for this shopper")
      .handler(req =>
        authed(req.fields.authorization)(tok =>
          facade.checkDesignAssets(tok, req.fields.body.sha256s).map(m => CheckDesignAssetsResponse(m.values.toList))
        )
      ),
    HttpRoute
      .postRaw(base / "designs" / "assets")
      .authorization
      .request(_.bodyJson[RegisterDesignAssetRequest])
      .response(_.bodyJson[DesignAssetRecord])
      .apiErrors
      .doc(Tags.Designs, "Claim a staged DesignAsset upload into private content-addressed storage")
      .handler { req =>
        val r = req.fields.body
        authed(req.fields.authorization)(facade.registerDesignAsset(_, r.uploadId, r.pixelWidth, r.pixelHeight))
      },
    HttpRoute
      .getRaw(base / "designs" / "assets" / Capture[AssetId]("assetId"))
      .authorization
      .response(_.bodyStream)
      .apiErrors
      .doc(Tags.Designs, "Download an owned Design Studio photo original (authenticated)")
      .handler { req =>
        required(req.fields.authorization).map { tok =>
          run(facade.openDesignAsset(tok, req.fields.assetId)).map { case (record, content) =>
            val fileName = record.fileName.value.replaceAll("[^A-Za-z0-9._-]", "_")
            val inline   = record.format.inlineSafe
            val body     = Stream(
              Abort.recoverOrThrow[Unit, BlobError, Nothing, Emit[Chunk[Span[Byte]]] & Async](e =>
                throw new java.io.IOException(s"Reading design asset '${record.id.value}' failed: ${e.message}")
              )(content.body.emit)
            )
            HttpResponse.ok
              .addField("body", body)
              .setHeader("Content-Type", content.info.contentType.value)
              .setHeader(
                "Content-Disposition",
                s"""${if inline then "inline" else "attachment"}; filename="$fileName""""
              )
              .setHeader("X-Content-Type-Options", "nosniff")
              .setHeader(
                "Content-Security-Policy",
                "default-src 'none'; style-src 'unsafe-inline'; img-src data:; sandbox"
              )
              .cacheControl("private, max-age=3600")
          }
        }
      },
    HttpRoute
      .getRaw(base / "designs" / Capture[DesignId]("designId"))
      .authorization
      .response(_.bodyJson[DesignProject])
      .apiErrors
      .doc(Tags.Designs, "Get one owned design project")
      .handler(req => authed(req.fields.authorization)(facade.getDesign(_, req.fields.designId))),
    HttpRoute
      .putRaw(base / "designs" / Capture[DesignId]("designId"))
      .authorization
      .request(_.bodyJson[SaveDesignRequest])
      .response(_.bodyJson[DesignProject])
      .apiErrors
      .doc(Tags.Designs, "Save a design project with optimistic concurrency (409 on revision conflict)")
      .handler { req =>
        val r = req.fields.body
        authed(req.fields.authorization)(
          facade.saveDesign(_, req.fields.designId, r.expectedRevision, r.name, r.document)
        )
      },
    HttpRoute
      .patchRaw(base / "designs" / Capture[DesignId]("designId") / "name")
      .authorization
      .request(_.bodyJson[RenameDesignRequest])
      .response(_.bodyJson[DesignProject])
      .apiErrors
      .doc(Tags.Designs, "Rename an owned design project")
      .handler(req =>
        authed(req.fields.authorization)(facade.renameDesign(_, req.fields.designId, req.fields.body.name))
      ),
    HttpRoute
      .postRaw(base / "designs" / Capture[DesignId]("designId") / "duplicate")
      .authorization
      .request(_.bodyJson[DuplicateDesignRequest])
      .response(_.bodyJson[DesignProject])
      .apiErrors
      .doc(Tags.Designs, "Duplicate an owned design project into a fresh draft")
      .handler(req =>
        authed(req.fields.authorization)(facade.duplicateDesign(_, req.fields.designId, req.fields.body.name))
      ),
    HttpRoute
      .deleteRaw(base / "designs" / Capture[DesignId]("designId"))
      .authorization
      .response(_.status(HttpStatus.NoContent))
      .apiErrors
      .doc(Tags.Designs, "Delete (or archive if submitted) an owned design project")
      .handler(req =>
        required(req.fields.authorization)
          .map(tok => run(facade.deleteDesign(tok, req.fields.designId)).andThen(HttpResponse.noContent))
      )
  )

object StorefrontRoutes:
  private[http] val base: HttpPath[Any] = api / "storefront"

  /** Error envelopes — one concrete type per HTTP status (kyo-http maps error types to statuses). */
  sealed trait Failure
  final case class BadRequest(message: String, error: StorefrontError)           extends Failure derives Schema
  final case class Unauthorized(message: String, error: StorefrontError)         extends Failure derives Schema
  final case class Forbidden(message: String, error: StorefrontError)            extends Failure derives Schema
  final case class NotFound(message: String, error: StorefrontError)             extends Failure derives Schema
  final case class Conflict(message: String, error: StorefrontError)             extends Failure derives Schema
  final case class Gone(message: String, error: StorefrontError)                 extends Failure derives Schema
  final case class PayloadTooLarge(message: String, error: StorefrontError)      extends Failure derives Schema
  final case class UnsupportedMediaType(message: String, error: StorefrontError) extends Failure derives Schema
  final case class UnprocessableEntity(message: String, error: StorefrontError)  extends Failure derives Schema
  final case class TooManyRequests(message: String, error: StorefrontError)      extends Failure derives Schema
  final case class ServiceUnavailable(message: String, error: StorefrontError)   extends Failure derives Schema

  object Failure:
    def apply(e: StorefrontError): Failure =
      mpbuilder.api.ApiConventions.statusOf(e) match
        case 401 => Unauthorized(e.message, e)
        case 403 => Forbidden(e.message, e)
        case 404 => NotFound(e.message, e)
        case 409 => Conflict(e.message, e)
        case 410 => Gone(e.message, e)
        case 413 => PayloadTooLarge(e.message, e)
        case 415 => UnsupportedMediaType(e.message, e)
        case 422 => UnprocessableEntity(e.message, e)
        case 429 => TooManyRequests(e.message, e)
        case 503 => ServiceUnavailable(e.message, e)
        case _   => BadRequest(e.message, e)

  extension [In, Out, E](route: HttpRoute[In, Out, E])
    /** Declares the optional `X-Order-Key` header (a guest order link's secret) as request field `orderKey`. */
    private transparent inline def orderKey =
      route.request(_.headerOpt[String]("orderKey", StorefrontApi.OrderKeyHeader))

    private inline def apiErrors: HttpRoute[In, Out, E | Failure] =
      route
        .error[BadRequest](HttpStatus.BadRequest)
        .error[Unauthorized](HttpStatus.Unauthorized)
        .error[Forbidden](HttpStatus.Forbidden)
        .error[NotFound](HttpStatus.NotFound)
        .error[Conflict](HttpStatus.Conflict)
        .error[Gone](HttpStatus.Gone)
        .error[PayloadTooLarge](HttpStatus.PayloadTooLarge)
        .error[UnsupportedMediaType](HttpStatus.UnsupportedMediaType)
        .error[UnprocessableEntity](HttpStatus.UnprocessableEntity)
        .error[TooManyRequests](HttpStatus.TooManyRequests)
        .error[ServiceUnavailable](HttpStatus.ServiceUnavailable)

  private given HttpCodec[OrderId]     = opaqueCodec(OrderId(_), _.value)
  private given HttpCodec[OrderLineId] = opaqueCodec(OrderLineId(_), _.value)
  private given HttpCodec[ArtworkId]   = opaqueCodec(ArtworkId(_), _.value)
  private given HttpCodec[DesignId]    = opaqueCodec(DesignId(_), _.value)
  private given HttpCodec[AssetId]     = opaqueCodec(AssetId(_), _.value)
  private given HttpCodec[UploadId]    = opaqueCodec(UploadId(_), _.value)
  private given HttpCodec[PartNumber]  = opaqueCodec(PartNumber.parse, _.value.toString)
  private given HttpCodec[Currency]    = enumCodec(Currency.values)

  /** Public constructor for composition roots: routes over any `StorefrontFacade`. */
  def apply(
      facade: StorefrontFacade,
      uploadFilter: HttpFilter.Passthrough[Nothing],
      sessionFilter: HttpFilter.Passthrough[Nothing],
      uploadPartSize: ByteSize
  ): StorefrontRoutes =
    new StorefrontRoutes(facade, uploadFilter, sessionFilter, uploadPartSize)
