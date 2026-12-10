package mpbuilder.platform

import mpbuilder.platform.db.*
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName
import zio.*

import java.util.concurrent.atomic.AtomicInteger

/** Shared PostgreSQL fixture for `02-o-db` contract tests and app E2E tests.
  *
  * By default one throwaway PostgreSQL 17 container per test JVM is started with Testcontainers (lazily, removed on
  * JVM exit by Ryuk). Set `TEST_DATABASE_URL` (e.g. `postgresql://user:pw@127.0.0.1:5432/postgres`, a role allowed to
  * `CREATE DATABASE`) to use an existing server instead — handy in CI or when the local Docker VM cannot forward
  * published ports.
  *
  * Every [[database]] call creates a brand-new, freshly migrated database (dropped again on JVM exit),
  * so tests are isolated without paying a container start each.
  */
object PostgresTestSupport:

  val image    = "postgres:17-alpine"
  val user     = "printcraft"
  val password = "printcraft"

  final case class Server(host: String, port: Int, user: String, password: String):
    def config(database: String): DbConfig =
      DbConfig(s"postgresql://$host:$port/$database", user, password, maxPoolSize = 4)
    def jdbcUrl(database: String): String = s"jdbc:postgresql://$host:$port/$database"

  private val dbCounter = new AtomicInteger(0)
  private val runId     = java.lang.Long.toString(java.lang.System.nanoTime() & 0xffffffffL, 36)
  private val created   = new java.util.concurrent.ConcurrentLinkedQueue[String]()

  /** `TEST_DATABASE_URL` → an existing server (credentials in the URL's user-info). */
  private def externalServer: Option[Server] =
    sys.env.get("TEST_DATABASE_URL").map(_.trim).filter(_.nonEmpty).map { raw =>
      val uri        = new java.net.URI(raw.stripPrefix("jdbc:"))
      val (usr, pwd) = Option(uri.getRawUserInfo).map(_.split(":", 2)) match
        case Some(Array(u, p)) => (java.net.URLDecoder.decode(u, "UTF-8"), java.net.URLDecoder.decode(p, "UTF-8"))
        case Some(Array(u))    => (java.net.URLDecoder.decode(u, "UTF-8"), "")
        case _                 => (user, password)
      Server(uri.getHost, if uri.getPort > 0 then uri.getPort else 5432, usr, pwd)
    }

  private final class Pg
      extends PostgreSQLContainer[Pg](DockerImageName.parse(image).asCompatibleSubstituteFor("postgres"))

  private def startServer(): Server =
    val container = new Pg
    container.withUsername(user).withPassword(password).withDatabaseName("postgres").start()
    Server(container.getHost, container.getMappedPort(5432), user, password)

  private def admin(srv: Server, statement: String): Unit =
    val con = java.sql.DriverManager.getConnection(srv.jdbcUrl("postgres"), srv.user, srv.password)
    try
      val st = con.createStatement()
      try
        val _ = st.execute(statement)
      finally st.close()
    finally con.close()

  /** The JVM-wide server (external, or a container started on first use). */
  lazy val server: Server =
    val srv = externalServer.getOrElse(startServer())
    java.lang.Runtime.getRuntime.addShutdownHook(
      new Thread(() =>
        created.forEach { name =>
          try admin(srv, s"DROP DATABASE IF EXISTS $name WITH (FORCE)")
          catch case _: Throwable => ()
        }
      )
    )
    srv

  /** Creates a brand-new empty database and returns its connection settings. */
  def freshDatabaseConfig: Task[DbConfig] =
    ZIO.attemptBlocking {
      val srv  = server
      val name = s"printcraft_test_${runId}_${dbCounter.incrementAndGet()}"
      admin(srv, s"CREATE DATABASE $name")
      created.add(name)
      srv.config(name)
    }

  /** A fresh database with `sets` migrated, closed with the enclosing `Scope`. */
  def database(sets: List[MigrationSet]): RIO[Scope, Database] =
    freshDatabaseConfig.flatMap(cfg => Database.make(cfg, sets).mapError(e => new RuntimeException(e.message)))
