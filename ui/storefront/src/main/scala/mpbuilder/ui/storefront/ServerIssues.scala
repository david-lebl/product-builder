package mpbuilder.ui.storefront

import mpbuilder.identity.IdentityError
import mpbuilder.pricing.PricingError
import mpbuilder.storefront.StorefrontError
import mpbuilder.ui.kit.form.FieldIssue

/** Server errors that belong to one form field, as translated issues. `None` = the error is not about that field. */
private[storefront] object ServerIssues:

  def promo(error: StorefrontError): Option[FieldIssue] = error match
    case StorefrontError.PricingFailure(pricing) =>
      pricing match
        case PricingError.PromoCodeNotFound(code)          => says("promo-error-unknown", code)
        case PricingError.PromoCodeInactive(code)          => says("promo-error-expired", code)
        case PricingError.PromoCodeExpired(code)           => says("promo-error-expired", code)
        case PricingError.PromoCodeUsageLimitReached(code) => says("promo-error-used-up", code)
        case PricingError.PromoCodeNotEligible(code, _)    => says("promo-error-not-eligible", code)
        case _                                             => None
    case _ => None

  /** For the identifier (e-mail, IČO, DIČ) a one-time code is requested for. */
  def identifier(error: StorefrontError): Option[FieldIssue] = error match
    case StorefrontError.IdentityFailure(_: IdentityError.AccountNotFound) =>
      Some(FieldIssue.App("auth-error-no-account"))
    case _ => None

  def otpCode(error: StorefrontError): Option[FieldIssue] = error match
    case StorefrontError.IdentityFailure(identity) =>
      identity match
        case IdentityError.OtpInvalid(left) =>
          Some(FieldIssue.App("auth-error-code-wrong", Map("count" -> left.toString)))
        case _: IdentityError.OtpExpired | _: IdentityError.OtpAlreadyUsed | _: IdentityError.OtpTooManyAttempts |
            _: IdentityError.OtpChallengeNotFound =>
          Some(FieldIssue.App("auth-error-code-expired"))
        case _ => None
    case _ => None

  /** An error no field explains, for an alert. */
  def general(error: StorefrontError): FieldIssue = error match
    case StorefrontError.IdentityFailure(IdentityError.InvalidCredentials) =>
      FieldIssue.App("auth-error-credentials")
    case other => FieldIssue.Message(other.message)

  private def says(key: String, code: String): Option[FieldIssue] = Some(FieldIssue.App(key, Map("code" -> code)))
