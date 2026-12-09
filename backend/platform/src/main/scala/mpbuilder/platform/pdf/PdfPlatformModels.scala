package mpbuilder.platform.pdf

import kyo.*
import java.io.{BufferedReader, InputStreamReader}
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import java.util.concurrent.TimeUnit

enum PdfStage derives CanEqual:
  case HtmlRender
  case ColorConversion
  case PostProcess

final case class PdfError(
    message: String,
    stage: PdfStage,
    permanent: Boolean = false
) derives CanEqual

/** Which PDF rendering engine backend to use for generating manufacturing PDFs. */
enum PdfEngineMode derives CanEqual:
  /** Auto-detect Chrome/Chromium (falling back to pure-JVM PDFBox vector renderer) and Ghostscript CMYK if installed. */
  case Auto

  /** Require headless Chrome/Chromium for Stage 1 artwork rendering (production press parity). */
  case Chromium

  /** Pure-JVM Apache PDFBox vector/image rendering without launching Chrome (deterministic, minimal containers). */
  case JvmOnly

  /** Lightweight Part 1 stub PDF renderer (fast in-memory dev/smoke mode). */
  case Stub

/** Domain-agnostic configuration for the JVM manufacturing PDF pipeline.
  * Environment variable mapping lives exclusively in `mpbuilder.app.ConfigReaders`.
  */
final case class PdfRendererConfig(
    mode: PdfEngineMode = PdfEngineMode.Auto,
    chromeBin: Option[Path] = None,
    gsBin: Option[Path] = None,
    iccDir: Option[Path] = None,
    fontsDir: Option[Path] = None,
    requireGhostscript: Boolean = false,
    allowRemoteFonts: Boolean = false,
    timeoutSeconds: Int = 60
) derives CanEqual

/** Stage 1 outbound port: converts a composed multi-page print HTML document into an RGB vector PDF. */
trait HtmlToPdfRenderer:
  def isAvailable: Boolean < Sync
  def renderHtml(htmlFile: Path, outputPdf: Path): Unit < (Async & Abort[PdfError])

/** Stage 2 outbound port: converts an RGB PDF to press DeviceCMYK using an ICC output profile. */
trait CmykPdfConverter:
  def isAvailable: Boolean < Sync
  def convertToCmyk(
      inputPdf: Path,
      outputPdf: Path,
      iccProfilePath: Option[Path],
      pdfX4: Boolean
  ): Unit < (Async & Abort[PdfError])

private[pdf] object ProcessRunner:

  /** Searches `PATH` and optional extra absolute candidate locations for an executable binary. */
  def findExecutable(configured: Option[Path], names: List[String], extraPaths: List[Path] = Nil): Option[Path] =
    val direct = configured.filter(p => Files.isRegularFile(p) && Files.isExecutable(p))
    if direct.isDefined then direct
    else
      val fromExtra = extraPaths.find(p => Files.isRegularFile(p) && Files.isExecutable(p))
      if fromExtra.isDefined then fromExtra
      else
        val pathDirs = Option(java.lang.System.getenv("PATH")).toList
          .flatMap(_.split(java.io.File.pathSeparator).toList)
          .filter(_.nonEmpty)
          .map(Path.of(_))
        names.iterator
          .flatMap(n => pathDirs.iterator.map(_.resolve(n)))
          .find(p => Files.isRegularFile(p) && Files.isExecutable(p))

  /** Executes an external process asynchronously with a hard timeout and returns combined output on failure. */
  def run(
      command: List[String],
      stage: PdfStage,
      timeoutSeconds: Int,
      workingDir: Option[Path] = None
  ): String < (Async & Abort[PdfError]) =
    Abort
      .run[Throwable] {
        Sync.defer {
          val pb = new ProcessBuilder(command*)
          workingDir.foreach(d => pb.directory(d.toFile))
          pb.redirectErrorStream(true)
          val proc = pb.start()
          try
            val outBuf     = new StringBuilder
            val reader     = new BufferedReader(new InputStreamReader(proc.getInputStream, StandardCharsets.UTF_8))
            val readThread = new Thread(
              () =>
                try
                  var line = reader.readLine()
                  while line != null do
                    if outBuf.length < 16384 then
                      val _ = outBuf.append(line).append('\n')
                    line = reader.readLine()
                catch case _: Throwable => (),
              "pdf-proc-reader"
            )
            readThread.setDaemon(true)
            readThread.start()

            val finished = proc.waitFor(math.max(5, timeoutSeconds).toLong, TimeUnit.SECONDS)
            if !finished then
              val _ = proc.destroyForcibly()
              val _ = proc.waitFor(5, TimeUnit.SECONDS)
              Left(s"Process timed out after ${timeoutSeconds}s: ${command.headOption.getOrElse("")}")
            else
              readThread.join(2000)
              val code = proc.exitValue()
              if code == 0 then Right(outBuf.toString)
              else Left(s"Process exited with code $code: ${outBuf.toString.trim.take(1200)}")
          finally
            if proc.isAlive then
              val _ = proc.destroyForcibly()
        }
      }
      .flatMap {
        case Result.Success(Right(out)) => Kyo.lift(out)
        case Result.Success(Left(err))  => Abort.fail(PdfError(err, stage))
        case Result.Failure(ex)         => Abort.fail(PdfError(s"Failed to run process: ${ex.getMessage}", stage))
        case Result.Panic(ex)           => Abort.fail(PdfError(s"Failed to run process: ${ex.getMessage}", stage))
      }

  def deleteRecursively(root: Path): Unit =
    if Files.exists(root) then
      val stream = Files.walk(root)
      try
        stream.sorted(java.util.Comparator.reverseOrder()).forEach { p =>
          val _ = scala.util.Try(Files.deleteIfExists(p))
        }
      finally stream.close()
