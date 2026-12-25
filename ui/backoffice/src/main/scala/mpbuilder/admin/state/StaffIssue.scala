package mpbuilder.admin.state

import mpbuilder.artwork.ArtworkError
import mpbuilder.backoffice.BackofficeError
import mpbuilder.catalog.CatalogError
import mpbuilder.customers.{CompanyLookupError, CustomerError}
import mpbuilder.design.DesignError
import mpbuilder.identity.IdentityError
import mpbuilder.ordering.OrderError
import mpbuilder.pricing.PricingError
import mpbuilder.ui.kit.form.{FieldIssue, Form}
import mpbuilder.ui.kit.form.FieldIssue.App
import zio.UIO

/** What staff read when the facade refuses something. The domain errors' own messages are developer English; the
  * ones staff can do something about have their own sentence, the rest share one per area.
  */
object StaffIssue:

  /** An action that needs a reason was confirmed without one. */
  val ReasonMissing: FieldIssue = App("err-bo-reason")

  def of(error: BackofficeError): FieldIssue = error match
    case BackofficeError.Unauthenticated(_)     => App("err-bo-session")
    case BackofficeError.NotAnEmployeeSession   => App("err-bo-not-employee")
    case BackofficeError.Forbidden(required, _) =>
      App("err-bo-forbidden", Map("roles" -> required.toList.sortBy(_.ordinal).mkString(", ")))
    case BackofficeError.CatalogFailure(err)       => catalog(err)
    case BackofficeError.PricingFailure(err)       => pricing(err)
    case BackofficeError.CustomerFailure(err)      => customer(err)
    case BackofficeError.IdentityFailure(err)      => identity(err)
    case BackofficeError.OrderFailure(err)         => order(err)
    case BackofficeError.ArtworkFailure(err)       => artwork(err)
    case BackofficeError.DesignFailure(err)        => design(err)
    case BackofficeError.CompanyLookupFailure(err) =>
      err match
        case CompanyLookupError.InvalidIdentifier(_, _) => App("err-ico")
        case _                                          => App("err-bo-registry")
    case BackofficeError.PresetNotFound(_, preset) => App("err-bo-preset", Map("id" -> preset.value))

  private def catalog(error: CatalogError): FieldIssue = error match
    case CatalogError.EntityInUse(_, id, usedBy) =>
      App("err-bo-in-use", Map("id" -> id, "usedBy" -> usedBy.mkString(", ")))
    case CatalogError.CategoryDisabled(id)       => App("err-bo-disabled", Map("id" -> id.value))
    case CatalogError.MaterialDisabled(id)       => App("err-bo-disabled", Map("id" -> id.value))
    case CatalogError.FinishDisabled(id)         => App("err-bo-disabled", Map("id" -> id.value))
    case CatalogError.PrintingMethodDisabled(id) => App("err-bo-disabled", Map("id" -> id.value))
    case CatalogError.CategoryNotFound(id)       => App("err-bo-catalog-missing", Map("id" -> id.value))
    case CatalogError.MaterialNotFound(id)       => App("err-bo-catalog-missing", Map("id" -> id.value))
    case CatalogError.FinishNotFound(id)         => App("err-bo-catalog-missing", Map("id" -> id.value))
    case CatalogError.PrintingMethodNotFound(id) => App("err-bo-catalog-missing", Map("id" -> id.value))
    case CatalogError.RuleNotFound(id)           => App("err-bo-catalog-missing", Map("id" -> id.value))
    case CatalogError.ConfigurationValidationFailed(errors) if errors.size == 1 => catalog(errors.head)
    case _                                                                      => App("err-bo-configuration")

  private def pricing(error: PricingError): FieldIssue = error match
    case PricingError.PricelistNotFound(currency) =>
      App("err-bo-no-pricelist", Map("currency" -> currency.toString))
    case PricingError.PromoCodeNotFound(code)          => App("err-bo-promo-unknown", Map("code" -> code))
    case PricingError.PromoCodeInactive(code)          => App("err-bo-promo-inactive", Map("code" -> code))
    case PricingError.PromoCodeExpired(code)           => App("err-bo-promo-expired", Map("code" -> code))
    case PricingError.PromoCodeUsageLimitReached(code) => App("err-bo-promo-used-up", Map("code" -> code))
    case PricingError.PromoCodeNotEligible(code, _)    => App("err-bo-promo-not-eligible", Map("code" -> code))
    case PricingError.CurrencyMismatch(expected, _)    =>
      App("err-bo-currency", Map("currency" -> expected.toString))
    case PricingError.PricingValidationFailed(errors) if errors.size == 1 => pricing(errors.head)
    case _                                                                => App("err-bo-pricing")

  private def customer(error: CustomerError): FieldIssue = error match
    case CustomerError.NotFound(_) | CustomerError.NotFoundByIdentifier(_) => App("err-bo-customer-missing")
    case CustomerError.EmailAlreadyRegistered(email)                       =>
      App("err-bo-email-taken", Map("email" -> email.value))
    case CustomerError.CustomerIdAlreadyExists(id)      => App("err-bo-id-taken", Map("id" -> id.value))
    case CustomerError.CompanyProfileRequired(_)        => App("err-bo-company-required")
    case CustomerError.MultipleContactsNotAllowed(_)    => App("err-bo-single-contact")
    case CustomerError.InvalidStatusTransition(_, _, _) => App("err-bo-customer-status")
    case CustomerError.NetInvoiceNotEligible(_, _)      => App("err-bo-net-invoice")
    case CustomerError.InvalidCreditTerms(_)            => App("err-bo-credit-terms")
    case CustomerError.InvalidCompanyIdentifier(_)      => App("err-bo-company-id")

  private def identity(error: IdentityError): FieldIssue = error match
    case IdentityError.InvalidCredentials             => App("err-bo-credentials")
    case IdentityError.AccountNotActive(_)            => App("err-bo-account-inactive")
    case IdentityError.AccountNotFound(_)             => App("err-bo-credentials")
    case IdentityError.CredentialAlreadyExists(email) => App("err-bo-email-taken", Map("email" -> email.value))
    case IdentityError.SessionNotFound | IdentityError.SessionExpired => App("err-bo-session")
    case _                                                            => App("err-bo-staff")

  private def order(error: OrderError): FieldIssue = error match
    case OrderError.OrderNotFound(_)       => App("err-bo-order-missing")
    case OrderError.OrderNotEditable(_, _) => App("err-bo-order-locked")
    case OrderError.InvalidStatusTransition(_, _, _) | OrderError.OrderAlreadyCancelled(_) |
        OrderError.OrderNotOnHold(_, _) =>
      App("err-bo-order-status")
    case OrderError.ProductionNoteLocked(_, _) => App("err-bo-order-locked")
    case _                                     => App("err-bo-order")

  private def artwork(error: ArtworkError): FieldIssue = error match
    case ArtworkError.CannotApproveFailedPreflight(_) => App("err-bo-artwork-preflight")
    case ArtworkError.AlreadyFinalized(_, _)          => App("err-bo-artwork-final")
    case ArtworkError.StorageUnavailable(_)           => App("err-bo-storage")
    case _                                            => App("err-bo-artwork")

  private def design(error: DesignError): FieldIssue = error match
    case DesignError.StorageUnavailable(_)                                    => App("err-bo-storage")
    case DesignError.ProfileNotFound(_)                                       => App("err-bo-pdf-profile")
    case DesignError.OutputNotFound(_) | DesignError.OutputFileNotFound(_, _) => App("err-bo-pdf-missing")
    case _                                                                    => App("err-bo-pdf")

  extension (form: Form)
    /** Shows a refusal that belongs to no single field. */
    def refuse(error: BackofficeError): UIO[Unit] = form.reject(of(error))
