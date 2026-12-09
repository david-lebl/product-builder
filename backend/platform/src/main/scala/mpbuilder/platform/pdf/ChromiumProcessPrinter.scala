package mpbuilder.platform.pdf

import kyo.*
import java.nio.file.{Files, Path}

/** Stage 1 HTML→PDF printer backed by a local headless Chrome / Chromium binary (`--headless --print-to-pdf`).
  *
  * Each invocation uses an isolated temporary `--user-data-dir` so concurrent renders never collide on profile locks,
  * and always cleans up the profile directory after completion.
  */
final class ChromiumProcessPrinter(config: PdfRendererConfig) extends HtmlToPdfRenderer:

  private def resolveBinary: Option[Path] =
    ProcessRunner.findExecutable(
      configured = config.chromeBin,
      names = List("chromium", "chromium-browser", "google-chrome", "google-chrome-stable", "chrome"),
      extraPaths = List(
        Path.of("/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"),
        Path.of("/Applications/Chromium.app/Contents/MacOS/Chromium"),
        Path.of("/usr/bin/chromium"),
        Path.of("/usr/bin/chromium-browser"),
        Path.of("/usr/bin/google-chrome")
      )
    )

  override def isAvailable: Boolean < Sync =
    Sync.defer(resolveBinary.isDefined)

  override def renderHtml(htmlFile: Path, outputPdf: Path): Unit < (Async & Abort[PdfError]) =
    for
      bin <- Sync.defer(resolveBinary).flatMap {
        case Some(p) => Kyo.lift(p)
        case None    =>
          Abort.fail(
            PdfError(
              "Headless Chrome/Chromium binary not found (set CHROME_BIN or install chromium/google-chrome)",
              PdfStage.HtmlRender,
              permanent = true
            )
          )
      }
      profileDir <- Sync.defer(Files.createTempDirectory("printcraft-chrome-profile-"))
      result     <- Abort.run[PdfError] {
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
        ProcessRunner.run(cmd, PdfStage.HtmlRender, config.timeoutSeconds)
      }
      _ <- Sync.defer(ProcessRunner.deleteRecursively(profileDir))
      _ <- result match
        case Result.Success(_) =>
          Sync.defer(Files.exists(outputPdf) && Files.size(outputPdf) > 0L).flatMap {
            case true  => Kyo.unit
            case false =>
              Abort.fail(PdfError("Chromium finished without producing a non-empty PDF", PdfStage.HtmlRender))
          }
        case Result.Failure(err) => Abort.fail(err)
        case Result.Panic(ex)    =>
          Abort.fail(PdfError(s"Chromium invocation failed: ${ex.getMessage}", PdfStage.HtmlRender))
    yield ()
