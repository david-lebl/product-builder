package mpbuilder.catalog
package db

import core.*
import com.augustnagro.magnum.*
import mpbuilder.testkit.OxSpec
import mpbuilder.catalog.memory.CatalogMemory
import mpbuilder.catalog.sample.{SampleCatalog, SampleRules}
import mpbuilder.platform.db.PostgresTestSupport
import mpbuilder.shared.*
import ox.{Ox, supervised}

class CatalogRepositoryContractSpec extends OxSpec:

  private type Fresh = Ox ?=> CatalogRepository

  private def inMemory: Fresh = CatalogMemory.repository(SampleCatalog.catalog, SampleRules.ruleset)

  private def postgres: Fresh =
    val db = PostgresTestSupport.database(List(CatalogDb.migrations))
    val _  = CatalogDb.seedIfEmpty(db, SampleCatalog.catalog, SampleRules.ruleset)
    new PostgresCatalogRepository(db)

  /** The decorator `CatalogDb.service` uses: its own saves must be visible on the next load. */
  private def cachedPostgres: Fresh = CatalogRepository.cached(postgres)

  private def contract(label: String, make: Fresh): Unit =
    def fresh(using Ox): CatalogRepository = make
    label - {
      "seeded catalog & ruleset load back losslessly" in supervised {
        val repo = fresh
        val cat  = repo.loadCatalog
        val rs   = repo.loadRuleset
        assert(cat == SampleCatalog.catalog)
        assert(rs == SampleRules.ruleset)
      }

      "saving a new catalog version replaces the active document" in supervised {
        val repo = fresh
        val cat  = repo.loadCatalog
        val next = cat.copy(version = Version.unsafe("contract-2"), showcases = Map.empty)
        repo.saveCatalog(next)
        val back = repo.loadCatalog
        val rs   = repo.loadRuleset
        repo.saveRuleset(rs.copy(rules = rs.rules.take(1)))
        val rs2 = repo.loadRuleset
        assert(back == next)
        assert(rs2.rules.size == 1)
      }
    }

  "Catalog repository contract" - {
    contract("in-memory", inMemory)
    contract("postgres", postgres)
    contract("postgres (cached)", cachedPostgres)

    "cached catalog is loaded once and re-read only after a save" in supervised {
      val db     = PostgresTestSupport.database(List(CatalogDb.migrations))
      val _      = CatalogDb.seedIfEmpty(db, SampleCatalog.catalog, SampleRules.ruleset)
      val repo   = CatalogRepository.cached(new PostgresCatalogRepository(db))
      val _      = repo.loadCatalog
      val before = db.blockCount
      (1 to 5).foreach { _ =>
        val _ = repo.loadCatalog
      }
      val hits = db.blockCount - before
      val next = SampleCatalog.catalog.copy(version = Version.unsafe("cached-2"))
      repo.saveCatalog(next)
      val back = repo.loadCatalog
      assert(hits == 0L)
      assert(back == next)
    }

    "postgres keeps an append-only version history" in supervised {
      val db    = PostgresTestSupport.database(List(CatalogDb.migrations))
      val repo  = new PostgresCatalogRepository(db)
      val first = CatalogDb.seedIfEmpty(db, SampleCatalog.catalog, SampleRules.ruleset)
      val again = CatalogDb.seedIfEmpty(db, SampleCatalog.catalog, SampleRules.ruleset)
      repo.saveCatalog(SampleCatalog.catalog.copy(version = Version.unsafe("v-next")))
      val hist = db.run(
        sql"SELECT version FROM catalog.document_history WHERE name = 'catalog' ORDER BY id".query[String].run()
      )
      assert(first)
      assert(!again)
      assert(hist.toList == List(SampleCatalog.catalog.version.value, "v-next"))
    }
  }
