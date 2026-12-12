package mpbuilder.bench

import io.gatling.javaapi.core.CoreDsl.*
import io.gatling.javaapi.core.{PopulationBuilder, Session, Simulation}
import io.gatling.javaapi.http.HttpDsl.*
import java.net.URI
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.atomic.{AtomicLong, LongAdder}
import org.HdrHistogram.ConcurrentHistogram

final case class LoadSettings(
    url: URI,
    users: Int,
    seconds: Int,
    warmupSeconds: Int,
    body: Option[Array[Byte]],
)

/** Runs [[LoadSimulation]] in-process through Gatling's CLI entry point, then prints a one-line summary. */
object Load:
  def run(url: String, options: Options): Int =
    val settings = LoadSettings(
      url = URI.create(url),
      users = options.int("users", 32),
      seconds = options.int("seconds", 20),
      warmupSeconds = options.int("warmup", 0),
      body = options.file("body"),
    )
    val results = Path.of(options.string("results", "out/backend-bench")).toAbsolutePath
    options.done()
    if settings.users < 1 || settings.seconds < 1 || settings.warmupSeconds < 0 then
      throw UsageError("--users and --seconds must be positive, --warmup not negative")

    // Gatling's console summary and HTML report show these percentiles (its default is 50/75/95/99).
    System.setProperty("gatling.charting.indicators.percentile1", "50")
    System.setProperty("gatling.charting.indicators.percentile2", "90")
    System.setProperty("gatling.charting.indicators.percentile3", "99")
    System.setProperty("gatling.charting.indicators.percentile4", "99.9")

    LoadSimulation.settings = settings
    // Printed from a shutdown hook too, in case `Gatling.main` ends with `System.exit` (`fromArgs` is package-private).
    val summary = Thread(() => println(LoadSimulation.summary()))
    Runtime.getRuntime.addShutdownHook(summary)
    val method = if settings.body.isDefined then "POST" else "GET"
    io.gatling.app.Gatling.main(
      Array(
        "--simulation",
        classOf[LoadSimulation].getName,
        "--results-folder",
        results.toString,
        "--run-description",
        s"$method $url, ${settings.users} users, ${settings.warmupSeconds}s warm-up + ${settings.seconds}s",
        "--launcher",
        "scala-cli",
      )
    )
    Runtime.getRuntime.removeShutdownHook(summary)
    summary.run()
    0

/** Closed loop: every virtual user sends the request back to back over its own keep-alive connection.
  *
  * Gatling records response times in whole milliseconds, too coarse for sub-millisecond endpoints, so the measured
  * phase also records each request's round trip in nanoseconds (around the request action) into a histogram.
  */
class LoadSimulation extends Simulation:
  import LoadSimulation.*

  private val s = settings

  private val protocol = http
    .disableWarmUp() // Gatling's warm-up would request https://gatling.io
    .disableCaching()
    .acceptHeader("application/json")

  private def request(name: String) =
    val base = s.body match
      case Some(json) =>
        http(name).post(s.url.toString).header("Content-Type", "application/json").body(ByteArrayBody(json))
      case None => http(name).get(s.url.toString)
    base.check(status().is(200), bodyLength().saveAs("bytes"))

  private def loop(name: String, seconds: Int, timed: Boolean): PopulationBuilder =
    val before = exec((session: Session) => session.set("t0", System.nanoTime))
    val after = exec { (session: Session) =>
      if timed then
        latencies.recordValue(System.nanoTime - session.getLong("t0"))
        if session.isFailed then failed.increment()
        else bytes.add(session.getInt("bytes").toLong)
      session.markAsSucceeded.remove("bytes")
    }
    val mark = (clock: AtomicLong, pick: (Long, Long) => Long) =>
      exec { (session: Session) => if timed then clock.accumulateAndGet(System.nanoTime, pick(_, _)); session }
    scenario(name)
      .exec(mark(started, (a, b) => if a == 0 then b else math.min(a, b)))
      .during(Duration.ofSeconds(seconds))
      .on(before, exec(request(name)), after)
      .exec(mark(ended, math.max))
      .injectOpen(atOnceUsers(s.users))

  private val measured = loop("measured", s.seconds, timed = true)

  setUp(
    if s.warmupSeconds == 0 then measured
    else loop("warmup", s.warmupSeconds, timed = false).andThen(measured)
  ).protocols(protocol)

object LoadSimulation:
  /** Handed over by [[Load.run]]: Gatling instantiates the simulation reflectively, in the same JVM. */
  @volatile var settings: LoadSettings = null

  private val latencies = ConcurrentHistogram(3) // nanoseconds, auto-resizing, 3 significant digits
  private val failed    = LongAdder()
  private val bytes     = LongAdder()
  private val started   = AtomicLong()
  private val ended     = AtomicLong()

  /** `n= rps= p50= … ko= avgBytes=` of the measured phase. */
  def summary(): String =
    val n = latencies.getTotalCount
    if n == 0 then "no requests completed"
    else
      val elapsed = (ended.get - started.get) / 1e9
      def ms(percentile: Double) = latencies.getValueAtPercentile(percentile) / 1e6
      val ok                     = n - failed.sum
      f"n=$n rps=${n / elapsed}%.0f p50=${ms(50)}%.2fms p90=${ms(90)}%.2fms p99=${ms(99)}%.2fms " +
        f"p99.9=${ms(99.9)}%.2fms max=${latencies.getMaxValue / 1e6}%.2fms ko=${failed.sum} " +
        f"avgBytes=${if ok > 0 then bytes.sum / ok else 0}"
