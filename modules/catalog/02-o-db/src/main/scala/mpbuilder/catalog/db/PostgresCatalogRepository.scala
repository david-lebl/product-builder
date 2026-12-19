package mpbuilder.catalog
package db

import com.augustnagro.magnum.*
import core.*
import mpbuilder.json.DomainCodecs.given
import mpbuilder.platform.db.{Database, MigrationSet, SqlColumns}

private[catalog] object CatalogDbCodecs:
  given DbCodec[ProductCatalog]       = SqlColumns.json
  given DbCodec[CompatibilityRuleset] = SqlColumns.json

import CatalogDbCodecs.given

private[catalog] final class PostgresCatalogRepository(db: Database) extends CatalogRepository:

  private def load[A](name: String)(using DbCodec[A]): A =
    db.run(sql"SELECT doc FROM catalog.documents WHERE name = $name".query[A].run().headOption)
      .getOrElse(
        throw new IllegalStateException(s"catalog.documents['$name'] is missing — run the DB seeder (--seed) first")
      )

  private def store[A](name: String, version: String, value: A)(using DbCodec[A]): Unit =
    db.tx {
      val _ = sql"""INSERT INTO catalog.documents (name, version, doc) VALUES ($name, $version, $value)
            ON CONFLICT (name) DO UPDATE SET version = EXCLUDED.version, doc = EXCLUDED.doc, updated_at = now()""".update
        .run()
      val _ =
        sql"INSERT INTO catalog.document_history (name, version, doc) VALUES ($name, $version, $value)".update.run()
    }

  override def loadCatalog: ProductCatalog                      = load[ProductCatalog]("catalog")
  override def loadRuleset: CompatibilityRuleset                = load[CompatibilityRuleset]("ruleset")
  override def saveCatalog(catalog: ProductCatalog): Unit       = store("catalog", catalog.version.value, catalog)
  override def saveRuleset(ruleset: CompatibilityRuleset): Unit =
    store("ruleset", ruleset.version.value, ruleset)

  def isEmpty: Boolean =
    db.run(sql"SELECT count(*) FROM catalog.documents".query[Long].run().head == 0L)

object CatalogDb:
  val migrations: MigrationSet = MigrationSet("catalog", "V1__catalog.sql")

  /** `CatalogService` backed by PostgreSQL. The catalog & ruleset documents are cached in memory and invalidated
    * by the service's own writes (one application instance per database — see `CatalogRepository.cached`).
    */
  def service(db: Database): CatalogService =
    CatalogServiceLive.make(CatalogRepository.cached(new PostgresCatalogRepository(db)))

  /** Seeds the catalog & ruleset documents when the database is empty. Returns `true` when seeded. */
  def seedIfEmpty(db: Database, catalog: ProductCatalog, ruleset: CompatibilityRuleset): Boolean =
    val repo = new PostgresCatalogRepository(db)
    if repo.isEmpty then
      repo.saveCatalog(catalog)
      repo.saveRuleset(ruleset)
      true
    else false
