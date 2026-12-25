package mpbuilder.ui.storefront

import mpbuilder.customers.CustomerError
import mpbuilder.identity.IdentityError
import mpbuilder.ordering.OrderError
import mpbuilder.pricing.PricingError
import mpbuilder.storefront.StorefrontError
import mpbuilder.ui.kit.form.FieldIssue
import mpbuilder.ui.kit.form.FieldIssue.App

/** What the storefront's forms say about a refused request. The errors' own messages are developer English; anything
  * a shopper cannot act on is reported as a failed request.
  */
object StorefrontIssues:

  def of(error: StorefrontError): FieldIssue = error match
    case StorefrontError.PricingFailure(err) => promo(err).getOrElse(Failed)
    case StorefrontError.OrderFailure(err)   =>
      err match
        case OrderError.EmptyCart                    => App("checkout-err-empty-cart")
        case OrderError.CurrencyMismatch(cart, _)    => App("cart-err-currency", Map("currency" -> cart.toString))
        case _: OrderError.InvoiceNotAllowed         => App("checkout-err-payment")
        case _: OrderError.DeliveryOptionNotFound    => App("checkout-err-delivery")
        case _: OrderError.DeliveryOptionUnavailable => App("checkout-err-delivery")
        case _                                       => Failed
    case _: StorefrontError.PaymentMethodNotAllowed                                  => App("checkout-err-payment")
    case StorefrontError.CustomerFailure(_: CustomerError.InvalidCompanyIdentifier)  => App("checkout-err-company-ids")
    case _: StorefrontError.ArtworkFailure | _: StorefrontError.DraftArtworkNotOwned => App("checkout-err-artwork")
    case _: StorefrontError.DesignFailure                                            => App("checkout-err-design")
    case StorefrontError.IdentityFailure(err)                                        => identity(err)
    case _                                                                           => Failed

  /** The error is about the promo code, so it belongs to the field it was typed in. */
  def isPromo(error: StorefrontError): Boolean = error match
    case StorefrontError.PricingFailure(err) => promo(err).isDefined
    case _                                   => false

  private val Failed: FieldIssue = App("err-request-failed")

  private def promo(error: PricingError): Option[FieldIssue] = error match
    case PricingError.PromoCodeNotFound(code)          => Some(App("promo-err-not-found", Map("code" -> code)))
    case PricingError.PromoCodeInactive(code)          => Some(App("promo-err-expired", Map("code" -> code)))
    case PricingError.PromoCodeExpired(code)           => Some(App("promo-err-expired", Map("code" -> code)))
    case PricingError.PromoCodeUsageLimitReached(code) => Some(App("promo-err-used-up", Map("code" -> code)))
    case PricingError.PromoCodeNotEligible(code, _)    => Some(App("promo-err-not-eligible", Map("code" -> code)))
    case PricingError.PricingValidationFailed(errors)  => errors.toList.flatMap(promo).headOption
    case _                                             => None

  private def identity(error: IdentityError): FieldIssue = error match
    case IdentityError.InvalidCredentials   => App("auth-err-credentials")
    case _: IdentityError.AccountNotActive  => App("auth-err-inactive")
    case _: IdentityError.AccountNotFound   => App("auth-err-not-found")
    case IdentityError.OtpInvalid(attempts) =>
      App("auth-err-code-wrong", Map("count" -> attempts))
    case _: IdentityError.OtpTooManyAttempts => App("auth-err-code-attempts")
    case _: IdentityError.OtpExpired | _: IdentityError.OtpAlreadyUsed | _: IdentityError.OtpChallengeNotFound =>
      App("auth-err-code-expired")
    case _ => Failed
