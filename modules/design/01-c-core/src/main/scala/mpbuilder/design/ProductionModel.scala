package mpbuilder.design

import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import mpbuilder.shared.*
import java.time.Instant

// ── Private Blob Storage Namespaces ─────────────────────────────────────────

/** Private storage namespace for customer Design Studio photo originals (`designs/assets/<sha256>`).
  * Never served through the unauthenticated `/api/v1/blobs/` endpoint.
  */
object DesignAssetArea:
  val Folder: String = "designs"

  def contains(key: BlobKey): Boolean =
    key.value.takeWhile(_ != '/').equalsIgnoreCase(Folder)

  def assetKey(sha256: Sha256Digest): Either[BlobError.InvalidKey, BlobKey] =
    BlobKey(s"$Folder/assets/${sha256.value}")

/** Private storage namespace for backoffice-only manufacturing PDFs (`production/<orderId>/<outputId>/...`).
  * Never served through the unauthenticated `/api/v1/blobs/` endpoint or any customer storefront route.
  */
object ProductionArea:
  val Folder: String = "production"

  def contains(key: BlobKey): Boolean =
    key.value.takeWhile(_ != '/').equalsIgnoreCase(Folder)

  def fileKey(
      orderId: OrderId,
      outputId: ProductionOutputId,
      role: ProductionFileRole
  ): Either[BlobError.InvalidKey, BlobKey] =
    BlobKey(s"$Folder/${orderId.value}/${outputId.value}/${role.fileSlug}.pdf")

// ── Identifiers ─────────────────────────────────────────────────────────────

opaque type ProductionProfileId = String
object ProductionProfileId:
  def apply(value: String): Validation[String, ProductionProfileId] =
    DesignIdValidation.token("ProductionProfileId", value)
  def unsafe(value: String): ProductionProfileId           = value
  extension (id: ProductionProfileId) def value: String    = id
  given CanEqual[ProductionProfileId, ProductionProfileId] = CanEqual.derived

opaque type ProductionOutputId = String
object ProductionOutputId:
  def apply(value: String): Validation[String, ProductionOutputId] =
    DesignIdValidation.token("ProductionOutputId", value)
  def unsafe(value: String): ProductionOutputId          = value
  extension (id: ProductionOutputId) def value: String   = id
  given CanEqual[ProductionOutputId, ProductionOutputId] = CanEqual.derived

// ── Multi-RIP Manufacturing Profile Model ───────────────────────────────────

/** Target RIP / press ecosystem that consumes the generated manufacturing PDF(s). */
enum RipProvider derives CanEqual:
  case GenericPress
  case RasterLink
  case GoSign
  case VersaWorks
  case OnyxCaldera
  case Custom

enum PdfStandard derives CanEqual:
  case PdfX4, PdfX1a, Pdf17

enum ColorProfile derives CanEqual:
  case Fogra51, Fogra39, SwopV2, PreserveRgb

/** How print artwork and vector cut contours are packaged into output file(s). */
enum OutputPackaging derives CanEqual:
  /** Single PDF containing artwork + named `/Separation` spot color / OCG cut layers. */
  case CombinedPdf

  /** Two matching-box PDFs: one clean print PDF (no cut strokes) + one vector cut PDF (named OCG layers / spots). */
  case SeparatePrintAndCut

  /** Print-only PDF without contour cut strokes (guillotine trim via TrimBox/BleedBox). */
  case PrintOnly

  /** Vector cut-only PDF (for standalone cutters such as Summa GoSign). */
  case CutOnly

/** Semantic cutting action inside a design — mapped by each [[ProductionProfile]] to RIP-specific spot & layer names. */
enum CutRole derives CanEqual:
  case ThruCut
  case KissCut
  case BackingCut
  case PerfCut
  case Crease

/** Semantic special-ink separation mapped by each [[ProductionProfile]] to RIP-specific spot & layer names. */
enum SpecialInkRole derives CanEqual:
  case White
  case Varnish
  case Primer
  case Metallic

