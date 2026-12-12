package mpbuilder.bench

import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.nio.file.{Files, Path}
import java.time.Duration

/** Starts a backend's in-memory dev server and reports how long it took to answer `/healthz`. */
object StartServer:
  private val timeout = Duration.ofSeconds(120)

  def run(launcher: Path, port: Int, workdir: Path, log: Path): Int =
    Files.createDirectories(workdir)
    val builder = ProcessBuilder("sh", launcher.toAbsolutePath.toString)
      .directory(workdir.toFile)
      .redirectErrorStream(true)
      .redirectOutput(log.toFile)
    builder.environment.put("PORT", port.toString)
    builder.environment.put("COMPANY_REGISTRY", "sample") // sample registry: no ARES network calls

    val client  = HttpClient.newBuilder.connectTimeout(Duration.ofSeconds(1)).build
    val healthz = HttpRequest.newBuilder(URI.create(s"http://localhost:$port/healthz")).timeout(Duration.ofSeconds(1)).build
    val started = System.nanoTime
    val server  = builder.start()

    def answers(): Boolean =
      try client.send(healthz, HttpResponse.BodyHandlers.discarding).statusCode == 200
      catch case _: java.io.IOException => false

    while !answers() do
      if !server.isAlive then
        System.err.println(s"the server exited with ${server.exitValue} before answering /healthz, see $log")
        return 1
      if System.nanoTime - started > timeout.toNanos then
        server.descendants.forEach(_.destroy())
        server.destroy()
        System.err.println(s"the server did not answer /healthz within ${timeout.toSeconds} s, see $log")
        return 1
      Thread.sleep(20)

    val seconds = (System.nanoTime - started) / 1e9
    // `sh launcher` execs the JVM, so this is the JVM's pid (for `ps -o rss=`) unless the launcher forks.
    val pid = server.descendants.findFirst.map[Long](_.pid).orElse(server.pid)
    println(f"$seconds%.2f $pid")
    0
