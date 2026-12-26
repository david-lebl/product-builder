package mpbuilder.catalog
package db

import core.*
import cats.effect.*
import cats.syntax.all.*
import mpbuilder.json.DomainCodecs.given
import mpbuilder.platform.db.*
import skunk.*
import skunk.codec.all.*
import skunk.implicits.*

private[catalog] object CatalogDbCodecs:
  val productCatalog: Codec[ProductCatalog]             = SqlColumns.json[ProductCatalog]("ProductCatalog")
  val compatibilityRuleset: Codec[CompatibilityRuleset] = SqlColumns.json[CompatibilityRuleset]("CompatibilityRuleset")

private[catalog] final class PostgresCatalogRepository(db: Database) extends CatalogRepository:

  private val countQuery = sql"SELECT count(*) FROM catalog.documents".query(int8)

  private def load[A](name: String, codec: Codec[A]): IO[A] =
    val q = sql"SELECT doc FROM catalog.documents WHERE name = $text".query(codec)
    db.run(_.option(q)(name)).flatMap {
      case Some(doc) => IO.pure(doc)
      case None      =>
        IO.raiseError(
          new IllegalStateException(s"catalog.documents['$name'] is missing — run the DB seeder (--seed) first")
        )
    }

  private def store[A](name: String, version: String, value: A, codec: Codec[A]): IO[Unit] =
    val upsert =
      sql"""INSERT INTO catalog.documents (name, version, doc) VALUES ($text, $text, $codec)
            ON CONFLICT (name) DO UPDATE SET version = EXCLUDED.version, doc = EXCLUDED.doc, updated_at = now()""".command
    val history =
      sql"INSERT INTO catalog.document_history (name, version, doc) VALUES ($text, $text, $codec)".command
    db.tx { s =>
      for
        _ <- s.execute(upsert)((name, version, value))
        _ <- s.execute(history)((name, version, value))
      yield ()
    }

  override def loadCatalog: IO[ProductCatalog]                      = load("catalog", CatalogDbCodecs.productCatalog)
  override def loadRuleset: IO[CompatibilityRuleset]                = load("ruleset", CatalogDbCodecs.compatibilityRuleset)
  override def saveCatalog(catalog: ProductCatalog): IO[Unit]       =
    store("catalog", catalog.version.value, catalog, CatalogDbCodecs.productCatalog)
  override def saveRuleset(ruleset: CompatibilityRuleset): IO[Unit] =
    store("ruleset", ruleset.version.value, ruleset, CatalogDbCodecs.compatibilityRuleset)

  def isEmpty: IO[Boolean] =
    db.run(_.unique(countQuery)).map(_ == 0L)

object CatalogDb:
  val migrations: MigrationSet =
    MigrationSet.fromEmbedded("catalog", EmbeddedMigrations.scripts, "V1__catalog.sql")

  /** `CatalogService` backed by PostgreSQL. The catalog & ruleset documents are cached in memory and invalidated
    * by the service's own writes (one application instance per database — see `CatalogRepository.cached`).
    */
  def service(db: Database): IO[CatalogService] =
    CatalogRepository.cached(new PostgresCatalogRepository(db)).map(CatalogServiceLive.make)

  /** Seeds the catalog & ruleset documents when the database is empty. Returns `true` when seeded. */
  def seedIfEmpty(db: Database, catalog: ProductCatalog, ruleset: CompatibilityRuleset): IO[Boolean] =
    val repo = new PostgresCatalogRepository(db)
    repo.isEmpty.flatMap { empty =>
      if empty then (repo.saveCatalog(catalog) *> repo.saveRuleset(ruleset)).as(true) else IO.pure(false)
    }
