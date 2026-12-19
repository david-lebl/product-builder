package mpbuilder.storefront
package http

import api.*
import api.StorefrontEndpoints as E
import mpbuilder.api.{UploadInstruction, UploadReceipt}
import mpbuilder.api.ApiTapir.{ApiFailure, apiFailure}
import mpbuilder.api.server.ApiServer.{bearerToken, throttleWhen}
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.shared.*
import sttp.model.Method
import sttp.shared.Identity
import sttp.tapir.AnyEndpoint
import sttp.tapir.model.ServerRequest
import sttp.tapir.server.ServerEndpoint
import sttp.tapir.server.interceptor.RequestInterceptor

/** Inbound HTTP adapter: Tapir → direct-style (`Identity`) server endpoints for `/api/v1/storefront`, bound to
  * `StorefrontFacade`.
  */
final class StorefrontRoutes private[storefront] (
    facade: StorefrontFacade,
    /** Applied to the upload routes — announcing a file and receiving its parts (rate limiting). */
    uploadLimit: RequestInterceptor[Identity],
    /** Applied to guest-session creation (rate limiting). */
    sessionLimit: RequestInterceptor[Identity],
    /** Size of upload parts (`ArtworkStoragePolicy.uploadPartSize`). */
    uploadPartSize: ByteSize
):

  private def fail(e: StorefrontError): ApiFailure[StorefrontError] =
    apiFailure(e, e.message)

  private def run[A](v: Either[StorefrontError, A]): Either[ApiFailure[StorefrontError], A] =
    v.left.map(fail)

  private def required(header: Option[String]): Either[ApiFailure[StorefrontError], SessionToken] =
    bearerToken(header).toRight(fail(StorefrontError.IdentityFailure(IdentityError.SessionNotFound)))

  /** Runs `f` with the caller's session (`Authorization: Bearer …`, 401 when missing). */
  private def authed[A](header: Option[String])(
      f: SessionToken => Either[StorefrontError, A]
  ): Either[ApiFailure[StorefrontError], A] =
    required(header).flatMap(tok => run(f(tok)))

  /** A guest order link's key from its `X-Order-Key` header; a missing or malformed key is an unknown link. */
  private def parseOrderKey(header: Option[String]): Either[ApiFailure[StorefrontError], OrderAccessKey] =
    header
      .flatMap(OrderAccessKey(_).toOption)
      .toRight(fail(StorefrontError.OrderFailure(OrderError.OrderLinkNotFound)))

  /** [[authed]] on the guest order a link opens. */
  private def linked[A](authorization: Option[String], orderKey: Option[String])(
      f: (SessionToken, OrderAccess) => Either[StorefrontError, A]
  ): Either[ApiFailure[StorefrontError], A] =
    parseOrderKey(orderKey).flatMap(key => authed(authorization)(f(_, OrderAccess.Link(key))))

  private def mine(orderId: OrderId): OrderAccess = OrderAccess.Mine(orderId)

  private val standardEndpoints: List[ServerEndpoint[Any, Identity]] = List(
    // ── Catalog & Product Builder
    E.getCatalog.serverLogic[Identity](_ => Right(facade.getCatalog)),
    E.listShowcaseListings.serverLogic[Identity](_ => Right(facade.listShowcaseListings)),
    E.getExchangeRate.serverLogic[Identity] { case (from, to) => run(facade.getExchangeRate(from, to)) },
    E.compatibleFinishes.serverLogic[Identity] { r =>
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
    E.finishParameterLimits.serverLogic[Identity] { r =>
      run(facade.finishParameterLimits(r.categoryId, r.componentKey, r.materialId, r.printingMethodId))
    },
    E.configureAndQuote.serverLogic[Identity] { case (authorization, r) =>
      run(facade.configureAndQuote(r.cmd, r.currency, r.speed, bearerToken(authorization), r.promoCode, r.lang))
    },
    E.pricePreset.serverLogic[Identity] { case (authorization, r) =>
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
    E.quotePriceMatrix.serverLogic[Identity] { case (authorization, r) =>
      run(facade.quotePriceMatrix(r.cmd, r.quantities, r.currency, bearerToken(authorization), r.promoCode))
    },
    // ── Session & Authentication (startSession is throttled separately below)
    E.currentSession.serverLogic[Identity](auth => authed(auth)(facade.currentSession)),
    E.loginWithPassword.serverLogic[Identity] { case (auth, r) =>
      authed(auth)(facade.loginWithPassword(_, r.email, r.password))
    },
    E.requestCustomerOtp.serverLogic[Identity](r => run(facade.requestCustomerOtp(r.identifier, r.language))),
    E.verifyOtp.serverLogic[Identity] { case (auth, r) =>
      authed(auth)(facade.verifyOtp(_, r.challengeId, r.code))
    },
    E.logout.serverLogic[Identity](auth => required(auth).map(facade.logout)),
    // ── Company Registry
    E.lookupCompany.serverLogic[Identity] { case (query, auth) => authed(auth)(facade.lookupCompany(_, query)) },
    // ── Cart
    E.getCart.serverLogic[Identity](auth => authed(auth)(facade.getCart(_).map(CartResponse(_)))),
    E.addCartLine.serverLogic[Identity] { case (auth, r) =>
      authed(auth)(
        facade.addConfiguredProductToCart(_, r.cmd, r.currency, r.speed, r.copies, r.artworkIds, r.productionNote)
      )
    },
    E.getCartLineConfiguration.serverLogic[Identity] { case (lineId, auth) =>
      authed(auth)(facade.getCartLineConfiguration(_, lineId))
    },
    E.updateCartLineConfiguration.serverLogic[Identity] { case (lineId, auth, r) =>
      authed(auth)(
        facade.updateCartLineConfiguration(_, lineId, r.cmd, r.currency, r.speed, r.artworkIds, r.productionNote)
      )
    },
    E.updateCartLineCopies.serverLogic[Identity] { case (lineId, auth, r) =>
      authed(auth)(facade.updateCartLineCopies(_, lineId, r.copies))
    },
    E.removeCartLine.serverLogic[Identity] { case (lineId, auth) =>
      authed(auth)(facade.removeCartLine(_, lineId).map(CartResponse(_)))
    },
    E.clearCart.serverLogic[Identity](auth => authed(auth)(facade.clearCart)),
    E.applyCartPromo.serverLogic[Identity] { case (auth, r) => authed(auth)(facade.applyCartPromo(_, r.code)) },
    E.removeCartPromo.serverLogic[Identity](auth => authed(auth)(facade.removeCartPromo(_).map(CartResponse(_)))),
    // ── Checkout
    E.getCheckoutOptions.serverLogic[Identity] { case (auth, r) =>
      authed(auth)(facade.getCheckoutOptions(_, r.source, r.currency, r.promoCode))
    },
    E.previewCheckout.serverLogic[Identity] { case (auth, r) =>
      authed(auth)(facade.previewCheckout(_, r.source, r.currency, r.deliveryChoice, r.promoCode))
    },
    E.submitCheckout.serverLogic[Identity] { case (auth, r) => authed(auth)(facade.submitCheckout(_, r)) },
    // ── My Account
    E.listMyOrders.serverLogic[Identity](auth => authed(auth)(facade.listMyOrders)),
    E.updateMyAddresses.serverLogic[Identity] { case (auth, r) =>
      authed(auth)(tok => facade.updateMyAddresses(tok, r.billingAddress, r.shippingAddresses, r.defaultShippingIndex))
    },
    E.getMyOrder.serverLogic[Identity] { case (orderId, auth) => authed(auth)(facade.getOrder(_, mine(orderId))) },
    E.getMyOrderPaymentInstructions.serverLogic[Identity] { case (orderId, auth) =>
      authed(auth)(facade.getOrderPaymentInstructions(_, mine(orderId)))
    },
    E.listMyOrderArtworks.serverLogic[Identity] { case (orderId, auth) =>
      authed(auth)(facade.listOrderArtworks(_, mine(orderId)))
    },
    E.uploadMyOrderLineArtwork.serverLogic[Identity] { case (orderId, auth, r) =>
      authed(auth)(tok => facade.uploadOrderLineArtwork(tok, mine(orderId), r.lineIndex, r.componentKey, r.payload))
    },
    E.updateMyOrderLineProductionNote.serverLogic[Identity] { case (orderId, lineId, auth, r) =>
      authed(auth)(tok => facade.updateOrderLineProductionNote(tok, mine(orderId), lineId, r.note))
    },
    E.reuploadMyOrderArtwork.serverLogic[Identity] { case (orderId, artworkId, auth, r) =>
      authed(auth)(tok => facade.reuploadOrderArtwork(tok, mine(orderId), artworkId, r))
    },
    // ── Guest Order Link
    E.getLinkedOrder.serverLogic[Identity] { case (auth, key) => linked(auth, key)(facade.getOrder) },
    E.getLinkedOrderPaymentInstructions.serverLogic[Identity] { case (auth, key) =>
      linked(auth, key)(facade.getOrderPaymentInstructions)
    },
    E.listLinkedOrderArtworks.serverLogic[Identity] { case (auth, key) =>
      linked(auth, key)(facade.listOrderArtworks)
    },
    E.uploadLinkedOrderLineArtwork.serverLogic[Identity] { case (auth, key, r) =>
      linked(auth, key)(facade.uploadOrderLineArtwork(_, _, r.lineIndex, r.componentKey, r.payload))
    },
    E.updateLinkedOrderLineProductionNote.serverLogic[Identity] { case (lineId, auth, key, r) =>
      linked(auth, key)(facade.updateOrderLineProductionNote(_, _, lineId, r.note))
    },
    E.reuploadLinkedOrderArtwork.serverLogic[Identity] { case (artworkId, auth, key, r) =>
      linked(auth, key)(facade.reuploadOrderArtwork(_, _, artworkId, r))
    },
    E.claimLinkedOrder.serverLogic[Identity] { case (auth, key) =>
      parseOrderKey(key).flatMap(k => authed(auth)(facade.linkGuestOrderToAccount(_, k)))
    },
    // ── Draft Artwork
    E.uploadDraftArtwork.serverLogic[Identity] { case (auth, r) =>
      authed(auth)(facade.uploadDraftArtwork(_, r.componentKey, r.expectedTrimSize, r.expectedPageCount, r.payload))
    },
    E.deleteDraftArtwork.serverLogic[Identity] { case (artworkId, auth) =>
      authed(auth)(facade.deleteDraftArtwork(_, artworkId))
    },
    // ── Design Studio (assets/* before {designId})
    E.listMyDesigns.serverLogic[Identity](auth => authed(auth)(facade.listMyDesigns)),
    E.createDesign.serverLogic[Identity] { case (auth, r) => authed(auth)(facade.createDesign(_, r.id, r.name, r.document)) },
    E.checkDesignAssets.serverLogic[Identity] { case (auth, r) =>
      authed(auth)(tok => facade.checkDesignAssets(tok, r.sha256s).map(m => CheckDesignAssetsResponse(m.values.toList)))
    },
    E.registerDesignAsset.serverLogic[Identity] { case (auth, r) =>
      authed(auth)(facade.registerDesignAsset(_, r.uploadId, r.pixelWidth, r.pixelHeight))
    },
    E.downloadDesignAsset.serverLogic[Identity] { case (assetId, auth) =>
      authed(auth)(facade.openDesignAsset(_, assetId)).flatMap { case (record, content) =>
        BlobStorage
          .collect(content.body)
          .left
          .map(e => fail(StorefrontError.DesignFailure(mpbuilder.design.DesignError.StorageUnavailable(e.message))))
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
    E.getDesign.serverLogic[Identity] { case (designId, auth) => authed(auth)(facade.getDesign(_, designId)) },
    E.saveDesign.serverLogic[Identity] { case (designId, auth, r) =>
      authed(auth)(facade.saveDesign(_, designId, r.expectedRevision, r.name, r.document))
    },
    E.renameDesign.serverLogic[Identity] { case (designId, auth, r) => authed(auth)(facade.renameDesign(_, designId, r.name)) },
    E.duplicateDesign.serverLogic[Identity] { case (designId, auth, r) =>
      authed(auth)(facade.duplicateDesign(_, designId, r.name))
    },
    E.deleteDesign.serverLogic[Identity] { case (designId, auth) =>
      authed(auth)(facade.deleteDesign(_, designId))
    }
  )

  private val startSessionEndpoint: ServerEndpoint[Any, Identity] =
    E.startSession.serverLogic[Identity](_ => Right(facade.startSession))

  private val uploadEndpoints: List[ServerEndpoint[Any, Identity]] = List(
    E.beginUpload.serverLogic[Identity] { case (auth, r) =>
      required(auth).flatMap { tok =>
        run(facade.beginUpload(tok, r.purpose, r.fileName, r.sizeBytes))
          .map(ticket => UploadInstruction.of(ticket, StorefrontApi.uploadParts))
      }
    },
    E.receiveUpload.serverLogic[Identity] { case (uploadId, part, auth, bytes) =>
      authed(auth)(tok => facade.receiveUpload(tok, uploadId, part, BlobStorage.streamOf(bytes)).map(UploadReceipt.of))
    }
  )

  private val sessionPath      = s"${StorefrontApi.Base}/session"
  private val uploadsPath      = s"${StorefrontApi.Base}/uploads"
  private val uploadPartsStart = s"${StorefrontApi.Base}/uploads/"

  private def requestPath(req: ServerRequest): String =
    "/" + req.pathSegments.mkString("/")

  /** Every storefront server endpoint; [[endpoints]] lists the documented ones (for OpenAPI). */
  lazy val serverEndpoints: List[ServerEndpoint[Any, Identity]] =
    standardEndpoints ++ (startSessionEndpoint :: uploadEndpoints)

  /** Rate-limiting interceptors guarding guest-session creation and staged uploads. */
  lazy val interceptors: List[RequestInterceptor[Identity]] = List(
    throttleWhen(sessionLimit)(req => req.method == Method.POST && requestPath(req) == sessionPath),
    throttleWhen(uploadLimit) { req =>
      val path = requestPath(req)
      (req.method == Method.POST && path == uploadsPath) ||
      (req.method == Method.PUT && path.startsWith(uploadPartsStart))
    }
  )

  def endpoints: List[AnyEndpoint] = E.all

object StorefrontRoutes:
  /** Public constructor for composition roots: server endpoints over any `StorefrontFacade`. */
  def apply(
      facade: StorefrontFacade,
      uploadLimit: RequestInterceptor[Identity],
      sessionLimit: RequestInterceptor[Identity],
      uploadPartSize: ByteSize
  ): StorefrontRoutes =
    new StorefrontRoutes(facade, uploadLimit, sessionLimit, uploadPartSize)
