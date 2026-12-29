package mpbuilder.ui.shared.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import zio.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*
import mpbuilder.artwork.*
import mpbuilder.shared.*
import mpbuilder.storefront.ArtworkUploadPayload
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.browser.PickedFileRegistry
import mpbuilder.ui.files.*
import mpbuilder.ui.shared.files.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import java.nio.charset.StandardCharsets
import java.util.Base64
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.AppI18n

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
      hasUnflattenedTransparency = lowerName.contains("draft"),
      trimSizeOverride = None,
      designId = None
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
      onOpen: Option[() => UIO[Unit]] = None
  ): UI =
    val box = div(
      cls             := "mp-art-thumb",
      width           := s"${sizePx}px",
      height          := s"${sizePx}px",
      minWidth        := s"${sizePx}px",
      borderRadius    := "8px",
      overflow        := "hidden",
      border          := s"1px solid ${Palette.edge}",
      backgroundColor := surface,
      flexShrink      := "0",
      if onOpen.isDefined then cursor := "pointer" else UI.empty,
      img(
        L.src   := previewImage(rev, links),
        alt     := rev.file.fileName.value,
        width   := "100%",
        height  := "100%",
        display := "block"
      )
    )

    onOpen match
      case Some(cb) => box.amend(onClick.run(cb()))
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
        Button(if lang == Language.Cs then "Stáhnout" else "Download")(
          _.icon := Icons.Icon.Download,
          _.size := (if compact then ButtonSize.Sm else ButtonSize.Md),
          dataAttr("mp-download-url")  := url,
          dataAttr("mp-download-name") := rev.file.fileName.value
        )

  /** Copy-link button (the browser listener writes the URL to the clipboard); hidden without a link. */
  def copyLinkButton(
      rev: ArtworkRevision,
      links: BlobLinks,
      lang: Language,
      onCopied: String => UIO[Unit],
      compact: Boolean = true
  ): UI =
    links.url(rev.file.original.key) match
      case None      => UI.empty
      case Some(url) =>
        Button(if lang == Language.Cs then "Kopírovat odkaz" else "Copy Link")(
          _.ghost,
          _.icon := Icons.Icon.Link,
          _.size := (if compact then ButtonSize.Sm else ButtonSize.Md),
          dataAttr("mp-copy-url") := url,
          onClick.run(onCopied(url))
        )

  /** Why an upload failed, translated. */
  def issueMessage(i18n: AppI18n[Language], issue: UploadIssue): Signal[String] = issue match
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
    * an indeterminate "Checking file…" while the server verifies and attaches it, the reason with Retry when it failed.
    */
  def uploadStatus(zone: UploadZone)(using i18n: AppI18n[Language]): UI =
    val fileName = zone.file.map(_.fold("")(_.fileName))
    val progress = zone.state.map {
      case UploadState.Uploading(progress) => Some(progress)
      case _                               => None
    }
    val sent: Signal[String] = progress.flatMapSwitch {
      case Some(p) =>
        i18n.t(
          "upload-progress",
          Map(
            "percent" -> p.percent.toString,
            "sent"    -> formatFileSize(p.sent),
            "total"   -> formatFileSize(p.total)
          )
        )
      case None => i18n.t("upload-verifying")
    }
    def running: UI =
      div(
        cls := "mp-upload-status",
        zone.file.render(file =>
          file.filter(_.isImage).flatMap(_.localPreviewUrl).flatMap(imageSrcFor).fold(UI.empty) { preview =>
            img(L.src := preview, alt := "", cls := "mp-upload-preview")
          }
        ),
        ProgressBar(progress.map(_.fold(0.0)(_.percent / 100.0)), fileName)(
          _.small,
          _.valueText <-- sent,
          _.indeterminate <-- progress.map(_.isEmpty)
        ),
        // While the server checks the file, only its state shows.
        span(
          cls  := "mp-small",
          role := "status",
          child.text <-- progress.flatMapSwitch {
            case None    => i18n.t("upload-verifying")
            case Some(_) => Val("")
          }
        ),
        UI.when(progress.mapDistinct(_.isDefined))(
          Button(i18n.t("upload-cancel"))(_.ghost, _.small, onClick.run(zone.cancel))
        )
      )
    val shown = zone.state.mapDistinct {
      case UploadState.Idle | UploadState.Done              => None
      case UploadState.Uploading(_) | UploadState.Verifying => Some(None)
      case UploadState.Failed(issue)                        => Some(Some(issue))
    }
    shown.render {
      case None              => UI.empty
      case Some(None)        => running
      case Some(Some(issue)) =>
        Alert(Tone.Danger, issueMessage(i18n, issue))(
          _.announced,
          _.action(Button(i18n.t("upload-retry"))(_.small, _.icon := Icons.Icon.Refresh, onClick.run(zone.retry))),
          _.onDismiss(zone.cancel),
          cls := "mp-artwork-upload-error"
        )
    }

  private val AcceptedFiles = Seq(".pdf", ".png", ".jpg", ".jpeg", ".svg", ".tif", ".tiff", ".ai", ".eps")

  /** Interactive Drag & Drop + Click-to-Browse upload zone with its upload's progress (and optional demo files). */
  def dropZone(
      zoneId: String,
      expectedTrim: Dimension2D,
      componentKey: ComponentKey,
      lang: Language,
      upload: UploadZone,
      i18n: AppI18n[Language],
      titleOpt: Option[String] = None,
      compact: Boolean = false,
      showDemoQuickAttach: Boolean = true,
      disabled: Boolean = false
  ): UI =
    val isCs  = lang == Language.Cs
    val title = titleOpt.getOrElse(
      if isCs then "Tisková data"
      else "Print artwork"
    )
    val hint =
      if isCs then "PDF, PNG, JPG, SVG, TIFF · min. 300 DPI, spadávka 3 mm, CMYK"
      else "PDF, PNG, JPG, SVG, TIFF · 300 DPI, 3 mm bleed, CMYK recommended"

    div(
      cls   := "mp-stack-xs",
      width := "100%",
      FileDrop(zoneId, title)(files =>
        ZIO.foreachDiscard(files.headOption)(PickedFileRegistry.describe(zoneId, _).flatMap(upload.pick))
      )(
        _.accept := AcceptedFiles,
        _.hint   := hint,
        if compact then _.compact else identity,
        _.disabled := disabled
      )(using i18n),
      uploadStatus(upload)(using i18n),
      if showDemoQuickAttach && !disabled then
        div(
          flexDirection.row,
          flexWrap   := "wrap",
          gap        := "6px",
          alignItems := "center",
          span(fontSize := "11px", color := inkMuted, if isCs then "Ukázkový soubor:" else "Quick demo file:"),
          Button(if isCs then "✓ Tiskové PDF (CMYK 300 DPI)" else "✓ Press-Ready PDF (CMYK 300 DPI)")(
            _.extraSmall,
            onClick.run(upload.pick(demoPrintReadyFile(componentKey, expectedTrim)))
          ),
          Button(if isCs then "⚠ Náhled RGB (150 DPI)" else "⚠ RGB Draft (150 DPI)")(
            _.extraSmall,
            onClick.run(upload.pick(demoDraftRgbFile(componentKey, expectedTrim)))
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

      /** Put once into the page: the dialog shows while an artwork is open. */
      def render(onCopiedLink: String => UIO[Unit])(using i18n: AppI18n[Language]): UI =
        def ofState[A](empty: A)(value: (ModalState, ArtworkRevision, Language) => A): Signal[A] =
          stateRef.combineLatest(i18n.language).map {
            case (Some(st), lang) => value(st, revisionOf(st), lang)
            case (None, _)        => empty
          }
        Dialog(
          "artwork-preview",
          ofState("")((_, rev, _) => rev.file.fileName.value),
          stateRef.map(_.isDefined),
          close
        )(
          _.large,
          _.subtitle <-- ofState("") { (st, rev, _) =>
            (st.contextTitle.toList ++ List(
              st.artwork.componentKey.value,
              formatFileSize(rev.file.original.size),
              formatInstant(rev.uploadedAt)
            )).mkString(" · ")
          },
          _.body(
            stateRef.map(_.map(_.artwork)).distinct.render(_.fold(UI.empty)(revisionPicker)),
            ofState(UI.empty)((st, rev, lang) => details(st.artwork, rev, lang)).render(identity)
          ),
          _.footer(
            ofState(UI.empty)((_, rev, lang) =>
              UI.fragment(
                downloadButton(rev, links, lang, compact = false),
                copyLinkButton(rev, links, lang, onCopied = onCopiedLink, compact = false)
              )
            ).render(identity),
            Button(i18n.t("action-close"))(onClick.run(close))
          )
        )

      private def revisionOf(st: ModalState): ArtworkRevision =
        st.artwork.allRevisions
          .find(_.revisionNumber == st.selectedRevisionNumber)
          .getOrElse(st.artwork.latestRevision)

      private def revisionPicker(art: ArtworkSubmissionView)(using i18n: AppI18n[Language]): UI =
        val names = art.allRevisions.map(r => r.revisionNumber -> r.file.fileName.value).toMap
        if names.sizeIs < 2 then UI.empty
        else
          val selected = stateRef.map(_.fold(art.latestRevision.revisionNumber)(_.selectedRevisionNumber))
          RadioGroup(FieldPort.of("artwork-revision", selected)(selectRevision), i18n.t("artwork-revisions"))(
            names.keys.toSeq.sorted.reverse,
            number => s"v$number · ${names(number)}"
          )(_.pills, _.small, _.compact)

      private def details(art: ArtworkSubmissionView, rev: ArtworkRevision, lang: Language): UI =
        val isCs        = lang == Language.Cs
        val originalUrl = links.url(rev.file.original.key)
        UI.fragment(
          div(
            cls := "mp-row-wrap",
            artworkStatusBadge(art.status, lang),
            Badge(s"rev ${rev.revisionNumber}/${art.revisionCount}")(),
            Badge(s"${rev.extractedSpecs.resolutionDpi} DPI")(),
            Badge(formatDimension(rev.extractedSpecs.trimSize))(),
            Badge(s"${if isCs then "Spadávka" else "Bleed"} ${rev.extractedSpecs.bleed.value} mm")(),
            Badge(rev.extractedSpecs.colorSpace.toString)(_.tone := Tone.Info),
            Badge(s"${rev.extractedSpecs.pageCount} ${if isCs then "str." else "p."}")(),
            Badge(rev.file.original.format.id.toUpperCase)()
          ),
          div(cls := "mp-art-preview-frame", visual(rev, originalUrl)),
          rev.preflight.fold(UI.empty) { report =>
            div(
              cls := "mp-stack-xs",
              report.checks.map { check =>
                val (tone, detail) = check.outcome match
                  case CheckOutcome.Passed       => (Tone.Success, "OK")
                  case CheckOutcome.Warning(msg) => (Tone.Warning, msg)
                  case CheckOutcome.Failed(msg)  => (Tone.Danger, msg)
                div(
                  cls      := "mp-row-sm",
                  flexWrap := "wrap",
                  Badge(check.kind.toString)(_.tone := tone, _.icon := tone.icon),
                  span(fontSize := "12px", color := inkSecondary, detail)
                )
              }
            )
          },
          originalUrl.fold(UI.empty) { url =>
            Facts()(
              Fact(if isCs then "URL souboru" else "Asset URL")(
                code(fontSize := "11px", color := inkSecondary, fontFamily := monoStack, url)
              )
            )
          }
        )
      end details

      private def visual(rev: ArtworkRevision, originalUrl: Option[String]): UI =
        val frame: UI = UI.fragment(
          borderRadius    := "8px",
          border          := s"1px solid ${Palette.edge}",
          backgroundColor := "#fff"
        )
        (rev.file.original.format, originalUrl) match
          // A PDF without a separate preview opens in the browser's PDF viewer.
          case (FileFormat.Pdf, Some(url)) if rev.file.preview.isEmpty && isRenderableUrl(url) =>
            iframe(L.src := url, width := "100%", height := "440px", frame)
          case _ =>
            img(
              L.src     := previewImage(rev, links),
              alt       := rev.file.fileName.value,
              maxWidth  := "100%",
              maxHeight := "440px",
              frame
            )
    end Handle

    object Handle:
      def apply(links: BlobLinks): Handle = UiRuntime.runNow(make(links))

      def make(links: BlobLinks): UIO[Handle] =
        VarRef.make[Option[ModalState]](None).map(new Handle(_, links))
