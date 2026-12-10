package mpbuilder.sample

import mpbuilder.catalog.*
import mpbuilder.pricing.*
import mpbuilder.shared.*
import zio.*

/** Error union returned by high-level showcase orchestration operations. */
enum ShowcaseError(val message: String):
  case CatalogFailure(error: CatalogError) extends ShowcaseError(error.message)
  case PricingFailure(error: PricingError) extends ShowcaseError(error.message)
  case PresetNotFound(categoryId: CategoryId, presetId: PresetId)
      extends ShowcaseError(s"Preset '${presetId.value}' not found in category '${categoryId.value}'")

final case class ConfiguredAndQuoted(
    configuration: ConfigurationResult,
    quote: PriceQuote
)

/** High-level showcase facade combining `CatalogService` + `PricingService` via `DomainBridges`. */
object ShowcaseFacade:

  def listShowcaseListings: ZIO[CatalogService, Nothing, List[ShowcaseListing]] =
    ZIO.serviceWithZIO[CatalogService](_.getCatalog.map(_.showcases.values.toList.sortBy(_.sortOrder)))

  def configureAndQuote(
      cmd: ConfigureProductCmd,
      quoteId: QuoteId,
      currency: Currency,
      speed: ManufacturingSpeed = ManufacturingSpeed.Standard,
      customerId: Option[CustomerId] = None,
      customerTier: Option[CustomerTier] = None,
      customerSegment: Option[CustomerSegment] = None,
      promoCode: Option[String] = None
  ): ZIO[CatalogService & PricingService, ShowcaseError, ConfiguredAndQuoted] =
    for
      cfgRes <- ZIO.serviceWithZIO[CatalogService](_.configure(cmd)).mapError(ShowcaseError.CatalogFailure.apply)
      subject = DomainBridges.toPricingSubject(cfgRes.product, speed)
      quote <- ZIO
        .serviceWithZIO[PricingService](
          _.quote(
            PriceQuoteCmd(
              quoteId = quoteId,
              subject = subject,
              currency = currency,
              customerId = customerId,
              customerTier = customerTier,
              customerSegment = customerSegment,
              promoCode = promoCode
            )
          )
        )
        .mapError(ShowcaseError.PricingFailure.apply)
    yield ConfiguredAndQuoted(cfgRes, quote)

  def pricePreset(
      categoryId: CategoryId,
      presetId: PresetId,
      currency: Currency,
      speed: ManufacturingSpeed = ManufacturingSpeed.Standard,
      specsOverride: Option[ProductSpecs] = None,
      customerId: Option[CustomerId] = None,
      customerTier: Option[CustomerTier] = None,
      customerSegment: Option[CustomerSegment] = None,
      promoCode: Option[String] = None
  ): ZIO[CatalogService & PricingService, ShowcaseError, ConfiguredAndQuoted] =
    for
      cat <- ZIO.serviceWithZIO[CatalogService](_.getCategory(categoryId)).mapError(ShowcaseError.CatalogFailure.apply)
      preset <- (cat.presets.find(_.id == presetId)).orFail(ShowcaseError.PresetNotFound(categoryId, presetId))
      cmd = DomainBridges.presetToConfigureCmd(
        configId = ConfigurationId.unsafe(s"cfg-${presetId.value}"),
        categoryId = categoryId,
        preset = preset,
        specsOverride = specsOverride
      )
      res <- configureAndQuote(
        cmd = cmd,
        quoteId = QuoteId.unsafe(s"q-${presetId.value}"),
        currency = currency,
        speed = speed,
        customerId = customerId,
        customerTier = customerTier,
        customerSegment = customerSegment,
        promoCode = promoCode
      )
    yield res