/** Alternate CMYK preview color (each channel 0.0..1.0) shown in PDF viewers and RIP job previews. */
final case class CmykPreview(c: Double, m: Double, y: Double, k: Double) derives CanEqual

/** How a semantic cut or special-ink role is emitted in PDF (`/Separation` spot color + PDF OCG layer). */
final case class SpotLayerSpec(
    spotColorName: String,
    layerName: String,
    previewCmyk: CmykPreview,
    strokeWidthPt: Double = 0.25,
    overprint: Boolean = true,
    /** Inward choke in mm (e.g. 0.15 mm for white ink underprint so white never peeks past CMYK edges). */
    chokeMm: Double = 0.0
) derives CanEqual

/** Press marks baked into the PDF (typically disabled for print-and-cut RIPs that add optical marks themselves). */
final case class ProductionMarks(
    cropMarks: Boolean = false,
    bleedMarks: Boolean = false,
    registrationMarks: Boolean = false,
    pageInfoSlug: Boolean = false
) derives CanEqual

/** Code-defined manufacturing output profile targeting a specific press or print/cut RIP. */
final case class ProductionProfile(
    id: ProductionProfileId,
    name: String,
    description: String,
    ripProvider: RipProvider,
    packaging: OutputPackaging,
    pdfStandard: PdfStandard,
    colorProfile: ColorProfile,
    cutMappings: Map[CutRole, SpotLayerSpec] = Map.empty,
    specialInkMappings: Map[SpecialInkRole, SpotLayerSpec] = Map.empty,
    marks: ProductionMarks = ProductionMarks(),
    supportsCutPaths: Boolean = false
) derives CanEqual

