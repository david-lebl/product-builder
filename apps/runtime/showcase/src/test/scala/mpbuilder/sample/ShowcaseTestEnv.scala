package mpbuilder.sample

import cats.data.EitherT
import cats.effect.{IO, IOLocal}
import cats.effect.unsafe.implicits.global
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
import mpbuilder.testkit.{CESpec, ManualClock}

import scala.reflect.ClassTag

/** Provides showcase services to specs the way Kyo's `Env` did (`Env.get[StorefrontFacade]`, …): the services live in
  * a fiber-local registry ([[IOLocal]]) that `provideRuntime` / `provideCatalogAndPricing` fill for the body they
  * wrap.
  */
object ShowcaseTestEnv:

  /** Services keyed by the type they are requested as (like Kyo's `TypeMap`). */
  final class Services private (byType: Map[Class[?], Any]):
    def add[A](a: A)(using tag: ClassTag[A]): Services = new Services(byType.updated(tag.runtimeClass, a))
    def get[A](using tag: ClassTag[A]): Option[A]      = byType.get(tag.runtimeClass).map(_.asInstanceOf[A])

  object Services:
    val empty: Services = new Services(Map.empty)

  private val current: IOLocal[Services] = IOLocal(Services.empty).unsafeRunSync()

  object Env:
    /** The service of type `A` provided to the running body. */
    def get[A](using tag: ClassTag[A]): IO[A] =
      current.get.flatMap(s =>
        IO.fromOption(s.get[A])(new IllegalStateException(s"${tag.runtimeClass.getSimpleName} is not provided"))
      )

    /** Runs `f` with the service of type `A` (`f` returns an `IO` or an `EitherT`; so does `use`). */
    def use[A](using ClassTag[A])[R](f: A => R)(using lift: Lift[R]): lift.Out = lift(get[A].map(f))

  /** Flattens a service call made inside [[Env.use]] into the call's own effect type. */
  trait Lift[R]:
    type Out
    def apply(effect: IO[R]): Out

  object Lift:
    given io[B]: Lift[IO[B]] with
      type Out = IO[B]
      def apply(effect: IO[IO[B]]): IO[B] = effect.flatten

    given eitherT[E, B]: Lift[EitherT[IO, E, B]] with
      type Out = EitherT[IO, E, B]
      def apply(effect: IO[EitherT[IO, E, B]]): EitherT[IO, E, B] = EitherT(effect.flatMap(_.value))

  def services(rt: ShowcaseRuntime): Services =
    Services.empty
      .add[EventBus](rt.eventBus)
      .add[CatalogService](rt.catalog)
      .add[PricingService](rt.pricing)
      .add[CustomerService](rt.customers)
      .add[IdentityService](rt.identity)
      .add[InMemoryOtpInbox](rt.otpInbox)
      .add[ArtworkService](rt.artwork)
      .add[CartService](rt.carts)
      .add[CheckoutOptionsService](rt.checkoutOptions)
      .add[OrderService](rt.orders)
      .add[ManufacturingService](rt.manufacturing)
      .add[BlobStorage](rt.blobs)
      .add[IdSequence](rt.idSequence)
      .add[StorefrontFacade](rt.storefront)
      .add[BackofficeFacade](rt.backoffice)

  def catalogAndPricing(
      useSheetCzk: Boolean = true,
      capacityContext: DynamicPricingContext = DynamicPricingContext.default
  ): IO[Services] =
    for
      bus     <- EventBus.init
      pricing <- PricingMemory.service(
        bus,
        IO.pure(capacityContext),
        pricelists = SamplePricelist.defaultPricelists(useSheetCzk).values.toList,
        agreements = SampleAgreements.all,
        promoCodes = SamplePromoCodes.all,
        costSheets = List(SampleCostSheets.costSheetUsd, SampleCostSheets.costSheetCzk)
      )
      catalog <- sampleCatalog
    yield Services.empty.add[CatalogService](catalog).add[PricingService](pricing)

  private def sampleCatalog: IO[CatalogService] = CatalogMemory.service(SampleCatalog.catalog, SampleRules.ruleset)

  private def provided[A](services: IO[Services])(body: IO[A]): IO[A] =
    services.flatMap(s => current.set(s) *> body.guarantee(current.set(Services.empty)))

  extension (v: IO[Any] | EitherT[IO, ?, ?])
    /** Runs the spec body against a fresh in-memory [[SampleShowcaseRuntime]]. */
    def provideRuntime(useSheetCzk: Boolean = true, seedSampleOrders: Boolean = true): IO[Unit] =
      provided(
        SampleShowcaseRuntime.make(useSheetCzk = useSheetCzk, seedSampleOrders = seedSampleOrders).map(services)
      )(CESpec.asIO(v))

    /** Runs `v` with the wall clock pinned to `instant` (virtual time). */
    def atTime(instant: java.time.Instant): IO[Unit] = ManualClock.runBody(instant)(_ => v)

  extension [A](v: IO[A])
    def provideCatalogAndPricing(env: IO[Services]): IO[A] = provided(env)(v)
    def provideCatalog: IO[A] = provided(sampleCatalog.map(Services.empty.add[CatalogService](_)))(v)

  extension [E, A](v: EitherT[IO, E, A])
    def provideCatalogAndPricing(env: IO[Services]): EitherT[IO, E, A] = EitherT(provided(env)(v.value))
    def provideCatalog: EitherT[IO, E, A]                              =
      EitherT(provided(sampleCatalog.map(Services.empty.add[CatalogService](_)))(v.value))
