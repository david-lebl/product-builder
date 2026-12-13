package mpbuilder.catalog
package db

import core.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import doobie.*
import doobie.implicits.*
import doobie.postgres.implicits.*
import doobie.generic.auto.*
import mpbuilder.json.DomainCodecs.given
import mpbuilder.platform.db.*

private[catalog] object CatalogDbCodecs:
  given Meta[ProductCatalog]       = SqlColumns.json[ProductCatalog]("ProductCatalog")
  given Meta[CompatibilityRuleset] = SqlColumns.json[CompatibilityRuleset]("CompatibilityRuleset")

import CatalogDbCodecs.given

private[catalog] final class PostgresCatalogRepository(db: Database) extends CatalogRepository:

  private def load[A](name: String)(using Meta[A]): IO[A] =
    db.run(sql"SELECT doc FROM catalog.documents WHERE name = $name".query[A].option).flatMap {
      case Some(doc) => IO.pure(doc)
      case None      =>
        IO.raiseError(
          new IllegalStateException(s"catalog.documents['$name'] is missing — run the DB seeder (--seed) first")
        )
    }

  private def store[A](name: String, version: String, value: A)(using Meta[A]): IO[Unit] =
    db.tx {
      for
        _ <- sql"""INSERT INTO catalog.documents (name, version, doc) VALUES ($name, $version, $value)
                   ON CONFLICT (name) DO UPDATE SET version = EXCLUDED.version, doc = EXCLUDED.doc, updated_at = now()""".update.run
        _ <- sql"INSERT INTO catalog.document_history (name, version, doc) VALUES ($name, $version, $value)".update.run
      yield ()
    }

  override def loadCatalog: IO[ProductCatalog]                      = load[ProductCatalog]("catalog")
  override def loadRuleset: IO[CompatibilityRuleset]                = load[CompatibilityRuleset]("ruleset")
  override def saveCatalog(catalog: ProductCatalog): IO[Unit]       = store("catalog", catalog.version.value, catalog)
  override def saveRuleset(ruleset: CompatibilityRuleset): IO[Unit] =
    store("ruleset", ruleset.version.value, ruleset)

  def isEmpty: IO[Boolean] =
    db.run(sql"SELECT count(*) FROM catalog.documents".query[Long].to[List].map(_.head == 0L))

object CatalogDb:
  val migrations: MigrationSet = MigrationSet("catalog", "V1__catalog.sql")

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