/** Built-in manufacturing profiles (code-defined, easily extensible). */
object ProductionProfiles:
  private val Magenta = CmykPreview(0.0, 1.0, 0.0, 0.0)
  private val Cyan    = CmykPreview(1.0, 0.0, 0.0, 0.0)
  private val Green   = CmykPreview(1.0, 0.0, 1.0, 0.0)
  private val Orange  = CmykPreview(0.0, 0.65, 1.0, 0.0)
  private val Violet  = CmykPreview(0.5, 1.0, 0.0, 0.0)
  private val SpotW   = CmykPreview(0.15, 0.0, 0.0, 0.0)
  private val SpotV   = CmykPreview(0.0, 0.15, 0.35, 0.0)

  val GenericPressPdfX4: ProductionProfile = ProductionProfile(
    id = ProductionProfileId.unsafe("press-pdfx4"),
    name = "Press PDF/X-4 (CMYK FOGRA51)",
    description = "Print-only CMYK PDF/X-4 with TrimBox, BleedBox, and crop marks for digital & offset presses.",
    ripProvider = RipProvider.GenericPress,
    packaging = OutputPackaging.PrintOnly,
    pdfStandard = PdfStandard.PdfX4,
    colorProfile = ColorProfile.Fogra51,
    specialInkMappings = Map(
      SpecialInkRole.White -> SpotLayerSpec(
        "White",
        "White",
        SpotW,
        strokeWidthPt = 0.0,
        overprint = true,
        chokeMm = 0.15
      ),
      SpecialInkRole.Varnish -> SpotLayerSpec("Varnish", "Varnish", SpotV, strokeWidthPt = 0.0, overprint = true)
    ),
    marks = ProductionMarks(cropMarks = true, bleedMarks = false, registrationMarks = false, pageInfoSlug = false),
    supportsCutPaths = false
  )

  val MimakiRasterLink: ProductionProfile = ProductionProfile(
    id = ProductionProfileId.unsafe("rip-rasterlink"),
    name = "Mimaki RasterLink (Print + Cut)",
    description =
      "Combined PDF/X-4 with overprinted CutContour / CutContourPerf spots and White/Clear plates; optical marks added by RasterLink.",
    ripProvider = RipProvider.RasterLink,
    packaging = OutputPackaging.CombinedPdf,
    pdfStandard = PdfStandard.PdfX4,
    colorProfile = ColorProfile.Fogra51,
    cutMappings = Map(
      CutRole.KissCut    -> SpotLayerSpec("CutContour", "CutContour", Magenta),
      CutRole.ThruCut    -> SpotLayerSpec("CutContourThru", "CutContourThru", Cyan),
      CutRole.BackingCut -> SpotLayerSpec("CutContourThru", "CutContourThru", Cyan),
      CutRole.PerfCut    -> SpotLayerSpec("CutContourPerf", "CutContourPerf", Orange),
      CutRole.Crease     -> SpotLayerSpec("CutContourCrease", "CutContourCrease", Green)
    ),
    specialInkMappings = Map(
      SpecialInkRole.White -> SpotLayerSpec(
        "White",
        "White",
        SpotW,
        strokeWidthPt = 0.0,
        overprint = true,
        chokeMm = 0.15
      ),
      SpecialInkRole.Varnish -> SpotLayerSpec("Clear", "Clear", SpotV, strokeWidthPt = 0.0, overprint = true),
      SpecialInkRole.Primer  -> SpotLayerSpec("Primer", "Primer", Violet, strokeWidthPt = 0.0, overprint = true)
    ),
    marks = ProductionMarks(),
    supportsCutPaths = true
  )

  val SummaGoSignCombined: ProductionProfile = ProductionProfile(
    id = ProductionProfileId.unsafe("rip-gosign-combined"),
    name = "Summa GoSign (Combined Layers)",
    description =
      "Combined PDF/X-4 with GoSign-named OCG layers & spot colors (Kiss-cut, Thru-cut, Crease) for RIPs that pass cut layers through.",
    ripProvider = RipProvider.GoSign,
    packaging = OutputPackaging.CombinedPdf,
    pdfStandard = PdfStandard.PdfX4,
    colorProfile = ColorProfile.Fogra51,
    cutMappings = Map(
      CutRole.KissCut    -> SpotLayerSpec("Kiss-cut", "Kiss-cut", Magenta),
      CutRole.ThruCut    -> SpotLayerSpec("Thru-cut", "Thru-cut", Cyan),
      CutRole.BackingCut -> SpotLayerSpec("Thru-cut", "Thru-cut", Cyan),
      CutRole.PerfCut    -> SpotLayerSpec("FlexCut", "FlexCut", Orange),
      CutRole.Crease     -> SpotLayerSpec("Crease", "Crease", Green)
    ),
    specialInkMappings = Map(
      SpecialInkRole.White -> SpotLayerSpec(
        "Spot1",
        "White",
        SpotW,
        strokeWidthPt = 0.0,
        overprint = true,
        chokeMm = 0.15
      ),
      SpecialInkRole.Varnish -> SpotLayerSpec("Spot2", "Varnish", SpotV, strokeWidthPt = 0.0, overprint = true)
    ),
    marks = ProductionMarks(),
    supportsCutPaths = true
  )

  val SummaGoSignSplit: ProductionProfile = ProductionProfile(
    id = ProductionProfileId.unsafe("rip-gosign-split"),
    name = "Summa GoSign (Split Print + Cut)",
    description =
      "Produces two box-matched PDFs: a clean CMYK Print PDF for the printer RIP and a vector Cut PDF with GoSign OCG layers (Kiss-cut, Thru-cut).",
    ripProvider = RipProvider.GoSign,
    packaging = OutputPackaging.SeparatePrintAndCut,
    pdfStandard = PdfStandard.PdfX4,
    colorProfile = ColorProfile.Fogra51,
    cutMappings = SummaGoSignCombined.cutMappings,
    specialInkMappings = SummaGoSignCombined.specialInkMappings,
    marks = ProductionMarks(),
    supportsCutPaths = true
  )

  val RolandVersaWorks: ProductionProfile = ProductionProfile(
    id = ProductionProfileId.unsafe("rip-versaworks"),
    name = "Roland VersaWorks (Print + Cut)",
    description =
      "Combined PDF/X-4 using Roland VersaWorks spot names (CutContour, PerfCutContour, RDG_WHITE, RDG_GLOSS).",
    ripProvider = RipProvider.VersaWorks,
    packaging = OutputPackaging.CombinedPdf,
    pdfStandard = PdfStandard.PdfX4,
    colorProfile = ColorProfile.Fogra51,
    cutMappings = Map(
      CutRole.KissCut    -> SpotLayerSpec("CutContour", "CutContour", Magenta),
      CutRole.ThruCut    -> SpotLayerSpec("PerfCutContour", "PerfCutContour", Cyan),
      CutRole.BackingCut -> SpotLayerSpec("PerfCutContour", "PerfCutContour", Cyan),
      CutRole.PerfCut    -> SpotLayerSpec("PerfCutContour", "PerfCutContour", Orange),
      CutRole.Crease     -> SpotLayerSpec("Crease", "Crease", Green)
    ),
    specialInkMappings = Map(
      SpecialInkRole.White -> SpotLayerSpec(
        "RDG_WHITE",
        "RDG_WHITE",
        SpotW,
        strokeWidthPt = 0.0,
        overprint = true,
        chokeMm = 0.15
      ),
      SpecialInkRole.Varnish -> SpotLayerSpec("RDG_GLOSS", "RDG_GLOSS", SpotV, strokeWidthPt = 0.0, overprint = true),
      SpecialInkRole.Primer  -> SpotLayerSpec("RDG_PRIMER", "RDG_PRIMER", Violet, strokeWidthPt = 0.0, overprint = true)
    ),
    marks = ProductionMarks(),
    supportsCutPaths = true
  )

  val OnyxCaldera: ProductionProfile = ProductionProfile(
    id = ProductionProfileId.unsafe("rip-onyx-caldera"),
    name = "Onyx / Caldera (Print + Cut)",
    description =
      "Combined PDF/X-4 with CutContour / Thru-cut / Kiss-cut spot colors and OCG layers for large-format RIP workflows.",
    ripProvider = RipProvider.OnyxCaldera,
    packaging = OutputPackaging.CombinedPdf,
    pdfStandard = PdfStandard.PdfX4,
    colorProfile = ColorProfile.Fogra51,
    cutMappings = Map(
      CutRole.KissCut    -> SpotLayerSpec("CutContour", "Kiss-cut", Magenta),
      CutRole.ThruCut    -> SpotLayerSpec("Thru-cut", "Thru-cut", Cyan),
      CutRole.BackingCut -> SpotLayerSpec("Thru-cut", "Thru-cut", Cyan),
      CutRole.PerfCut    -> SpotLayerSpec("PerfCut", "PerfCut", Orange),
      CutRole.Crease     -> SpotLayerSpec("Crease", "Crease", Green)
    ),
    specialInkMappings = Map(
      SpecialInkRole.White -> SpotLayerSpec(
        "Spot1",
        "White",
        SpotW,
        strokeWidthPt = 0.0,
        overprint = true,
        chokeMm = 0.15
      ),
      SpecialInkRole.Varnish -> SpotLayerSpec("Spot2", "Varnish", SpotV, strokeWidthPt = 0.0, overprint = true)
    ),
    marks = ProductionMarks(),
    supportsCutPaths = true
  )

  val all: List[ProductionProfile] = List(
    GenericPressPdfX4,
    MimakiRasterLink,
    SummaGoSignCombined,
    SummaGoSignSplit,
    RolandVersaWorks,
    OnyxCaldera
  )

  def find(id: ProductionProfileId): Option[ProductionProfile] =
    all.find(_.id == id)

  /** Picks the default manufacturing profile for a design document (cut-enabled products → Mimaki RasterLink;
    * rectangular print products → Press PDF/X-4). Staff can always re-generate with any other RIP profile.
    */
  def recommendFor(doc: DesignDocument): ProductionProfile =
    if doc.format.cut.isDefined then MimakiRasterLink else GenericPressPdfX4

