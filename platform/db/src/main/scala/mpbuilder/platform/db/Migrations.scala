package mpbuilder.platform
package db

import cats.data.EitherT
import cats.effect.IO
import cats.syntax.all.*
import mpbuilder.shared.*
import skunk.*
import skunk.codec.all.*
import skunk.implicits.*

import java.nio.charset.StandardCharsets

/** A versioned migration set owned by one bounded context.
  *
  * Every context keeps its tables in its own PostgreSQL schema with its own history table
  * (`<schema>.schema_migrations`), so contexts evolve independently (modular-monolith isolation at
  * the data layer). Scripts live under `src/main/resources/db/migration/<schema>/V<n>__<desc>.sql` and are
  * embedded at compile time into each module's `EmbeddedMigrations.scripts` map so both JVM and Scala Native
  * binaries run without classpath resource lookup.
  */
final case class MigrationSet(schema: String, scripts: List[(String, Option[String])]):
  def resource(script: String): String = s"$schema/$script"

object MigrationSet:
  def fromEmbedded(schema: String, embedded: Map[String, String], scripts: String*): MigrationSet =
    new MigrationSet(schema, scripts.toList.map(name => name -> embedded.get(s"$schema/$name")))

/** Minimal Flyway-style migration runner built on Skunk.
  *
  * Each set runs in one transaction holding a PostgreSQL transaction-level advisory lock (safe with several app
  * instances starting at once; PostgreSQL DDL is transactional, so a failing script leaves nothing behind), applies
  * every not-yet-recorded script, and refuses to start when an applied script's checksum no longer matches.
  */
