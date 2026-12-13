package mpbuilder.storefront
package http

import api.*
import api.StorefrontEndpoints as E
import mpbuilder.api.{UploadInstruction, UploadReceipt}
import mpbuilder.api.ApiTapir.{ApiFailure, apiFailure}
import mpbuilder.api.server.ApiServer.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.shared.*
import sttp.tapir.AnyEndpoint
import sttp.tapir.ztapir.*
import zio.*
import zio.http.*

/** Inbound HTTP adapter: Tapir → zio-http routes for `/api/v1/storefront`, bound to `StorefrontFacade`. */
final class StorefrontRoutes private[storefront] (
    facade: StorefrontFacade,
    /** Applied to the upload routes — announcing a file and receiving its parts (rate limiting). */
    uploadLimit: HandlerAspect[Any, Unit],
    /** Applied to guest-session creation (rate limiting). */
    sessionLimit: HandlerAspect[Any, Unit],
    /** Size of upload parts (`ArtworkStoragePolicy.uploadPartSize`). */
    uploadPartSize: ByteSize
):

  private def fail(e: StorefrontError): ApiFailure[StorefrontError] =
    apiFailure(e, e.message)

  private def run[A](v: IO[StorefrontError, A]): IO[ApiFailure[StorefrontError], A] =
    v.mapError(fail)

  private def required(header: Option[String]): IO[ApiFailure[StorefrontError], SessionToken] =
    ZIO.fromOption(bearerToken(header)).orElseFail(fail(StorefrontError.IdentityFailure(IdentityError.SessionNotFound)))

  /** Runs `f` with the caller's session (`Authorization: Bearer …`, 401 when missing). */
  private def authed[A](header: Option[String])(f: SessionToken => IO[StorefrontError, A]) =
    required(header).flatMap(tok => run(f(tok)))

  /** A guest order link's key from its `X-Order-Key` header; a missing or malformed key is an unknown link. */
  private def parseOrderKey(header: Option[String]): IO[ApiFailure[StorefrontError], OrderAccessKey] =
    ZIO
      .fromOption(header.flatMap(OrderAccessKey(_).toOption))
      .orElseFail(fail(StorefrontError.OrderFailure(OrderError.OrderLinkNotFound)))

  /** [[authed]] on the guest order a link opens. */
  private def linked[A](authorization: Option[String], orderKey: Option[String])(
      f: (SessionToken, OrderAccess) => IO[StorefrontError, A]
  ) =
    parseOrderKey(orderKey).flatMap(key => authed(authorization)(f(_, OrderAccess.Link(key))))

  private def mine(orderId: OrderId): OrderAccess = OrderAccess.Mine(orderId)

  private val standardEndpoints: List[ZServerEndpoint[Any, Any]] = List(
    // ── Catalog & Product Builder
    E.getCatalog.zServerLogic(_ => run(facade.getCatalog)),
    E.listShowcaseListings.zServerLogic(_ => run(facade.listShowcaseListings)),
    E.getExchangeRate.zServerLogic { case (from, to) => run(facade.getExchangeRate(from, to)) },
    E.compatibleFinishes.zServerLogic { r =>
      run(
        facade.compatibleFinishes(
          r.categoryId,
          r.componentKey,
          r.materialId,
          r.printingMethodId,
          r.alreadySelectedFinishIds
        )
      )
    },
    E.finishParameterLimits.zServerLogic { r =>
      run(facade.finishParameterLimits(r.categoryId, r.componentKey, r.materialId, r.printingMethodId))
    },
    E.configureAndQuote.zServerLogic { case (authorization, r) =>
      run(facade.configureAndQuote(r.cmd, r.currency, r.speed, bearerToken(authorization), r.promoCode, r.lang))
    },
    E.pricePreset.zServerLogic { case (authorization, r) =>
      run(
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
    E.quotePriceMatrix.zServerLogic { case (authorization, r) =>
      run(facade.quotePriceMatrix(r.cmd, r.quantities, r.currency, bearerToken(authorization), r.promoCode))
    },
    // ── Session & Authentication (startSession is throttled separately below)
    E.currentSession.zServerLogic(auth => authed(auth)(facade.currentSession)),
    E.loginWithPassword.zServerLogic { case (auth, r) =>
      authed(auth)(facade.loginWithPassword(_, r.email, r.password))
    },
    E.requestCustomerOtp.zServerLogic(r => run(facade.requestCustomerOtp(r.identifier, r.language))),
    E.verifyOtp.zServerLogic { case (auth, r) =>
      authed(auth)(facade.verifyOtp(_, r.challengeId, r.code))
    },
    E.logout.zServerLogic(auth => authed(auth)(facade.logout)),
    // ── Company Registry
    E.lookupCompany.zServerLogic { case (query, auth) => authed(auth)(facade.lookupCompany(_, query)) },
    // ── Cart
    E.getCart.zServerLogic(auth => authed(auth)(facade.getCart(_).map(CartResponse(_)))),
    E.addCartLine.zServerLogic { case (auth, r) =>
      authed(auth)(
        facade.addConfiguredProductToCart(_, r.cmd, r.currency, r.speed, r.copies, r.artworkIds, r.productionNote)
      )
    },
    E.getCartLineConfiguration.zServerLogic { case (lineId, auth) =>
      authed(auth)(facade.getCartLineConfiguration(_, lineId))
    },
    E.updateCartLineConfiguration.zServerLogic { case (lineId, auth, r) =>
      authed(auth)(
        facade.updateCartLineConfiguration(_, lineId, r.cmd, r.currency, r.speed, r.artworkIds, r.productionNote)
      )
    },
    E.updateCartLineCopies.zServerLogic { case (lineId, auth, r) =>
      authed(auth)(facade.updateCartLineCopies(_, lineId, r.copies))
    },
    E.removeCartLine.zServerLogic { case (lineId, auth) =>
      authed(auth)(facade.removeCartLine(_, lineId).map(CartResponse(_)))
    },
    E.clearCart.zServerLogic(auth => required(auth).flatMap(tok => run(facade.clearCart(tok)).unit)),
    E.applyCartPromo.zServerLogic { case (auth, r) => authed(auth)(facade.applyCartPromo(_, r.code)) },
    E.removeCartPromo.zServerLogic(auth => authed(auth)(facade.removeCartPromo(_).map(CartResponse(_)))),
    // ── Checkout
    E.getCheckoutOptions.zServerLogic { case (auth, r) =>
      authed(auth)(facade.getCheckoutOptions(_, r.source, r.currency, r.promoCode))
    },
    E.previewCheckout.zServerLogic { case (auth, r) =>
      authed(auth)(facade.previewCheckout(_, r.source, r.currency, r.deliveryChoice, r.promoCode))
    },
    E.submitCheckout.zServerLogic { case (auth, r) => authed(auth)(facade.submitCheckout(_, r)) },
    // ── My Account
    E.listMyOrders.zServerLogic(auth => authed(auth)(facade.listMyOrders)),
    E.updateMyAddresses.zServerLogic { case (auth, r) =>
      authed(auth)(tok => facade.updateMyAddresses(tok, r.billingAddress, r.shippingAddresses, r.defaultShippingIndex))
    },
    E.getMyOrder.zServerLogic { case (orderId, auth) => authed(auth)(facade.getOrder(_, mine(orderId))) },
    E.getMyOrderPaymentInstructions.zServerLogic { case (orderId, auth) =>
      authed(auth)(facade.getOrderPaymentInstructions(_, mine(orderId)))
    },
    E.listMyOrderArtworks.zServerLogic { case (orderId, auth) =>
      authed(auth)(facade.listOrderArtworks(_, mine(orderId)))
    },
    E.uploadMyOrderLineArtwork.zServerLogic { case (orderId, auth, r) =>
      authed(auth)(tok => facade.uploadOrderLineArtwork(tok, mine(orderId), r.lineIndex, r.componentKey, r.payload))
    },
    E.updateMyOrderLineProductionNote.zServerLogic { case (orderId, lineId, auth, r) =>
      authed(auth)(tok => facade.updateOrderLineProductionNote(tok, mine(orderId), lineId, r.note))
    },
    E.reuploadMyOrderArtwork.zServerLogic { case (orderId, artworkId, auth, r) =>
      authed(auth)(tok => facade.reuploadOrderArtwork(tok, mine(orderId), artworkId, r))
    },
    // ── Guest Order Link
    E.getLinkedOrder.zServerLogic { case (auth, key) => linked(auth, key)(facade.getOrder) },
    E.getLinkedOrderPaymentInstructions.zServerLogic { case (auth, key) =>
      linked(auth, key)(facade.getOrderPaymentInstructions)
    },
    E.listLinkedOrderArtworks.zServerLogic { case (auth, key) => linked(auth, key)(facade.listOrderArtworks) },
    E.uploadLinkedOrderLineArtwork.zServerLogic { case (auth, key, r) =>
      linked(auth, key)(facade.uploadOrderLineArtwork(_, _, r.lineIndex, r.componentKey, r.payload))
    },
    E.updateLinkedOrderLineProductionNote.zServerLogic { case (lineId, auth, key, r) =>
      linked(auth, key)(facade.updateOrderLineProductionNote(_, _, lineId, r.note))
    },
    E.reuploadLinkedOrderArtwork.zServerLogic { case (artworkId, auth, key, r) =>
      linked(auth, key)(facade.reuploadOrderArtwork(_, _, artworkId, r))
    },
    E.claimLinkedOrder.zServerLogic { case (auth, key) =>
      parseOrderKey(key).flatMap(k => authed(auth)(facade.linkGuestOrderToAccount(_, k)))
    },
    // ── Draft Artwork
    E.uploadDraftArtwork.zServerLogic { case (auth, r) =>
      authed(auth)(facade.uploadDraftArtwork(_, r.componentKey, r.expectedTrimSize, r.expectedPageCount, r.payload))
    },
    E.deleteDraftArtwork.zServerLogic { case (artworkId, auth) =>
      required(auth).flatMap(tok => run(facade.deleteDraftArtwork(tok, artworkId)).unit)
    },
    // ── Design Studio (assets/* before {designId})
    E.listMyDesigns.zServerLogic(auth => authed(auth)(facade.listMyDesigns)),
    E.createDesign.zServerLogic { case (auth, r) => authed(auth)(facade.createDesign(_, r.id, r.name, r.document)) },
    E.checkDesignAssets.zServerLogic { case (auth, r) =>
      authed(auth)(tok => facade.checkDesignAssets(tok, r.sha256s).map(m => CheckDesignAssetsResponse(m.values.toList)))
    },
    E.registerDesignAsset.zServerLogic { case (auth, r) =>
      authed(auth)(facade.registerDesignAsset(_, r.uploadId, r.pixelWidth, r.pixelHeight))
    },
    E.downloadDesignAsset.zServerLogic { case (assetId, auth) =>
      authed(auth)(facade.openDesignAsset(_, assetId)).flatMap { case (record, content) =>
        BlobStorage
          .collect(content.body)
          .mapError(e =>
            fail(StorefrontError.DesignFailure(mpbuilder.design.DesignError.StorageUnavailable(e.message)))
          )
          .map { bytes =>
            val fileName = record.fileName.value.replaceAll("[^A-Za-z0-9._-]", "_")
            val inline   = record.format.inlineSafe
            (
              bytes,
              Some(content.info.contentType.value),
              Some(s"""${if inline then "inline" else "attachment"}; filename="$fileName""""),
              Some("nosniff"),
              Some("default-src 'none'; style-src 'unsafe-inline'; img-src data:; sandbox"),
              Some("private, max-age=3600")
            )
          }
      }
    },
    E.getDesign.zServerLogic { case (designId, auth) => authed(auth)(facade.getDesign(_, designId)) },
    E.saveDesign.zServerLogic { case (designId, auth, r) =>
      authed(auth)(facade.saveDesign(_, designId, r.expectedRevision, r.name, r.document))
    },
    E.renameDesign.zServerLogic { case (designId, auth, r) => authed(auth)(facade.renameDesign(_, designId, r.name)) },
    E.duplicateDesign.zServerLogic { case (designId, auth, r) =>
      authed(auth)(facade.duplicateDesign(_, designId, r.name))
    },
    E.deleteDesign.zServerLogic { case (designId, auth) =>
      required(auth).flatMap(tok => run(facade.deleteDesign(tok, designId)).unit)
    }
  )

  private val startSessionEndpoint: ZServerEndpoint[Any, Any] =
    E.startSession.zServerLogic(_ => run(facade.startSession))

  private val uploadEndpoints: List[ZServerEndpoint[Any, Any]] = List(
    E.beginUpload.zServerLogic { case (auth, r) =>
      required(auth).flatMap { tok =>
        run(facade.beginUpload(tok, r.purpose, r.fileName, r.sizeBytes))
          .map(ticket => UploadInstruction.of(ticket, StorefrontApi.uploadParts))
      }
    },
    E.receiveUpload.zServerLogic { case (uploadId, part, auth, bytes) =>
      authed(auth)(tok => facade.receiveUpload(tok, uploadId, part, BlobStorage.streamOf(bytes)).map(UploadReceipt.of))
    }
  )

  private val sessionPath      = s"${StorefrontApi.Base}/session"
  private val uploadsPath      = s"${StorefrontApi.Base}/uploads"
  private val uploadPartsStart = s"${StorefrontApi.Base}/uploads/"

  /** Every storefront route; [[endpoints]] lists the documented ones (for OpenAPI). */
  lazy val routes: Routes[Any, Response] =
    toRoutes(standardEndpoints ++ (startSessionEndpoint :: uploadEndpoints)) @@
      throttleWhen(sessionLimit)(req => req.method == Method.POST && req.path.encode == sessionPath) @@
      throttleWhen(uploadLimit)(req =>
        (req.method == Method.POST && req.path.encode == uploadsPath) ||
          (req.method == Method.PUT && req.path.encode.startsWith(uploadPartsStart))
      )

  def endpoints: List[AnyEndpoint] = E.all

object StorefrontRoutes:
  /** Public constructor for composition roots: routes over any `StorefrontFacade`. */
  def apply(
      facade: StorefrontFacade,
      uploadLimit: HandlerAspect[Any, Unit],
      sessionLimit: HandlerAspect[Any, Unit],
      uploadPartSize: ByteSize
  ): StorefrontRoutes =
    new StorefrontRoutes(facade, uploadLimit, sessionLimit, uploadPartSize)