// ── Generated Production Outputs (Backoffice-Only) ──────────────────────────

enum ProductionFileRole(val fileSlug: String) derives CanEqual:
  case Combined extends ProductionFileRole("combined")
  case Print    extends ProductionFileRole("print")
  case Cut      extends ProductionFileRole("cut")

final case class ProductionFile(
    role: ProductionFileRole,
    fileName: NonEmptyString,
    blobKey: BlobKey,
    format: FileFormat,
    size: ByteSize,
    sha256: Sha256Digest
) derives CanEqual

enum ProductionOutputStatus derives CanEqual:
  case Queued
  case Generating
  case Ready
  case Failed(reason: String)

/** One backoffice-only manufacturing export generated from a frozen [[DesignSnapshot]] for a [[ProductionProfile]]. */
final case class ProductionOutput(
    id: ProductionOutputId,
    snapshotId: DesignSnapshotId,
    orderId: OrderId,
    lineIndex: Int,
    componentKey: ComponentKey,
    artworkId: ArtworkId,
    profileId: ProductionProfileId,
    profileName: String,
    ripProvider: RipProvider,
    packaging: OutputPackaging,
    status: ProductionOutputStatus,
    files: List[ProductionFile],
    requestedBy: Option[EmployeeId],
    createdAt: Instant,
    completedAt: Option[Instant],
    includeWhiteUnderprint: Boolean = false
) derives CanEqual

