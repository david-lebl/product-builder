package mpbuilder.storefront
package http

import api.*
import api.StorefrontApi.Tags
import api.StorefrontApiCodecs.given
import mpbuilder.artwork.ArtworkSubmissionView
import mpbuilder.customers.{CustomerView, RegisteredCompany}
import kyo.*
import mpbuilder.api.server.ApiServer.*
import mpbuilder.catalog.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.shared.*

/** Inbound HTTP adapter: kyo-http routes for `/api/v1/storefront`, bound to `StorefrontFacade`. */
final class StorefrontRoutes private[storefront] (
    facade: StorefrontFacade,
    /** Applied to every route that accepts file bytes (rate limiting). */
    uploadFilter: HttpFilter.Passthrough[Nothing],
    /** Applied to guest-session creation (rate limiting). */
    sessionFilter: HttpFilter.Passthrough[Nothing],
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
  private def authed[A: Schema](header: Maybe[String])(f: SessionToken => A < (Async & Abort[StorefrontError]))(using Frame) =
    required(header).map(tok => ok(f(tok)))

  val handlers: Seq[HttpHandler[?, ?, ?]] = Seq(
    // ── Catalog & Product Builder
    HttpRoute.getRaw(base / "catalog").response(_.bodyJson[ProductCatalog]).apiErrors
      .doc(Tags.Catalog, "Active product catalog")
      .handler(_ => ok(facade.getCatalog)),
    HttpRoute.getRaw(base / "showcases").response(_.bodyJson[List[ShowcaseListing]]).apiErrors
      .doc(Tags.Catalog, "Showcase listings (sorted)")
      .handler(_ => ok(facade.listShowcaseListings)),
    HttpRoute.getRaw(base / "currency" / "rate" / Capture[Currency]("from") / Capture[Currency]("to"))
      .response(_.bodyJson[ExchangeRateQuote]).apiErrors
      .doc(Tags.Catalog, "Exchange rate between two currencies")
      .handler(req => ok(facade.getExchangeRate(req.fields.from, req.fields.to))),
    HttpRoute.postRaw(base / "builder" / "compatible-finishes").request(_.bodyJson[CompatibleFinishesRequest])
      .response(_.bodyJson[List[Finish]]).apiErrors
      .doc(Tags.Catalog, "Finishes compatible with the selected component material/method")
      .handler { req =>
        val r = req.fields.body
        ok(facade.compatibleFinishes(r.categoryId, r.componentKey, r.materialId, r.printingMethodId, r.alreadySelectedFinishIds))
      },
    HttpRoute.postRaw(base / "builder" / "finish-limits").request(_.bodyJson[FinishLimitsRequest])
      .response(_.bodyJson[Map[FinishType, BigDecimal]]).apiErrors
      .doc(Tags.Catalog, "Rule-derived maxima for finish parameters")
      .handler { req =>
        val r = req.fields.body
        ok(facade.finishParameterLimits(r.categoryId, r.componentKey, r.materialId, r.printingMethodId))
      },
    HttpRoute.postRaw(base / "builder" / "quote").authorization.request(_.bodyJson[ConfigureAndQuoteRequest])
      .response(_.bodyJson[ProductBuilderQuoteResult]).apiErrors
      .doc(Tags.Catalog, "Configure a product and price it (B2B dual pricing when signed in)")
      .handler { req =>
        val r = req.fields.body
        ok(facade.configureAndQuote(r.cmd, r.currency, r.speed, bearerToken(req.fields.authorization), r.promoCode, r.lang))
      },
    HttpRoute.postRaw(base / "builder" / "preset-quote").authorization.request(_.bodyJson[PricePresetRequest])
      .response(_.bodyJson[ProductBuilderQuoteResult]).apiErrors
      .doc(Tags.Catalog, "Price a category preset")
      .handler { req =>
        val r = req.fields.body
        ok(facade.pricePreset(r.categoryId, r.presetId, r.currency, r.speed, r.specsOverride, bearerToken(req.fields.authorization), r.lang))
      },
    HttpRoute.postRaw(base / "builder" / "price-matrix").authorization.request(_.bodyJson[PriceMatrixRequest])
      .response(_.bodyJson[PriceMatrix]).apiErrors
      .doc(Tags.Catalog, "Quantity × speed price tier matrix for a configuration")
      .handler { req =>
        val r = req.fields.body
        ok(facade.quotePriceMatrix(r.cmd, r.quantities, r.currency, bearerToken(req.fields.authorization), r.promoCode))
      },
    // ── Session & authentication (every storefront client holds one session: guest until sign-in)
    HttpRoute.postRaw(base / "session")
      .filter(sessionFilter)
      .response(_.bodyJson[ShopperSession]).apiErrors
      .doc(Tags.Auth, "Start a guest session (send its token as `Authorization: Bearer` on every shopper call)")
      .handler(_ => ok(facade.startSession)),
    HttpRoute.getRaw(base / "session").authorization
      .response(_.bodyJson[ShopperSession]).apiErrors
      .doc(Tags.Auth, "The caller's session and, when signed in, customer account (401 once expired)")
      .handler(req => authed(req.fields.authorization)(facade.currentSession)),
    HttpRoute.postRaw(base / "auth" / "login").authorization.request(_.bodyJson[PasswordLoginRequest])
      .response(_.bodyJson[SignedIn]).apiErrors
      .doc(Tags.Auth, "Password sign-in; replaces the caller's session (guest drafts and cart move to the customer)")
      .handler { req =>
        val r = req.fields.body
        authed(req.fields.authorization)(facade.loginWithPassword(_, r.email, r.password))
      },
    HttpRoute.postRaw(base / "auth" / "otp" / "request").request(_.bodyJson[OtpRequest])
      .response(_.bodyJson[OtpChallengeView]).apiErrors
      .doc(Tags.Auth, "Request a passwordless one-time code (e-mail, IČO or DIČ)")
      .handler(req => ok(facade.requestCustomerOtp(req.fields.body.identifier))),
    HttpRoute.postRaw(base / "auth" / "otp" / "verify").authorization.request(_.bodyJson[OtpVerifyRequest])
      .response(_.bodyJson[SignedIn]).apiErrors
      .doc(Tags.Auth, "Verify a one-time code; replaces the caller's session like password sign-in")
      .handler { req =>
        val r = req.fields.body
        authed(req.fields.authorization)(facade.verifyOtp(_, r.challengeId, r.code))
      },
    HttpRoute.postRaw(base / "auth" / "logout").authorization
      .response(_.bodyJson[ShopperSession]).apiErrors
      .doc(Tags.Auth, "Revoke the session; returns a fresh guest session")
      .handler(req => authed(req.fields.authorization)(facade.logout)),
    // ── Company registry (ARES autofill)
    HttpRoute.getRaw(base / "company-registry" / Capture[String]("query")).authorization
      .response(_.bodyJson[RegisteredCompany]).apiErrors
      .doc(Tags.Registry, "Look a company up in ARES by IČO or legal-entity DIČ, to pre-fill company details")
      .handler(req => authed(req.fields.authorization)(facade.lookupCompany(_, req.fields.query))),
    // ── Cart (the session shopper's; created by the first add)
    HttpRoute.getRaw(base / "cart").authorization
      .response(_.bodyJson[CartResponse]).apiErrors
      .doc(Tags.Cart, "The session's cart (absent until something is added)")
      .handler(req => authed(req.fields.authorization)(facade.getCart(_).map(CartResponse(_)))),
    HttpRoute.postRaw(base / "cart" / "lines")
      .authorization.request(_.bodyJson[AddToCartRequest])
      .response(_.bodyJson[CartView]).apiErrors
      .doc(Tags.Cart, "Add a configured product to the cart")
      .handler { req =>
        val r = req.fields.body
        authed(req.fields.authorization)(facade.addConfiguredProductToCart(_, r.cmd, r.currency, r.speed, r.copies, r.artworkIds, r.productionNote))
      },
    HttpRoute.getRaw(base / "cart" / "lines" / Capture[OrderLineId]("lineId") / "configuration")
      .authorization
      .response(_.bodyJson[CartLineConfiguration]).apiErrors
      .doc(Tags.Cart, "A cart line's configuration, to re-open it in the configurator (edit / copy as alternative)")
      .handler(req => authed(req.fields.authorization)(facade.getCartLineConfiguration(_, req.fields.lineId))),
    HttpRoute.putRaw(base / "cart" / "lines" / Capture[OrderLineId]("lineId") / "configuration")
      .authorization.request(_.bodyJson[UpdateCartLineRequest])
      .response(_.bodyJson[CartView]).apiErrors
      .doc(Tags.Cart, "Re-configure and re-price a cart line in place (artworks it no longer uses are deleted)")
      .handler { req =>
        val r = req.fields.body
        authed(req.fields.authorization)(
          facade.updateCartLineConfiguration(_, req.fields.lineId, r.cmd, r.currency, r.speed, r.artworkIds, r.productionNote)
        )
      },
    HttpRoute.putRaw(base / "cart" / "lines" / Capture[OrderLineId]("lineId") / "production-note")
      .authorization.request(_.bodyJson[ProductionNoteRequest])
      .response(_.bodyJson[CartView]).apiErrors
      .doc(Tags.Cart, "Set or clear a cart line's production instructions")
      .handler(req => authed(req.fields.authorization)(facade.updateCartLineProductionNote(_, req.fields.lineId, req.fields.body.note))),
    HttpRoute.patchRaw(base / "cart" / "lines" / Capture[OrderLineId]("lineId"))
      .authorization.request(_.bodyJson[UpdateCopiesRequest])
      .response(_.bodyJson[CartView]).apiErrors
      .doc(Tags.Cart, "Change the number of copies of a cart line")
      .handler(req => authed(req.fields.authorization)(facade.updateCartLineCopies(_, req.fields.lineId, req.fields.body.copies))),
    HttpRoute.deleteRaw(base / "cart" / "lines" / Capture[OrderLineId]("lineId"))
      .authorization
      .response(_.bodyJson[CartResponse]).apiErrors
      .doc(Tags.Cart, "Remove a cart line (the cart is gone once its last line is removed)")
      .handler(req => authed(req.fields.authorization)(facade.removeCartLine(_, req.fields.lineId).map(CartResponse(_)))),
    HttpRoute.deleteRaw(base / "cart" / "lines")
      .authorization
      .response(_.status(HttpStatus.NoContent)).apiErrors
      .doc(Tags.Cart, "Empty the cart")
      .handler(req => required(req.fields.authorization).map(tok => run(facade.clearCart(tok)).andThen(HttpResponse.noContent))),
    HttpRoute.putRaw(base / "cart" / "promo").authorization
      .request(_.bodyJson[ApplyPromoRequest])
      .response(_.bodyJson[CartView]).apiErrors
      .doc(Tags.Cart, "Apply a promo code")
      .handler(req => authed(req.fields.authorization)(facade.applyCartPromo(_, req.fields.body.code))),
    HttpRoute.deleteRaw(base / "cart" / "promo")
      .authorization
      .response(_.bodyJson[CartResponse]).apiErrors
      .doc(Tags.Cart, "Remove the applied promo code")
      .handler(req => authed(req.fields.authorization)(facade.removeCartPromo(_).map(CartResponse(_)))),
    // ── Checkout
    HttpRoute.postRaw(base / "checkout" / "options")
      .authorization.request(_.bodyJson[CheckoutOptionsRequest])
      .response(_.bodyJson[CheckoutOptionsView]).apiErrors
      .doc(Tags.Checkout, "Delivery & payment options with prefill")
      .handler { req =>
        val r = req.fields.body
        authed(req.fields.authorization)(facade.getCheckoutOptions(_, r.source, r.currency, r.promoCode))
      },
    HttpRoute.postRaw(base / "checkout" / "preview")
      .authorization.request(_.bodyJson[CheckoutPreviewRequest])
      .response(_.bodyJson[CheckoutPreview]).apiErrors
      .doc(Tags.Checkout, "Totals preview for the selected delivery option")
      .handler { req =>
        val r = req.fields.body
        authed(req.fields.authorization)(facade.previewCheckout(_, r.source, r.currency, r.deliveryChoice, r.promoCode))
      },
    HttpRoute.postRaw(base / "checkout").authorization.request(_.bodyJson[SubmitCheckoutCmd])
      .response(_.bodyJson[CheckoutConfirmation]).apiErrors
      .doc(Tags.Checkout, "Place the order")
      .handler(req => authed(req.fields.authorization)(facade.submitCheckout(_, req.fields.body))),
    // ── My account
    HttpRoute.getRaw(base / "me" / "orders").authorization
      .response(_.bodyJson[List[OrderView]]).apiErrors
      .doc(Tags.Me, "Order history of the signed-in customer")
      .handler(req => authed(req.fields.authorization)(facade.listMyOrders)),
    HttpRoute.putRaw(base / "me" / "addresses")
      .authorization.request(_.bodyJson[UpdateAddressesRequest])
      .response(_.bodyJson[CustomerView]).apiErrors
      .doc(Tags.Me, "Update billing & shipping addresses")
      .handler { req =>
        val r = req.fields.body
        authed(req.fields.authorization)(tok =>
          facade.updateMyAddresses(tok, r.billingAddress, r.shippingAddresses, r.defaultShippingIndex)
        )
      },
    HttpRoute.getRaw(base / "me" / "orders" / Capture[OrderId]("orderId") / "payment-instructions")
      .authorization
      .response(_.bodyJson[PaymentInstructions]).apiErrors
      .doc(Tags.Me, "Bank transfer / QR payment instructions")
      .handler(req => authed(req.fields.authorization)(facade.getOrderPaymentInstructions(_, req.fields.orderId))),
    HttpRoute.getRaw(base / "me" / "orders" / Capture[OrderId]("orderId") / "artwork")
      .authorization
      .response(_.bodyJson[List[ArtworkSubmissionView]]).apiErrors
      .doc(Tags.Me, "Artwork attached to my order")
      .handler(req => authed(req.fields.authorization)(facade.listOrderArtworks(_, req.fields.orderId))),
    HttpRoute.postRaw(base / "me" / "orders" / Capture[OrderId]("orderId") / "artwork")
      .authorization.request(_.bodyJson[OrderLineArtworkRequest])
      .filter(uploadFilter)
      .response(_.bodyJson[ArtworkSubmissionView]).apiErrors
      .doc(Tags.Me, "Upload artwork for an order line (or a new revision)")
      .handler { req =>
        val r = req.fields.body
        authed(req.fields.authorization)(tok =>
          facade.uploadOrderLineArtwork(tok, req.fields.orderId, r.lineIndex, r.componentKey, r.payload)
        )
      },
    HttpRoute.putRaw(base / "me" / "orders" / Capture[OrderId]("orderId") / "lines" / Capture[OrderLineId]("lineId") / "production-note")
      .authorization.request(_.bodyJson[ProductionNoteRequest])
      .response(_.bodyJson[OrderView]).apiErrors
      .doc(Tags.Me, "Set or clear an order line's production instructions (until the order is accepted)")
      .handler { req =>
        authed(req.fields.authorization)(tok =>
          facade.updateMyOrderLineProductionNote(tok, req.fields.orderId, req.fields.lineId, req.fields.body.note)
        )
      },
    HttpRoute.postRaw(base / "me" / "orders" / Capture[OrderId]("orderId") / "artwork" / Capture[ArtworkId]("artworkId") / "revisions")
      .authorization.request(_.bodyJson[ArtworkUploadPayload])
      .filter(uploadFilter)
      .response(_.bodyJson[ArtworkSubmissionView]).apiErrors
      .doc(Tags.Me, "Upload a new artwork revision")
      .handler { req =>
        authed(req.fields.authorization)(tok =>
          facade.reuploadOrderArtworkPayload(tok, req.fields.orderId, req.fields.artworkId, req.fields.body)
        )
      },
    HttpRoute.postRaw(base / "me" / "orders" / Capture[OrderId]("orderId") / "artwork" / Capture[ArtworkId]("artworkId") / "reupload")
      .authorization.request(_.bodyJson[ReuploadArtworkRequest])
      .response(_.bodyJson[ArtworkSubmissionView]).apiErrors
      .doc(Tags.Me, "Re-upload artwork (metadata only)")
      .handler { req =>
        val r = req.fields.body
        authed(req.fields.authorization)(tok =>
          facade.reuploadOrderArtwork(tok, req.fields.orderId, req.fields.artworkId, r.fileName, r.resolutionDpi, r.bleedMm, r.colorSpace)
        )
      },
    // ── Draft artwork (product builder, before checkout), owned by the session's shopper
    HttpRoute.postRaw(base / "artwork" / "drafts")
      .authorization.request(_.bodyJson[DraftArtworkRequest])
      .filter(uploadFilter)
      .response(_.bodyJson[ArtworkSubmissionView]).apiErrors
      .doc(Tags.Artwork, "Upload draft artwork with automated preflight (B2B storage limits when signed in as B2B)")
      .handler { req =>
        val r = req.fields.body
        authed(req.fields.authorization)(facade.uploadDraftArtwork(_, r.componentKey, r.expectedTrimSize, r.expectedPageCount, r.payload))
      },
    HttpRoute.deleteRaw(base / "artwork" / "drafts" / Capture[ArtworkId]("artworkId"))
      .authorization
      .response(_.status(HttpStatus.NoContent)).apiErrors
      .doc(Tags.Artwork, "Discard one of the session's draft artworks")
      .handler(req =>
        required(req.fields.authorization).map(tok => run(facade.deleteDraftArtwork(tok, req.fields.artworkId)).andThen(HttpResponse.noContent))
      ),
  )

object StorefrontRoutes:
  private[http] val base: HttpPath[Any] = api / "storefront"

  /** Error envelopes — one concrete type per HTTP status (kyo-http maps error types to statuses). */
  sealed trait Failure
  final case class BadRequest(message: String, error: StorefrontError)   extends Failure derives Schema
  final case class Unauthorized(message: String, error: StorefrontError) extends Failure derives Schema
  final case class Forbidden(message: String, error: StorefrontError)    extends Failure derives Schema
  final case class NotFound(message: String, error: StorefrontError)     extends Failure derives Schema
  final case class Conflict(message: String, error: StorefrontError)     extends Failure derives Schema

  object Failure:
    def apply(e: StorefrontError): Failure =
      mpbuilder.api.ApiConventions.statusOf(e) match
        case 401 => Unauthorized(e.message, e)
        case 403 => Forbidden(e.message, e)
        case 404 => NotFound(e.message, e)
        case 409 => Conflict(e.message, e)
        case _   => BadRequest(e.message, e)

  extension [In, Out, E](route: HttpRoute[In, Out, E])
    private inline def apiErrors: HttpRoute[In, Out, E | Failure] =
      route
        .error[BadRequest](HttpStatus.BadRequest)
        .error[Unauthorized](HttpStatus.Unauthorized)
        .error[Forbidden](HttpStatus.Forbidden)
        .error[NotFound](HttpStatus.NotFound)
        .error[Conflict](HttpStatus.Conflict)

  private given HttpCodec[OrderId]     = opaqueCodec(OrderId(_), _.value)
  private given HttpCodec[OrderLineId] = opaqueCodec(OrderLineId(_), _.value)
  private given HttpCodec[ArtworkId]   = opaqueCodec(ArtworkId(_), _.value)
  private given HttpCodec[Currency]    = enumCodec(Currency.values)

  /** Public constructor for composition roots: routes over any `StorefrontFacade`. */
  def apply(
      facade: StorefrontFacade,
      uploadFilter: HttpFilter.Passthrough[Nothing],
      sessionFilter: HttpFilter.Passthrough[Nothing],
  ): StorefrontRoutes =
    new StorefrontRoutes(facade, uploadFilter, sessionFilter)
