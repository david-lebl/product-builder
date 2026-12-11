package mpbuilder.platform.pdf

import cats.data.EitherT
import mpbuilder.shared.*
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import java.nio.file.{Files, Path}

/** Stage 2 RGB→CMYK PDF color converter backed by Ghostscript (`gs`).
  *
  * Runs strictly BEFORE Stage 3 (PDFBox spot-color stamping) so Ghostscript converts artwork RGB content to
  * press DeviceCMYK (preserving pure-K black text and avoiding lossy JPEG re-compression) without ever touching
  * `/Separation` spot cut contours or white-ink overprint layers.
  */
final class GhostscriptProcessConverter(config: PdfRendererConfig) extends CmykPdfConverter:

  private def resolveBinary: Option[Path] =
    ProcessRunner.findExecutable(
      configured = config.gsBin,
      names = List("gs", "gswin64c.exe"),
      extraPaths = List(
        Path.of("/opt/homebrew/bin/gs"),
        Path.of("/usr/local/bin/gs"),
        Path.of("/usr/bin/gs")
      )
    )

  override def isAvailable: IO[Boolean] =
    IO.blocking(resolveBinary.isDefined)

  override def convertToCmyk(
      inputPdf: Path,
      outputPdf: Path,
      iccProfilePath: Option[Path],
      pdfX4: Boolean
  ): EitherT[IO, PdfError, Unit] =
    for
      bin <- IO.blocking(resolveBinary).liftE.flatMap {
        case Some(p) => Effects.pure(p)
        case None    =>
          Effects.fail(
            PdfError(
              "Ghostscript (`gs`) binary not found (set GS_BIN or install ghostscript)",
              PdfStage.ColorConversion,
              permanent = true
            )
          )
      }
      _ <- {
        val compat  = if pdfX4 then "1.6" else "1.4"
        val iccArgs = iccProfilePath.filter(Files.isRegularFile(_)).toList.flatMap { icc =>
          val dir = Option(icc.toAbsolutePath.getParent).map(_.toString).getOrElse("")
          List(
            s"--permit-file-read=$dir/",
            s"-sOutputICCProfile=${icc.toAbsolutePath}"
          )
        }
        val cmd = List(
          bin.toAbsolutePath.toString,
          "-dSAFER",
          "-dBATCH",
          "-dNOPAUSE",
          "-dQUIET",
          "-sDEVICE=pdfwrite",
          s"-dCompatibilityLevel=$compat",
          "-dPDFSETTINGS=/prepress",
          "-sProcessColorModel=DeviceCMYK",
          "-sColorConversionStrategy=CMYK",
          "-dOverrideICC=true",
          "-dBlackTextPreserve=true",
          "-dDownsampleColorImages=false",
          "-dDownsampleGrayImages=false",
          "-dDownsampleMonoImages=false",
          "-dAutoFilterColorImages=false",
          "-dColorImageFilter=/FlateEncode"
        ) ++ iccArgs ++ List(
          s"-sOutputFile=${outputPdf.toAbsolutePath}",
          inputPdf.toAbsolutePath.toString
        )
        ProcessRunner.run(cmd, PdfStage.ColorConversion, config.timeoutSeconds)
      }
      _ <- IO.blocking(Files.exists(outputPdf) && Files.size(outputPdf) > 0L).liftE.flatMap {
        case true  => Effects.unit
        case false =>
          Effects.fail(PdfError("Ghostscript finished without producing a non-empty PDF", PdfStage.ColorConversion))
      }
    yield ()

object GhostscriptProcessConverter:
  /** Standard ICC profile filenames looked up inside `iccDir` per color profile key. */
  def resolveIccProfile(iccDir: Option[Path], profileKey: String): Option[Path] =
    val candidates = profileKey.toLowerCase match
      case "fogra51" => List("PSOcoated_v3.icc", "FOGRA51.icc", "fogra51.icc")
      case "fogra39" => List("ISOcoated_v2_eci.icc", "ISOcoated_v2_300_eci.icc", "FOGRA39.icc", "fogra39.icc")
      case "swopv2"  => List("USWebCoatedSWOP.icc", "SWOP2006_Coated5v2.icc", "swopv2.icc")
      case other     => List(s"$other.icc")
    iccDir.flatMap { dir =>
      candidates.map(dir.resolve).find(Files.isRegularFile(_))
    }
