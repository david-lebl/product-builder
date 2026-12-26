package mpbuilder.platform
package db

import cats.data.EitherT
import cats.effect.{IO, Resource}
import cats.syntax.all.*
import mpbuilder.shared.*
import org.typelevel.otel4s.metrics.MeterProvider
import org.typelevel.otel4s.trace.TracerProvider
import skunk.*
import skunk.codec.all.int4
import skunk.implicits.*

import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicLong

/** Connection settings for the Skunk PostgreSQL session pool.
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
  /** Parsed PostgreSQL connection parameters (credentials embedded in `url` override `user` / `password`). */
  def parsed: DbConfig.Parsed =
    val bare      = url.trim.stripPrefix("jdbc:")
    val uri       = new URI(bare)
    val host      = Option(uri.getHost).filter(_.nonEmpty).getOrElse("localhost")
    val port      = if uri.getPort > 0 then uri.getPort else 5432
    val database  = Option(uri.getPath).map(_.stripPrefix("/")).filter(_.nonEmpty).getOrElse("postgres")
    val dec       = (s: String) => java.net.URLDecoder.decode(s, StandardCharsets.UTF_8)
    val (u, p)    = Option(uri.getRawUserInfo).map(_.split(":", 2)) match
      case Some(Array(usr, pwd)) => (dec(usr), dec(pwd))
      case Some(Array(usr))      => (dec(usr), password)
      case _                     => (user, password)
    val sslMode = Option(uri.getRawQuery)
      .toList
      .flatMap(_.split('&'))
      .collectFirst { case kv if kv.toLowerCase.startsWith("sslmode=") => kv.drop(8).toLowerCase }
    val ssl = sslMode match
      case Some("require" | "verify-ca" | "verify-full") => SSL.System
      case _                                             => SSL.None
    DbConfig.Parsed(host, port, database, u, p, ssl)

  /** Compatibility helper returning `(jdbcUrl, user, password)` with embedded credentials extracted. */
  def jdbc: (String, String, String) =
    val p     = parsed
    val query = Option(new URI(url.trim.stripPrefix("jdbc:")).getRawQuery).fold("")(q => s"?$q")
    (s"jdbc:postgresql://${p.host}:${p.port}/${p.database}$query", p.user, p.password)

  override def toString: String =
    val safeUrl = url.replaceFirst("://([^:/@]+):([^@]+)@", "://$1:***@")
    s"DbConfig($safeUrl, user=$user, password=***, maxPoolSize=$maxPoolSize)"

object DbConfig:
  final case class Parsed(
      host: String,
      port: Int,
      database: String,
      user: String,
      password: String,
      ssl: SSL
  )

/** Infrastructure-level database errors (confined to platform & `02-o-db` adapters). */
enum DbError(val message: String):
  case UniqueViolation(detail: String) extends DbError(s"Unique constraint violation: $detail")
  case MigrationFailed(detail: String) extends DbError(s"Database migration failed: $detail")
  case Unexpected(cause: Throwable)    extends DbError(s"Unexpected database error: ${cause.getMessage}")

object DbError:
  def fromThrowable(e: Throwable): DbError = e match
    case SqlState.UniqueViolation(pg) => UniqueViolation(pg.message)
    case other                        => Unexpected(other)

/** A [[DbError]] raised while opening the database (the pool or a migration), failing the resource. */
final case class DbInitException(error: DbError) extends RuntimeException(error.message)

/** Statements run against a pooled Skunk session inside a transaction. */
type DbIO[A] = Session[IO] => IO[A]

/** Thin, infallible-by-contract wrapper around a Skunk session pool (`Resource[IO, Session[IO]]`).
  *
  * Repository ports in the domain cores are `IO[A]` (persistence is not a business failure), so unexpected SQL
  * errors stay defects (failed `IO`s) here; adapters that need to translate expected errors (unique violations) use
  * [[Database.attempt]]. Every block runs in one transaction.
  */
final class Database(val pool: Resource[IO, Session[IO]]):

  private val blocks = new AtomicLong(0L)

  /** Number of [[run]] / [[tx]] / [[attempt]] blocks started on this pool so far — a cheap diagnostic
    * (≈ database round trips) used by performance tests to guard query budgets.
    */
  def blockCount: Long = blocks.get

  private def counted[A](v: IO[A]): IO[A] = IO(blocks.incrementAndGet()) *> v

  /** Runs statements in one transaction (commit on success, rollback on failure). */
  def run[A](v: DbIO[A]): IO[A] =
    counted(pool.use(s => s.transaction.use(_ => v(s))))

  /** Runs statements inside one transaction (commit on success, rollback on failure). */
  def tx[A](v: DbIO[A]): IO[A] = run(v)

  /** Like [[tx]], but surfaces SQL failures as typed [[DbError]]s. */
  def attempt[A](v: DbIO[A]): EitherT[IO, DbError, A] =
    EitherT(counted(pool.use(s => s.transaction.use(_ => v(s))).attempt.map(_.left.map(DbError.fromThrowable))))

  /** Lightweight connectivity check (`SELECT 1`). */
  def ping: IO[Unit] =
    run(_.unique(sql"SELECT 1".query(int4))).void

object Database:

  private given TracerProvider[IO] = TracerProvider.noop[IO]
  private given MeterProvider[IO]  = MeterProvider.noop[IO]

  /** Opens a Skunk session pool for the lifetime of the resource, then runs every migration set. Fails with a
    * [[DbInitException]] when a migration does not apply.
    */
  def init(config: DbConfig, sets: List[MigrationSet]): Resource[IO, Database] =
    val p = config.parsed
    for
      pool <- Session.Builder[IO]
        .withHost(p.host)
        .withPort(p.port)
        .withDatabase(p.database)
        .withUserAndPassword(p.user, p.password)
        .withSSL(p.ssl)
        .pooled(config.maxPoolSize)
      db = new Database(pool)
      _ <- Resource.eval(Log.info(s"Opened Skunk pool to postgresql://${p.host}:${p.port}/${p.database}"))
      _ <- Resource.eval(Migrations.run(db, Migrations.platform :: sets).leftMap(DbInitException(_)).rethrowT)
    yield db
