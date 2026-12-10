package mpbuilder.platform
package db

import com.augustnagro.magnum.{DbCon, DbTx}
import com.augustnagro.magnum.magzio.TransactorZIO
import com.zaxxer.hikari.{HikariConfig, HikariDataSource}
import zio.*

import java.sql.SQLException
import javax.sql.DataSource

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

/** Thin, infallible-by-contract wrapper around a pooled Magnum transactor.
  *
  * Repository ports in the domain cores are `UIO` (persistence is not a business failure), so unexpected SQL errors
  * become defects here; adapters that need to translate expected errors (unique violations) use [[Database.attempt]].
  * A block is direct-style JDBC code (`sql"…".query[Row].run()`), run on the blocking pool.
  */
final class Database private (val dataSource: DataSource, transactor: TransactorZIO):

  private val blocks = new java.util.concurrent.atomic.AtomicLong(0L)

  /** Number of [[run]] / [[tx]] / [[attempt]] blocks started on this pool so far — a cheap diagnostic
    * (≈ database round trips) used by performance tests to guard query budgets.
    */
  def blockCount: Long = blocks.get

  private def counted[E, A](v: IO[E, A]): IO[E, A] = ZIO.succeed(blocks.incrementAndGet()) *> v

  /** Runs statements on one pooled connection (auto-commit). */
  def run[A](f: DbCon ?=> A): UIO[A] = counted(transactor.connect(f).orDie)

  /** Runs statements inside one transaction (commit on success, rollback on failure). */
  def tx[A](f: DbTx ?=> A): UIO[A] = counted(transactor.transact(f).orDie)

  /** Like [[tx]], but surfaces SQL failures as typed [[DbError]]s. */
  def attempt[A](f: DbTx ?=> A): IO[DbError, A] = counted(transactor.transact(f).mapError(DbError.fromThrowable))

object Database:

  /** Opens a connection pool bound to the enclosing `Scope`, then runs every migration set. */
  def make(config: DbConfig, sets: List[MigrationSet]): ZIO[Scope, DbError, Database] =
    for
      ds <- ZIO
        .acquireRelease(ZIO.attemptBlocking(pool(config)))(ds => ZIO.attemptBlocking(ds.close()).orDie)
        .mapError(DbError.Unexpected(_))
      transactor <- ZIO.service[TransactorZIO].provide(ZLayer.succeed[DataSource](ds) >>> TransactorZIO.layer)
      db = new Database(ds, transactor)
      _ <- ZIO.logInfo(s"Opened connection pool to ${ds.getJdbcUrl}")
      _ <- Migrations.run(db, Migrations.platform :: sets)
    yield db

  private def pool(config: DbConfig): HikariDataSource =
    val (url, user, password) = config.jdbc
    val hc                    = new HikariConfig()
    hc.setJdbcUrl(url)
    hc.setUsername(user)
    hc.setPassword(password)
    hc.setMaximumPoolSize(config.maxPoolSize)
    hc.setPoolName("printcraft")
    new HikariDataSource(hc)
