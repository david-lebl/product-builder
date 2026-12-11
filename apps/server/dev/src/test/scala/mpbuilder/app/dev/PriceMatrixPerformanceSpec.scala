package mpbuilder.app
package dev

import mpbuilder.artwork.ArtworkStoragePolicy
import mpbuilder.catalog.*
import mpbuilder.catalog.sample.SampleCatalog
import mpbuilder.customers.demo.SampleCompanyRegistry
import mpbuilder.identity.demo.SampleIdentity
import mpbuilder.platform.PostgresTestSupport
import mpbuilder.platform.blob.LocalFileBlobStorage
import mpbuilder.platform.db.Database
import mpbuilder.pricing.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import doobie.*
import doobie.implicits.*
import doobie.postgres.implicits.*
import doobie.generic.auto.*
import mpbuilder.testkit.*

import java.nio.file.Files

/** Product-page pricing on PostgreSQL: the price matrix stays within a tiny query budget, matches the
  * one-quote-at-a-time reference, and sees admin catalog / pricelist edits immediately (cache invalidation).
  */
class PriceMatrixPerformanceSpec extends CESpec:

  private val quantities = List(1, 2, 5, 10, 25, 50, 100, 250, 500, 1000, 2500, 5000).map(Quantity.unsafe)

  /** Runs `f` and returns its result, the DB blocks (≈ round trips) it started and its wall-clock time. */
  private def measured[A](db: Database)(f: => EitherT[IO, StorefrontError, A]): IO[(A, Long, FiniteDuration)] =
    for
      before <- IO(db.blockCount)
      start  <- IO(java.lang.System.nanoTime())
      a      <- f.ok
      end    <- IO(java.lang.System.nanoTime())
      after  <- IO(db.blockCount)
    yield (a, after - before, (end - start).nanos)

  private def seeded =
    for
      db  <- PostgresTestSupport.database(PostgresRuntime.migrationSets).scoped
      svc <- PostgresRuntime.services(
        db,
        new LocalFileBlobStorage(Files.createTempDirectory("matrix-perf")),
        ArtworkStoragePolicy.default,
        SampleCompanyRegistry.registry
      )
      _ <- DemoSeeder.seedIfEmpty(db, svc.identity, svc.blobs).ok
    yield svc

  private def flyersCmd(cat: ProductCatalog): (ProductCategory, ConfigureProductCmd) =
    val flyers = cat.categories(SampleCatalog.flyersId)
    (
      flyers,
      StorefrontTranslators.presetToConfigureCmd(ConfigurationId.unsafe("cfg-perf"), flyers.id, flyers.presets.head)
    )

  /** The reference: every cell priced on its own through `configureAndQuote` (sequential, uncached semantics). */
  private def reference(sf: StorefrontFacade, cmd: ConfigureProductCmd, rows: List[Quantity]) =
    rows
      .traverse { qty =>
        (List(ManufacturingSpeed.Economy, ManufacturingSpeed.Standard, ManufacturingSpeed.Express)).traverse { speed =>
          sf.configureAndQuote(
            cmd.copy(specs = cmd.specs.copy(quantity = qty)),
            Currency.CZK,
            speed,
            None,
            None,
            Language.En
          ).map { r =>
            val q = r.pricing.effectiveQuote
            (qty, speed, q.netTotal, q.grossTotal, r.speedOptions.find(_.speed == speed).exists(_.available))
          }
        }
      }
      .map(_.flatten)

  private def cellsOf(m: PriceMatrix) =
    m.rows.flatMap(r => r.cells.map(c => (r.quantity, c.speed, c.netTotal, c.grossTotal, c.available)))

  "price matrix on PostgreSQL" - {
    "costs a handful of DB round trips, stays fast once warm and matches the per-cell reference" in {
      for
        svc <- seeded
        sf = svc.storefront
        cat <- sf.getCatalog
        (flyers, cmd) = flyersCmd(cat)
        cold <- measured(svc.db)(sf.quotePriceMatrix(cmd, quantities, Currency.CZK, None, None))
        warm <- measured(svc.db)(
          (1 to 10).toList.traverse(_ => sf.quotePriceMatrix(cmd, quantities, Currency.CZK, None, None))
        )
        tiers   <- measured(svc.db)(sf.quotePriceMatrix(cmd, Nil, Currency.CZK, None, None))
        presetQ <- measured(svc.db)(
          sf.pricePreset(
            flyers.id,
            flyers.presets.head.id,
            Currency.CZK,
            ManufacturingSpeed.Standard,
            None,
            None,
            Language.En
          )
        )
        matrix = cold._1
        ref <- reference(sf, cmd, matrix.rows.map(_.quantity)).ok
      yield
        val (_, coldBlocks, coldTime)        = cold
        val (warmRuns, warmBlocks, warmTime) = warm
        println(
          s"[perf] 12-qty matrix: cold ${coldTime.toMillis} ms / $coldBlocks DB blocks; " +
            s"warm avg ${warmTime.toMillis / 10} ms / ${warmBlocks / 10} DB blocks; " +
            s"default tiers ${tiers._3.toMillis} ms / ${tiers._2} DB blocks; " +
            s"pricePreset ${presetQ._3.toMillis} ms / ${presetQ._2} DB blocks"
        )
        assert(matrix.rows.size >= 5)
        assert(matrix.rows.map(_.quantity.value) == matrix.rows.map(_.quantity.value).sorted)
        assert(cellsOf(matrix) == ref)
        assert(warmRuns.forall(_ == matrix))
        // Warm: only the (single) quote-ID draw touches the database.
        assert(warmBlocks <= 10L)
        assert(tiers._2 <= 1L)
    }

    "admin catalog and pricelist edits are visible to the next storefront request" in {
      for
        svc <- seeded
        sf = svc.storefront
        bo = svc.backoffice
        cat <- sf.getCatalog
        (flyers, cmd) = flyersCmd(cat)
        before <- sf.quotePriceMatrix(cmd, Nil, Currency.CZK, None, None).ok
        admin  <- bo.loginStaff(SampleIdentity.adminEmployeePrincipal.email, SampleIdentity.demoEmployeePassword).ok
        token = admin.session.token
        czk <- bo.listPricelists(token).map(_.find(_.currency == Currency.CZK).get).ok
        doubled = czk.copy(entries = czk.entries.map(e => e.copy(rate = e.rate.mapMoney(_ * BigDecimal(2)))))
        _     <- bo.savePricelist(token, doubled).ok
        after <- sf.quotePriceMatrix(cmd, Nil, Currency.CZK, None, None).ok
        ref   <- reference(sf, cmd, after.rows.map(_.quantity)).ok
        renamed = flyers.copy(presets = flyers.presets.reverse)
        _    <- bo.upsertCategory(token, renamed).ok
        cat2 <- sf.getCatalog
      yield
        assert(cellsOf(after) != cellsOf(before))
        assert(cellsOf(after) == ref)
        assert(
          after.rows.flatMap(_.cells).map(_.netTotal.value).sum > before.rows.flatMap(_.cells).map(_.netTotal.value).sum
        )
        assert(cat2.categories(SampleCatalog.flyersId).presets == renamed.presets)
    }
  }
end PriceMatrixPerformanceSpec