/** Outcome summary of one background manufacturing-PDF queue drain cycle. */
final case class ProductionDispatchReport(
    processed: Int,
    ready: Int,
    failed: Int
) derives CanEqual

// ── Outbound PDF Renderer Port (Part 2 plugs in the real engine here) ───────

final case class RenderProductionPdfRequest(
    snapshot: DesignSnapshot,
    profile: ProductionProfile,
    assets: Map[AssetId, DesignAssetRecord],
    includeWhiteUnderprint: Boolean = false
)

final case class RenderedPdfFile(
    role: ProductionFileRole,
    fileName: NonEmptyString,
    bytes: fs2.Chunk[Byte]
)

/** Outbound port for generating manufacturing PDFs from a frozen [[DesignSnapshot]] and [[ProductionProfile]].
  *
  * Part 1 ships [[StubPdfRenderer]] (produces minimal valid PDF files carrying metadata for end-to-end flow
  * verification). Part 2 adds the JVM-only production adapter (`modules/design/02-o-pdf`) using Headless Chromium,
  * Ghostscript (CMYK/ICC), and Apache PDFBox (boxes, OCG layers, `/Separation` spot cut contours, white choke).
  */
trait PdfRenderer:
  def render(req: RenderProductionPdfRequest): EitherT[IO, String, List[RenderedPdfFile]]