object Migrations:

  /** Platform-owned objects (shared ID sequence). */
  val platform: MigrationSet =
    MigrationSet.fromEmbedded("platform", PlatformEmbeddedMigrations.scripts, "V1__id_sequence.sql")

  private final case class Script(version: Int, name: String, sql: String, checksum: String)

  private val ScriptName = "^V(\\d+)__.+\\.sql$".r

  private def identifier(schema: String): EitherT[IO, DbError, String] =
    if schema.matches("^[a-z_][a-z0-9_]*$") then Effects.pure(schema)
    else Effects.fail(DbError.MigrationFailed(s"illegal schema name '$schema'"))

  private def load(set: MigrationSet): EitherT[IO, DbError, List[Script]] =
    set.scripts.traverse { (name, contentOpt) =>
      name match
        case ScriptName(v) =>
          contentOpt match
            case None =>
              Effects.fail(
                DbError.MigrationFailed(s"[${set.schema}] missing embedded migration ${set.resource(name)}")
              )
            case Some(sql) =>
              Effects.pure(Script(v.toInt, name, sql, Sha256.hex(sql.getBytes(StandardCharsets.UTF_8))))
        case _ =>
          Effects.fail(DbError.MigrationFailed(s"[${set.schema}] '$name' is not named V<n>__<description>.sql"))
    }

  /** Stable advisory-lock key per schema. */
  private def lockKey(schema: String): Long = 0x5052_4e54_0000_0000L | (schema.hashCode.toLong & 0xffffffffL)

  /** Runs a (possibly multi-statement) DDL script by splitting top-level `;`-delimited statements (Skunk's simple
    * query protocol accepts one statement per `execute`).
    */
  private def executeRaw(s: Session[IO], rawSql: String): IO[Unit] =
    splitStatements(rawSql).traverse_(stmt => s.execute(Command(stmt, skunk.util.Origin.unknown, Void.codec)).void)

  /** Splits a PostgreSQL script into individual statements, respecting `'...'` strings, `--` / `/* */` comments and
    * `$$...$$` dollar-quoted blocks.
    */
  private[db] def splitStatements(sql: String): List[String] =
    val out      = List.newBuilder[String]
    val cur      = new StringBuilder
    var i        = 0
    val n        = sql.length
    var inSingle = false
    var inLine   = false
    var inBlock  = false
    var inDollar = false
    while i < n do
      val c    = sql.charAt(i)
      val next = if i + 1 < n then sql.charAt(i + 1) else '\u0000'
      if inLine then
        cur.append(c)
        if c == '\n' then inLine = false
        i += 1
      else if inBlock then
        cur.append(c)
        if c == '*' && next == '/' then
          cur.append('/')
          inBlock = false
          i += 2
        else i += 1
      else if inSingle then
        cur.append(c)
        if c == '\'' && next == '\'' then
          cur.append('\'')
          i += 2
        else
          if c == '\'' then inSingle = false
          i += 1
      else if inDollar then
        if c == '$' && next == '$' then
          cur.append("$$")
          inDollar = false
          i += 2
        else
          cur.append(c)
          i += 1
      else if c == '-' && next == '-' then
        cur.append("--")
        inLine = true
        i += 2
      else if c == '/' && next == '*' then
        cur.append("/*")
        inBlock = true
        i += 2
      else if c == '\'' then
        cur.append(c)
        inSingle = true
        i += 1
      else if c == '$' && next == '$' then
        cur.append("$$")
        inDollar = true
        i += 2
      else if c == ';' then
        val s = cur.toString.trim
        if s.nonEmpty && !isCommentOnly(s) then out += s
        cur.clear()
        i += 1
      else
        cur.append(c)
        i += 1
    val tail = cur.toString.trim
    if tail.nonEmpty && !isCommentOnly(tail) then out += tail
    out.result()

  private def isCommentOnly(s: String): Boolean =
    s.linesIterator.forall { line =>
      val t = line.trim
      t.isEmpty || t.startsWith("--")
    }

  def run(db: Database, sets: List[MigrationSet]): EitherT[IO, DbError, Unit] =
    sets.traverse_(migrate(db, _))

  private def migrate(db: Database, set: MigrationSet): EitherT[IO, DbError, Unit] =
    for
      schema  <- identifier(set.schema)
      scripts <- load(set)
      count   <- db
        .attempt { s =>
          val lockCmd = sql"SELECT 1 FROM (SELECT pg_advisory_xact_lock($int8)) AS _lock".query(int4)
          val selectApplied =
            Query(s"SELECT version, checksum FROM $schema.schema_migrations", skunk.util.Origin.unknown, Void.codec, int4 *: text)
          val insertApplied =
            Command(
              s"INSERT INTO $schema.schema_migrations (version, script, checksum) VALUES ($$1, $$2, $$3)",
              skunk.util.Origin.unknown,
              int4 *: text *: text
            )
          for
            _       <- s.unique(lockCmd)(lockKey(schema))
            _       <- executeRaw(s, s"CREATE SCHEMA IF NOT EXISTS $schema")
            _       <- executeRaw(
              s,
              s"""CREATE TABLE IF NOT EXISTS $schema.schema_migrations (
                 |  version    INTEGER     PRIMARY KEY,
                 |  script     TEXT        NOT NULL,
                 |  checksum   TEXT        NOT NULL,
                 |  applied_at TIMESTAMPTZ NOT NULL DEFAULT now()
                 |)""".stripMargin
            )
            applied <- s.execute(selectApplied)
            pending <- verify(schema, scripts, applied.toMap)
            _       <- pending.traverse_ { sc =>
              executeRaw(s, sc.sql) *> s.execute(insertApplied)((sc.version, sc.name, sc.checksum))
            }
          yield pending.size
        }
        .leftMap {
          case DbError.Unexpected(e) => DbError.MigrationFailed(s"[$schema] ${e.getMessage}")
          case other                 => other
        }
      _ <- Log.info(s"Migrations [$schema]: $count script(s) applied").liftE
    yield ()

  private def verify(schema: String, scripts: List[Script], applied: Map[Int, String]): IO[List[Script]] =
    scripts.find(s => applied.get(s.version).exists(_ != s.checksum)) match
      case Some(changed) =>
        IO.raiseError(
          new IllegalStateException(s"[$schema] applied migration ${changed.name} was modified after it ran")
        )
      case None => IO.pure(scripts.filterNot(s => applied.contains(s.version)).sortBy(_.version))
