package mpbuilder.ui.shared.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.artwork.*
import mpbuilder.shared.*
import mpbuilder.shared.ByteSize
import mpbuilder.storefront.ArtworkUploadPayload
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.files.*
import mpbuilder.ui.shared.files.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import java.nio.charset.StandardCharsets
import java.util.Base64
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.i18n.AppI18n

/** Drop-zone registry of picked artwork files: the delegated browser listener (`mpbuilder.ui.browser.BrowserGlue`)
  * dispatches HTML5 drag-and-drop & `<input type="file">` events into the upload zones by zone id.
  */
object FileDropRegistry extends DropZoneRegistry[BrowserPickedFile]

/** Shared artwork utilities, Drag & Drop upload zone, compact file card, and Lightbox Preview Modal
  * used across Storefront Configurator, Customer Order History, Staff Order Detail, and Customer Detail.
  */
object ArtworkComponents:

  def formatFileSize(size: ByteSize): String =
    val bytes = size.toBytes
    if bytes >= 1024L * 1024L then
      val mb = BigDecimal(bytes) / BigDecimal(1024 * 1024)
      s"${mb.setScale(1, BigDecimal.RoundingMode.HALF_UP)} MB"
    else if bytes >= 1024L then
      val kb = BigDecimal(bytes) / BigDecimal(1024)
      s"${kb.setScale(0, BigDecimal.RoundingMode.HALF_UP)} KB"
    else s"$bytes B"

  /** A self-contained SVG print proof (crop marks, bleed box, trim box and technical readout): the placeholder shown
    * for files the browser cannot display (or link), and the content of the demo sample files.
    */
  def generateProofSvg(
      fileName: String,
      subtitle: String,
      accentHex: String,
      trimSize: Dimension2D,
      dpi: Int,
      colorSpace: ColorSpace,
      bleedMm: Int
  ): String =
    val wMm      = trimSize.width.value.setScale(0, BigDecimal.RoundingMode.HALF_UP)
    val hMm      = trimSize.height.value.setScale(0, BigDecimal.RoundingMode.HALF_UP)
    val escTitle = fileName.take(42).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    val escSub   = subtitle.take(54).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    s"""<svg xmlns="http://www.w3.org/2000/svg" width="640" height="420" viewBox="0 0 640 420">
       |  <rect width="640" height="420" fill="#F1F5F9"/>
       |  <rect x="44" y="34" width="552" height="352" fill="#FFFFFF" stroke="#CBD5E1" stroke-width="1.5" stroke-dasharray="6 4"/>
       |  <rect x="64" y="54" width="512" height="312" fill="#FFFFFF" stroke="#0F172A" stroke-width="1.5"/>
       |  <line x1="64" y1="24" x2="64" y2="46" stroke="#0F172A" stroke-width="1"/>
       |  <line x1="34" y1="54" x2="56" y2="54" stroke="#0F172A" stroke-width="1"/>
       |  <line x1="576" y1="24" x2="576" y2="46" stroke="#0F172A" stroke-width="1"/>
       |  <line x1="584" y1="54" x2="606" y2="54" stroke="#0F172A" stroke-width="1"/>
       |  <line x1="64" y1="374" x2="64" y2="396" stroke="#0F172A" stroke-width="1"/>
       |  <line x1="34" y1="366" x2="56" y2="366" stroke="#0F172A" stroke-width="1"/>
       |  <line x1="576" y1="374" x2="576" y2="396" stroke="#0F172A" stroke-width="1"/>
       |  <line x1="584" y1="366" x2="606" y2="366" stroke="#0F172A" stroke-width="1"/>
       |  <rect x="64" y="54" width="512" height="72" fill="$accentHex"/>
       |  <text x="92" y="96" font-family="system-ui,-apple-system,sans-serif" font-size="20" font-weight="700" fill="#FFFFFF">$escTitle</text>
       |  <text x="92" y="158" font-family="system-ui,-apple-system,sans-serif" font-size="14" font-weight="600" fill="#1E293B">$escSub</text>
       |  <rect x="92" y="184" width="456" height="84" rx="8" fill="#F8FAFC" stroke="#E2E8F0"/>
       |  <text x="112" y="214" font-family="monospace" font-size="13" fill="#334155">TRIM: $wMm × $hMm mm   |   BLEED: ${bleedMm} mm</text>
       |  <text x="112" y="242" font-family="monospace" font-size="13" fill="#334155">RESOLUTION: $dpi DPI   |   COLOR: $colorSpace</text>
       |  <rect x="92" y="294" width="44" height="16" rx="3" fill="#00AEEF"/>
       |  <rect x="142" y="294" width="44" height="16" rx="3" fill="#EC008C"/>
       |  <rect x="192" y="294" width="44" height="16" rx="3" fill="#FFF200" stroke="#CBD5E1"/>
       |  <rect x="242" y="294" width="44" height="16" rx="3" fill="#111827"/>
       |  <text x="92" y="338" font-family="system-ui,-apple-system,sans-serif" font-size="11" fill="#64748B">PRINTCRAFT PROOF · SOLID = TRIM BOX · DASHED = BLEED</text>
       |</svg>""".stripMargin

  private def utf8(text: String): Array[Byte] = text.getBytes(StandardCharsets.UTF_8)

  /** The proof placeholder of a revision, as an inline image. */
  private def proofImage(rev: ArtworkRevision): String =
    val svg = generateProofSvg(
      fileName = rev.file.fileName.value,
      subtitle = s"${formatFileSize(rev.file.original.size)} · ${rev.file.original.format.id.toUpperCase}",
      accentHex = "#4F46E5",
      trimSize = rev.extractedSpecs.trimSize,
      dpi = rev.extractedSpecs.resolutionDpi,
      colorSpace = rev.extractedSpecs.colorSpace,
      bleedMm = rev.extractedSpecs.bleed.value.toInt
    )
    s"data:${FileFormat.Svg.mimeType};base64,${Base64.getEncoder.encodeToString(utf8(svg))}"

  /** Builds the artwork submission for a finished upload, with print specs inferred from the picked file (real DPI
    * from pixel dimensions when known, otherwise from naming conventions such as `cmyk` / `draft` / `nobleed`).
    */
  def toUploadPayload(
      file: BrowserPickedFile,
      upload: UploadId,
      expectedTrim: Dimension2D,
      expectedPages: Option[Int] = None
  ): ArtworkUploadPayload =
    val lowerName        = file.fileName.toLowerCase
    val inferredDpi: Int = file.pixels match
      case Some(PixelSize(pw, ph)) if pw > 0 && ph > 0 =>
        val wInches = (expectedTrim.width.value.toDouble / 25.4).max(0.5)
        val hInches = (expectedTrim.height.value.toDouble / 25.4).max(0.5)
        val d1      = math.min(pw / wInches, ph / hInches)
        val d2      = math.min(ph / wInches, pw / hInches)
        math.max(72, math.min(600, math.max(d1, d2).round.toInt))
      case _ if lowerName.contains("lowres") || lowerName.contains("draft") || lowerName.contains("web") => 150
      case _                                                                                             => 300
    val inferredColorSpace: ColorSpace =
      if lowerName.contains("cmyk") || lowerName.contains("print") || lowerName.contains("press") then ColorSpace.CMYK
      else if file.isImage || lowerName.contains("rgb") || lowerName.contains("web") then ColorSpace.RGB
      else ColorSpace.CMYK
    ArtworkUploadPayload(
      file = FileUpload(upload, None),
      resolutionDpi = inferredDpi,
      bleedMm = if lowerName.contains("nobleed") || lowerName.contains("draft") then 0 else 3,
      colorSpace = inferredColorSpace,
      pageCount = expectedPages,
      fontsEmbedded = true,
      hasUnflattenedTransparency = lowerName.contains("draft")
    )

  /** A press-ready sample PDF for one-click demo testing. */
  def demoPrintReadyFile(componentKey: ComponentKey, trimSize: Dimension2D): BrowserPickedFile =
    val name = s"${componentKey.value.toLowerCase}-press-ready-cmyk.pdf"
    val wPt  = (trimSize.width.value * 72 / BigDecimal("25.4")).setScale(0, BigDecimal.RoundingMode.HALF_UP)
    val hPt  = (trimSize.height.value * 72 / BigDecimal("25.4")).setScale(0, BigDecimal.RoundingMode.HALF_UP)
    val pdf  =
      s"""%PDF-1.4
         |1 0 obj <</Type /Catalog /Pages 2 0 R>> endobj
         |2 0 obj <</Type /Pages /Kids [3 0 R] /Count 1>> endobj
         |3 0 obj <</Type /Page /Parent 2 0 R /MediaBox [0 0 $wPt $hPt]>> endobj
         |trailer <</Root 1 0 R>>
         |%%EOF
         |""".stripMargin
    BrowserPickedFile.inMemory(name, utf8(pdf), Some(FileFormat.Pdf.mimeType))

  /** A low-DPI RGB draft (an SVG proof) to demonstrate preflight warnings / failures. */
  def demoDraftRgbFile(componentKey: ComponentKey, trimSize: Dimension2D): BrowserPickedFile =
    val name = s"${componentKey.value.toLowerCase}-web-draft-rgb.svg"
    val svg  = generateProofSvg(
      fileName = name,
      subtitle = "Web Draft RGB · 150 DPI · 0mm bleed (Preflight Check)",
      accentHex = "#D97706",
      trimSize = trimSize,
      dpi = 150,
      colorSpace = ColorSpace.RGB,
      bleedMm = 0
    )
    BrowserPickedFile.inMemory(name, utf8(svg), Some(FileFormat.Svg.mimeType))

  /** Formats a browser can show in an `<img>` (TIFF, PDF, EPS, PSD cannot). */
  private def isBrowserImage(format: FileFormat): Boolean = format match
    case FileFormat.Png | FileFormat.Jpeg | FileFormat.Webp | FileFormat.Svg => true
    case _                                                                   => false

  private def isRenderableUrl(url: String): Boolean =
    url.startsWith("blob:") || url.startsWith("http://") || url.startsWith("https://") ||
      (url.startsWith("/") && !url.startsWith("//"))

  /** A URL as an `<img>` source, when it is one the page may load (`blob:`, http(s), same-origin path). */
  def imageSrcFor(url: String): Option[String] =
    Option.when(isRenderableUrl(url))(url)

  /** The thumbnail / preview image of a revision: its linked preview (or original) when the browser can show it,
    * otherwise the generated proof placeholder.
    */
  def previewImage(rev: ArtworkRevision, links: BlobLinks): String =
    val shown = rev.file.previewOrOriginal
    Option
      .when(isBrowserImage(shown.format))(shown.key)
      .flatMap(links.url)
      .flatMap(imageSrcFor)
      .getOrElse(proofImage(rev))

  /** Renders a crisp thumbnail (the linked image, or the proof placeholder). */
  def renderThumbnail(
      rev: ArtworkRevision,
      links: BlobLinks,
      sizePx: Int = 56,
      onClick: Option[() => UIO[Unit]] = None
  ): Node =
    div(
      cls             := "mp-art-thumb",
      width           := s"${sizePx}px",
      height          := s"${sizePx}px",
      minWidth        := s"${sizePx}px",
      borderRadius    := "8px",
      overflow        := "hidden",
      border          := s"1px solid ${Palette.edge}",
      backgroundColor := surface,
      flexShrink      := 0.0,
      onClick.map(cb => Seq(cursor := "pointer", L.onClick.run(cb()))),
      img(
        src     := previewImage(rev, links),
        alt     := rev.file.fileName.value,
        width   := "100%",
        height  := "100%",
        display := "block"
      )
    )

  /** Download button (handled by the delegated browser listener); hidden when the original cannot be linked. */
  def downloadButton(
      rev: ArtworkRevision,
      links: BlobLinks,
      lang: Language,
      compact: Boolean = true
  ): Node =
    links.url(rev.file.original.key) match
      case None      => emptyNode
      case Some(url) =>
        button(
          cls := (if compact then "mp-btn mp-btn-secondary mp-btn-sm" else "mp-btn mp-btn-secondary"),
          dataAttr("mp-download-url")  := url,
          dataAttr("mp-download-name") := rev.file.fileName.value,
          Icons(Icons.Icon.Download, 15),
          span(if lang == Language.Cs then "Stáhnout" else "Download")
        )

  /** Copy-link button (the browser listener writes the URL to the clipboard); hidden without a link. */
  def copyLinkButton(
      rev: ArtworkRevision,
      links: BlobLinks,
      lang: Language,
      onCopied: String => UIO[Unit],
      compact: Boolean = true
  ): Node =
    links.url(rev.file.original.key) match
      case None      => emptyNode
      case Some(url) =>
        button(
          cls                     := (if compact then "mp-btn mp-btn-ghost mp-btn-sm" else "mp-btn mp-btn-ghost"),
          dataAttr("mp-copy-url") := url,
          onClick.run(onCopied(url)),
          Icons(Icons.Icon.Link, 15),
          span(if lang == Language.Cs then "Kopírovat odkaz" else "Copy Link")
        )

  /** Why an upload failed, translated. */
  def issueMessage(issue: UploadIssue, i18n: AppI18n[?]): Signal[String] = issue match
    case UploadIssue.Empty                      => i18n.t("upload-error-empty")
    case UploadIssue.UnsupportedFormat(allowed) =>
      i18n.t("upload-error-format", Map("allowed" -> allowed.toList.map(_.id.toUpperCase).sorted.mkString(", ")))
    case UploadIssue.TooLarge(max)         => i18n.t("upload-error-size", Map("max" -> formatFileSize(max)))
    case UploadIssue.Unsafe                => i18n.t("upload-error-unsafe")
    case UploadIssue.Expired               => i18n.t("upload-error-expired")
    case UploadIssue.Unreadable            => i18n.t("upload-error-unreadable")
    case UploadIssue.TransferUnsupported   => i18n.t("upload-error-transfer")
    case UploadIssue.UploadGone            => i18n.t("upload-error-gone")
    case UploadIssue.Interrupted           => i18n.t("upload-error-interrupted")
    case UploadIssue.WrongPurpose          => i18n.t("upload-error-purpose")
    case UploadIssue.TooManyUploads(max)   => i18n.t("upload-error-too-many", Map("max" -> max))
    case UploadIssue.TooManyRevisions(max) => i18n.t("upload-error-revisions", Map("max" -> max))
    case UploadIssue.Locked                => i18n.t("upload-error-locked")
    case UploadIssue.SignInRequired        => i18n.t("upload-error-sign-in")
    case UploadIssue.NotAllowed            => i18n.t("upload-error-not-allowed")
    case UploadIssue.Refused               => i18n.t("upload-error-refused")
    case UploadIssue.Failed                => i18n.t("upload-error-generic")

  /** Progress of a zone's upload: a determinate bar (`42 % · 21.0 MB / 50.0 MB`) with Cancel while bytes are sent,
    * an indeterminate "Checking file…" while the server verifies and attaches it, the reason when it failed.
    */
  def uploadStatus(zone: UploadZone, i18n: AppI18n[?]): Node =
    div(
      display.contents,
      child <-- zone.state
        .combineLatest(zone.file)
        .map({ case (state, file) =>
          val localPreview: Node =
            file.filter(_.isImage).flatMap(_.localPreviewUrl).flatMap(imageSrcFor) match
              case Some(url) =>
                img(src := url, alt := file.fold("")(_.fileName), cls := "mp-upload-preview")
              case None => emptyNode
          val fileName: Node =
            span(fontSize := "12px", fontWeight := "700", color := ink, file.fold("")(_.fileName))
          state match
            case UploadState.Idle | UploadState.Done => emptyNode
            case UploadState.Uploading(progress)     =>
              div(
                cls       := "mp-upload-status",
                role      := "status",
                aria.live := "polite",
                div(
                  flexDirection.row,
                  alignItems := "center",
                  gap        := "10px",
                  localPreview,
                  div(
                    flexDirection.column,
                    gap      := "4px",
                    flexGrow := 1.0,
                    minWidth := "0",
                    div(
                      flexDirection.row,
                      alignItems     := "center",
                      justifyContent := "space-between",
                      gap            := "8px",
                      flexWrap       := "wrap",
                      fileName,
                      span(
                        smallText,
                        child.text <-- i18n.t(
                          "upload-progress",
                          Map(
                            "percent" -> progress.percent.toString,
                            "sent"    -> formatFileSize(progress.sent),
                            "total"   -> formatFileSize(progress.total)
                          )
                        )
                      )
                    ),
                    div(
                      cls           := "mp-upload-track",
                      role          := "progressbar",
                      aria.valueMin := 0,
                      aria.valueMax := 100,
                      aria.valueNow := progress.percent.toDouble,
                      div(cls := "mp-upload-fill", width := s"${progress.percent}%")
                    )
                  ),
                  button(
                    cls := "mp-btn mp-btn-ghost mp-btn-sm mp-upload-cancel",
                    onClick.run(zone.cancel),
                    child.text <-- i18n.t("upload-cancel")
                  )
                )
              )
            case UploadState.Verifying =>
              div(
                cls       := "mp-upload-status",
                role      := "status",
                aria.live := "polite",
                div(
                  flexDirection.row,
                  alignItems := "center",
                  gap        := "10px",
                  localPreview,
                  div(
                    flexDirection.column,
                    gap      := "4px",
                    flexGrow := 1.0,
                    minWidth := "0",
                    div(
                      flexDirection.row,
                      alignItems     := "center",
                      justifyContent := "space-between",
                      gap            := "8px",
                      flexWrap       := "wrap",
                      fileName,
                      span(smallText, child.text <-- i18n.t("upload-verifying"))
                    ),
                    div(
                      cls       := "mp-upload-track",
                      role      := "progressbar",
                      aria.busy := true,
                      div(cls := "mp-upload-fill mp-upload-fill-indeterminate")
                    )
                  )
                )
              )
            case UploadState.Failed(issue) =>
              div(
                cls  := "mp-artwork-upload-error",
                role := "alert",
                flexDirection.row,
                alignItems      := "center",
                justifyContent  := "space-between",
                gap             := "8px",
                padding         := "6px 10px",
                borderRadius    := "8px",
                backgroundColor := roseSoft,
                color           := roseInk,
                border          := s"1px solid ${roseBorder}",
                fontSize        := "12px",
                span(child.text <-- issueMessage(issue, i18n)),
                button(
                  cls := "mp-btn mp-btn-ghost mp-btn-sm",
                  onClick.run(zone.cancel),
                  child.text <-- i18n.t("upload-dismiss")
                )
              )
        })
    )

  /** Interactive Drag & Drop + Click-to-Browse upload zone with its upload's progress (and optional demo files). */
  def dropZone(
      zoneId: String,
      expectedTrim: Dimension2D,
      componentKey: ComponentKey,
      lang: Language,
      upload: UploadZone,
      i18n: AppI18n[?],
      titleOpt: Option[String] = None,
      compact: Boolean = false,
      showDemoQuickAttach: Boolean = true,
      disabled: Boolean = false
  ): Node =
    val isCs = lang == Language.Cs
    if !disabled then FileDropRegistry.register(zoneId, file => upload.pick(file))
    else FileDropRegistry.unregister(zoneId)

    val title = titleOpt.getOrElse(
      if isCs then "Přetáhněte tisková data sem nebo klikněte pro výběr"
      else "Drag & drop print artwork here, or click to browse"
    )
    val hint =
      if isCs then "PDF, PNG, JPG, SVG, TIFF · min. 300 DPI, spadávka 3 mm, CMYK"
      else "PDF, PNG, JPG, SVG, TIFF · 300 DPI, 3 mm bleed, CMYK recommended"

    div(
      stackXs,
      width := "100%",
      div(
        cls                              := (if compact then "mp-dropzone mp-dropzone-compact" else "mp-dropzone"),
        dataAttr("mp-dropzone")          := zoneId,
        dataAttr("mp-dropzone-disabled") := disabled.toString,
        div(
          flexDirection.row,
          alignItems     := "center",
          gap            := "10px",
          justifyContent := "center",
          flexWrap       := "wrap",
          span(
            display         := "inline-flex",
            alignItems      := "center",
            justifyContent  := "center",
            width           := (if compact then "28px" else "36px"),
            height          := (if compact then "28px" else "36px"),
            borderRadius    := "999px",
            backgroundColor := brandSoft,
            color           := brand,
            fontWeight      := "800",
            fontSize        := (if compact then "14px" else "16px"),
            "⬆"
          ),
          div(
            flexDirection.column,
            gap       := "2px",
            textAlign := "left",
            span(fontSize := (if compact then "12px" else "13px"), fontWeight := "700", color := ink, title),
            span(fontSize := "11px", color                                    := inkMuted, hint)
          )
        )
      ),
      uploadStatus(upload, i18n),
      if showDemoQuickAttach && !disabled then
        div(
          flexDirection.row,
          flexWrap   := "wrap",
          gap        := "6px",
          alignItems := "center",
          span(fontSize := "11px", color := inkMuted, if isCs then "Ukázkový soubor:" else "Quick demo file:"),
          button(
            cls      := "mp-pill",
            padding  := "3px 9px",
            fontSize := "11px",
            onClick.run(upload.pick(demoPrintReadyFile(componentKey, expectedTrim))),
            if isCs then "✓ Tiskové PDF (CMYK 300 DPI)" else "✓ Press-Ready PDF (CMYK 300 DPI)"
          ),
          button(
            cls      := "mp-pill",
            padding  := "3px 9px",
            fontSize := "11px",
            onClick.run(upload.pick(demoDraftRgbFile(componentKey, expectedTrim))),
            if isCs then "⚠ Náhled RGB (150 DPI)" else "⚠ RGB Draft (150 DPI)"
          )
        )
      else emptyNode
    )

  // ── Lightbox Artwork Preview Modal ─────────────────────────────────────────

  object PreviewModal:

    final case class ModalState(
        artwork: ArtworkSubmissionView,
        selectedRevisionNumber: Int,
        contextTitle: Option[String] = None
    )

    /** The preview modal's state; `links` resolves the shown files' URLs. */
    final class Handle(val stateRef: VarRef[Option[ModalState]], links: BlobLinks):

      def open(
          artwork: ArtworkSubmissionView,
          revisionNumber: Option[Int] = None,
          contextTitle: Option[String] = None
      ): UIO[Unit] =
        stateRef.set(
          Some(ModalState(artwork, revisionNumber.getOrElse(artwork.latestRevision.revisionNumber), contextTitle))
        )

      def selectRevision(revNum: Int): UIO[Unit] =
        stateRef.updateAndGet(_.map(_.copy(selectedRevisionNumber = revNum))).unit

      def close: UIO[Unit] =
        stateRef.set(None)

      def render(
          langSignal: Signal[Language],
          onCopiedLink: String => UIO[Unit]
      ): Node =
        div(
          display.contents,
          child <-- stateRef
            .combineLatest(langSignal)
            .map({
              case (None, _)        => emptyNode
              case (Some(st), lang) =>
                val isCs = lang == Language.Cs
                val art  = st.artwork
                val revs = art.allRevisions
                val rev  = revs.find(_.revisionNumber == st.selectedRevisionNumber).getOrElse(art.latestRevision)

                val originalUrl         = links.url(rev.file.original.key)
                val previewVisual: Node = (rev.file.original.format, originalUrl) match
                  // A PDF without a separate preview opens in the browser's PDF viewer.
                  case (FileFormat.Pdf, Some(url)) if rev.file.preview.isEmpty && isRenderableUrl(url) =>
                    iframe(
                      src             := url,
                      width           := "100%",
                      height          := "440px",
                      borderRadius    := "8px",
                      border          := s"1px solid ${Palette.edge}",
                      backgroundColor := "white"
                    )
                  case _ =>
                    img(
                      src             := previewImage(rev, links),
                      alt             := rev.file.fileName.value,
                      maxWidth        := "100%",
                      maxHeight       := "440px",
                      borderRadius    := "8px",
                      border          := s"1px solid ${Palette.edge}",
                      backgroundColor := "white"
                    )

                div(
                  cls := "mp-backdrop",
                  onClick.filter(e => e.target == e.currentTarget).run(close),
                  div(
                    cls := "mp-modal mp-art-preview-modal", // Header
                    div(
                      rowBetween,
                      flexWrap := "wrap",
                      div(
                        stackXs,
                        minWidth := "0",
                        div(
                          rowSm,
                          flexWrap := "wrap",
                          h2(
                            margin     := "0",
                            fontSize   := "17px",
                            fontWeight := "800",
                            color      := ink,
                            rev.file.fileName.value
                          ),
                          artworkStatusBadge(art.status, lang),
                          badge(s"rev ${rev.revisionNumber}/${art.revisionCount}", BadgeTone.Neutral)
                        ),
                        span(
                          smallText,
                          st.contextTitle.map(_ + " · ").getOrElse("") +
                            s"${art.componentKey.value} · ${formatFileSize(rev.file.original.size)} · ${formatInstant(rev.uploadedAt)}"
                        )
                      ),
                      button(
                        cls        := "mp-icon-btn mp-icon-btn-sm",
                        aria.label := "Close",
                        onClick.run(close),
                        Icons(Icons.Icon.Close, 16)
                      )
                    ),

                    // Revision selector bar (when multiple revisions exist)
                    if revs.size > 1 then
                      div(
                        rowWrap,
                        span(smallText, fontWeight := "700", if isCs then "Revize:" else "Revisions:"),
                        revs.reverse.map { r =>
                          val active = r.revisionNumber == rev.revisionNumber
                          button(
                            cls      := (if active then "mp-pill-active" else "mp-pill"),
                            padding  := "3px 10px",
                            fontSize := "12px",
                            onClick.run(selectRevision(r.revisionNumber)),
                            s"v${r.revisionNumber} · ${r.file.fileName.value}"
                          )
                        }
                      )
                    else emptyNode,

                    // Main Visual Preview Frame
                    div(cls := "mp-art-preview-frame", previewVisual),

                    // Technical Specifications & Preflight Strip
                    div(
                      flexDirection.column,
                      gap             := "8px",
                      padding         := "12px",
                      borderRadius    := "10px",
                      backgroundColor := surfaceAlt,
                      border          := s"1px solid ${Palette.edge}",
                      div(
                        rowWrap,
                        badge(s"${rev.extractedSpecs.resolutionDpi} DPI", BadgeTone.Neutral),
                        badge(formatDimension(rev.extractedSpecs.trimSize), BadgeTone.Neutral),
                        badge(
                          s"${if isCs then "Spadávka" else "Bleed"} ${rev.extractedSpecs.bleed.value} mm",
                          BadgeTone.Neutral
                        ),
                        badge(rev.extractedSpecs.colorSpace.toString, BadgeTone.Brand),
                        badge(s"${rev.extractedSpecs.pageCount} ${if isCs then "str." else "p."}", BadgeTone.Neutral),
                        badge(rev.file.original.format.id.toUpperCase, BadgeTone.Neutral)
                      ),
                      rev.preflight match
                        case Some(rep) =>
                          div(
                            stackXs,
                            rep.checks.map { ch =>
                              val (tone, detail) = ch.outcome match
                                case CheckOutcome.Passed       => (BadgeTone.Emerald, "OK")
                                case CheckOutcome.Warning(msg) => (BadgeTone.Amber, msg)
                                case CheckOutcome.Failed(msg)  => (BadgeTone.Rose, msg)
                              div(
                                rowSm,
                                flexWrap := "wrap",
                                badge(ch.kind.toString, tone),
                                span(fontSize := "12px", color := inkSecondary, detail)
                              )
                            }
                          )
                        case None => emptyNode,
                      originalUrl match
                        case Some(url) =>
                          div(
                            flexDirection.row,
                            alignItems := "center",
                            gap        := "8px",
                            flexWrap   := "wrap",
                            padding    := "6px 0 0 0",
                            borderTop  := s"1px solid ${Palette.edge}",
                            span(smallText, fontWeight := "700", if isCs then "URL souboru:" else "Asset URL:"),
                            code(fontSize              := "11px", color := inkSecondary, fontFamily := "monospace", url)
                          )
                        case None => emptyNode
                    ),

                    // Footer Actions
                    div(
                      rowBetween,
                      flexWrap := "wrap",
                      div(
                        rowSm,
                        flexWrap := "wrap",
                        downloadButton(rev, links, lang, compact = false),
                        copyLinkButton(rev, links, lang, onCopied = onCopiedLink, compact = false)
                      ),
                      button(cls := "mp-btn mp-btn-secondary", onClick.run(close), if isCs then "Zavřít" else "Close")
                    )
                  )
                )
            })
        )

    object Handle:
      def apply(links: BlobLinks): Handle = new Handle(VarRef(None), links)

      def make(links: BlobLinks): UIO[Handle] = ZIO.succeed(apply(links))
