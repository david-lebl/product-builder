package mpbuilder.platform
package db

import mpbuilder.shared.*
import cats.data.EitherT
import cats.effect.{IO, Resource}
import cats.syntax.all.*
import doobie.*
import doobie.hikari.HikariTransactor
import doobie.implicits.*
import mpbuilder.shared.Log

import java.util.concurrent.atomic.AtomicLong

/** Connection settings for the HikariCP / PostgreSQL JDBC pool.
  *
  * @param url
  *   `postgresql://host:port/db` (a `jdbc:postgresql://…` URL is accepted too; credentials embedded in the URL win)
  */
final case class DbConfig(
    url: String,
    user: String,
    password: String,
    maxPoolSize: Int = 10
):
  /** The JDBC URL (`jdbc:postgresql://host:port/db`) and the credentials to log in with. */
  def jdbc: (String, String, String) =
    val bare      = url.trim.stripPrefix("jdbc:")
    val schemeEnd = bare.indexOf("://")
    val hostStart = if schemeEnd < 0 then 0 else schemeEnd + 3
    val authority = bare.substring(hostStart).takeWhile(_ != '/')
    authority.lastIndexOf('@') match
      case -1 => (s"jdbc:$bare", user, password)
      case at =>
        val creds  = authority.substring(0, at)
        val dec    = (s: String) => java.net.URLDecoder.decode(s, java.nio.charset.StandardCharsets.UTF_8)
        val (u, p) = creds.indexOf(':') match
          case -1 => (dec(creds), password)
          case i  => (dec(creds.substring(0, i)), dec(creds.substring(i + 1)))
        (s"jdbc:${bare.substring(0, hostStart)}${bare.substring(hostStart + at + 1)}", u, p)

  override def toString: String =
    val safeUrl = url.replaceFirst("://([^:/@]+):([^@]+)@", "://$1:***@")
    s"DbConfig($safeUrl, user=$user, password=***, maxPoolSize=$maxPoolSize)"

/** Infrastructure-level database errors (confined to platform & `02-o-db` adapters). */
enum DbError(val message: String):
  case UniqueViolation(detail: String) extends DbError(s"Unique constraint violation: $detail")
  case MigrationFailed(detail: String) extends DbError(s"Database migration failed: $detail")
  case Unexpected(cause: Throwable)    extends DbError(s"Unexpected database error: ${cause.getMessage}")

object DbError:
  def fromSqlException(e: java.sql.SQLException): DbError =
    if e.getSQLState == "23505" then UniqueViolation(e.getMessage) else Unexpected(e)

/** A [[DbError]] raised while opening the database (the pool or a migration), failing the resource. */
final case class DbInitException(error: DbError) extends RuntimeException(error.message)

/** Statements run against the pool: a Doobie `ConnectionIO`. */
type DbIO[A] = ConnectionIO[A]

/** Thin, infallible-by-contract wrapper around a Doobie [[Transactor]] (HikariCP pool).
  *
  * Repository ports in the domain cores are `IO[A]` (persistence is not a business failure), so unexpected SQL
  * errors stay defects (failed `IO`s) here; adapters that need to translate expected errors (unique violations) use
  * [[Database.attempt]]. Every block runs in one transaction (Doobie's default strategy).
  */
final class Database(val xa: Transactor[IO]):

  private val blocks = new AtomicLong(0L)

  /** Number of [[run]] / [[tx]] / [[attempt]] blocks started on this pool so far — a cheap diagnostic
    * (≈ database round trips) used by performance tests to guard query budgets.
    */
  def blockCount: Long = blocks.get

  private def counted[A](v: IO[A]): IO[A] = IO(blocks.incrementAndGet()) *> v

  /** Runs statements (in one transaction). */
  def run[A](v: DbIO[A]): IO[A] = counted(v.transact(xa))

  /** Runs statements inside one transaction (commit on success, rollback on failure). */
  def tx[A](v: DbIO[A]): IO[A] = counted(v.transact(xa))

  /** Like [[tx]], but surfaces SQL failures as typed [[DbError]]s. */
  def attempt[A](v: DbIO[A]): EitherT[IO, DbError, A] =
    EitherT(counted(v.transact(xa).attemptSql.map(_.left.map(DbError.fromSqlException))))

object Database:

  /** Opens a connection pool for the lifetime of the resource, then runs every migration set. Fails with a
    * [[DbInitException]] when a migration does not apply.
    */
  def init(config: DbConfig, sets: List[MigrationSet]): Resource[IO, Database] =
    val (jdbcUrl, user, password) = config.jdbc
    for
      xa <- HikariTransactor.fromHikariConfig[IO] {
        val hc = new com.zaxxer.hikari.HikariConfig()
        hc.setDriverClassName("org.postgresql.Driver")
        hc.setJdbcUrl(jdbcUrl)
        hc.setUsername(user)
        hc.setPassword(password)
        hc.setMaximumPoolSize(config.maxPoolSize)
        hc.setPoolName("mpbuilder")
        hc
      }
      db = new Database(xa)
      _ <- Resource.eval(Log.info(s"Opened connection pool to ${jdbcUrl.replaceFirst("\\?.*$", "")}"))
      _ <- Resource.eval(Migrations.run(db, Migrations.platform :: sets).leftMap(DbInitException(_)).rethrowT)
    yield db
