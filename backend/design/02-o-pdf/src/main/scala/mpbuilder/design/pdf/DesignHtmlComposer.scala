package mpbuilder.design.pdf

import mpbuilder.design.*
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}

/** Resolved binary bytes for one design asset loaded from `BlobStorage`. */
final case class ResolvedAsset(mime: String, bytes: Array[Byte])

/** Stage 1 HTML composer: builds a self-contained multi-page print HTML document from a frozen [[DesignSnapshot]]
  * using the shared [[DesignSvg]] renderer (`RenderMode.Print`, `includeCutLines = false`).
  *
  * All referenced photo originals are materialized into `workDir/assets/` as local files so headless Chromium
  * loads full-resolution assets from disk without base64 bloat or network calls.
  */
object DesignHtmlComposer:

  private def extensionForMime(mime: String): String = mime.toLowerCase match
    case m if m.contains("png")  => "png"
    case m if m.contains("webp") => "webp"
    case m if m.contains("svg")  => "svg"
    case m if m.contains("gif")  => "gif"
    case _                       => "jpg"

  private def safeFileToken(raw: String): String =
    val s = raw.replaceAll("[^a-zA-Z0-9._-]+", "_")
    if s.isEmpty then "asset" else s.take(64)

  /** Discovers local `.ttf` / `.otf` / `.woff2` files in `fontsDir` and builds `@font-face` CSS rules.
    * File naming convention: `<fontKey>-<weight>.ttf` or `<fontKey>-<weight>-italic.ttf` (e.g. `inter-400.ttf`,
    * `inter-700-italic.ttf`). Also supports family-named files like `Inter-Bold.ttf` if matched.
    */
  def localFontCss(fontsDir: Option[Path]): String =
    fontsDir.filter(Files.isDirectory(_)) match
      case None      => ""
      case Some(dir) =>
        val sb = new StringBuilder
        FontCatalog.all.foreach { face =>
          val styles = if face.hasItalic then List(false, true) else List(false)
          for
            w      <- face.weights
            italic <- styles
          do
            val suffix     = if italic then s"$w-italic" else s"$w"
            val candidates = List("woff2", "ttf", "otf").map(ext => (ext, dir.resolve(s"${face.key}-$suffix.$ext")))
            candidates.find((_, p) => Files.isRegularFile(p)).foreach { (ext, path) =>
              val fmt = ext match
                case "woff2" => "woff2"
                case "otf"   => "opentype"
                case _       => "truetype"
              val uri = path.toAbsolutePath.toUri.toString
              sb.append(
                s"""@font-face { font-family: '${face.family}'; font-weight: $w; font-style: ${
                    if italic then "italic" else "normal"
                  }; src: url('$uri') format('$fmt'); font-display: block; }\n"""
              )
            }
        }
        sb.toString

  /** Composes `workDir/index.html` and writes referenced asset files under `workDir/assets/`. Returns the HTML path. */
  def composeToDirectory(
      snapshot: DesignSnapshot,
      assets: Map[AssetId, ResolvedAsset],
      workDir: Path,
      fontsDir: Option[Path],
      allowRemoteFonts: Boolean
  ): Path =
    val doc       = snapshot.document
    val format    = doc.format
    val vb        = DesignSvg.viewBox(format, clipToTrim = false)
    val assetsDir = workDir.resolve("assets")
    val _         = Files.createDirectories(assetsDir)

    val assetUrls: Map[AssetId, String] = assets.map { case (id, resolved) =>
      val ext  = extensionForMime(resolved.mime)
      val file = assetsDir.resolve(s"${safeFileToken(id.value)}.$ext")
      val _    = Files.write(file, resolved.bytes)
      id -> file.toAbsolutePath.toUri.toString
    }

    val fontRules  = localFontCss(fontsDir)
    val remoteLink =
      if allowRemoteFonts && fontRules.isEmpty then
        s"""<link rel="stylesheet" href="${DesignSvg.escapeXml(FontCatalog.googleFontsCssUrl)}"/>"""
      else ""

    val pageW = f"${vb.width}%.4fmm"
    val pageH = f"${vb.height}%.4fmm"

    val pagesHtml = doc.pages.zipWithIndex
      .map { case (page, idx) =>
        val svg = DesignSvg.renderPage(
          doc,
          page,
          RenderOptions(
            assetUrl = assetUrls.get,
            mode = RenderMode.Print,
            idPrefix = s"p$idx",
            clipToTrim = false,
            widthAttr = Some("100%"),
            includeCutLines = false
          )
        )
        s"""<section class="print-page" data-page="${idx + 1}">$svg</section>"""
      }
      .mkString("\n")

    val html =
      s"""<!DOCTYPE html>
         |<html lang="en">
         |<head>
         |  <meta charset="utf-8"/>
         |  <title>${DesignSvg.escapeXml(snapshot.name)}</title>
         |  $remoteLink
         |  <style>
         |    $fontRules
         |    @page {
         |      size: $pageW $pageH;
         |      margin: 0;
         |    }
         |    * { box-sizing: border-box; }
         |    html, body {
         |      margin: 0;
         |      padding: 0;
         |      width: $pageW;
         |      background: transparent;
         |      -webkit-print-color-adjust: exact;
         |      print-color-adjust: exact;
         |    }
         |    .print-page {
         |      width: $pageW;
         |      height: $pageH;
         |      margin: 0;
         |      padding: 0;
         |      overflow: hidden;
         |      page-break-after: always;
         |      break-after: page;
         |    }
         |    .print-page:last-child {
         |      page-break-after: auto;
         |      break-after: auto;
         |    }
         |    .print-page > svg {
         |      display: block;
         |      width: 100%;
         |      height: 100%;
         |    }
         |  </style>
         |</head>
         |<body>
         |$pagesHtml
         |</body>
         |</html>
         |""".stripMargin

    val htmlFile = workDir.resolve("index.html")
    val _        = Files.writeString(htmlFile, html, StandardCharsets.UTF_8)
    htmlFile
