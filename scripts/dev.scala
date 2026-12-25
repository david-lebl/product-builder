#!/usr/bin/env -S scala-cli shebang
//> using scala 3.9.0
//> using jvm temurin:25.0.1
//> using dep com.lihaoyi::os-lib:0.11.10
//> using dep com.lihaoyi::ujson:4.4.3
//> using javaOpt --sun-misc-unsafe-memory-access=allow

import com.sun.net.httpserver.{HttpExchange, HttpHandler, HttpServer}
import java.net.{InetSocketAddress, URI}
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path as NioPath}
import java.time.Duration
import java.util.concurrent.{CountDownLatch, Executors, TimeUnit}
import java.util.concurrent.atomic.AtomicReference
import scala.annotation.tailrec
import scala.jdk.StreamConverters.*

// -----------------------------------------------------------------------------
// PrintCraft Studio — Local Development Runner (scala-cli)
// -----------------------------------------------------------------------------

enum LinkMode(val task: String):
  case Fast extends LinkMode("fastLinkJS")
  case Full extends LinkMode("fullLinkJS")

enum Storage(val flag: String):
  case Memory   extends Storage("memory")
  case Postgres extends Storage("postgres")

enum DbAction:
  case Up, Down, Reset

final case class AppSpec(
    id: String,
    module: String, // Mill module path, e.g. `apps.web.demo` (sources in `apps/web/demo/`)
    subPath: String,
    urls: Int => Seq[(String, String)],
):
  private def segments: os.RelPath = os.RelPath(module.replace('.', '/'))

  def resourcesDir(root: os.Path): os.Path =
    root / segments / "src" / "main" / "resources"

  def linkedDir(root: os.Path, mode: LinkMode): os.Path =
    root / "out" / segments / s"${mode.task}.dest"

  def linkedJs(root: os.Path, mode: LinkMode): os.Path =
    linkedDir(root, mode) / "main.js"

  def outputDir(siteDir: os.Path): os.Path =
    if subPath.isEmpty then siteDir else siteDir / subPath

object AppSpec:
  // GitHub Pages (static demo, in-memory showcase) -------------------------------------------------------------
  val demo = AppSpec(
    id = "demo",
    module = "apps.web.demo",
    subPath = "", // its resources also hold `admin/index.html`, a redirect of old `/admin/` links to `/#/admin`
    urls = port =>
      Seq(
        "Storefront (demo)" -> s"http://localhost:$port/",
        "Backoffice (demo)" -> s"http://localhost:$port/#/admin",
      ),
  )
  val demoCalculator = AppSpec(
    id = "demo-calculator",
    module = "apps.web.demo-calculator",
    subPath = "calculator",
    urls = port => Seq("Price Calculator (demo)" -> s"http://localhost:$port/calculator/"),
  )
  // Production (Docker image, HTTP against the API) -------------------------------------------------------------
  val storefront = AppSpec(
    id = "storefront",
    module = "apps.web.storefront",
    subPath = "",
    urls = port => Seq("Storefront" -> s"http://localhost:$port/"),
  )
  val backoffice = AppSpec(
    id = "backoffice",
    module = "apps.web.backoffice",
    subPath = "admin",
    urls = port => Seq("Backoffice" -> s"http://localhost:$port/admin/"),
  )
  val calculator = AppSpec(
    id = "calculator",
    module = "apps.web.calculator",
    subPath = "calculator",
    urls = port => Seq("Price Calculator" -> s"http://localhost:$port/calculator/"),
  )
  // Both sites ----------------------------------------------------------------------------------------------------
  val studio = AppSpec(
    id = "studio",
    module = "apps.web.studio",
    subPath = "editor",
    urls = port => Seq("Design Studio" -> s"http://localhost:$port/editor/"),
  )
  // GitHub Pages and local `frontend` only (never the Docker image) ------------------------------------------------
  val kitCatalog = AppSpec(
    id = "kit-catalog",
    module = "apps.web.kit-catalog",
    subPath = "kit",
    urls = port => Seq("UI Kit catalog" -> s"http://localhost:$port/kit/"),
  )

/** Which set of bundles: the GitHub Pages demo (in-memory showcase) or the production Docker image (HTTP). */
enum Site:
  case Demo, Prod

enum AppTarget:
  case All, Storefront, Admin, Calculator, Editor, Kit

  def apps(site: Site): Seq[AppSpec] = (this, site) match
    case (All, Site.Demo)        => Seq(AppSpec.demo, AppSpec.demoCalculator, AppSpec.studio, AppSpec.kitCatalog)
    case (All, Site.Prod)        => Seq(AppSpec.storefront, AppSpec.backoffice, AppSpec.calculator, AppSpec.studio)
    case (Storefront, Site.Demo) => Seq(AppSpec.demo, AppSpec.studio) // storefront embeds the studio in an iframe
    case (Storefront, Site.Prod) => Seq(AppSpec.storefront, AppSpec.studio)
    case (Admin, Site.Demo)      => Seq(AppSpec.demo) // the demo backoffice is `#/admin` of the unified page
    case (Admin, Site.Prod)      => Seq(AppSpec.backoffice)
    case (Calculator, Site.Demo) => Seq(AppSpec.demoCalculator)
    case (Calculator, Site.Prod) => Seq(AppSpec.calculator)
    case (Editor, _)             => Seq(AppSpec.studio)
    case (Kit, Site.Demo)        => Seq(AppSpec.kitCatalog)
    case (Kit, Site.Prod)        => Seq.empty // the catalog is not part of the Docker image

