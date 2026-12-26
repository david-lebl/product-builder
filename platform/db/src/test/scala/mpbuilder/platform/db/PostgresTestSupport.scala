package mpbuilder.platform
package db

import cats.effect.{IO, Resource}
import org.typelevel.otel4s.metrics.MeterProvider
import org.typelevel.otel4s.trace.TracerProvider
import skunk.*
import skunk.implicits.*

import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger

/** Shared PostgreSQL fixture for `02-o-db` contract tests and app E2E tests (cross-compiled JVM + Scala Native).
  *
  * Set `TEST_DATABASE_URL` (e.g. `postgresql://user:pw@127.0.0.1:5432/postgres`, a role allowed to `CREATE DATABASE`)
  * to use an existing server. On the JVM, when `TEST_DATABASE_URL` is unset, one throwaway PostgreSQL 17 container
  * per test JVM is started via Testcontainers; on Scala Native, it falls back to `127.0.0.1:5432` (e.g. `docker compose up -d postgres`).
  *
  * Every [[database]] call creates a brand-new, freshly migrated database (dropped when the resource releases),
  * so tests are isolated without paying a container start each.
  */
object PostgresTestSupport:

  val image    = "postgres:17-alpine"
  val user     = "printcraft"
  val password = "printcraft"

  final case class Server(host: String, port: Int, user: String, password: String):
    def config(database: String): DbConfig =
      DbConfig(s"postgresql://$host:$port/$database", user, password, maxPoolSize = 4)

  private val dbCounter = new AtomicInteger(0)
  private val runId     = java.lang.Long.toString(java.lang.System.nanoTime() & 0xffffffffL, 36)

  private given TracerProvider[IO] = TracerProvider.noop[IO]
  private given MeterProvider[IO]  = MeterProvider.noop[IO]

  /** `TEST_DATABASE_URL` → an existing server (credentials in the URL's user-info). */
  private[db] def externalServer: Option[Server] =
    sys.env.get("TEST_DATABASE_URL").map(_.trim).filter(_.nonEmpty).map { raw =>
      val uri        = new URI(raw.stripPrefix("jdbc:"))
      val dec        = (s: String) => java.net.URLDecoder.decode(s, StandardCharsets.UTF_8)
      val (usr, pwd) = Option(uri.getRawUserInfo).map(_.split(":", 2)) match
        case Some(Array(u, p)) => (dec(u), dec(p))
        case Some(Array(u))    => (dec(u), "")
        case _                 => (user, password)
      Server(uri.getHost, if uri.getPort > 0 then uri.getPort else 5432, usr, pwd)
    }

  private def admin(srv: Server, statement: String): IO[Unit] =
    Session.Builder[IO]
      .withHost(srv.host)
      .withPort(srv.port)
      .withDatabase("postgres")
      .withUserAndPassword(srv.user, srv.password)
      .single
      .use(s => s.execute(Command(statement, skunk.util.Origin.unknown, Void.codec)).void)

  /** The test-process server (external `TEST_DATABASE_URL`, Testcontainers on JVM, or localhost on Native). */
  lazy val server: Server =
    externalServer.getOrElse(PostgresTestServer.defaultServer)

  /** Creates a brand-new empty database and returns its connection settings (dropped on release). */
  def freshDatabaseConfigResource: Resource[IO, DbConfig] =
    Resource.make {
      for
        srv  <- IO(server)
        name = s"printcraft_test_${runId}_${dbCounter.incrementAndGet()}"
        _    <- admin(srv, s"CREATE DATABASE $name")
      yield (srv, name, srv.config(name))
    } { case (srv, name, _) =>
      admin(srv, s"DROP DATABASE IF EXISTS $name WITH (FORCE)").attempt.void
    }.map(_._3)

  /** Creates a brand-new empty database and returns its connection settings. */
  def freshDatabaseConfig: IO[DbConfig] =
    for
      srv  <- IO(server)
      name = s"printcraft_test_${runId}_${dbCounter.incrementAndGet()}"
      _    <- admin(srv, s"CREATE DATABASE $name")
    yield srv.config(name)

  /** A fresh database with `sets` migrated, closed and dropped when the resource is released. */
  def database(sets: List[MigrationSet]): Resource[IO, Database] =
    freshDatabaseConfigResource.flatMap(Database.init(_, sets))
