package mpbuilder.sample

import mpbuilder.catalog.*
import mpbuilder.pricing.*
import mpbuilder.shared.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import ShowcaseTestEnv.*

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

  def listShowcaseListings: IO[List[ShowcaseListing]] =
    Env.use[CatalogService](_.getCatalog.map(_.showcases.values.toList.sortBy(_.sortOrder)))

  def configureAndQuote(
      cmd: ConfigureProductCmd,
      quoteId: QuoteId,
      currency: Currency,
      speed: ManufacturingSpeed = ManufacturingSpeed.Standard,
      customerId: Option[CustomerId] = None,
      customerTier: Option[CustomerTier] = None,
      customerSegment: Option[CustomerSegment] = None,
      promoCode: Option[String] = None
  ): EitherT[IO, ShowcaseError, ConfiguredAndQuoted] =
    for
      cfgRes <- Env.use[CatalogService](_.configure(cmd)).leftMap(e => ShowcaseError.CatalogFailure(e): ShowcaseError)
      subject = DomainBridges.toPricingSubject(cfgRes.product, speed)
      quote <- Env
        .use[PricingService](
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
        .leftMap(e => ShowcaseError.PricingFailure(e): ShowcaseError)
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
  ): EitherT[IO, ShowcaseError, ConfiguredAndQuoted] =
    for
      cat <- Env
        .use[CatalogService](_.getCategory(categoryId))
        .leftMap(e => ShowcaseError.CatalogFailure(e): ShowcaseError)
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
