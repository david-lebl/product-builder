package mpbuilder.app
package dev

import mpbuilder.artwork.ArtworkStoragePolicy
import mpbuilder.catalog.*
import mpbuilder.catalog.sample.SampleCatalog
import mpbuilder.customers.demo.SampleCompanyRegistry
import mpbuilder.identity.demo.SampleIdentity
import mpbuilder.platform.blob.LocalFileBlobStorage
import mpbuilder.platform.db.{Database, PostgresTestSupport}
import mpbuilder.pricing.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.testkit.OxSpec
import ox.{Ox, supervised}

import java.nio.file.Files
import scala.concurrent.duration.{Duration, FiniteDuration}

/** Product-page pricing on PostgreSQL: the price matrix stays within a tiny query budget, matches the
  * one-quote-at-a-time reference, and sees admin catalog / pricelist edits immediately (cache invalidation).
  */
class PriceMatrixPerformanceSpec extends OxSpec:

  private val quantities = List(1, 2, 5, 10, 25, 50, 100, 250, 500, 1000, 2500, 5000).map(Quantity.unsafe)

  /** Runs `f` and returns its result, the DB blocks (≈ round trips) it started and its wall-clock time. */
  private def measured[A](db: Database)(f: => A): (A, Long, FiniteDuration) =
    val before = db.blockCount
    val start  = java.lang.System.nanoTime()
    val a      = f
    val end    = java.lang.System.nanoTime()
    val after  = db.blockCount
    (a, after - before, Duration.fromNanos(end - start))

  private def seeded(using Ox): PostgresRuntime.PostgresServices =
    val db  = PostgresTestSupport.database(PostgresRuntime.migrationSets)
    val svc = PostgresRuntime.services(
      db,
      new LocalFileBlobStorage(Files.createTempDirectory("matrix-perf")),
      ArtworkStoragePolicy.default,
      SampleCompanyRegistry.registry
    )
    val _ = DemoSeeder.seedIfEmpty(db, svc.identity, svc.blobs).orDieAny
    svc

  private def flyersCmd(cat: ProductCatalog): (ProductCategory, ConfigureProductCmd) =
    val flyers = cat.categories(SampleCatalog.flyersId)
    (
      flyers,
      StorefrontTranslators.presetToConfigureCmd(ConfigurationId.unsafe("cfg-perf"), flyers.id, flyers.presets.head)
    )

  /** The reference: every cell priced on its own through `configureAndQuote` (sequential, uncached semantics). */
  private def reference(sf: StorefrontFacade, cmd: ConfigureProductCmd, rows: List[Quantity]) =
    rows.flatMap { qty =>
      List(ManufacturingSpeed.Economy, ManufacturingSpeed.Standard, ManufacturingSpeed.Express).map { speed =>
        val r = sf
          .configureAndQuote(
            cmd.copy(specs = cmd.specs.copy(quantity = qty)),
            Currency.CZK,
            speed,
            None,
            None,
            Language.En
          )
          .orDieAny
        val q = r.pricing.effectiveQuote
        (qty, speed, q.netTotal, q.grossTotal, r.speedOptions.find(_.speed == speed).exists(_.available))
      }
    }

  private def cellsOf(m: PriceMatrix) =
    m.rows.flatMap(r => r.cells.map(c => (r.quantity, c.speed, c.netTotal, c.grossTotal, c.available)))

  "price matrix on PostgreSQL" - {
    "costs a handful of DB round trips, stays fast once warm and matches the per-cell reference" in {
      supervised {
        val svc           = seeded
        val sf            = svc.storefront
        val cat           = sf.getCatalog
        val (flyers, cmd) = flyersCmd(cat)
        val cold          = measured(svc.db)(sf.quotePriceMatrix(cmd, quantities, Currency.CZK, None, None).orDieAny)
        val warm          = measured(svc.db)(
          (1 to 10).map(_ => sf.quotePriceMatrix(cmd, quantities, Currency.CZK, None, None).orDieAny)
        )
        val tiers   = measured(svc.db)(sf.quotePriceMatrix(cmd, Nil, Currency.CZK, None, None).orDieAny)
        val presetQ = measured(svc.db)(
          sf.pricePreset(
            flyers.id,
            flyers.presets.head.id,
            Currency.CZK,
            ManufacturingSpeed.Standard,
            None,
            None,
            Language.En
          ).orDieAny
        )
        val matrix                           = cold._1
        val ref                              = reference(sf, cmd, matrix.rows.map(_.quantity))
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
    }

    "admin catalog and pricelist edits are visible to the next storefront request" in {
      supervised {
        val svc           = seeded
        val sf            = svc.storefront
        val bo            = svc.backoffice
        val cat           = sf.getCatalog
        val (flyers, cmd) = flyersCmd(cat)
        val before        = sf.quotePriceMatrix(cmd, Nil, Currency.CZK, None, None).orDieAny
        val admin         =
          bo.loginStaff(SampleIdentity.adminEmployeePrincipal.email, SampleIdentity.demoEmployeePassword).orDieAny
        val token   = admin.session.token
        val czk     = bo.listPricelists(token).orDieAny.find(_.currency == Currency.CZK).get
        val doubled = czk.copy(entries = czk.entries.map(e => e.copy(rate = e.rate.mapMoney(_ * BigDecimal(2)))))
        val _       = bo.savePricelist(token, doubled).orDieAny
        val after   = sf.quotePriceMatrix(cmd, Nil, Currency.CZK, None, None).orDieAny
        val ref     = reference(sf, cmd, after.rows.map(_.quantity))
        val renamed = flyers.copy(presets = flyers.presets.reverse)
        val _       = bo.upsertCategory(token, renamed).orDieAny
        val cat2    = sf.getCatalog
        assert(cellsOf(after) != cellsOf(before))
        assert(cellsOf(after) == ref)
        assert(
          after.rows.flatMap(_.cells).map(_.netTotal.value).sum > before.rows.flatMap(_.cells).map(_.netTotal.value).sum
        )
        assert(cat2.categories(SampleCatalog.flyersId).presets == renamed.presets)
      }
    }
  }
end PriceMatrixPerformanceSpec
