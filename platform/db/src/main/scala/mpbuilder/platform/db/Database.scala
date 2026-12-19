package mpbuilder.platform
package db

import com.augustnagro.magnum.{DbCon, DbTx, connect, transact}
import com.zaxxer.hikari.{HikariConfig, HikariDataSource}
import mpbuilder.shared.*
import ox.*

import java.sql.SQLException
import javax.sql.DataSource
import scala.util.control.NonFatal

/** Connection settings for the HikariCP pool.
  *
  * @param url
  *   `postgresql://host:port/db` or `jdbc:postgresql://host:port/db` (credentials in the URL's user-info are honoured)
  */
final case class DbConfig(
    url: String,
    user: String,
    password: String,
    maxPoolSize: Int = 10
):
  /** The JDBC URL (`jdbc:postgresql://host:port/db`) and the credentials, taken from the URL when it carries them. */
  def jdbc: (String, String, String) =
    val bare      = url.trim.stripPrefix("jdbc:")
    val schemeEnd = bare.indexOf("://")
    val authority = if schemeEnd < 0 then "" else bare.substring(schemeEnd + 3).takeWhile(_ != '/')
    authority.lastIndexOf('@') match
      case -1 => (s"jdbc:$bare", user, password)
      case at =>
        def dec(s: String) = java.net.URLDecoder.decode(s, java.nio.charset.StandardCharsets.UTF_8)
        val (u, p)         = authority.substring(0, at).split(":", 2) match
          case Array(u, p) => (dec(u), dec(p))
          case Array(u)    => (dec(u), password)
        val host = authority.substring(at + 1)
        (s"jdbc:${bare.substring(0, schemeEnd + 3)}$host${bare.substring(schemeEnd + 3 + authority.length)}", u, p)

  override def toString: String =
    val safeUrl = url.replaceFirst("://([^:/@]+):([^@]+)@", "://$1:***@")
    s"DbConfig($safeUrl, user=$user, password=***, maxPoolSize=$maxPoolSize)"

/** Infrastructure-level database errors (confined to platform & `02-o-db` adapters). */
enum DbError(val message: String):
  case UniqueViolation(detail: String) extends DbError(s"Unique constraint violation: $detail")
  case MigrationFailed(detail: String) extends DbError(s"Database migration failed: $detail")
  case Unexpected(cause: Throwable)    extends DbError(s"Unexpected database error: ${cause.getMessage}")

object DbError:
  def fromThrowable(t: Throwable): DbError =
    Iterator.iterate[Throwable](t)(_.getCause).takeWhile(_ != null).collectFirst { case s: SQLException => s } match
      case Some(s) if s.getSQLState == "23505" => UniqueViolation(s.getMessage)
      case _                                   => Unexpected(t)

/** Thin, direct-style wrapper around a pooled Magnum `DataSource`.
  *
  * Repository ports in the domain cores are direct-style (persistence is not a business failure), so unexpected SQL
  * errors are thrown here; adapters that need to translate expected errors (unique violations) use
  * [[Database.attempt]]. A block is direct-style JDBC code (`sql"…".query[Row].run()`), run on a virtual thread.
  */
final class Database private (val dataSource: DataSource):

  private val blocks = new java.util.concurrent.atomic.AtomicLong(0L)

  /** Number of [[run]] / [[tx]] / [[attempt]] blocks started on this pool so far — a cheap diagnostic
    * (≈ database round trips) used by performance tests to guard query budgets.
    */
  def blockCount: Long = blocks.get

  /** Runs statements on one pooled connection (auto-commit). */
  def run[A](f: DbCon ?=> A): A =
    val _ = blocks.incrementAndGet()
    connect(dataSource)(f)

  /** Runs statements inside one transaction (commit on success, rollback on failure). */
  def tx[A](f: DbTx ?=> A): A =
    val _ = blocks.incrementAndGet()
    transact(dataSource)(f)

  /** Like [[tx]], but surfaces SQL failures as typed [[DbError]]s. */
  def attempt[A](f: DbTx ?=> A): Either[DbError, A] =
    val _ = blocks.incrementAndGet()
    try Right(transact(dataSource)(f))
    catch case NonFatal(t) => Left(DbError.fromThrowable(t))

object Database:

  /** Opens a connection pool bound to the enclosing Ox scope, then runs every migration set. */
  def make(config: DbConfig, sets: List[MigrationSet])(using Ox): Either[DbError, Database] =
    mpbuilder.shared.either {
      val ds =
        try pool(config)
        catch case NonFatal(t) => Effects.fail(DbError.Unexpected(t))
      ox.releaseAfterScope(ds.close())
      val db = new Database(ds)
      PlatformLog.info(s"Opened connection pool to ${ds.getJdbcUrl}")
      Migrations.run(db, Migrations.platform :: sets).ok
      db
    }

  private def pool(config: DbConfig): HikariDataSource =
    val (url, user, password) = config.jdbc
    val hc                    = new HikariConfig()
    hc.setJdbcUrl(url)
    hc.setUsername(user)
    hc.setPassword(password)
    hc.setMaximumPoolSize(config.maxPoolSize)
    hc.setPoolName("printcraft")
    new HikariDataSource(hc)
