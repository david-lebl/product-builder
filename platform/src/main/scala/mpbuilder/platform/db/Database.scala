package mpbuilder.platform
package db

import kyo.*
import mpbuilder.shared.{App, AppIO, CallContext}

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/** Connection settings for the kyo-sql PostgreSQL pool.
  *
  * @param url
  *   `postgresql://host:port/db` (a legacy `jdbc:postgresql://…` URL is accepted too)
  */
final case class DbConfig(
    url: String,
    user: String,
    password: String,
    maxPoolSize: Int = 10
):
  /** The kyo-sql connection URL (`postgresql://user:password@host:port/db`). */
  def connectionUrl: String =
    val bare      = url.trim.stripPrefix("jdbc:")
    val schemeEnd = bare.indexOf("://")
    if schemeEnd < 0 || bare.substring(schemeEnd + 3).takeWhile(_ != '/').contains('@') then bare
    else
      def enc(s: String) = URLEncoder.encode(s, StandardCharsets.UTF_8)
      s"${bare.substring(0, schemeEnd + 3)}${enc(user)}:${enc(password)}@${bare.substring(schemeEnd + 3)}"

  override def toString: String =
    val safeUrl = url.replaceFirst("://([^:/@]+):([^@]+)@", "://$1:***@")
    s"DbConfig($safeUrl, user=$user, password=***, maxPoolSize=$maxPoolSize)"

/** Infrastructure-level database errors (confined to platform & `02-o-db` adapters). */
enum DbError(val message: String):
  case UniqueViolation(detail: String) extends DbError(s"Unique constraint violation: $detail")
  case MigrationFailed(detail: String) extends DbError(s"Database migration failed: $detail")
  case Unexpected(cause: Throwable)    extends DbError(s"Unexpected database error: ${cause.getMessage}")

object DbError:
  def fromSqlException(e: SqlException): DbError = e match
    case s: SqlServerException if s.sqlState == "23505" => UniqueViolation(s.getMessage)
    case other                                          => Unexpected(other)

/** Effect row of a statement block run against the pool. */
type DbIO[+A] = A < (DB & Abort[SqlException] & Async)

/** Thin, infallible-by-contract wrapper around a kyo-sql [[SqlClient]] pool.
  *
  * Repository ports in the domain cores are `A < Async` (persistence is not a business failure),
  * so unexpected SQL errors become panics (defects) here; adapters that need to translate expected
  * errors (unique violations) use [[Database.attempt]].
  */
final class Database(val client: SqlClient):

  private val blocks = new java.util.concurrent.atomic.AtomicLong(0L)

  /** Number of [[run]] / [[tx]] / [[attempt]] blocks started on this pool so far — a cheap diagnostic
    * (≈ database round trips) used by performance tests to guard query budgets.
    */
  def blockCount: Long = blocks.get

  private def counted[A, S](v: => A < S)(using Frame): A < (S & Sync) =
    Sync.defer(blocks.incrementAndGet()).andThen(v)

  /** Runs statements, each leasing a pooled connection. */
  def run[A](v: => DbIO[A])(using Frame): A < Async =
    counted(DB.run(client)(v).orPanic)

  private def setLocalActor(actorTag: String)(using Frame): DbIO[Unit] =
    sql"SELECT set_config('app.actor', $actorTag, true)".as[Option[String]].run.unit

  /** Runs statements inside one transaction (commit on success, rollback on failure), binding the ambient
    * [[CallContext]] actor as PostgreSQL transaction-local setting `app.actor` for DB audit triggers.
    */
  def tx[A](v: => DbIO[A])(using Frame): AppIO[A] =
    CallContext.actor.flatMap { actor =>
      counted(DB.run(client)(DB.transaction(setLocalActor(actor.auditTag).andThen(v))).orPanic)
    }

  /** Like [[tx]], but surfaces SQL failures as typed [[DbError]]s. */
  def attempt[A](v: => DbIO[A])(using Frame): A < (App & Abort[DbError]) =
    CallContext.actor.flatMap { actor =>
      counted(
        DB.run(client)(DB.transaction(setLocalActor(actor.auditTag).andThen(v))).mapAbort(DbError.fromSqlException)
      )
    }

object Database:

  /** Opens a connection pool bound to the enclosing `Scope`, then runs every migration set. */
  def init(config: DbConfig, sets: List[MigrationSet])(using Frame): Database < (Async & Scope & Abort[DbError]) =
    for
      client <- SqlClient
        .init(config.connectionUrl, SqlConfig.default.maxConnections(config.maxPoolSize))
        .mapAbort(e => DbError.Unexpected(e))
      db = new Database(client)
      _ <- Log.info(s"Opened connection pool to ${client.address}")
      _ <- Migrations.run(db, Migrations.platform :: sets)
    yield db
