package mpbuilder.sample

import kyo.*
import mpbuilder.artwork.ArtworkService
import mpbuilder.backoffice.BackofficeFacade
import mpbuilder.catalog.CatalogService
import mpbuilder.catalog.memory.CatalogMemory
import mpbuilder.catalog.sample.{SampleCatalog, SampleRules}
import mpbuilder.customers.CustomerService
import mpbuilder.identity.IdentityService
import mpbuilder.identity.memory.InMemoryOtpInbox
import mpbuilder.manufacturing.ManufacturingService
import mpbuilder.ordering.{CartService, CheckoutOptionsService, OrderService}
import mpbuilder.pricing.{DynamicPricingContext, PricingService}
import mpbuilder.pricing.memory.PricingMemory
import mpbuilder.pricing.sample.{SampleAgreements, SampleCostSheets, SamplePricelist, SamplePromoCodes}
import mpbuilder.shared.*
import mpbuilder.storefront.StorefrontFacade

/** Provides showcase services to specs through Kyo's `Env` effect (`Env.get[StorefrontFacade]`, …). */
object ShowcaseTestEnv:

  type Services =
    EventBus & CatalogService & PricingService & CustomerService & IdentityService & InMemoryOtpInbox & ArtworkService &
      CartService & CheckoutOptionsService & OrderService & ManufacturingService & BlobStorage & IdSequence &
      StorefrontFacade & BackofficeFacade & CallContext

  def services(rt: ShowcaseRuntime): TypeMap[Services] =
    TypeMap(rt.eventBus, rt.catalog, rt.pricing, rt.customers)
      .add(rt.identity)
      .add(rt.otpInbox)
      .add(rt.artwork)
      .add(rt.carts)
      .add(rt.checkoutOptions)
      .add(rt.orders)
      .add(rt.manufacturing)
      .add(rt.blobs)
      .add(rt.idSequence)
      .add(rt.storefront)
      .add(rt.backoffice)
      .add(CallContext.system("test"))

  def catalogAndPricing(
      useSheetCzk: Boolean = true,
      capacityContext: DynamicPricingContext = DynamicPricingContext.default
  ): TypeMap[CatalogService & PricingService] < Sync =
    for
      bus     <- EventBus.init
      pricing <- PricingMemory.service(
        bus,
        capacityContext,
        pricelists = SamplePricelist.defaultPricelists(useSheetCzk).values.toList,
        agreements = SampleAgreements.all,
        promoCodes = SamplePromoCodes.all,
        costSheets = List(SampleCostSheets.costSheetUsd, SampleCostSheets.costSheetCzk)
      )
      catalog <- sampleCatalog
    yield TypeMap(catalog, pricing)

  private def sampleCatalog: CatalogService < Sync = CatalogMemory.service(SampleCatalog.catalog, SampleRules.ruleset)

  extension [A, S](v: A < S)
    /** Runs `v` under a controlled clock pinned to `instant` (replaces ZIO's `TestClock.setTime`). */
    def atTime(instant: java.time.Instant)(using Frame): A < (S & Async) =
      Clock.withTimeControl(tc => tc.set(kyo.Instant.fromJava(instant)).andThen(v))

  extension [A, S](v: A < (Env[Services] & S))
    /** Runs the spec body against a fresh in-memory [[SampleShowcaseRuntime]]. */
    def provideRuntime(
        useSheetCzk: Boolean = true,
        seedSampleOrders: Boolean = true
    )(using Frame): A < (S & Async) =
      SampleShowcaseRuntime
        .make(useSheetCzk = useSheetCzk, seedSampleOrders = seedSampleOrders)
        .map(rt => Env.runAll(services(rt))(v))

  extension [A, S](v: A < (Env[CatalogService & PricingService & CallContext] & S))
    def provideCatalogAndPricing(env: TypeMap[CatalogService & PricingService] < Sync)(using Frame): A < (S & Sync) =
      env.map(e => Env.runAll(e.add(CallContext.system("test")))(v))

  extension [A, S](v: A < (Env[CatalogService & CallContext] & S))
    def provideCatalog(using Frame): A < (S & Sync) =
      sampleCatalog.map(c => Env.runAll(TypeMap(c, CallContext.system("test")))(v))
