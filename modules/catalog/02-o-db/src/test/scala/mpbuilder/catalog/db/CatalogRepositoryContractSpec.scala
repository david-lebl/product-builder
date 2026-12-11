package mpbuilder.catalog
package db

import core.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import doobie.*
import doobie.implicits.*
import doobie.postgres.implicits.*
import doobie.generic.auto.*
import mpbuilder.testkit.*
import mpbuilder.catalog.memory.CatalogMemory
import mpbuilder.catalog.sample.{SampleCatalog, SampleRules}
import mpbuilder.platform.db.PostgresTestSupport
import mpbuilder.shared.*

class CatalogRepositoryContractSpec extends CESpec:

  private type Fresh = IO[CatalogRepository]

  private val inMemory: Fresh = CatalogMemory.repository(SampleCatalog.catalog, SampleRules.ruleset)

  private def postgres: Fresh =
    PostgresTestSupport.database(List(CatalogDb.migrations)).scoped.flatMap { db =>
      CatalogDb
        .seedIfEmpty(db, SampleCatalog.catalog, SampleRules.ruleset)
        .flatMap(_ => IO.pure(new PostgresCatalogRepository(db)))
    }

  /** The decorator `CatalogDb.service` uses: its own saves must be visible on the next load. */
  private def cachedPostgres: Fresh = postgres.flatMap(CatalogRepository.cached)

  private def contract(label: String, fresh: => Fresh): Unit =
    label - {
      "seeded catalog & ruleset load back losslessly" in {
        for
          repo <- fresh
          cat  <- repo.loadCatalog
          rs   <- repo.loadRuleset
        yield
          assert(cat == SampleCatalog.catalog)
          assert(rs == SampleRules.ruleset)
      }

      "saving a new catalog version replaces the active document" in {
        for
          repo <- fresh
          cat  <- repo.loadCatalog
          next = cat.copy(version = Version.unsafe("contract-2"), showcases = Map.empty)
          _    <- repo.saveCatalog(next)
          back <- repo.loadCatalog
          rs   <- repo.loadRuleset
          _    <- repo.saveRuleset(rs.copy(rules = rs.rules.take(1)))
          rs2  <- repo.loadRuleset
        yield
          assert(back == next)
          assert(rs2.rules.size == 1)
      }
    }

  "Catalog repository contract" - {
    contract("in-memory", inMemory)
    contract("postgres", postgres)
    contract("postgres (cached)", cachedPostgres)

    "cached catalog is loaded once and re-read only after a save" in {
      for
        db     <- PostgresTestSupport.database(List(CatalogDb.migrations)).scoped
        _      <- CatalogDb.seedIfEmpty(db, SampleCatalog.catalog, SampleRules.ruleset)
        repo   <- CatalogRepository.cached(new PostgresCatalogRepository(db))
        _      <- repo.loadCatalog
        before <- IO(db.blockCount)
        _      <- (1 to 5).toList.traverse_(_ => repo.loadCatalog)
        hits   <- IO(db.blockCount - before)
        next = SampleCatalog.catalog.copy(version = Version.unsafe("cached-2"))
        _    <- repo.saveCatalog(next)
        back <- repo.loadCatalog
      yield {
        assert(hits == 0L)
        assert(back == next)
      }
    }

    "postgres keeps an append-only version history" in {
      for
        db <- PostgresTestSupport.database(List(CatalogDb.migrations)).scoped
        repo = new PostgresCatalogRepository(db)
        first <- CatalogDb.seedIfEmpty(db, SampleCatalog.catalog, SampleRules.ruleset)
        again <- CatalogDb.seedIfEmpty(db, SampleCatalog.catalog, SampleRules.ruleset)
        _     <- repo.saveCatalog(SampleCatalog.catalog.copy(version = Version.unsafe("v-next")))
        hist  <- db.run(
          sql"SELECT version FROM catalog.document_history WHERE name = 'catalog' ORDER BY id".query[String].to[List]
        )
      yield
        assert(first)
        assert(!again)
        assert(hist.toList == List(SampleCatalog.catalog.version.value, "v-next"))
    }
  }
