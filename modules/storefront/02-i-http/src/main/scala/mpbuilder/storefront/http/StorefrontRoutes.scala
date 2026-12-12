package mpbuilder.storefront
package http

import api.*
import api.StorefrontEndpoints as E
import cats.data.EitherT
import cats.effect.IO
import mpbuilder.api.ApiEndpoints.*
import mpbuilder.api.server.ApiServer.*
import mpbuilder.api.{UploadInstruction, UploadReceipt}
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.shared.*
import sttp.capabilities.fs2.Fs2Streams
import sttp.model.Header
import sttp.tapir.server.ServerEndpoint

/** Inbound HTTP adapter: binds the shared [[StorefrontEndpoints]] (`/api/v1/storefront`) to `StorefrontFacade`
  * (served by http4s, documented in the OpenAPI document).
  */
final class StorefrontRoutes private[storefront] (
    facade: StorefrontFacade,
    /** Size of upload parts (`ArtworkStoragePolicy.uploadPartSize`): the most of a refused part's body read to drop. */
    uploadPartSize: ByteSize
):
  private type Out[A] = IO[Either[Failure[StorefrontError], A]]

  private def run[A](v: EitherT[IO, StorefrontError, A]): Out[A] = v.leftMap(e => failure(e, e.message)).value
  private def ok[A](v: EitherT[IO, StorefrontError, A]): Out[A]  = run(v)
  private def ok[A](v: IO[A]): Out[A]                            = v.map(Right(_))

  private def required(token: Option[SessionToken]): EitherT[IO, StorefrontError, SessionToken] =
    token.orFail(StorefrontError.IdentityFailure(IdentityError.SessionNotFound))

  /** Runs `f` with the caller's session (`Authorization: Bearer …`, 401 when missing). */
  private def authed[A](token: Option[SessionToken])(f: SessionToken => EitherT[IO, StorefrontError, A]): Out[A] =
    run(required(token).flatMap(f))

  private def requiredKey(key: Option[OrderAccessKey]): EitherT[IO, StorefrontError, OrderAccessKey] =
    key.orFail(StorefrontError.OrderFailure(OrderError.OrderLinkNotFound))

  /** [[authed]] on the guest order a link opens. */
  private def linked[A](token: Option[SessionToken], orderKey: Option[OrderAccessKey])(
      f: (SessionToken, OrderAccess) => EitherT[IO, StorefrontError, A]
  ): Out[A] =
    run(for
      key <- requiredKey(orderKey)
      tok <- required(token)
      a   <- f(tok, OrderAccess.Link(key))
    yield a)

  private def mine(orderId: OrderId): OrderAccess = OrderAccess.Mine(orderId)

  val endpoints: List[ServerEndpoint[Fs2Streams[IO], IO]] = List(
    E.getCatalog.serverLogic(_ => ok(facade.getCatalog)),
    E.listShowcaseListings.serverLogic(_ => ok(facade.listShowcaseListings)),
    E.getExchangeRate.serverLogic((from, to) => ok(facade.getExchangeRate(from, to))),
    E.compatibleFinishes.serverLogic { r =>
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
    E.finishParameterLimits.serverLogic { r =>
      ok(facade.finishParameterLimits(r.categoryId, r.componentKey, r.materialId, r.printingMethodId))
    },
    E.configureAndQuote.serverLogic { (token, r) =>
      ok(facade.configureAndQuote(r.cmd, r.currency, r.speed, token, r.promoCode, r.lang))
    },
    E.pricePreset.serverLogic { (token, r) =>
      ok(facade.pricePreset(r.categoryId, r.presetId, r.currency, r.speed, r.specsOverride, token, r.lang))
    },
    E.quotePriceMatrix.serverLogic { (token, r) =>
      ok(facade.quotePriceMatrix(r.cmd, r.quantities, r.currency, token, r.promoCode))
    },
    E.startSession.serverLogic(_ => ok(facade.startSession)),
    E.currentSession.serverLogic(authed(_)(facade.currentSession)),
    E.loginWithPassword.serverLogic { (token, r) =>
      authed(token)(facade.loginWithPassword(_, r.email, r.password))
    },
    E.requestCustomerOtp.serverLogic(r => ok(facade.requestCustomerOtp(r.identifier, r.language))),
    E.verifyOtp.serverLogic { (token, r) =>
      authed(token)(facade.verifyOtp(_, r.challengeId, r.code))
    },
    E.logout.serverLogic(authed(_)(facade.logout(_).liftE)),
    E.lookupCompany.serverLogic { (query, token) =>
      authed(token)(facade.lookupCompany(_, query))
    },
    E.getCart.serverLogic(authed(_)(facade.getCart(_).map(CartResponse(_)))),
    E.addToCart.serverLogic { (token, r) =>
      authed(token)(
        facade.addConfiguredProductToCart(_, r.cmd, r.currency, r.speed, r.copies, r.artworkIds, r.productionNote)
      )
    },
    E.getCartLineConfiguration.serverLogic { (lineId, token) =>
      authed(token)(facade.getCartLineConfiguration(_, lineId))
    },
    E.updateCartLineConfiguration.serverLogic { (lineId, token, r) =>
      authed(token)(
        facade.updateCartLineConfiguration(_, lineId, r.cmd, r.currency, r.speed, r.artworkIds, r.productionNote)
      )
    },
    E.updateCartLineCopies.serverLogic { (lineId, token, r) =>
      authed(token)(facade.updateCartLineCopies(_, lineId, r.copies))
    },
    E.removeCartLine.serverLogic { (lineId, token) =>
      authed(token)(facade.removeCartLine(_, lineId).map(CartResponse(_)))
    },
    E.clearCart.serverLogic(authed(_)(facade.clearCart)),
    E.applyCartPromo.serverLogic { (token, r) =>
      authed(token)(facade.applyCartPromo(_, r.code))
    },
    E.removeCartPromo.serverLogic(authed(_)(facade.removeCartPromo(_).map(CartResponse(_)))),
    E.getCheckoutOptions.serverLogic { (token, r) =>
      authed(token)(facade.getCheckoutOptions(_, r.source, r.currency, r.promoCode))
    },
    E.previewCheckout.serverLogic { (token, r) =>
      authed(token)(facade.previewCheckout(_, r.source, r.currency, r.deliveryChoice, r.promoCode))
    },
    E.submitCheckout.serverLogic { (token, cmd) =>
      authed(token)(facade.submitCheckout(_, cmd))
    },
    E.listMyOrders.serverLogic(authed(_)(facade.listMyOrders)),
    E.updateMyAddresses.serverLogic { (token, r) =>
      authed(token)(facade.updateMyAddresses(_, r.billingAddress, r.shippingAddresses, r.defaultShippingIndex))
    },
    E.getMyOrder.serverLogic { (orderId, token) =>
      authed(token)(facade.getOrder(_, mine(orderId)))
    },
    E.getMyOrderPaymentInstructions.serverLogic { (orderId, token) =>
      authed(token)(facade.getOrderPaymentInstructions(_, mine(orderId)))
    },
    E.listMyOrderArtworks.serverLogic { (orderId, token) =>
      authed(token)(facade.listOrderArtworks(_, mine(orderId)))
    },
    E.uploadMyOrderLineArtwork.serverLogic { (orderId, token, r) =>
      authed(token)(facade.uploadOrderLineArtwork(_, mine(orderId), r.lineIndex, r.componentKey, r.payload))
    },
    E.updateMyOrderLineProductionNote.serverLogic { (orderId, lineId, token, r) =>
      authed(token)(facade.updateOrderLineProductionNote(_, mine(orderId), lineId, r.note))
    },
    E.reuploadMyOrderArtwork.serverLogic { (orderId, artworkId, token, payload) =>
      authed(token)(facade.reuploadOrderArtwork(_, mine(orderId), artworkId, payload))
    },
    E.getLinkedOrder.serverLogic { (token, key) =>
      linked(token, key)(facade.getOrder)
    },
    E.getLinkedOrderPaymentInstructions.serverLogic { (token, key) =>
      linked(token, key)(facade.getOrderPaymentInstructions)
    },
    E.listLinkedOrderArtworks.serverLogic { (token, key) =>
      linked(token, key)(facade.listOrderArtworks)
    },
    E.uploadLinkedOrderLineArtwork.serverLogic { (token, key, r) =>
      linked(token, key)(facade.uploadOrderLineArtwork(_, _, r.lineIndex, r.componentKey, r.payload))
    },
    E.updateLinkedOrderLineProductionNote.serverLogic { (lineId, token, key, r) =>
      linked(token, key)(facade.updateOrderLineProductionNote(_, _, lineId, r.note))
    },
    E.reuploadLinkedOrderArtwork.serverLogic { (artworkId, token, key, payload) =>
      linked(token, key)(facade.reuploadOrderArtwork(_, _, artworkId, payload))
    },
    E.claimLinkedOrder.serverLogic { (token, key) =>
      run(requiredKey(key).flatMap(k => required(token).flatMap(facade.linkGuestOrderToAccount(_, k))))
    },
    E.beginUpload.serverLogic { (token, body) =>
      authed(token)(
        facade
          .beginUpload(_, body.purpose, body.fileName, body.sizeBytes)
          .map(ticket => UploadInstruction.of(ticket, StorefrontApi.uploadParts))
      )
    },
    E.receiveUploadBase
      .in(contentLength)
      .in(octets)
      .serverLogic { (uploadId, part, token, length, body) =>
        consumingBody(body, length, uploadPartSize)(b =>
          authed(token)(facade.receiveUpload(_, uploadId, part, b).map(UploadReceipt.of))
        )
      },
    E.uploadDraftArtwork.serverLogic { (token, r) =>
      authed(token)(facade.uploadDraftArtwork(_, r.componentKey, r.expectedTrimSize, r.expectedPageCount, r.payload))
    },
    E.deleteDraftArtwork.serverLogic { (artworkId, token) =>
      authed(token)(facade.deleteDraftArtwork(_, artworkId))
    },
    E.listMyDesigns.serverLogic(authed(_)(facade.listMyDesigns)),
    E.createDesign.serverLogic { (token, r) =>
      authed(token)(facade.createDesign(_, r.id, r.name, r.document))
    },
    E.checkDesignAssets.serverLogic { (token, r) =>
      authed(token)(tok =>
        facade.checkDesignAssets(tok, r.sha256s).map(m => CheckDesignAssetsResponse(m.values.toList))
      )
    },
    E.registerDesignAsset.serverLogic { (token, r) =>
      authed(token)(facade.registerDesignAsset(_, r.uploadId, r.pixelWidth, r.pixelHeight))
    },
    E.openDesignAssetBase
      .out(octets)
      .serverLogic { (assetId, token) =>
        authed(token)(facade.openDesignAsset(_, assetId).map { case (record, content) =>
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
    E.getDesign.serverLogic { (designId, token) =>
      authed(token)(facade.getDesign(_, designId))
    },
    E.saveDesign.serverLogic { (designId, token, r) =>
      authed(token)(facade.saveDesign(_, designId, r.expectedRevision, r.name, r.document))
    },
    E.renameDesign.serverLogic { (designId, token, r) =>
      authed(token)(facade.renameDesign(_, designId, r.name))
    },
    E.duplicateDesign.serverLogic { (designId, token, r) =>
      authed(token)(facade.duplicateDesign(_, designId, r.name))
    },
    E.deleteDesign.serverLogic { (designId, token) =>
      authed(token)(facade.deleteDesign(_, designId))
    }
  )

object StorefrontRoutes:
  /** Public constructor for composition roots: endpoints over any `StorefrontFacade`. */
  def apply(facade: StorefrontFacade, uploadPartSize: ByteSize): StorefrontRoutes =
    new StorefrontRoutes(facade, uploadPartSize)
