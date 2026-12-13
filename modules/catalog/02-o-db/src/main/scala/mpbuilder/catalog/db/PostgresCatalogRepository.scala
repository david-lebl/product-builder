package mpbuilder.catalog
package db

import com.augustnagro.magnum.*
import core.*
import mpbuilder.json.DomainCodecs.given
import mpbuilder.platform.db.{Database, MigrationSet, SqlColumns}
import zio.*

private[catalog] object CatalogDbCodecs:
  given DbCodec[ProductCatalog]       = SqlColumns.json
  given DbCodec[CompatibilityRuleset] = SqlColumns.json

import CatalogDbCodecs.given

private[catalog] final class PostgresCatalogRepository(db: Database) extends CatalogRepository:

  private def load[A](name: String)(using DbCodec[A]): UIO[A] =
    db.run(sql"SELECT doc FROM catalog.documents WHERE name = $name".query[A].run().headOption)
      .someOrElseZIO(
        ZIO.die(new IllegalStateException(s"catalog.documents['$name'] is missing — run the DB seeder (--seed) first"))
      )

  private def store[A](name: String, version: String, value: A)(using DbCodec[A]): UIO[Unit] =
    db.tx {
      sql"""INSERT INTO catalog.documents (name, version, doc) VALUES ($name, $version, $value)
            ON CONFLICT (name) DO UPDATE SET version = EXCLUDED.version, doc = EXCLUDED.doc, updated_at = now()""".update
        .run()
      sql"INSERT INTO catalog.document_history (name, version, doc) VALUES ($name, $version, $value)".update.run()
      ()
    }

  override def loadCatalog: UIO[ProductCatalog]                      = load[ProductCatalog]("catalog")
  override def loadRuleset: UIO[CompatibilityRuleset]                = load[CompatibilityRuleset]("ruleset")
  override def saveCatalog(catalog: ProductCatalog): UIO[Unit]       = store("catalog", catalog.version.value, catalog)
  override def saveRuleset(ruleset: CompatibilityRuleset): UIO[Unit] =
    store("ruleset", ruleset.version.value, ruleset)

  def isEmpty: UIO[Boolean] =
    db.run(sql"SELECT count(*) FROM catalog.documents".query[Long].run().head == 0L)

object CatalogDb:
  val migrations: MigrationSet = MigrationSet("catalog", "V1__catalog.sql")

  /** `CatalogService` backed by PostgreSQL. The catalog & ruleset documents are cached in memory and invalidated
    * by the service's own writes (one application instance per database — see `CatalogRepository.cached`).
    */
  def service(db: Database): UIO[CatalogService] =
    CatalogRepository.cached(new PostgresCatalogRepository(db)).map(CatalogServiceLive.make)

  /** Seeds the catalog & ruleset documents when the database is empty. Returns `true` when seeded. */
  def seedIfEmpty(db: Database, catalog: ProductCatalog, ruleset: CompatibilityRuleset): UIO[Boolean] =
    val repo = new PostgresCatalogRepository(db)
    repo.isEmpty.flatMap { empty =>
      if empty then repo.saveCatalog(catalog) *> repo.saveRuleset(ruleset).as(true) else ZIO.succeed(false)
    }
