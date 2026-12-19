package mpbuilder.sample

import mpbuilder.catalog.CatalogService
import mpbuilder.catalog.memory.CatalogMemory
import mpbuilder.catalog.sample.{SampleCatalog, SampleRules}
import mpbuilder.pricing.{DynamicPricingContext, PricingService}
import mpbuilder.pricing.memory.PricingMemory
import mpbuilder.pricing.sample.{SampleAgreements, SampleCostSheets, SamplePricelist, SamplePromoCodes}
import mpbuilder.shared.*
import mpbuilder.testkit.ManualClock

import java.time.Instant

/** Fixture helpers providing fresh, isolated in-memory showcase services to specs. */
object ShowcaseTestEnv:

  def sampleCatalog(): CatalogService =
    CatalogMemory.service(SampleCatalog.catalog, SampleRules.ruleset)

  def catalogAndPricing(
      useSheetCzk: Boolean = true,
      capacityContext: DynamicPricingContext = DynamicPricingContext.default
  ): (CatalogService, PricingService) =
    val bus     = EventBus.init()
    val pricing = PricingMemory.service(
      bus,
      capacityContext,
      pricelists = SamplePricelist.defaultPricelists(useSheetCzk).values.toList,
      agreements = SampleAgreements.all,
      promoCodes = SamplePromoCodes.all,
      costSheets = List(SampleCostSheets.costSheetUsd, SampleCostSheets.costSheetCzk)
    )
    (sampleCatalog(), pricing)

  /** Runs `body` against a fresh in-memory [[ShowcaseRuntime]] with default settings. */
  def withShowcase[A](body: ShowcaseRuntime => A): A =
    body(SampleShowcaseRuntime.make())

  /** Runs `body` against a fresh in-memory [[ShowcaseRuntime]], optionally pinning the wall clock. */
  def withShowcase[A](
      useSheetCzk: Boolean = true,
      seedSampleOrders: Boolean = true,
      at: Option[Instant] = None
  )(body: ShowcaseRuntime => A): A =
    def run: A = body(SampleShowcaseRuntime.make(useSheetCzk = useSheetCzk, seedSampleOrders = seedSampleOrders))
    at match
      case Some(instant) => ManualClock.run(instant)(_ => run)
      case None          => run

  /** Runs `body` against a fresh [[CatalogService]] + [[PricingService]], optionally pinning the wall clock. */
  def withCatalogAndPricing[A](
      useSheetCzk: Boolean = true,
      capacityContext: DynamicPricingContext = DynamicPricingContext.default,
      at: Option[Instant] = None
  )(body: (CatalogService, PricingService) => A): A =
    def run: A =
      val (catalog, pricing) = catalogAndPricing(useSheetCzk = useSheetCzk, capacityContext = capacityContext)
      body(catalog, pricing)
    at match
      case Some(instant) => ManualClock.run(instant)(_ => run)
      case None          => run

  /** Runs `body` against a fresh sample [[CatalogService]]. */
  def withCatalog[A](body: CatalogService => A): A =
    body(sampleCatalog())

  /** Runs `body` with the wall clock pinned to `instant`. */
  def atTime[A](instant: Instant)(body: => A): A =
    ManualClock.run(instant)(_ => body)