/** Minimal cross-platform PDF 1.4 stub renderer for Part 1 flow verification and tests. */
object StubPdfRenderer extends PdfRenderer:
  private def sanitizePdfText(raw: String): String =
    raw.map(c => if c >= 32 && c <= 126 && c != '(' && c != ')' && c != '\\' then c else ' ')

  private def sanitizeSlug(raw: String): String =
    val s = raw.trim.toLowerCase.replaceAll("[^a-z0-9._-]+", "-").stripPrefix("-").stripSuffix("-")
    if s.isEmpty then "design" else s.take(48)

  private def minimalPdf(
      title: String,
      lines: List[String],
      trimWidthMm: Double,
      trimHeightMm: Double,
      bleedMm: Double
  ): fs2.Chunk[Byte] =
    val wPt    = math.max(72.0, Units.mmToPt(trimWidthMm + 2 * bleedMm))
    val hPt    = math.max(72.0, Units.mmToPt(trimHeightMm + 2 * bleedMm))
    val stream =
      val body = lines.zipWithIndex
        .map { case (line, idx) =>
          val y = math.max(18.0, hPt - 28.0 - idx * 14.0)
          f"BT /F1 9 Tf 18 $y%.2f Td (${sanitizePdfText(line)}) Tj ET"
        }
        .mkString("\n")
      body.getBytes("ISO-8859-1")

    val buf = new StringBuilder
    buf.append("%PDF-1.4\n")
    buf.append(s"% PrintCraft Stub Manufacturing PDF (${sanitizePdfText(title)})\n")
    val offsets = scala.collection.mutable.ArrayBuffer.empty[Int]

    def addObj(id: Int, content: String): Unit =
      offsets += buf.length
      buf.append(s"$id 0 obj\n$content\nendobj\n")

    addObj(1, "<< /Type /Catalog /Pages 2 0 R >>")
    addObj(2, "<< /Type /Pages /Kids [3 0 R] /Count 1 >>")
    addObj(
      3,
      f"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $wPt%.2f $hPt%.2f] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>"
    )
    addObj(4, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>")
    addObj(5, s"<< /Length ${stream.length} >>\nstream\n${new String(stream, "ISO-8859-1")}\nendstream")

    val xrefStart = buf.length
    buf.append(s"xref\n0 ${offsets.size + 1}\n")
    buf.append("0000000000 65535 f \n")
    offsets.foreach(off => buf.append(f"$off%010d 00000 n \n"))
    buf.append(s"trailer\n<< /Size ${offsets.size + 1} /Root 1 0 R >>\nstartxref\n$xrefStart\n%%EOF\n")
    fs2.Chunk.array(buf.toString.getBytes("ISO-8859-1"))

  override def render(req: RenderProductionPdfRequest): EitherT[IO, String, List[RenderedPdfFile]] =
    val doc     = req.snapshot.document
    val fmt     = doc.format
    val base    = s"${req.snapshot.orderId.value}-${sanitizeSlug(req.snapshot.name)}-${req.profile.id.value}"
    val cutInfo = fmt.cut match
      case Some(c) =>
        val role = c.kind match
          case CutKind.ThruCut => CutRole.ThruCut
          case CutKind.KissCut => CutRole.KissCut
        val mapped = req.profile.cutMappings.get(role).map(s => s"${s.spotColorName}/${s.layerName}").getOrElse("none")
        s"Cut: ${c.kind} -> $mapped"
      case None => "Cut: none"
    val commonLines = List(
      s"Snapshot: ${req.snapshot.id.value} (design ${req.snapshot.designId.value} r${req.snapshot.sourceRevision})",
      s"Order: ${req.snapshot.orderId.value} line ${req.snapshot.lineIndex + 1} (${req.snapshot.componentKey.value})",
      s"Profile: ${req.profile.name} [${req.profile.ripProvider}]",
      f"Trim: ${fmt.trimWidthMm}%.1fx${fmt.trimHeightMm}%.1f mm, Bleed: ${fmt.bleedMm}%.1f mm, Pages: ${doc.pages.size}",
      s"Assets: ${req.assets.size}, White underprint: ${req.includeWhiteUnderprint}",
      cutInfo
    )
    val roles: List[ProductionFileRole] = req.profile.packaging match
      case OutputPackaging.CombinedPdf         => List(ProductionFileRole.Combined)
      case OutputPackaging.SeparatePrintAndCut => List(ProductionFileRole.Print, ProductionFileRole.Cut)
      case OutputPackaging.PrintOnly           => List(ProductionFileRole.Print)
      case OutputPackaging.CutOnly             => List(ProductionFileRole.Cut)

    Effects.pure(roles.map { role =>
      val suffix = if roles.size == 1 then "" else s"-${role.fileSlug}"
      val name   = NonEmptyString.unsafe(s"$base$suffix.pdf")
      val bytes  = minimalPdf(
        s"${req.profile.name} (${role.fileSlug})",
        s"Role: ${role.fileSlug.toUpperCase}" :: commonLines,
        fmt.trimWidthMm,
        fmt.trimHeightMm,
        fmt.bleedMm
      )
      RenderedPdfFile(role, name, bytes)
    })
