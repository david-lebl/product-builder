package mpbuilder.sample

import zio.*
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
import mpbuilder.testkit.ManualClock

/** Provides showcase services to specs through the ZIO environment (`ZIO.service[StorefrontFacade]`, …). */
object ShowcaseTestEnv:

  type Services =
    EventBus & CatalogService & PricingService & CustomerService & IdentityService & InMemoryOtpInbox & ArtworkService &
      CartService & CheckoutOptionsService & OrderService & ManufacturingService & BlobStorage & IdSequence &
      StorefrontFacade & BackofficeFacade

  def services(rt: ShowcaseRuntime): ZEnvironment[Services] =
    ZEnvironment(rt.eventBus, rt.catalog, rt.pricing, rt.customers)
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

  def catalogAndPricing(
      useSheetCzk: Boolean = true,
      capacityContext: DynamicPricingContext = DynamicPricingContext.default
  ): UIO[ZEnvironment[CatalogService & PricingService]] =
    for
      bus     <- EventBus.init
      pricing <- PricingMemory.service(
        bus,
        ZIO.succeed(capacityContext),
        pricelists = SamplePricelist.defaultPricelists(useSheetCzk).values.toList,
        agreements = SampleAgreements.all,
        promoCodes = SamplePromoCodes.all,
        costSheets = List(SampleCostSheets.costSheetUsd, SampleCostSheets.costSheetCzk)
      )
      catalog <- sampleCatalog
    yield ZEnvironment[CatalogService, PricingService](catalog, pricing)

  private def sampleCatalog: UIO[CatalogService] = CatalogMemory.service(SampleCatalog.catalog, SampleRules.ruleset)

  extension [R, E, A](v: ZIO[R, E, A])
    /** Runs `v` with the wall clock pinned to `instant`. */
    def atTime(instant: java.time.Instant): ZIO[R, E, A] =
      ManualClock.run(instant)(_ => v)

  extension [E, A](v: ZIO[Services & Scope, E, A])
    /** Runs the spec body against a fresh in-memory [[SampleShowcaseRuntime]]. */
    def provideRuntime(
        useSheetCzk: Boolean = true,
        seedSampleOrders: Boolean = true
    ): ZIO[Scope, E, A] =
      SampleShowcaseRuntime
        .make(useSheetCzk = useSheetCzk, seedSampleOrders = seedSampleOrders)
        .flatMap(rt => v.provideSomeEnvironment[Scope](_ ++ services(rt)))

  extension [E, A](v: ZIO[CatalogService & PricingService & Scope, E, A])
    def provideCatalogAndPricing(env: UIO[ZEnvironment[CatalogService & PricingService]]): ZIO[Scope, E, A] =
      env.flatMap(e => v.provideSomeEnvironment[Scope](_ ++ e))

  extension [E, A](v: ZIO[CatalogService & Scope, E, A])
    def provideCatalog: ZIO[Scope, E, A] =
      sampleCatalog.flatMap(c => v.provideSomeEnvironment[Scope](_.add(c)))
