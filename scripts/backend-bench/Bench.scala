package mpbuilder.bench

import java.nio.file.{Files, Path}

/** Entry point: `scala-cli run scripts/backend-bench -- <command> …`. */
object Bench:
  val usage: String =
    """Backend benchmark tooling (alternatives/benchmarks.md)
      |
      |Usage: scala-cli run scripts/backend-bench -- <command> …
      |
      |  start <launcher> <port> <workdir> <logfile>
      |      Starts a backend's dev server (the script `./mill show apps.server.dev.launcher` prints) with
      |      COMPANY_REGISTRY=sample and prints `<seconds-until-/healthz-answers> <pid>`. The server keeps running
      |      (`kill <pid>`; `ps -o rss= -p <pid>` gives its resident memory in KiB).
      |
      |  load <url> [--users 32] [--seconds 20] [--warmup 0] [--body <jsonFile>] [--results out/backend-bench]
      |      Closed-loop Gatling run: <users> virtual users, each on its own HTTP/1.1 keep-alive connection, send the
      |      request back to back — first for --warmup seconds (reported separately), then for --seconds. GET, or POST
      |      of the JSON file with --body. Every answer must be 200. Prints a one-line summary and writes Gatling's
      |      HTML report under --results.
      |
      |  upload <port> <purpose-json> [--size 16777216] [--runs 5]
      |      Times staged artwork uploads through the storefront API (begin upload, then PUT every part).
      |      <purpose-json> is how that backend encodes `UploadPurpose.Original`: '"Original"' or '{"Original":{}}'.
      |      Keep --runs at 5 or less: the dev server's upload throttle answers 429 after that.
      |""".stripMargin

  def main(args: Array[String]): Unit =
    val code =
      try
        args.toList match
          case "start" :: launcher :: port :: workdir :: log :: Nil =>
            StartServer.run(Path.of(launcher), port.toInt, Path.of(workdir), Path.of(log))
          case "load" :: url :: options => Load.run(url, Options.parse(options))
          case "upload" :: port :: purpose :: options => Upload.run(port.toInt, purpose, Options.parse(options))
          case _ =>
            System.err.println(usage)
            2
      catch
        case e: UsageError =>
          System.err.println(s"error: ${e.getMessage}\n\n$usage")
          2
        case e: Exception =>
          e.printStackTrace()
          1
    // Gatling's and the JDK client's non-daemon threads would keep the JVM alive.
    sys.exit(code)

final class UsageError(message: String) extends Exception(message)

/** `--name value` pairs following a command's positional arguments. */
final case class Options(values: Map[String, String]):
  private var read = Set.empty[String]

  def string(name: String, default: String): String = optional(name).getOrElse(default)

  def int(name: String, default: Int): Int =
    optional(name).fold(default)(v => v.toIntOption.getOrElse(throw UsageError(s"--$name expects a number, got '$v'")))

  def optional(name: String): Option[String] =
    read += name
    values.get(name)

  def file(name: String): Option[Array[Byte]] =
    optional(name).map { f =>
      val path = Path.of(f)
      if !Files.isRegularFile(path) then throw UsageError(s"--$name: no such file '$f'")
      Files.readAllBytes(path)
    }

  /** Fails on options no reader asked for (call after reading all of them). */
  def done(): Unit =
    val unknown = values.keySet -- read
    if unknown.nonEmpty then throw UsageError(unknown.map("--" + _).mkString("unknown option(s): ", ", ", ""))

object Options:
  def parse(args: List[String]): Options =
    @annotation.tailrec
    def loop(rest: List[String], acc: Map[String, String]): Map[String, String] = rest match
      case Nil                                                  => acc
      case flag :: value :: tail if flag.startsWith("--")       => loop(tail, acc + (flag.drop(2) -> value))
      case other :: _                                           => throw UsageError(s"unexpected argument '$other'")
    Options(loop(args, Map.empty))
