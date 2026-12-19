package mpbuilder.platform
package db

import mpbuilder.shared.*

import java.nio.charset.StandardCharsets
import scala.util.control.NonFatal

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

/** Minimal Flyway-style migration runner on plain JDBC.
  *
  * Each set runs under a PostgreSQL advisory lock (safe with several app instances starting at once),
  * applies every not-yet-recorded script in its own transaction, and refuses to start when an applied
  * script's checksum no longer matches the file on the classpath.
  */
object Migrations:

  /** Platform-owned objects (shared ID sequence). */
  val platform: MigrationSet = MigrationSet("platform", "V1__id_sequence.sql")

  private final case class Script(version: Int, name: String, sql: String, checksum: String)

  private val ScriptName = "^V(\\d+)__.+\\.sql$".r

  private def identifier(schema: String): Either[DbError, String] =
    if schema.matches("^[a-z_][a-z0-9_]*$") then Right(schema)
    else Left(DbError.MigrationFailed(s"illegal schema name '$schema'"))

  private def load(set: MigrationSet): Either[DbError, List[Script]] =
    Effects.traverse(set.scripts) {
      case name @ ScriptName(v) =>
        either {
          val in = Option(Migrations.getClass.getClassLoader.getResourceAsStream(set.resource(name)))
            .orFail(DbError.MigrationFailed(s"[${set.schema}] missing classpath resource ${set.resource(name)}"))
          try
            val sql = new String(in.readAllBytes(), StandardCharsets.UTF_8)
            Script(v.toInt, name, sql, Sha256.hex(sql.getBytes(StandardCharsets.UTF_8)))
          finally in.close()
        }
      case name => Left(DbError.MigrationFailed(s"[${set.schema}] '$name' is not named V<n>__<description>.sql"))
    }

  /** Stable advisory-lock key per schema. */
  private def lockKey(schema: String): Long = 0x5052_4e54_0000_0000L | (schema.hashCode.toLong & 0xffffffffL)

  def run(db: Database, sets: List[MigrationSet]): Either[DbError, Unit] =
    either {
      sets.foreach(migrate(db, _).ok)
    }

  private def migrate(db: Database, set: MigrationSet): Either[DbError, Unit] =
    either {
      val schema  = identifier(set.schema).ok
      val scripts = load(set).ok
      val count   =
        try applyAll(db, schema, scripts)
        catch
          case e: IllegalStateException => Effects.fail(DbError.MigrationFailed(e.getMessage))
          case NonFatal(e)              => Effects.fail(DbError.MigrationFailed(s"[$schema] ${e.getMessage}"))
      PlatformLog.info(s"Migrations [$schema]: $count script(s) applied")
    }

  /** Plain JDBC on one connection: lock, ensure the history table, verify, apply the pending scripts. */
  private def applyAll(db: Database, schema: String, scripts: List[Script]): Int =
    val con = db.dataSource.getConnection()
    try
      def exec(sql: String): Unit =
        val st = con.createStatement()
        try
          val _ = st.execute(sql)
        finally st.close()
      exec(s"SELECT pg_advisory_lock(${lockKey(schema)})")
      try
        exec(s"CREATE SCHEMA IF NOT EXISTS $schema")
        exec(s"""CREATE TABLE IF NOT EXISTS $schema.schema_migrations (
                |  version    INTEGER     PRIMARY KEY,
                |  script     TEXT        NOT NULL,
                |  checksum   TEXT        NOT NULL,
                |  applied_at TIMESTAMPTZ NOT NULL DEFAULT now()
                |)""".stripMargin)
        val applied =
          val st = con.createStatement()
          try
            val rs  = st.executeQuery(s"SELECT version, checksum FROM $schema.schema_migrations")
            val out = Map.newBuilder[Int, String]
            while rs.next() do out += rs.getInt(1) -> rs.getString(2)
            out.result()
          finally st.close()
        scripts.find(s => applied.get(s.version).exists(_ != s.checksum)).foreach { changed =>
          throw new IllegalStateException(s"[$schema] applied migration ${changed.name} was modified after it ran")
        }
        val pending = scripts.filterNot(s => applied.contains(s.version)).sortBy(_.version)
        pending.foreach { s =>
          con.setAutoCommit(false)
          try
            exec(s.sql)
            val ps = con.prepareStatement(
              s"INSERT INTO $schema.schema_migrations (version, script, checksum) VALUES (?, ?, ?)"
            )
            try
              ps.setInt(1, s.version)
              ps.setString(2, s.name)
              ps.setString(3, s.checksum)
              val _ = ps.executeUpdate()
            finally ps.close()
            con.commit()
          catch
            case e: Throwable =>
              con.rollback()
              throw e
          finally con.setAutoCommit(true)
        }
        pending.size
      finally exec(s"SELECT pg_advisory_unlock(${lockKey(schema)})")
    finally con.close()
