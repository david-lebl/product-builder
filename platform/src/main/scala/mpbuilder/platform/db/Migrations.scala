package mpbuilder.platform
package db

import cats.data.EitherT
import cats.effect.IO
import cats.syntax.all.*
import doobie.*
import doobie.implicits.*
import mpbuilder.shared.*

import java.nio.charset.StandardCharsets

/** A versioned migration set owned by one bounded context.
  *
  * Every context keeps its tables in its own PostgreSQL schema with its own history table
  * (`<schema>.schema_migrations`), so contexts evolve independently (modular-monolith isolation at
  * the data layer). Scripts live on the classpath at `db/migration/<schema>/V<n>__<desc>.sql` and are
  * listed explicitly, in order — never edit an applied script, add a new `V<n+1>__*.sql` instead.
  */
final case class MigrationSet(schema: String, scripts: List[String]):
  def resource(script: String): String = s"db/migration/$schema/$script"

object MigrationSet:
  def apply(schema: String, scripts: String*): MigrationSet = new MigrationSet(schema, scripts.toList)

/** Minimal Flyway-style migration runner built on Doobie.
  *
  * Each set runs in one transaction holding a PostgreSQL transaction-level advisory lock (safe with several app
  * instances starting at once; PostgreSQL DDL is transactional, so a failing script leaves nothing behind), applies
  * every not-yet-recorded script, and refuses to start when an applied script's checksum no longer matches the file
  * on the classpath.
  */
object Migrations:

  /** Platform-owned objects (shared ID sequence). */
  val platform: MigrationSet = MigrationSet("platform", "V1__id_sequence.sql")

  private final case class Script(version: Int, name: String, sql: String, checksum: String)

  private val ScriptName = "^V(\\d+)__.+\\.sql$".r

  private def identifier(schema: String): EitherT[IO, DbError, String] =
    if schema.matches("^[a-z_][a-z0-9_]*$") then Effects.pure(schema)
    else Effects.fail(DbError.MigrationFailed(s"illegal schema name '$schema'"))

  private def load(set: MigrationSet): EitherT[IO, DbError, List[Script]] =
    set.scripts.traverse { name =>
      name match
        case ScriptName(v) =>
          IO(Option(Migrations.getClass.getClassLoader.getResourceAsStream(set.resource(name)))).liftE.flatMap {
            case None =>
              Effects.fail(DbError.MigrationFailed(s"[${set.schema}] missing classpath resource ${set.resource(name)}"))
            case Some(in) =>
              IO {
                try
                  val sql = new String(in.readAllBytes(), StandardCharsets.UTF_8)
                  Script(v.toInt, name, sql, Sha256.hex(sql.getBytes(StandardCharsets.UTF_8)))
                finally in.close()
              }.liftE
          }
        case _ =>
          Effects.fail(DbError.MigrationFailed(s"[${set.schema}] '$name' is not named V<n>__<description>.sql"))
    }

  /** Stable advisory-lock key per schema. */
  private def lockKey(schema: String): Long = 0x5052_4e54_0000_0000L | (schema.hashCode.toLong & 0xffffffffL)

  /** Runs a (possibly multi-statement) script verbatim — no parameter or escape processing. */
  private def executeRaw(sql: String): ConnectionIO[Unit] =
    FC.raw { conn =>
      val st = conn.createStatement()
      try st.execute(sql): Unit
      finally st.close()
    }

  def run(db: Database, sets: List[MigrationSet]): EitherT[IO, DbError, Unit] =
    sets.traverse_(migrate(db, _))

  private def migrate(db: Database, set: MigrationSet): EitherT[IO, DbError, Unit] =
    for
      schema  <- identifier(set.schema)
      scripts <- load(set)
      count   <- db
        .attempt {
          for
            _ <- sql"SELECT pg_advisory_xact_lock(${lockKey(schema)})".query[Unit].unique
            _ <- executeRaw(s"CREATE SCHEMA IF NOT EXISTS $schema")
            _ <- executeRaw(s"""CREATE TABLE IF NOT EXISTS $schema.schema_migrations (
                                 |  version    INTEGER     PRIMARY KEY,
                                 |  script     TEXT        NOT NULL,
                                 |  checksum   TEXT        NOT NULL,
                                 |  applied_at TIMESTAMPTZ NOT NULL DEFAULT now()
                                 |)""".stripMargin)
            applied <- Fragment
              .const(s"SELECT version, checksum FROM $schema.schema_migrations")
              .query[(Int, String)]
              .to[List]
            pending <- verify(schema, scripts, applied.toMap)
            _       <- pending.traverse_ { s =>
              executeRaw(s.sql) *>
                (Fragment.const(s"INSERT INTO $schema.schema_migrations (version, script, checksum) VALUES (") ++
                  fr0"${s.version}, ${s.name}, ${s.checksum})").update.run
            }
          yield pending.size
        }
        .leftMap {
          case DbError.Unexpected(e) => DbError.MigrationFailed(s"[$schema] ${e.getMessage}")
          case other                 => other
        }
      _ <- Log.info(s"Migrations [$schema]: $count script(s) applied").liftE
    yield ()

  private def verify(schema: String, scripts: List[Script], applied: Map[Int, String]): ConnectionIO[List[Script]] =
    scripts.find(s => applied.get(s.version).exists(_ != s.checksum)) match
      case Some(changed) =>
        FC.raiseError(
          new IllegalStateException(s"[$schema] applied migration ${changed.name} was modified after it ran")
        )
      case None => FC.pure(scripts.filterNot(s => applied.contains(s.version)).sortBy(_.version))