object AppTarget:
  def parse(raw: String): Either[String, AppTarget] = raw match
    case "all"        => Right(All)
    case "storefront" => Right(Storefront)
    case "admin"      => Right(Admin)
    case "calculator" => Right(Calculator)
    case "editor"     => Right(Editor)
    case "kit"        => Right(Kit)
    case other        => Left(s"Unknown --app '$other'. Expected: all | storefront | admin | calculator | editor | kit")

final case class Config(
    app: AppTarget = AppTarget.All,
    site: Site = Site.Demo,
    frontendPort: Int = 3000,
    apiPort: Int = 8080,
    linkMode: LinkMode = LinkMode.Fast,
    buildOnly: Boolean = false,
    watch: Boolean = false,
    noSeed: Boolean = false,
    mailpit: Boolean = false,
    dbUrl: String = "postgresql://localhost:5432/printcraft",
    checkOnly: Boolean = false,
    fastSite: Boolean = false,
):
  def apps: Seq[AppSpec] = app.apps(site)

enum Command:
  case Frontend
  case FrontendApi
  case Fullstack
  case Backend
  case BackendDb
  case Db(action: DbAction)
  case BuildSite(site: Site, outputDir: String)
  case Build(targets: Seq[String])
  case Test(targets: Seq[String])
  case Format
  case Help

final case class CliError(message: String) extends RuntimeException(message)

