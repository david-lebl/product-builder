package mpbuilder.platform.pdf

import cats.data.EitherT
import mpbuilder.shared.*
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import java.nio.file.{Files, Path}

/** Stage 1 HTML→PDF printer backed by a local headless Chrome / Chromium binary (`--headless --print-to-pdf`).
  *
  * Each invocation uses an isolated temporary `--user-data-dir` so concurrent renders never collide on profile locks,
  * and always cleans up the profile directory after completion.
  */
final class ChromiumProcessPrinter(config: PdfRendererConfig) extends HtmlToPdfRenderer:

  /** Resolved once per printer: the first candidate whose `--version` really reports a Chrome/Chromium build, so a
    * snap placeholder (Ubuntu's `chromium-browser` package) counts as "not installed" and `Auto` falls back to the
    * pure-JVM renderer instead of failing every render.
    */
  private lazy val resolvedBinary: Option[Path] =
    ProcessRunner.findWorkingExecutable(
      configured = config.chromeBin,
      names = List("chromium", "chromium-browser", "google-chrome", "google-chrome-stable", "chrome"),
      extraPaths = List(
        Path.of("/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"),
        Path.of("/Applications/Chromium.app/Contents/MacOS/Chromium"),
        Path.of("/usr/bin/chromium"),
        Path.of("/usr/bin/chromium-browser"),
        Path.of("/usr/bin/google-chrome")
      ),
      probeArgs = List("--version"),
      accept = out => ChromiumProcessPrinter.VersionLine.findFirstIn(out).isDefined
    )

  override def isAvailable: IO[Boolean] =
    IO.blocking(resolvedBinary.isDefined)

  override def renderHtml(htmlFile: Path, outputPdf: Path): EitherT[IO, PdfError, Unit] =
    for
      bin <- IO.blocking(resolvedBinary).liftE.flatMap {
        case Some(p) => Effects.pure(p)
        case None    =>
          Effects.fail(
            PdfError(
              "No working headless Chrome/Chromium binary found (set CHROME_BIN or install chromium/google-chrome; Ubuntu's snap-only `chromium-browser` stub does not count)",
              PdfStage.HtmlRender,
              permanent = true
            )
          )
      }
      profileDir <- IO.blocking(Files.createTempDirectory("printcraft-chrome-profile-")).liftE
      result     <- {
        val cmd = List(
          bin.toAbsolutePath.toString,
          "--headless=new",
          "--disable-gpu",
          "--disable-dev-shm-usage",
          "--no-sandbox",
          "--no-first-run",
          "--no-default-browser-check",
          "--disable-extensions",
          "--disable-background-networking",
          "--allow-file-access-from-files",
          "--no-pdf-header-footer",
          s"--user-data-dir=${profileDir.toAbsolutePath}",
          s"--print-to-pdf=${outputPdf.toAbsolutePath}",
          htmlFile.toAbsolutePath.toUri.toString
        )
        ProcessRunner.run(cmd, PdfStage.HtmlRender, config.timeoutSeconds).value.attempt.liftE
      }
      _ <- IO.blocking(ProcessRunner.deleteRecursively(profileDir)).liftE
      _ <- result match
        case Right(Right(_)) =>
          IO.blocking(Files.exists(outputPdf) && Files.size(outputPdf) > 0L).liftE.flatMap {
            case true  => Effects.unit
            case false =>
              Effects.fail(PdfError("Chromium finished without producing a non-empty PDF", PdfStage.HtmlRender))
          }
        case Right(Left(err)) => Effects.fail(err)
        case Left(ex)         =>
          Effects.fail(PdfError(s"Chromium invocation failed: ${ex.getMessage}", PdfStage.HtmlRender))
    yield ()

object ChromiumProcessPrinter:
  /** `Chromium 131.0.6778.85 …` / `Google Chrome 131.0.6778.85` — what a real build prints for `--version`. */
  private[pdf] val VersionLine: scala.util.matching.Regex = """(?i)\bchrom(e|ium)\s+\d+\.\d+""".r
