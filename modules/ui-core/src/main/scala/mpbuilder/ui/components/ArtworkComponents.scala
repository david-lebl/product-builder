package mpbuilder.ui.components

import kyo.*
import kyo.UI.*
import kyo.Style.*
import mpbuilder.artwork.*
import mpbuilder.shared.*
import mpbuilder.storefront.ArtworkUploadPayload
import mpbuilder.ui.components.CommonComponents.*
import mpbuilder.ui.files.*
import mpbuilder.ui.theme.AppTheme.*
import mpbuilder.ui.theme.AppTheme.Palette.*
import java.nio.charset.StandardCharsets
import java.util.Base64
import scala.collection.mutable

/** Global pure-Scala drop-zone registry allowing the thin browser JS listener to dispatch real
  * HTML5 drag-and-drop & native `<input type="file">` events into Kyo UI handlers without
  * importing `org.scalajs.dom` anywhere in `ui-core` or `ui-admin-core`.
  */
object FileDropRegistry:

  private val handlers = mutable.HashMap.empty[String, BrowserPickedFile => Unit < Async]

  def register(zoneId: String, handler: BrowserPickedFile => Unit < Async): Unit =
    handlers.synchronized {
      handlers.put(zoneId, handler)
      ()
    }

  def unregister(zoneId: String): Unit =
    handlers.synchronized {
      handlers.remove(zoneId)
      ()
    }

  def lookup(zoneId: String): Option[BrowserPickedFile => Unit < Async] =
    handlers.synchronized(handlers.get(zoneId))

  def dispatch(zoneId: String, file: BrowserPickedFile): Unit < Async =
    lookup(zoneId) match
      case Some(fn) => fn(file)
      case None     => Kyo.unit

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
  private def proofImage(rev: ArtworkRevision): UI.ImgSrc =
    val svg = generateProofSvg(
      fileName = rev.file.fileName.value,
      subtitle = s"${formatFileSize(rev.file.original.size)} · ${rev.file.original.format.id.toUpperCase}",
      accentHex = "#4F46E5",
      trimSize = rev.extractedSpecs.trimSize,
      dpi = rev.extractedSpecs.resolutionDpi,
      colorSpace = rev.extractedSpecs.colorSpace,
      bleedMm = rev.extractedSpecs.bleed.value.toInt
    )
    UI.ImgSrc.Data(FileFormat.Svg.mimeType, Base64.getEncoder.encodeToString(utf8(svg)))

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
  def imageSrcFor(url: String): Option[UI.ImgSrc] =
    Option.when(isRenderableUrl(url))(UI.ImgSrc.Path(url))

  /** The thumbnail / preview image of a revision: its linked preview (or original) when the browser can show it,
    * otherwise the generated proof placeholder.
    */
  def previewImage(rev: ArtworkRevision, links: BlobLinks): UI.ImgSrc =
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
      onClick: Option[() => Unit < Async] = None
  ): UI =
    val thumbStyle =
      val base = Style
        .width(sizePx.px)
        .height(sizePx.px)
        .minWidth(sizePx.px)
        .rounded(8.px)
        .overflow(Overflow.hidden)
        .border(1.px, Palette.border)
        .bg(surface)
        .flexShrink(0.0)
      if onClick.isDefined then base.cursor(Cursor.pointer) else base

    val box = div
      .cssClass("mp-art-thumb")
      .style(thumbStyle)(
        img(previewImage(rev, links), rev.file.fileName.value)
          .style(Style.width(100.pct).height(100.pct).display(Display.block))
      )

    onClick match
      case Some(cb) => box.onClick(cb())
      case None     => box

  /** Download button (handled by the delegated browser listener); hidden when the original cannot be linked. */
  def downloadButton(
      rev: ArtworkRevision,
      links: BlobLinks,
      lang: Language,
      compact: Boolean = true
  ): UI =
    links.url(rev.file.original.key) match
      case None      => UI.empty
      case Some(url) =>
        button
          .cssClass(if compact then "mp-btn mp-btn-secondary mp-btn-sm" else "mp-btn mp-btn-secondary")
          .data("mp-download-url", url)
          .data("mp-download-name", rev.file.fileName.value)(
            Icons(Icons.Icon.Download, 15),
            span(if lang == Language.Cs then "Stáhnout" else "Download")
          )

  /** Copy-link button (the browser listener writes the URL to the clipboard); hidden without a link. */
  def copyLinkButton(
      rev: ArtworkRevision,
      links: BlobLinks,
      lang: Language,
      onCopied: String => Unit < Async,
      compact: Boolean = true
  ): UI =
    links.url(rev.file.original.key) match
      case None      => UI.empty
      case Some(url) =>
        button
          .cssClass(if compact then "mp-btn mp-btn-ghost mp-btn-sm" else "mp-btn mp-btn-ghost")
          .data("mp-copy-url", url)
          .onClick(onCopied(url))(
            Icons(Icons.Icon.Link, 15),
            span(if lang == Language.Cs then "Kopírovat odkaz" else "Copy Link")
          )

  /** Why an upload failed, translated. */
  def issueMessage(issue: UploadIssue): Signal[String] = issue match
    case UploadIssue.Empty                      => I18n.t("upload-error-empty")
    case UploadIssue.UnsupportedFormat(allowed) =>
      I18n.t("upload-error-format", Dict("allowed" -> allowed.toList.map(_.id.toUpperCase).sorted.mkString(", ")))
    case UploadIssue.TooLarge(max)         => I18n.t("upload-error-size", Dict("max" -> formatFileSize(max)))
    case UploadIssue.Unsafe                => I18n.t("upload-error-unsafe")
    case UploadIssue.Expired               => I18n.t("upload-error-expired")
    case UploadIssue.Unreadable            => I18n.t("upload-error-unreadable")
    case UploadIssue.TransferUnsupported   => I18n.t("upload-error-transfer")
    case UploadIssue.UploadGone            => I18n.t("upload-error-gone")
    case UploadIssue.Interrupted           => I18n.t("upload-error-interrupted")
    case UploadIssue.WrongPurpose          => I18n.t("upload-error-purpose")
    case UploadIssue.TooManyUploads(max)   => I18n.t("upload-error-too-many", Dict("max" -> max))
    case UploadIssue.TooManyRevisions(max) => I18n.t("upload-error-revisions", Dict("max" -> max))
    case UploadIssue.Locked                => I18n.t("upload-error-locked")
    case UploadIssue.SignInRequired        => I18n.t("upload-error-sign-in")
    case UploadIssue.NotAllowed            => I18n.t("upload-error-not-allowed")
    case UploadIssue.Refused               => I18n.t("upload-error-refused")
    case UploadIssue.Failed                => I18n.t("upload-error-generic")

  /** Progress of a zone's upload: a determinate bar (`42 % · 21.0 MB / 50.0 MB`) with Cancel while bytes are sent,
    * an indeterminate "Checking file…" while the server verifies and attaches it, the reason when it failed.
    */
  def uploadStatus(zone: UploadZone): UI =
    zone.state.combineLatest(zone.file).render { case (state, file) =>
      val localPreview: UI =
        file.filter(_.isImage).flatMap(_.localPreviewUrl).flatMap(imageSrcFor) match
          case Some(src) =>
            img(src, file.fold("")(_.fileName)).cssClass("mp-upload-preview")
          case None => UI.empty
      val fileName: UI =
        span(file.fold("")(_.fileName)).style(Style.fontSize(12.px).fontWeight(FontWeight.w700).color(ink))
      state match
        case UploadState.Idle | UploadState.Done => UI.empty
        case UploadState.Uploading(progress)     =>
          div
            .cssClass("mp-upload-status")
            .role("status")
            .aria("live", "polite")(
              div.style(Style.row.align(Alignment.center).gap(10.px))(
                localPreview,
                div.style(Style.column.gap(4.px).flexGrow(1.0).minWidth(0.px))(
                  div.style(
                    Style.row
                      .align(Alignment.center)
                      .justify(Justification.spaceBetween)
                      .gap(8.px)
                      .flexWrap(FlexWrap.wrap)
                  )(
                    fileName,
                    span(
                      I18n.t(
                        "upload-progress",
                        Dict(
                          "percent" -> progress.percent.toString,
                          "sent"    -> formatFileSize(progress.sent),
                          "total"   -> formatFileSize(progress.total)
                        )
                      )
                    ).style(smallText)
                  ),
                  div
                    .cssClass("mp-upload-track")
                    .role("progressbar")
                    .aria("valuemin" -> "0", "valuemax" -> "100", "valuenow" -> progress.percent.toString)(
                      div.cssClass("mp-upload-fill").style(Style.width(progress.percent.pct))
                    )
                ),
                button
                  .cssClass("mp-btn mp-btn-ghost mp-btn-sm mp-upload-cancel")
                  .onClick(zone.cancel)(I18n.t("upload-cancel"))
              )
            )
        case UploadState.Verifying =>
          div
            .cssClass("mp-upload-status")
            .role("status")
            .aria("live", "polite")(
              div.style(Style.row.align(Alignment.center).gap(10.px))(
                localPreview,
                div.style(Style.column.gap(4.px).flexGrow(1.0).minWidth(0.px))(
                  div.style(
                    Style.row
                      .align(Alignment.center)
                      .justify(Justification.spaceBetween)
                      .gap(8.px)
                      .flexWrap(FlexWrap.wrap)
                  )(
                    fileName,
                    span(I18n.t("upload-verifying")).style(smallText)
                  ),
                  div
                    .cssClass("mp-upload-track")
                    .role("progressbar")
                    .aria("busy", "true")(
                      div.cssClass("mp-upload-fill mp-upload-fill-indeterminate")
                    )
                )
              )
            )
        case UploadState.Failed(issue) =>
          div
            .cssClass("mp-artwork-upload-error")
            .role("alert")
            .style(
              Style.row
                .align(Alignment.center)
                .justify(Justification.spaceBetween)
                .gap(8.px)
                .padding(6.px, 10.px)
                .rounded(8.px)
                .bg(roseSoft)
                .color(roseInk)
                .border(1.px, roseBorder)
                .fontSize(12.px)
            )(
              span(issueMessage(issue)),
              button.cssClass("mp-btn mp-btn-ghost mp-btn-sm").onClick(zone.cancel)(I18n.t("upload-dismiss"))
            )
    }

  /** Interactive Drag & Drop + Click-to-Browse upload zone with its upload's progress (and optional demo files). */
  def dropZone(
      zoneId: String,
      expectedTrim: Dimension2D,
      componentKey: ComponentKey,
      lang: Language,
      upload: UploadZone,
      titleOpt: Option[String] = None,
      compact: Boolean = false,
      showDemoQuickAttach: Boolean = true,
      disabled: Boolean = false
  ): UI =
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

    div.style(stackXs.width(100.pct))(
      div
        .cssClass(if compact then "mp-dropzone mp-dropzone-compact" else "mp-dropzone")
        .data("mp-dropzone", zoneId)
        .data("mp-dropzone-disabled", disabled.toString)(
          div.style(Style.row.align(Alignment.center).gap(10.px).justify(Justification.center).flexWrap(FlexWrap.wrap))(
            span("⬆").style(
              Style
                .display(Display.inlineFlex)
                .align(Alignment.center)
                .justify(Justification.center)
                .width(if compact then 28.px else 36.px)
                .height(if compact then 28.px else 36.px)
                .rounded(999.px)
                .bg(brandSoft)
                .color(brand)
                .fontWeight(FontWeight.w800)
                .fontSize(if compact then 14.px else 16.px)
            ),
            div.style(Style.column.gap(2.px).textAlign(TextAlign.left))(
              span(title)
                .style(Style.fontSize(if compact then 12.px else 13.px).fontWeight(FontWeight.w700).color(ink)),
              span(hint).style(Style.fontSize(11.px).color(inkMuted))
            )
          )
        ),
      uploadStatus(upload),
      if showDemoQuickAttach && !disabled then
        div.style(Style.row.flexWrap(FlexWrap.wrap).gap(6.px).align(Alignment.center))(
          span(if isCs then "Ukázkový soubor:" else "Quick demo file:").style(Style.fontSize(11.px).color(inkMuted)),
          button
            .cssClass("mp-pill")
            .style(Style.padding(3.px, 9.px).fontSize(11.px))
            .onClick(upload.pick(demoPrintReadyFile(componentKey, expectedTrim)))(
              if isCs then "✓ Tiskové PDF (CMYK 300 DPI)" else "✓ Press-Ready PDF (CMYK 300 DPI)"
            ),
          button
            .cssClass("mp-pill")
            .style(Style.padding(3.px, 9.px).fontSize(11.px))
            .onClick(upload.pick(demoDraftRgbFile(componentKey, expectedTrim)))(
              if isCs then "⚠ Náhled RGB (150 DPI)" else "⚠ RGB Draft (150 DPI)"
            )
        )
      else UI.empty
    )

  // ── Lightbox Artwork Preview Modal ─────────────────────────────────────────

  object PreviewModal:

    final case class ModalState(
        artwork: ArtworkSubmissionView,
        selectedRevisionNumber: Int,
        contextTitle: Option[String] = None
    )

    /** The preview modal's state; `links` resolves the shown files' URLs. */
    final class Handle(val stateRef: SignalRef[Option[ModalState]], links: BlobLinks):

      def open(
          artwork: ArtworkSubmissionView,
          revisionNumber: Option[Int] = None,
          contextTitle: Option[String] = None
      ): Unit < Sync =
        stateRef.set(
          Some(ModalState(artwork, revisionNumber.getOrElse(artwork.latestRevision.revisionNumber), contextTitle))
        )

      def selectRevision(revNum: Int): Unit < Sync =
        stateRef.updateAndGet(_.map(_.copy(selectedRevisionNumber = revNum))).unit

      def close: Unit < Sync =
        stateRef.set(None)

      def render(
          langSignal: Signal[Language],
          onCopiedLink: String => Unit < Async
      ): UI =
        stateRef.combineLatest(langSignal).render {
          case (None, _)        => UI.empty
          case (Some(st), lang) =>
            val isCs = lang == Language.Cs
            val art  = st.artwork
            val revs = art.allRevisions
            val rev  = revs.find(_.revisionNumber == st.selectedRevisionNumber).getOrElse(art.latestRevision)

            val originalUrl       = links.url(rev.file.original.key)
            val previewVisual: UI = (rev.file.original.format, originalUrl) match
              // A PDF without a separate preview opens in the browser's PDF viewer.
              case (FileFormat.Pdf, Some(url)) if rev.file.preview.isEmpty && isRenderableUrl(url) =>
                iframe(url).style(
                  Style.width(100.pct).height(440.px).rounded(8.px).border(1.px, Palette.border).bg(Color.white)
                )
              case _ =>
                img(previewImage(rev, links), rev.file.fileName.value).style(
                  Style.maxWidth(100.pct).maxHeight(440.px).rounded(8.px).border(1.px, Palette.border).bg(Color.white)
                )

            div
              .cssClass("mp-backdrop")
              .onClickSelf(close)(
                div.cssClass("mp-modal mp-art-preview-modal")(
                  // Header
                  div.style(rowBetween.flexWrap(FlexWrap.wrap))(
                    div.style(stackXs.minWidth(0.px))(
                      div.style(rowSm.flexWrap(FlexWrap.wrap))(
                        h2(rev.file.fileName.value)
                          .style(Style.margin(0.px).fontSize(17.px).fontWeight(FontWeight.w800).color(ink)),
                        artworkStatusBadge(art.status, lang),
                        badge(s"rev ${rev.revisionNumber}/${art.revisionCount}", BadgeTone.Neutral)
                      ),
                      span(
                        st.contextTitle.map(_ + " · ").getOrElse("") +
                          s"${art.componentKey.value} · ${formatFileSize(rev.file.original.size)} · ${formatInstant(rev.uploadedAt)}"
                      ).style(smallText)
                    ),
                    button
                      .cssClass("mp-icon-btn mp-icon-btn-sm")
                      .aria("label", "Close")
                      .onClick(close)(Icons(Icons.Icon.Close, 16))
                  ),

                  // Revision selector bar (when multiple revisions exist)
                  if revs.size > 1 then
                    div.style(rowWrap)(
                      span(if isCs then "Revize:" else "Revisions:").style(smallText.fontWeight(FontWeight.w700)),
                      UI.fragment(
                        revs.reverse.map { r =>
                          val active = r.revisionNumber == rev.revisionNumber
                          button
                            .cssClass(if active then "mp-pill-active" else "mp-pill")
                            .style(Style.padding(3.px, 10.px).fontSize(12.px))
                            .onClick(selectRevision(r.revisionNumber))(
                              s"v${r.revisionNumber} · ${r.file.fileName.value}"
                            )
                        }*
                      )
                    )
                  else UI.empty,

                  // Main Visual Preview Frame
                  div.cssClass("mp-art-preview-frame")(previewVisual),

                  // Technical Specifications & Preflight Strip
                  div.style(
                    Style.column.gap(8.px).padding(12.px).rounded(10.px).bg(surfaceAlt).border(1.px, Palette.border)
                  )(
                    div.style(rowWrap)(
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
                        div.style(stackXs)(
                          rep.checks.map { ch =>
                            val (tone, detail) = ch.outcome match
                              case CheckOutcome.Passed       => (BadgeTone.Emerald, "OK")
                              case CheckOutcome.Warning(msg) => (BadgeTone.Amber, msg)
                              case CheckOutcome.Failed(msg)  => (BadgeTone.Rose, msg)
                            div.style(rowSm.flexWrap(FlexWrap.wrap))(
                              badge(ch.kind.toString, tone),
                              span(detail).style(Style.fontSize(12.px).color(inkSecondary))
                            )
                          }*
                        )
                      case None => UI.empty,
                    originalUrl match
                      case Some(url) =>
                        div.style(
                          Style.row
                            .align(Alignment.center)
                            .gap(8.px)
                            .flexWrap(FlexWrap.wrap)
                            .padding(6.px, 0.px, 0.px, 0.px)
                            .borderTop(1.px, Palette.border)
                        )(
                          span(if isCs then "URL souboru:" else "Asset URL:")
                            .style(smallText.fontWeight(FontWeight.w700)),
                          code(url).style(Style.fontSize(11.px).color(inkSecondary).fontFamily(FontFamily.Monospace))
                        )
                      case None => UI.empty
                  ),

                  // Footer Actions
                  div.style(rowBetween.flexWrap(FlexWrap.wrap))(
                    div.style(rowSm.flexWrap(FlexWrap.wrap))(
                      downloadButton(rev, links, lang, compact = false),
                      copyLinkButton(rev, links, lang, onCopied = onCopiedLink, compact = false)
                    ),
                    button.cssClass("mp-btn mp-btn-secondary").onClick(close)(if isCs then "Zavřít" else "Close")
                  )
                )
              )
        }

    object Handle:
      def make(links: BlobLinks): Handle < Sync =
        Signal.initRef[Option[ModalState]](None).map(new Handle(_, links))
