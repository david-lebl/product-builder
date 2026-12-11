package mpbuilder.storefront
package http

import api.*
import api.StorefrontApi.Tags
import api.StorefrontApiCodecs.given
import cats.data.EitherT
import cats.effect.IO
import mpbuilder.api.{ApiConventions, BeginUploadRequest, UploadInstruction, UploadReceipt}
import mpbuilder.api.server.ApiSchemas.given
import StorefrontApiSchemas.given
import mpbuilder.api.server.ApiServer.*
import mpbuilder.artwork.{ArtworkSubmissionView, PartNumber, UploadId}
import mpbuilder.catalog.*
import mpbuilder.customers.{CustomerView, RegisteredCompany}
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.shared.*
import sttp.capabilities.fs2.Fs2Streams
import sttp.model.{Header, StatusCode}
import sttp.tapir.*
import sttp.tapir.generic.auto.*
import sttp.tapir.json.circe.*
import sttp.tapir.server.ServerEndpoint

/** Inbound HTTP adapter: Tapir endpoints for `/api/v1/storefront`, bound to `StorefrontFacade` (served by http4s,
  * documented in the OpenAPI document).
  */
final class StorefrontRoutes private[storefront] (
    facade: StorefrontFacade,
    /** Size of upload parts (`ArtworkStoragePolicy.uploadPartSize`): the most of a refused part's body read to drop. */
    uploadPartSize: ByteSize
):
  import StorefrontRoutes.{given, *}

  private type Out[A] = IO[Either[Failure[StorefrontError], A]]

  private def run[A](v: EitherT[IO, StorefrontError, A]): Out[A] = v.leftMap(e => failure(e, e.message)).value

  private def ok[A](v: EitherT[IO, StorefrontError, A]): Out[A] = run(v)
  private def ok[A](v: IO[A]): Out[A]                           = v.map(Right(_))

  private def required(header: Option[String]): EitherT[IO, StorefrontError, SessionToken] =
    bearerToken(header).orFail(StorefrontError.IdentityFailure(IdentityError.SessionNotFound))

  /** Runs `f` with the caller's session (`Authorization: Bearer …`, 401 when missing). */
  private def authed[A](header: Option[String])(f: SessionToken => EitherT[IO, StorefrontError, A]): Out[A] =
    run(required(header).flatMap(f))

  /** A guest order link's key from its `X-Order-Key` header; a missing or malformed key is an unknown link. */
  private def parseOrderKey(header: Option[String]): EitherT[IO, StorefrontError, OrderAccessKey] =
    header.flatMap(OrderAccessKey(_).toOption).orFail(StorefrontError.OrderFailure(OrderError.OrderLinkNotFound))

  /** [[authed]] on the guest order a link opens. */
  private def linked[A](authorization: Option[String], orderKey: Option[String])(
      f: (SessionToken, OrderAccess) => EitherT[IO, StorefrontError, A]
  ): Out[A] =
    run(for
      key <- parseOrderKey(orderKey)
      tok <- required(authorization)
      a   <- f(tok, OrderAccess.Link(key))
    yield a)

  val endpoints: List[ServerEndpoint[Fs2Streams[IO], IO]] = List(
    endpoint.get
      .in(base / "catalog")
      .out(jsonBody[ProductCatalog])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Active product catalog")
      .serverLogic { _ =>
        ok(facade.getCatalog)
      },
    endpoint.get
      .in(base / "showcases")
      .out(jsonBody[List[ShowcaseListing]])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Showcase listings (sorted)")
      .serverLogic { _ =>
        ok(facade.listShowcaseListings)
      },
    endpoint.get
      .in(base / "currency" / "rate" / path[Currency]("from") / path[Currency]("to"))
      .out(jsonBody[ExchangeRateQuote])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Exchange rate between two currencies")
      .serverLogic { (from, to) =>
        ok(facade.getExchangeRate(from, to))
      },
    endpoint.post
      .in(base / "builder" / "compatible-finishes")
      .in(jsonBody[CompatibleFinishesRequest])
      .out(jsonBody[List[Finish]])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Finishes compatible with the selected component material/method")
      .serverLogic { body =>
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
    endpoint.post
      .in(base / "builder" / "finish-limits")
      .in(jsonBody[FinishLimitsRequest])
      .out(jsonBody[Map[FinishType, BigDecimal]])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Rule-derived maxima for finish parameters")
      .serverLogic { body =>
        val r = body
        ok(facade.finishParameterLimits(r.categoryId, r.componentKey, r.materialId, r.printingMethodId))
      },
    endpoint.post
      .in(base / "builder" / "quote")
      .in(authorization)
      .in(jsonBody[ConfigureAndQuoteRequest])
      .out(jsonBody[ProductBuilderQuoteResult])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Configure a product and price it (B2B dual pricing when signed in)")
      .serverLogic { (authorization, body) =>
        val r = body
        ok(
          facade
            .configureAndQuote(r.cmd, r.currency, r.speed, bearerToken(authorization), r.promoCode, r.lang)
        )
      },
    endpoint.post
      .in(base / "builder" / "preset-quote")
      .in(authorization)
      .in(jsonBody[PricePresetRequest])
      .out(jsonBody[ProductBuilderQuoteResult])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Price a category preset")
      .serverLogic { (authorization, body) =>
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
    endpoint.post
      .in(base / "builder" / "price-matrix")
      .in(authorization)
      .in(jsonBody[PriceMatrixRequest])
      .out(jsonBody[PriceMatrix])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Quantity × speed price tier matrix for a configuration")
      .serverLogic { (authorization, body) =>
        val r = body
        ok(facade.quotePriceMatrix(r.cmd, r.quantities, r.currency, bearerToken(authorization), r.promoCode))
      },
    endpoint.post
      .in(base / "session")
      .out(jsonBody[ShopperSession])
      .errorOut(failures)
      .tag(Tags.Auth)
      .summary("Start a guest session (send its token as `Authorization: Bearer` on every shopper call)")
      .serverLogic { _ =>
        ok(facade.startSession)
      },
    endpoint.get
      .in(base / "session")
      .in(authorization)
      .out(jsonBody[ShopperSession])
      .errorOut(failures)
      .tag(Tags.Auth)
      .summary("The caller's session and, when signed in, customer account (401 once expired)")
      .serverLogic { authorization =>
        authed(authorization)(facade.currentSession)
      },
    endpoint.post
      .in(base / "auth" / "login")
      .in(authorization)
      .in(jsonBody[PasswordLoginRequest])
      .out(jsonBody[SignedIn])
      .errorOut(failures)
      .tag(Tags.Auth)
      .summary("Password sign-in; replaces the caller's session (guest drafts and cart move to the customer)")
      .serverLogic { (authorization, body) =>
        val r = body
        authed(authorization)(facade.loginWithPassword(_, r.email, r.password))
      },
    endpoint.post
      .in(base / "auth" / "otp" / "request")
      .in(jsonBody[OtpRequest])
      .out(jsonBody[OtpChallengeView])
      .errorOut(failures)
      .tag(Tags.Auth)
      .summary("Request a passwordless one-time code (e-mail, IČO or DIČ)")
      .serverLogic { body =>
        ok(facade.requestCustomerOtp(body.identifier, body.language))
      },
    endpoint.post
      .in(base / "auth" / "otp" / "verify")
      .in(authorization)
      .in(jsonBody[OtpVerifyRequest])
      .out(jsonBody[SignedIn])
      .errorOut(failures)
      .tag(Tags.Auth)
      .summary("Verify a one-time code; replaces the caller's session like password sign-in")
      .serverLogic { (authorization, body) =>
        val r = body
        authed(authorization)(facade.verifyOtp(_, r.challengeId, r.code))
      },
    endpoint.post
      .in(base / "auth" / "logout")
      .in(authorization)
      .out(jsonBody[ShopperSession])
      .errorOut(failures)
      .tag(Tags.Auth)
      .summary("Revoke the session; returns a fresh guest session")
      .serverLogic { authorization =>
        authed(authorization)(facade.logout(_).liftE)
      },
    endpoint.get
      .in(base / "company-registry" / path[String]("query"))
      .in(authorization)
      .out(jsonBody[RegisteredCompany])
      .errorOut(failures)
      .tag(Tags.Registry)
      .summary("Look a company up in ARES by IČO or legal-entity DIČ, to pre-fill company details")
      .serverLogic { (query, authorization) =>
        authed(authorization)(facade.lookupCompany(_, query))
      },
    endpoint.get
      .in(base / "cart")
      .in(authorization)
      .out(jsonBody[CartResponse])
      .errorOut(failures)
      .tag(Tags.Cart)
      .summary("The session's cart (absent until something is added)")
      .serverLogic { authorization =>
        authed(authorization)(facade.getCart(_).map(CartResponse(_)))
      },
    endpoint.post
      .in(base / "cart" / "lines")
      .in(authorization)
      .in(jsonBody[AddToCartRequest])
      .out(jsonBody[CartView])
      .errorOut(failures)
      .tag(Tags.Cart)
      .summary("Add a configured product to the cart")
      .serverLogic { (authorization, body) =>
        val r = body
        authed(authorization)(
          facade.addConfiguredProductToCart(_, r.cmd, r.currency, r.speed, r.copies, r.artworkIds, r.productionNote)
        )
      },
    endpoint.get
      .in(base / "cart" / "lines" / path[OrderLineId]("lineId") / "configuration")
      .in(authorization)
      .out(jsonBody[CartLineConfiguration])
      .errorOut(failures)
      .tag(Tags.Cart)
      .summary("A cart line's configuration, to re-open it in the configurator (edit / copy as alternative)")
      .serverLogic { (lineId, authorization) =>
        authed(authorization)(facade.getCartLineConfiguration(_, lineId))
      },
    endpoint.put
      .in(base / "cart" / "lines" / path[OrderLineId]("lineId") / "configuration")
      .in(authorization)
      .in(jsonBody[UpdateCartLineRequest])
      .out(jsonBody[CartView])
      .errorOut(failures)
      .tag(Tags.Cart)
      .summary("Re-configure and re-price a cart line in place (artworks it no longer uses are deleted)")
      .serverLogic { (lineId, authorization, body) =>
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
    endpoint.patch
      .in(base / "cart" / "lines" / path[OrderLineId]("lineId"))
      .in(authorization)
      .in(jsonBody[UpdateCopiesRequest])
      .out(jsonBody[CartView])
      .errorOut(failures)
      .tag(Tags.Cart)
      .summary("Change the number of copies of a cart line")
      .serverLogic { (lineId, authorization, body) =>
        authed(authorization)(facade.updateCartLineCopies(_, lineId, body.copies))
      },
    endpoint.delete
      .in(base / "cart" / "lines" / path[OrderLineId]("lineId"))
      .in(authorization)
      .out(jsonBody[CartResponse])
      .errorOut(failures)
      .tag(Tags.Cart)
      .summary("Remove a cart line (the cart is gone once its last line is removed)")
      .serverLogic { (lineId, authorization) =>
        authed(authorization)(facade.removeCartLine(_, lineId).map(CartResponse(_)))
      },
    endpoint.delete
      .in(base / "cart" / "lines")
      .in(authorization)
      .out(statusCode(StatusCode.NoContent))
      .errorOut(failures)
      .tag(Tags.Cart)
      .summary("Empty the cart")
      .serverLogic { authorization =>
        authed(authorization)(tok => facade.clearCart(tok))
      },
    endpoint.put
      .in(base / "cart" / "promo")
      .in(authorization)
      .in(jsonBody[ApplyPromoRequest])
      .out(jsonBody[CartView])
      .errorOut(failures)
      .tag(Tags.Cart)
      .summary("Apply a promo code")
      .serverLogic { (authorization, body) =>
        authed(authorization)(facade.applyCartPromo(_, body.code))
      },
    endpoint.delete
      .in(base / "cart" / "promo")
      .in(authorization)
      .out(jsonBody[CartResponse])
      .errorOut(failures)
      .tag(Tags.Cart)
      .summary("Remove the applied promo code")
      .serverLogic { authorization =>
        authed(authorization)(facade.removeCartPromo(_).map(CartResponse(_)))
      },
    endpoint.post
      .in(base / "checkout" / "options")
      .in(authorization)
      .in(jsonBody[CheckoutOptionsRequest])
      .out(jsonBody[CheckoutOptionsView])
      .errorOut(failures)
      .tag(Tags.Checkout)
      .summary("Delivery & payment options with prefill")
      .serverLogic { (authorization, body) =>
        val r = body
        authed(authorization)(facade.getCheckoutOptions(_, r.source, r.currency, r.promoCode))
      },
    endpoint.post
      .in(base / "checkout" / "preview")
      .in(authorization)
      .in(jsonBody[CheckoutPreviewRequest])
      .out(jsonBody[CheckoutPreview])
      .errorOut(failures)
      .tag(Tags.Checkout)
      .summary("Totals preview for the selected delivery option")
      .serverLogic { (authorization, body) =>
        val r = body
        authed(authorization)(facade.previewCheckout(_, r.source, r.currency, r.deliveryChoice, r.promoCode))
      },
    endpoint.post
      .in(base / "checkout")
      .in(authorization)
      .in(jsonBody[SubmitCheckoutCmd])
      .out(jsonBody[CheckoutConfirmation])
      .errorOut(failures)
      .tag(Tags.Checkout)
      .summary("Place the order")
      .serverLogic { (authorization, body) =>
        authed(authorization)(facade.submitCheckout(_, body))
      },
    endpoint.get
      .in(base / "me" / "orders")
      .in(authorization)
      .out(jsonBody[List[OrderView]])
      .errorOut(failures)
      .tag(Tags.Me)
      .summary("Order history of the signed-in customer")
      .serverLogic { authorization =>
        authed(authorization)(facade.listMyOrders)
      },
    endpoint.put
      .in(base / "me" / "addresses")
      .in(authorization)
      .in(jsonBody[UpdateAddressesRequest])
      .out(jsonBody[CustomerView])
      .errorOut(failures)
      .tag(Tags.Me)
      .summary("Update billing & shipping addresses")
      .serverLogic { (authorization, body) =>
        val r = body
        authed(authorization)(tok =>
          facade.updateMyAddresses(tok, r.billingAddress, r.shippingAddresses, r.defaultShippingIndex)
        )
      },
    endpoint.get
      .in(base / "me" / "orders" / path[OrderId]("orderId"))
      .in(authorization)
      .out(jsonBody[OrderView])
      .errorOut(failures)
      .tag(Tags.Me)
      .summary("One of my orders")
      .serverLogic { (orderId, authorization) =>
        authed(authorization)(facade.getOrder(_, mine(orderId)))
      },
    endpoint.get
      .in(base / "me" / "orders" / path[OrderId]("orderId") / "payment-instructions")
      .in(authorization)
      .out(jsonBody[PaymentInstructions])
      .errorOut(failures)
      .tag(Tags.Me)
      .summary("Bank transfer / QR payment instructions")
      .serverLogic { (orderId, authorization) =>
        authed(authorization)(facade.getOrderPaymentInstructions(_, mine(orderId)))
      },
    endpoint.get
      .in(base / "me" / "orders" / path[OrderId]("orderId") / "artwork")
      .in(authorization)
      .out(jsonBody[List[ArtworkSubmissionView]])
      .errorOut(failures)
      .tag(Tags.Me)
      .summary("Artwork attached to my order")
      .serverLogic { (orderId, authorization) =>
        authed(authorization)(facade.listOrderArtworks(_, mine(orderId)))
      },
    endpoint.post
      .in(base / "me" / "orders" / path[OrderId]("orderId") / "artwork")
      .in(authorization)
      .in(jsonBody[OrderLineArtworkRequest])
      .out(jsonBody[ArtworkSubmissionView])
      .errorOut(failures)
      .tag(Tags.Me)
      .summary("Claim staged uploads as an order line's artwork (or its new revision)")
      .serverLogic { (orderId, authorization, body) =>
        val r = body
        authed(authorization)(tok =>
          facade.uploadOrderLineArtwork(tok, mine(orderId), r.lineIndex, r.componentKey, r.payload)
        )
      },
    endpoint.put
      .in(base / "me" / "orders" / path[OrderId]("orderId") / "lines" / path[OrderLineId]("lineId") / "production-note")
      .in(authorization)
      .in(jsonBody[ProductionNoteRequest])
      .out(jsonBody[OrderView])
      .errorOut(failures)
      .tag(Tags.Me)
      .summary("Set or clear an order line's production instructions (until the order is accepted)")
      .serverLogic { (orderId, lineId, authorization, body) =>
        authed(authorization)(tok => facade.updateOrderLineProductionNote(tok, mine(orderId), lineId, body.note))
      },
    endpoint.post
      .in(base / "me" / "orders" / path[OrderId]("orderId") / "artwork" / path[ArtworkId]("artworkId") / "revisions")
      .in(authorization)
      .in(jsonBody[ArtworkUploadPayload])
      .out(jsonBody[ArtworkSubmissionView])
      .errorOut(failures)
      .tag(Tags.Me)
      .summary("Claim staged uploads as a new revision of an order artwork")
      .serverLogic { (orderId, artworkId, authorization, body) =>
        authed(authorization)(tok => facade.reuploadOrderArtwork(tok, mine(orderId), artworkId, body))
      },
    endpoint.get
      .in(base / "order-link")
      .in(authorization)
      .in(header[Option[String]](StorefrontApi.OrderKeyHeader))
      .out(jsonBody[OrderView])
      .errorOut(failures)
      .tag(Tags.Link)
      .summary("The guest order the link opens")
      .serverLogic { (authorization, orderKey) =>
        linked(authorization, orderKey)(facade.getOrder)
      },
    endpoint.get
      .in(base / "order-link" / "payment-instructions")
      .in(authorization)
      .in(header[Option[String]](StorefrontApi.OrderKeyHeader))
      .out(jsonBody[PaymentInstructions])
      .errorOut(failures)
      .tag(Tags.Link)
      .summary("Bank transfer / QR payment instructions of the linked order")
      .serverLogic { (authorization, orderKey) =>
        linked(authorization, orderKey)(facade.getOrderPaymentInstructions)
      },
    endpoint.get
      .in(base / "order-link" / "artwork")
      .in(authorization)
      .in(header[Option[String]](StorefrontApi.OrderKeyHeader))
      .out(jsonBody[List[ArtworkSubmissionView]])
      .errorOut(failures)
      .tag(Tags.Link)
      .summary("Artwork attached to the linked order")
      .serverLogic { (authorization, orderKey) =>
        linked(authorization, orderKey)(facade.listOrderArtworks)
      },
    endpoint.post
      .in(base / "order-link" / "artwork")
      .in(authorization)
      .in(header[Option[String]](StorefrontApi.OrderKeyHeader))
      .in(jsonBody[OrderLineArtworkRequest])
      .out(jsonBody[ArtworkSubmissionView])
      .errorOut(failures)
      .tag(Tags.Link)
      .summary("Claim staged uploads as a linked order line's artwork (or its new revision)")
      .serverLogic { (authorization, orderKey, body) =>
        val r = body
        linked(authorization, orderKey)(
          facade.uploadOrderLineArtwork(_, _, r.lineIndex, r.componentKey, r.payload)
        )
      },
    endpoint.put
      .in(base / "order-link" / "lines" / path[OrderLineId]("lineId") / "production-note")
      .in(authorization)
      .in(header[Option[String]](StorefrontApi.OrderKeyHeader))
      .in(jsonBody[ProductionNoteRequest])
      .out(jsonBody[OrderView])
      .errorOut(failures)
      .tag(Tags.Link)
      .summary("Set or clear a linked order line's production instructions (until the order is accepted)")
      .serverLogic { (lineId, authorization, orderKey, body) =>
        linked(authorization, orderKey)(
          facade.updateOrderLineProductionNote(_, _, lineId, body.note)
        )
      },
    endpoint.post
      .in(base / "order-link" / "artwork" / path[ArtworkId]("artworkId") / "revisions")
      .in(authorization)
      .in(header[Option[String]](StorefrontApi.OrderKeyHeader))
      .in(jsonBody[ArtworkUploadPayload])
      .out(jsonBody[ArtworkSubmissionView])
      .errorOut(failures)
      .tag(Tags.Link)
      .summary("Claim staged uploads as a new revision of a linked order's artwork")
      .serverLogic { (artworkId, authorization, orderKey, body) =>
        linked(authorization, orderKey)(
          facade.reuploadOrderArtwork(_, _, artworkId, body)
        )
      },
    endpoint.post
      .in(base / "order-link" / "claim")
      .in(authorization)
      .in(header[Option[String]](StorefrontApi.OrderKeyHeader))
      .out(jsonBody[OrderView])
      .errorOut(failures)
      .tag(Tags.Link)
      .summary("Link the guest order to the signed-in customer's account and revoke its private link")
      .serverLogic { (authorization, orderKey) =>
        run(
          parseOrderKey(orderKey)
            .flatMap(key => required(authorization).flatMap(facade.linkGuestOrderToAccount(_, key)))
        )
      },
    endpoint.post
      .in(base / "uploads")
      .in(authorization)
      .in(jsonBody[BeginUploadRequest])
      .out(statusCode(StatusCode.Created))
      .out(jsonBody[UploadInstruction])
      .errorOut(failures)
      .tag(Tags.Artwork)
      .summary("Announce a file (exact size, checked against the caller's limit) and get where to send its bytes")
      .serverLogic { (authorization, body) =>
        authed(authorization)(
          facade
            .beginUpload(_, body.purpose, body.fileName, body.sizeBytes)
            .map(ticket => UploadInstruction.of(ticket, StorefrontApi.uploadParts))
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
          authed(authorization)(facade.receiveUpload(_, uploadId, part, b).map(UploadReceipt.of))
        )
      },
    endpoint.post
      .in(base / "artwork" / "drafts")
      .in(authorization)
      .in(jsonBody[DraftArtworkRequest])
      .out(jsonBody[ArtworkSubmissionView])
      .errorOut(failures)
      .tag(Tags.Artwork)
      .summary("Claim staged uploads as a draft artwork, with automated preflight")
      .serverLogic { (authorization, body) =>
        val r = body
        authed(authorization)(
          facade.uploadDraftArtwork(_, r.componentKey, r.expectedTrimSize, r.expectedPageCount, r.payload)
        )
      },
    endpoint.delete
      .in(base / "artwork" / "drafts" / path[ArtworkId]("artworkId"))
      .in(authorization)
      .out(statusCode(StatusCode.NoContent))
      .errorOut(failures)
      .tag(Tags.Artwork)
      .summary("Discard one of the session's draft artworks")
      .serverLogic { (artworkId, authorization) =>
        authed(authorization)(tok => facade.deleteDraftArtwork(tok, artworkId))
      },
    endpoint.get
      .in(base / "designs")
      .in(authorization)
      .out(jsonBody[List[DesignSummary]])
      .errorOut(failures)
      .tag(Tags.Designs)
      .summary("List the session shopper's saved designs")
      .serverLogic { authorization =>
        authed(authorization)(facade.listMyDesigns)
      },
    endpoint.post
      .in(base / "designs")
      .in(authorization)
      .in(jsonBody[CreateDesignRequest])
      .out(jsonBody[DesignProject])
      .errorOut(failures)
      .tag(Tags.Designs)
      .summary("Create a new Design Studio project")
      .serverLogic { (authorization, body) =>
        val r = body
        authed(authorization)(facade.createDesign(_, r.id, r.name, r.document))
      },
    endpoint.post
      .in(base / "designs" / "assets" / "check")
      .in(authorization)
      .in(jsonBody[CheckDesignAssetsRequest])
      .out(jsonBody[CheckDesignAssetsResponse])
      .errorOut(failures)
      .tag(Tags.Designs)
      .summary("Check which SHA-256 photo digests are already uploaded for this shopper")
      .serverLogic { (authorization, body) =>
        authed(authorization)(tok =>
          facade.checkDesignAssets(tok, body.sha256s).map(m => CheckDesignAssetsResponse(m.values.toList))
        )
      },
    endpoint.post
      .in(base / "designs" / "assets")
      .in(authorization)
      .in(jsonBody[RegisterDesignAssetRequest])
      .out(jsonBody[DesignAssetRecord])
      .errorOut(failures)
      .tag(Tags.Designs)
      .summary("Claim a staged DesignAsset upload into private content-addressed storage")
      .serverLogic { (authorization, body) =>
        val r = body
        authed(authorization)(facade.registerDesignAsset(_, r.uploadId, r.pixelWidth, r.pixelHeight))
      },
    endpoint.get
      .in(base / "designs" / "assets" / path[AssetId]("assetId"))
      .in(authorization)
      .out(headers)
      .out(octets)
      .errorOut(failures)
      .tag(Tags.Designs)
      .summary("Download an owned Design Studio photo original (authenticated)")
      .serverLogic { (assetId, authorization) =>
        authed(authorization)(facade.openDesignAsset(_, assetId).map { case (record, content) =>
          val fileName = record.fileName.value.replaceAll("[^A-Za-z0-9._-]", "_")
          val inline   = record.format.inlineSafe
          val headers  =
            List(
              Header("Content-Type", content.info.contentType.value),
              Header("Content-Disposition", s"""${if inline then "inline" else "attachment"}; filename="$fileName""""),
              Header("X-Content-Type-Options", "nosniff"),
              Header(
                "Content-Security-Policy",
                "default-src 'none'; style-src 'unsafe-inline'; img-src data:; sandbox"
              ),
              Header("Cache-Control", "private, max-age=3600")
            )
          (headers, content.body)
        })
      },
    endpoint.get
      .in(base / "designs" / path[DesignId]("designId"))
      .in(authorization)
      .out(jsonBody[DesignProject])
      .errorOut(failures)
      .tag(Tags.Designs)
      .summary("Get one owned design project")
      .serverLogic { (designId, authorization) =>
        authed(authorization)(facade.getDesign(_, designId))
      },
    endpoint.put
      .in(base / "designs" / path[DesignId]("designId"))
      .in(authorization)
      .in(jsonBody[SaveDesignRequest])
      .out(jsonBody[DesignProject])
      .errorOut(failures)
      .tag(Tags.Designs)
      .summary("Save a design project with optimistic concurrency (409 on revision conflict)")
      .serverLogic { (designId, authorization, body) =>
        val r = body
        authed(authorization)(
          facade.saveDesign(_, designId, r.expectedRevision, r.name, r.document)
        )
      },
    endpoint.patch
      .in(base / "designs" / path[DesignId]("designId") / "name")
      .in(authorization)
      .in(jsonBody[RenameDesignRequest])
      .out(jsonBody[DesignProject])
      .errorOut(failures)
      .tag(Tags.Designs)
      .summary("Rename an owned design project")
      .serverLogic { (designId, authorization, body) =>
        authed(authorization)(facade.renameDesign(_, designId, body.name))
      },
    endpoint.post
      .in(base / "designs" / path[DesignId]("designId") / "duplicate")
      .in(authorization)
      .in(jsonBody[DuplicateDesignRequest])
      .out(jsonBody[DesignProject])
      .errorOut(failures)
      .tag(Tags.Designs)
      .summary("Duplicate an owned design project into a fresh draft")
      .serverLogic { (designId, authorization, body) =>
        authed(authorization)(facade.duplicateDesign(_, designId, body.name))
      },
    endpoint.delete
      .in(base / "designs" / path[DesignId]("designId"))
      .in(authorization)
      .out(statusCode(StatusCode.NoContent))
      .errorOut(failures)
      .tag(Tags.Designs)
      .summary("Delete (or archive if submitted) an owned design project")
      .serverLogic { (designId, authorization) =>
        authed(authorization)(tok => facade.deleteDesign(tok, designId))
      }
  )

object StorefrontRoutes:
  private[http] val base: EndpointInput[Unit] = api / "storefront"

  private val failures = errorOutput[StorefrontError]

  private def mine(orderId: OrderId): OrderAccess = OrderAccess.Mine(orderId)

  private given Codec[String, OrderId, CodecFormat.TextPlain]     = opaqueCodec(OrderId(_), _.value)
  private given Codec[String, OrderLineId, CodecFormat.TextPlain] = opaqueCodec(OrderLineId(_), _.value)
  private given Codec[String, ArtworkId, CodecFormat.TextPlain]   = opaqueCodec(ArtworkId(_), _.value)
  private given Codec[String, DesignId, CodecFormat.TextPlain]    = opaqueCodec(DesignId(_), _.value)
  private given Codec[String, AssetId, CodecFormat.TextPlain]     = opaqueCodec(AssetId(_), _.value)
  private given Codec[String, UploadId, CodecFormat.TextPlain]    = opaqueCodec(UploadId(_), _.value)
  private given Codec[String, PartNumber, CodecFormat.TextPlain]  = opaqueCodec(PartNumber.parse, _.value.toString)
  private given Codec[String, Currency, CodecFormat.TextPlain]    = enumCodec(Currency.values)

  /** Public constructor for composition roots: endpoints over any `StorefrontFacade`. */
  def apply(facade: StorefrontFacade, uploadPartSize: ByteSize): StorefrontRoutes =
    new StorefrontRoutes(facade, uploadPartSize)