object DevRunner:

  private val Usage =
    """PrintCraft Studio — Local Development Runner
      |
      |Usage:
      |  ./scripts/dev.scala <command> [options]
      |
      |Commands:
      |  frontend               Build & serve the static demo bundles (in-memory showcase, no backend)
      |  frontend-api           Build & serve the production bundles + backend API (in-memory storage, no DB)
      |  fullstack              Start PostgreSQL + backend API + build & serve the production bundles
      |  backend                Run backend API server only (in-memory storage, no DB)
      |  backend-db             Start PostgreSQL + run backend API server
      |  db <up|down|reset>     Manage PostgreSQL container via Docker Compose
      |  site [dir]             Link (fullLinkJS) & assemble the GitHub Pages demo site (default: out/site):
      |                         / demo (+ #/admin), /calculator/ demo calculator, /editor/ studio,
      |                         /kit/ UI kit catalog, /admin/ redirect to /#/admin
      |  site-prod [dir]        Link (fullLinkJS) & assemble the Docker image site (default: out/site-prod):
      |                         / storefront, /admin/ backoffice, /calculator/ calculator, /editor/ studio
      |  build [mill-args...]   Compile/link targets without starting servers
      |  test [mill-args...]    Run Mill tests (defaults to __.test)
      |  format [--check]       Format Scala sources with scalafmt (or check formatting)
      |  help                   Show this help message
      |
      |Options:
      |  --app <target>         Frontend(s) to build/serve: all | storefront | admin | calculator | editor | kit
      |                         (default: all; 'storefront' also builds 'editor' for the embedded studio;
      |                         'admin' is the unified demo page in 'frontend', apps.web.backoffice otherwise;
      |                         'kit' is the UI kit catalog, 'frontend' and 'site' only)
      |  --port <port>          Frontend HTTP server port (default: 3000, env: FRONTEND_PORT)
      |  --api-port <port>      Backend API server port (default: 8080, env: API_PORT)
      |  --prod, --full         Use Scala.js fullLinkJS instead of fastLinkJS (env: LINK_MODE=full)
      |  --fast                 site / site-prod: use fastLinkJS instead of fullLinkJS (quick local Docker test)
      |  --build-only           Build/link targets without starting servers
      |  --watch                Watch Scala UI sources and re-link automatically (frontend / frontend-api / fullstack)
      |  --no-seed              Disable demo data seeding (sets SEED_DEMO_DATA=false for DevPostgresMain)
      |  --mailpit              Start Mailpit SMTP catcher and route backend emails to it
      |  --db-url <url>         PostgreSQL URL (default: postgresql://localhost:5432/printcraft, env: DATABASE_URL)
      |  -h, --help             Show this help message
      |
      |Flags accept both '--flag value' and '--flag=value'.
      |
      |Examples:
      |  ./scripts/dev.scala frontend
      |  ./scripts/dev.scala frontend --app storefront --port 4000 --watch
      |  ./scripts/dev.scala frontend-api --watch
      |  ./scripts/dev.scala fullstack --mailpit
      |  ./scripts/dev.scala fullstack --app admin --prod
      |  ./scripts/dev.scala backend-db --no-seed
      |  ./scripts/dev.scala db reset
      |  ./scripts/dev.scala site
      |  ./scripts/dev.scala site-prod --fast
      |  ./scripts/dev.scala test apps.runtime.showcase.jvm.test
      |  ./scripts/dev.scala format --check
      |""".stripMargin

  private val activeBackend = new AtomicReference[Option[os.SubProcess]](None)
  private val activeWatcher = new AtomicReference[Option[os.SubProcess]](None)
  private val activeServer  = new AtomicReference[Option[HttpServer]](None)
  private val shutdownLatch = new CountDownLatch(1)

  private def log(msg: String): Unit     = println(s"\u001b[1;34m[dev]\u001b[0m $msg")
  private def fail(msg: String): Nothing = throw CliError(msg)

  private def findRepoRoot(): os.Path =
    @tailrec
    def search(dir: os.Path): Option[os.Path] =
      if os.exists(dir / "build.mill") then Some(dir)
      else if dir == os.root then None
      else search(dir / os.up)

    search(os.pwd).getOrElse(fail(s"Could not locate build.mill from ${os.pwd}"))

  private def parsePort(flag: String, raw: String): Int =
    raw.toIntOption.filter(p => p >= 1 && p <= 65535).getOrElse(
      fail(s"Invalid $flag '$raw'. Expected an integer between 1 and 65535."),
    )

  private def envDefaultConfig(): Config =
    val env = sys.env
    val app = env.get("APP").map(raw => AppTarget.parse(raw).fold(fail, identity)).getOrElse(AppTarget.All)
    val frontendPort = env.get("FRONTEND_PORT").map(parsePort("FRONTEND_PORT", _)).getOrElse(3000)
    val apiPort      = env.get("API_PORT").map(parsePort("API_PORT", _)).getOrElse(8080)
    val linkMode = env.get("LINK_MODE") match
      case Some("full") | Some("prod") => LinkMode.Full
      case Some("fast") | None         => LinkMode.Fast
      case Some(other)                 => fail(s"Invalid LINK_MODE '$other'. Expected: fast | full")
    val dbUrl = env.getOrElse("DATABASE_URL", "postgresql://localhost:5432/printcraft")
    Config(app = app, frontendPort = frontendPort, apiPort = apiPort, linkMode = linkMode, dbUrl = dbUrl)

  private def parseCli(rawArgs: List[String]): (Command, Config) =
    if rawArgs.isEmpty then fail(s"Missing command.\n\n$Usage")
    if rawArgs.contains("-h") || rawArgs.contains("--help") then return (Command.Help, Config())

    val (cmdName, afterCmd) = (rawArgs.head, rawArgs.tail)
    val (baseCmd, restArgs) = cmdName match
      case "help"         => return (Command.Help, Config())
      case "frontend"     => (Command.Frontend, afterCmd)
      case "frontend-api" => (Command.FrontendApi, afterCmd)
      case "fullstack"    => (Command.Fullstack, afterCmd)
      case "backend"      => (Command.Backend, afterCmd)
      case "backend-db"   => (Command.BackendDb, afterCmd)
      case "db" =>
        afterCmd match
          case "up" :: tail    => (Command.Db(DbAction.Up), tail)
          case "down" :: tail  => (Command.Db(DbAction.Down), tail)
          case "reset" :: tail => (Command.Db(DbAction.Reset), tail)
          case other :: _      => fail(s"Unknown db action '$other'. Expected: up | down | reset")
          case Nil             => fail("Missing db action. Expected: db up | db down | db reset")
      case "site" | "site-prod" =>
        val (site, defaultDir) = if cmdName == "site" then (Site.Demo, "out/site") else (Site.Prod, "out/site-prod")
        afterCmd match
          case dir :: tail if !dir.startsWith("-") => (Command.BuildSite(site, dir), tail)
          case tail                                => (Command.BuildSite(site, defaultDir), tail)
      case "build"  => (Command.Build(Nil), afterCmd)
      case "test"   => (Command.Test(Nil), afterCmd)
      case "format" => (Command.Format, afterCmd)
      case other    => fail(s"Unknown command '$other'.\n\n$Usage")

    val allowPassthrough = baseCmd match
      case Command.Build(_) | Command.Test(_) => true
      case _                                  => false

    @tailrec
    def loop(args: List[String], cfg: Config, extra: Vector[String]): (Config, Vector[String]) = args match
      case Nil => (cfg, extra)
      case "--" :: tail if allowPassthrough => (cfg, extra ++ tail)
      case head :: tail =>
        def valueFlag(name: String): Option[(String, List[String])] =
          if head.startsWith(s"$name=") then Some(head.stripPrefix(s"$name=") -> tail)
          else if head == name then
            tail match
              case v :: more => Some(v -> more)
              case Nil       => fail(s"Option $name requires a value.")
          else None

        valueFlag("--app") match
          case Some((v, more)) =>
            val target = AppTarget.parse(v).fold(fail, identity)
            loop(more, cfg.copy(app = target), extra)
          case None =>
            valueFlag("--port") match
              case Some((v, more)) => loop(more, cfg.copy(frontendPort = parsePort("--port", v)), extra)
              case None =>
                valueFlag("--api-port") match
                  case Some((v, more)) => loop(more, cfg.copy(apiPort = parsePort("--api-port", v)), extra)
                  case None =>
                    valueFlag("--db-url") match
                      case Some((v, more)) => loop(more, cfg.copy(dbUrl = v), extra)
                      case None =>
                        head match
                          case "--prod" | "--full" => loop(tail, cfg.copy(linkMode = LinkMode.Full), extra)
                          case "--build-only"      => loop(tail, cfg.copy(buildOnly = true), extra)
                          case "--watch"           => loop(tail, cfg.copy(watch = true), extra)
                          case "--no-seed"         => loop(tail, cfg.copy(noSeed = true), extra)
                          case "--mailpit"         => loop(tail, cfg.copy(mailpit = true), extra)
                          case "--fast" if baseCmd.isInstanceOf[Command.BuildSite] =>
                            loop(tail, cfg.copy(fastSite = true), extra)
                          case "--check" if baseCmd == Command.Format =>
                            loop(tail, cfg.copy(checkOnly = true), extra)
                          case other if allowPassthrough =>
                            loop(tail, cfg, extra :+ other)
                          case other =>
                            fail(s"Unknown option '$other'. Run './scripts/dev.scala --help' for usage.")

    // `frontend` serves the demo set; everything that talks to the API (and `build`) uses the production set.
    val site = baseCmd match
      case Command.Frontend          => Site.Demo
      case Command.BuildSite(s, _)   => s
      case _                         => Site.Prod
    val (cfg, extra) = loop(restArgs, envDefaultConfig().copy(site = site), Vector.empty)
    if cfg.app == AppTarget.Kit && site == Site.Prod then fail("--app kit is only available for 'frontend' (the catalog is not in the production image).")
    val finalCmd = baseCmd match
      case Command.Build(_) => Command.Build(extra)
      case Command.Test(_)  => Command.Test(extra)
      case other            => other
    (finalCmd, cfg)

  private def installShutdownHook(): Unit =
    val hook: Runnable = () =>
      activeWatcher.getAndSet(None).foreach { proc =>
        if proc.isAlive() then
          log(s"Stopping Mill watcher (pid ${proc.wrapped.pid()})...")
          terminateProcessTree(proc.wrapped)
      }
      activeServer.getAndSet(None).foreach { srv =>
        log("Stopping frontend server...")
        srv.stop(0)
      }
      activeBackend.getAndSet(None).foreach { proc =>
        if proc.isAlive() then
          log(s"Stopping backend server (pid ${proc.wrapped.pid()})...")
          terminateProcessTree(proc.wrapped)
      }
      shutdownLatch.countDown()
    Runtime.getRuntime.addShutdownHook(new Thread(hook, "dev-cleanup"))

  private def terminateProcessTree(proc: Process): Unit =
    val handle      = proc.toHandle
    val descendants = handle.descendants().toScala(List)
    descendants.foreach(_.destroy())
    handle.destroy()
    if !proc.waitFor(3, TimeUnit.SECONDS) then
      descendants.filter(_.isAlive).foreach(_.destroyForcibly())
      handle.destroyForcibly()
      proc.waitFor(2, TimeUnit.SECONDS)

  private def runMill(root: os.Path, args: Seq[String], env: Map[String, String] = Map.empty): Unit =
    val res = os.proc(Seq((root / "mill").toString) ++ args).call(
      cwd = root,
      env = env,
      stdin = os.Inherit,
      stdout = os.Inherit,
      stderr = os.Inherit,
      check = false,
    )
    if res.exitCode != 0 then fail(s"./mill ${args.mkString(" ")} exited with code ${res.exitCode}")

  private def requireDocker(root: os.Path): Unit =
    val check = os.proc("docker", "compose", "version").call(
      cwd = root,
      stdout = os.Pipe,
      stderr = os.Pipe,
      check = false,
    )
    if check.exitCode != 0 then
      fail("Docker Compose is required for this command (could not run 'docker compose version').")

  private def runDockerCompose(root: os.Path, args: String*): Unit =
    val res = os.proc(Seq("docker", "compose") ++ args).call(
      cwd = root,
      stdin = os.Inherit,
      stdout = os.Inherit,
      stderr = os.Inherit,
      check = false,
    )
    if res.exitCode != 0 then fail(s"docker compose ${args.mkString(" ")} exited with code ${res.exitCode}")

  private def ensurePostgres(root: os.Path): Unit =
    requireDocker(root)
    log("Starting PostgreSQL container...")
    runDockerCompose(root, "up", "-d", "postgres")

    log("Waiting for PostgreSQL to accept connections...")
    val maxRetries = 30
    var ready      = false
    var attempt    = 0
    while !ready && attempt < maxRetries do
      attempt += 1
      val res = os.proc("docker", "compose", "exec", "-T", "postgres", "pg_isready", "-U", "printcraft", "-d", "printcraft")
        .call(cwd = root, stdout = os.Pipe, stderr = os.Pipe, check = false)
      if res.exitCode == 0 then ready = true
      else Thread.sleep(1000)

    if ready then log("PostgreSQL is ready.")
    else fail(s"PostgreSQL did not become ready within ${maxRetries}s.")

  private def ensureMailpit(root: os.Path): Unit =
    requireDocker(root)
    log("Starting Mailpit container...")
    runDockerCompose(root, "up", "-d", "mailpit")

  private def millJoinedTargets(targets: Seq[String]): Seq[String] =
    targets.flatMap(t => Seq("+", t)).drop(1)

  private val BackendPrepTargets    = Seq("apps.server.dev.runClasspath", "apps.server.dev.forkArgs")
  private val MemoryMainClass       = "mpbuilder.app.dev.MemoryMain"
  private val DevPostgresMainClass  = "mpbuilder.app.dev.DevPostgresMain"

  private def linkFrontend(
      root: os.Path,
      cfg: Config,
      alsoPrepareBackend: Boolean,
  ): Unit =
    val apps = cfg.apps

    if cfg.linkMode == LinkMode.Full && apps.size > 1 then
      // Production fullLinkJS (optimizer + Closure) can OOM if all bundles link in one daemon.
      val compileTargets = apps.map(a => s"${a.module}.compile") ++
        (if alsoPrepareBackend then BackendPrepTargets else Nil)
      log(s"Compiling targets: ${compileTargets.mkString(", ")}...")
      runMill(root, millJoinedTargets(compileTargets))
      runMill(root, Seq("shutdown"))
      apps.foreach { app =>
        val linkTarget = s"${app.module}.${cfg.linkMode.task}"
        log(s"Linking production bundle: $linkTarget...")
        runMill(root, Seq(linkTarget))
        runMill(root, Seq("shutdown"))
      }
    else
      val targets = apps.map(a => s"${a.module}.${cfg.linkMode.task}") ++
        (if alsoPrepareBackend then BackendPrepTargets else Nil)
      log(s"Building Mill target(s): ${targets.mkString(", ")}...")
      runMill(root, millJoinedTargets(targets))

  private def assembleSite(
      root: os.Path,
      cfg: Config,
      siteDir: os.Path,
  ): Unit =
    os.remove.all(siteDir)
    os.makeDir.all(siteDir)

    cfg.apps.foreach { app =>
      val outDir = app.outputDir(siteDir)
      os.makeDir.all(outDir)

      val resDir = app.resourcesDir(root)
      if os.exists(resDir) then
        os.list(resDir).foreach { entry =>
          os.copy(entry, outDir / entry.last, replaceExisting = true, copyAttributes = false, createFolders = true, mergeFolders = true)
        }

      os.copy(app.linkedJs(root, cfg.linkMode), outDir / "main.js", replaceExisting = true)
    }

  private def injectApiBaseUrl(html: String, apiBaseUrl: String): String =
    val script = s"""<script>window.__API_BASE_URL__ = ${ujson.Str(apiBaseUrl).render()};</script>"""
    val mainJs = """<script\b[^>]*\bsrc="main\.js"[^>]*></script>""".r
    mainJs.findFirstMatchIn(html) match
      case Some(m) =>
        html.substring(0, m.start) + s"$script\n  ${m.matched}" + html.substring(m.end)
      case None =>
        html.replaceFirst("</head>", java.util.regex.Matcher.quoteReplacement(s"  $script\n</head>"))

  /** Warm the TCP/TLS connection to a cross-origin API while main.js downloads (no-op for a same-origin path). */
  private def injectApiPreconnect(html: String, apiBaseUrl: String): String =
    val origin = "^(https?://[^/]+)".r.findFirstMatchIn(apiBaseUrl).map(_.group(1))
    origin.fold(html) { o =>
      val link = s"""<link rel="preconnect" href="$o" crossorigin />"""
      html.replaceFirst("</head>", java.util.regex.Matcher.quoteReplacement(s"  $link\n</head>"))
    }

  private def startWatchBg(root: os.Path, cfg: Config): Unit =
    val linkTargets = cfg.apps.map(a => s"${a.module}.${cfg.linkMode.task}")
    val millArgs    = Seq("-w") ++ millJoinedTargets(linkTargets)
    log(s"Starting Mill watcher: ./mill ${millArgs.mkString(" ")}")
    val proc = os.proc(Seq((root / "mill").toString) ++ millArgs).spawn(
      cwd = root,
      stdin = os.Pipe,
      stdout = os.Inherit,
      stderr = os.Inherit,
    )
    activeWatcher.set(Some(proc))

  private def resolveMillPathRef(raw: String): String =
    raw.split(":", 4) match
      case Array("qref" | "ref", _, _, path) => path
      case _                                 => raw

  private def backendJvmCommand(root: os.Path, storage: Storage, cfg: Config): (Seq[String], Map[String, String]) =
    val cpJson   = ujson.read(os.read(root / "out" / "apps" / "server" / "dev" / "runClasspath.json"))
    val forkJson = ujson.read(os.read(root / "out" / "apps" / "server" / "dev" / "forkArgs.json"))

    val classpath = cpJson("value").arr.map(v => resolveMillPathRef(v.str)).mkString(java.io.File.pathSeparator)
    val forkArgs  = forkJson("value").arr.map(_.str).toSeq
    val javaBin   = (os.Path(System.getProperty("java.home")) / "bin" / "java").toString

    val (mainClass, storageEnv) = storage match
      case Storage.Postgres =>
        (
          DevPostgresMainClass,
          Map("DATABASE_URL" -> cfg.dbUrl) ++ (if cfg.noSeed then Map("SEED_DEMO_DATA" -> "false") else Map.empty),
        )
      case Storage.Memory =>
        (MemoryMainClass, Map.empty[String, String])

    val mailpitEnv =
      if cfg.mailpit then
        Map("MAIL" -> "smtp", "SMTP_HOST" -> "localhost", "SMTP_PORT" -> "1025", "SMTP_SECURITY" -> "plain")
      else Map.empty[String, String]

    // Order links in customer e-mails point at the storefront this script serves (unless STOREFRONT_URL is set).
    val storefrontEnv =
      if sys.env.contains("STOREFRONT_URL") then Map.empty[String, String]
      else Map("STOREFRONT_URL" -> s"http://localhost:${cfg.frontendPort}/")

    val env = Map("PORT" -> cfg.apiPort.toString) ++ storageEnv ++ mailpitEnv ++ storefrontEnv
    val cmd = Seq(javaBin) ++ forkArgs ++ Seq("-cp", classpath, mainClass)
    (cmd, env)

  private def runBackendFg(root: os.Path, storage: Storage, cfg: Config): Unit =
    val (cmd, env) = backendJvmCommand(root, storage, cfg)
    log(s"Running backend server (storage=${storage.flag}, port=${cfg.apiPort})...")
    val proc = os.proc(cmd).spawn(
      cwd = root,
      env = env,
      stdin = os.Inherit,
      stdout = os.Inherit,
      stderr = os.Inherit,
    )
    activeBackend.set(Some(proc))
    val exitCode = proc.wrapped.waitFor()
    activeBackend.set(None)
    if exitCode != 0 then fail(s"Backend server exited with code $exitCode")

  private def startBackendBg(root: os.Path, storage: Storage, cfg: Config): Unit =
    val (cmd, env) = backendJvmCommand(root, storage, cfg)
    log(s"Starting backend server (storage=${storage.flag}, port=${cfg.apiPort})...")
    val proc = os.proc(cmd).spawn(
      cwd = root,
      env = env,
      stdin = os.Inherit,
      stdout = os.Inherit,
      stderr = os.Inherit,
    )
    activeBackend.set(Some(proc))

    val healthUrl = s"http://localhost:${cfg.apiPort}/healthz"
    log(s"Waiting for backend health check at $healthUrl ...")
    val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()
    val req    = HttpRequest.newBuilder(URI.create(healthUrl)).timeout(Duration.ofSeconds(2)).GET().build()

    val maxRetries = 120
    var healthy    = false
    var attempt    = 0
    while !healthy && attempt < maxRetries do
      if !proc.isAlive() then
        activeBackend.set(None)
        fail(s"Backend process exited unexpectedly with code ${proc.exitCode()}.")
      attempt += 1
      try
        val resp = client.send(req, HttpResponse.BodyHandlers.discarding())
        if resp.statusCode() >= 200 && resp.statusCode() < 300 then healthy = true
      catch case _: Exception => ()
      if !healthy then Thread.sleep(1000)

    if healthy then log("Backend is healthy.")
    else fail(s"Backend did not become healthy within ${maxRetries}s.")

  private def printUrls(cfg: Config, withApi: Boolean): Unit =
    val entries = cfg.apps.flatMap(_.urls(cfg.frontendPort)) ++
      (if withApi then
         Seq(
           "API Swagger UI" -> s"http://localhost:${cfg.apiPort}/docs",
           "API Health"     -> s"http://localhost:${cfg.apiPort}/healthz",
         )
       else Nil) ++
      (if cfg.mailpit && withApi then Seq("Mailpit Inbox" -> "http://localhost:8025/") else Nil)

    val labelWidth = entries.map(_._1.length).maxOption.getOrElse(20).max(20)
    println()
    log("Ready! Available URLs:")
    entries.foreach { (label, url) =>
      println(s"  ${(label + ":").padTo(labelWidth + 2, ' ')} $url")
    }
    println()
    println(s"  ${"Demo staff login:".padTo(labelWidth + 2, ' ')} admin@printshop.cz / staff1234")
    println(s"  ${"Demo B2B customer:".padTo(labelWidth + 2, ' ')} jan@printshoppro.cz / demo1234")
    if cfg.watch then
      println(s"  ${"Watch mode:".padTo(labelWidth + 2, ' ')} active (editing Scala UI sources re-links automatically)")
    println("  Press Ctrl+C to stop.")
    println()

  private def contentTypeFor(path: String): String =
    val lower = path.toLowerCase
    if lower.endsWith(".html") || lower.endsWith(".htm") then "text/html; charset=utf-8"
    else if lower.endsWith(".js") || lower.endsWith(".mjs") then "application/javascript; charset=utf-8"
    else if lower.endsWith(".js.map") || lower.endsWith(".map") || lower.endsWith(".json") then "application/json; charset=utf-8"
    else if lower.endsWith(".css") then "text/css; charset=utf-8"
    else if lower.endsWith(".svg") then "image/svg+xml"
    else if lower.endsWith(".png") then "image/png"
    else if lower.endsWith(".jpg") || lower.endsWith(".jpeg") then "image/jpeg"
    else if lower.endsWith(".gif") then "image/gif"
    else if lower.endsWith(".webp") then "image/webp"
    else if lower.endsWith(".ico") then "image/x-icon"
    else if lower.endsWith(".woff") then "font/woff"
    else if lower.endsWith(".woff2") then "font/woff2"
    else if lower.endsWith(".ttf") then "font/ttf"
    else if lower.endsWith(".txt") then "text/plain; charset=utf-8"
    else if lower.endsWith(".xml") then "application/xml; charset=utf-8"
    else if lower.endsWith(".wasm") then "application/wasm"
    else "application/octet-stream"

  private def resolveSafePath(baseDir: NioPath, relPath: String): Option[NioPath] =
    val normalizedBase = baseDir.toAbsolutePath.normalize()
    val candidate      = normalizedBase.resolve(relPath).normalize()
    if candidate.startsWith(normalizedBase) then Some(candidate) else None

  private def sendEmpty(exchange: HttpExchange, status: Int): Unit =
    exchange.sendResponseHeaders(status, -1)

  private def sendBytes(exchange: HttpExchange, status: Int, contentType: String, body: Array[Byte], isHead: Boolean): Unit =
    exchange.getResponseHeaders.set("Content-Type", contentType)
    if isHead then
      exchange.getResponseHeaders.set("Content-Length", body.length.toString)
      exchange.sendResponseHeaders(status, -1)
    else
      exchange.sendResponseHeaders(status, if body.isEmpty then -1 else body.length.toLong)
      if body.nonEmpty then
        val out = exchange.getResponseBody
        out.write(body)

  private def sendFile(exchange: HttpExchange, file: NioPath, contentType: String, isHead: Boolean): Unit =
    val size = Files.size(file)
    exchange.getResponseHeaders.set("Content-Type", contentType)
    if isHead then
      exchange.getResponseHeaders.set("Content-Length", size.toString)
      exchange.sendResponseHeaders(200, -1)
    else
      exchange.sendResponseHeaders(200, if size == 0 then -1 else size)
      if size > 0 then Files.copy(file, exchange.getResponseBody)

  private enum RouteMatch:
    case Redirect(location: String)
    case AppFile(app: AppSpec, relPath: String)

  private def createDevHandler(root: os.Path, cfg: Config, apiBaseUrl: Option[String]): HttpHandler =
    // Check longer / non-empty subPath prefixes before root ("") so `ui` never shadows `/admin/`, etc.
    val orderedApps = cfg.apps.sortBy(a => (-a.subPath.length, a.subPath))

    (exchange: HttpExchange) =>
      try
        exchange.getResponseHeaders.set("Cache-Control", "no-store")
        val method = exchange.getRequestMethod
        if method != "GET" && method != "HEAD" then
          exchange.getResponseHeaders.set("Allow", "GET, HEAD")
          sendEmpty(exchange, 405)
        else
          val isHead  = method == "HEAD"
          val reqUri  = exchange.getRequestURI
          val rawPath = Option(reqUri.getPath).filter(_.nonEmpty).getOrElse("/")
          val query   = Option(reqUri.getRawQuery).filter(_.nonEmpty).map(q => s"?$q").getOrElse("")

          val matched: Option[RouteMatch] = orderedApps.collectFirst {
            case app if app.subPath.nonEmpty && rawPath == s"/${app.subPath}" =>
              RouteMatch.Redirect(s"/${app.subPath}/$query")
            case app if app.subPath.nonEmpty && rawPath.startsWith(s"/${app.subPath}/") =>
              RouteMatch.AppFile(app, rawPath.stripPrefix(s"/${app.subPath}/"))
            case app if app.subPath.isEmpty && rawPath.startsWith("/") =>
              RouteMatch.AppFile(app, rawPath.stripPrefix("/"))
          }

          matched match
            case Some(RouteMatch.Redirect(location)) =>
              exchange.getResponseHeaders.set("Location", location)
              sendEmpty(exchange, 302)

            case Some(RouteMatch.AppFile(app, relPath)) =>
              val effectiveRel =
                if relPath.isEmpty || relPath.endsWith("/") then s"${relPath}index.html"
                else relPath

              val targetPath: Option[NioPath] =
                if effectiveRel == "main.js" || effectiveRel == "main.js.map" then
                  Some((app.linkedDir(root, cfg.linkMode) / effectiveRel).toNIO)
                else
                  resolveSafePath(app.resourcesDir(root).toNIO, effectiveRel).map { p =>
                    if Files.isDirectory(p) then p.resolve("index.html") else p
                  }

              targetPath.filter(Files.isRegularFile(_)) match
                case None =>
                  sendBytes(exchange, 404, "text/plain; charset=utf-8", "Not Found".getBytes(StandardCharsets.UTF_8), isHead)
                case Some(file) =>
                  val ct = contentTypeFor(file.getFileName.toString)
                  apiBaseUrl match
                    case Some(url) if effectiveRel == "index.html" =>
                      val rawHtml  = Files.readString(file, StandardCharsets.UTF_8)
                      val injected = injectApiPreconnect(injectApiBaseUrl(rawHtml, url), url)
                      sendBytes(exchange, 200, ct, injected.getBytes(StandardCharsets.UTF_8), isHead)
                    case _ =>
                      sendFile(exchange, file, ct, isHead)

            case None =>
              sendBytes(exchange, 404, "text/plain; charset=utf-8", "Not Found".getBytes(StandardCharsets.UTF_8), isHead)
      finally exchange.close()

  private def serveFrontendFg(root: os.Path, cfg: Config, apiBaseUrl: Option[String]): Unit =
    val server =
      try HttpServer.create(new InetSocketAddress(cfg.frontendPort), 0)
      catch
        case e: java.net.BindException =>
          fail(s"Port ${cfg.frontendPort} is already in use (${e.getMessage}). Try --port <other>.")

    server.createContext("/", createDevHandler(root, cfg, apiBaseUrl))
    server.setExecutor(Executors.newVirtualThreadPerTaskExecutor())
    server.start()
    activeServer.set(Some(server))

    if cfg.watch then startWatchBg(root, cfg)

    printUrls(cfg, withApi = apiBaseUrl.isDefined)
    shutdownLatch.await()

  def main(args: Array[String]): Unit =
    try
      val (cmd, cfg) = parseCli(args.toList)
      if cmd == Command.Help then
        print(Usage)
        return

      val root = findRepoRoot()
      installShutdownHook()

      cmd match
        case Command.Help => ()

        case Command.Frontend =>
          linkFrontend(root, cfg, alsoPrepareBackend = false)
          if cfg.buildOnly then log("Build-only mode complete.")
          else serveFrontendFg(root, cfg, apiBaseUrl = None)

        case Command.FrontendApi =>
          val apiUrl = s"http://localhost:${cfg.apiPort}"
          linkFrontend(root, cfg, alsoPrepareBackend = true)
          if cfg.buildOnly then log("Build-only mode complete.")
          else
            if cfg.mailpit then ensureMailpit(root)
            startBackendBg(root, Storage.Memory, cfg)
            serveFrontendFg(root, cfg, apiBaseUrl = Some(apiUrl))

        case Command.Fullstack =>
          val apiUrl = s"http://localhost:${cfg.apiPort}"
          linkFrontend(root, cfg, alsoPrepareBackend = true)
          if cfg.buildOnly then log("Build-only mode complete.")
          else
            ensurePostgres(root)
            if cfg.mailpit then ensureMailpit(root)
            startBackendBg(root, Storage.Postgres, cfg)
            serveFrontendFg(root, cfg, apiBaseUrl = Some(apiUrl))

        case Command.Backend =>
          log("Preparing backend classpath...")
          runMill(root, millJoinedTargets(BackendPrepTargets))
          if cfg.mailpit then ensureMailpit(root)
          runBackendFg(root, Storage.Memory, cfg)

        case Command.BackendDb =>
          log("Preparing backend classpath...")
          runMill(root, millJoinedTargets(BackendPrepTargets))
          ensurePostgres(root)
          if cfg.mailpit then ensureMailpit(root)
          runBackendFg(root, Storage.Postgres, cfg)

        case Command.Db(DbAction.Up) =>
          ensurePostgres(root)

        case Command.Db(DbAction.Down) =>
          requireDocker(root)
          log("Stopping PostgreSQL container...")
          runDockerCompose(root, "stop", "postgres")

        case Command.Db(DbAction.Reset) =>
          requireDocker(root)
          log("Resetting PostgreSQL volume...")
          runDockerCompose(root, "down", "-v")
          ensurePostgres(root)

        case Command.BuildSite(site, outputDir) =>
          val siteDir = os.Path(outputDir, root)
          val siteCfg = cfg.copy(app = AppTarget.All, linkMode = if cfg.fastSite then LinkMode.Fast else LinkMode.Full)
          linkFrontend(root, siteCfg, alsoPrepareBackend = false)
          assembleSite(root, siteCfg, siteDir)
          log(s"${site.toString} site assembled in $siteDir: ${siteCfg.apps.map(a => s"/${a.subPath}").mkString(" ")}")

        case Command.Build(targets) =>
          if targets.nonEmpty then runMill(root, targets)
          else linkFrontend(root, cfg, alsoPrepareBackend = true)

        case Command.Test(targets) =>
          val millArgs = if targets.nonEmpty then targets else Seq("__.test")
          runMill(root, millArgs)

        case Command.Format =>
          val task =
            if cfg.checkOnly then "mill.scalalib.scalafmt/checkFormatAll"
            else "mill.scalalib.scalafmt/reformatAll"
          runMill(root, Seq(task))
    catch
      case e: CliError =>
        System.err.println(s"\u001b[1;31m[dev]\u001b[0m ${e.message}")
        sys.exit(1)
