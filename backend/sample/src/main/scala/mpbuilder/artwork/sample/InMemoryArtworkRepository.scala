package mpbuilder.artwork.sample

import mpbuilder.artwork.*
import mpbuilder.artwork.core.{ArtworkRepository, ArtworkServiceLive, ArtworkSubmission, StagedUploadRepository}
import mpbuilder.shared.*
import kyo.*

import java.nio.charset.StandardCharsets
import java.time.Instant

final class InMemoryArtworkRepository(
    ref: AtomicRef[Map[ArtworkId, ArtworkSubmission]]
) extends ArtworkRepository:

  override def findById(id: ArtworkId): Option[ArtworkSubmission] < Async =
    ref.get.map(_.get(id))

  override def findByOwner(owner: ArtworkOwner): List[ArtworkSubmission] < Async =
    ref.get.map(_.values.filter(_.owner == owner).toList)

  override def save(submission: ArtworkSubmission): Unit < Async =
    ref.update(_ + (submission.id -> submission))

  override def delete(id: ArtworkId): Unit < Async =
    ref.update(_ - id)

  def listAll: List[ArtworkSubmissionView] < Async =
    ref.get.map(_.values.map(_.toView).toList)

object ArtworkSampleWiring:

  private val baseInstant = Instant.ofEpochMilli(1740000000000L)

  /** One demo file: its bytes and where they are stored. */
  private final case class SeedFile(stored: StoredFile, bytes: Array[Byte])

  private object SeedFile:
    def apply(key: String, format: FileFormat, bytes: Array[Byte]): SeedFile =
      SeedFile(
        StoredFile(BlobKey.unsafe(key), format, ByteSize.fromBytes(bytes.length.toLong), Sha256.digest(bytes)),
        bytes
      )

  /** A demo artwork and the stored files its revisions reference. */
  private final case class SeedArtwork(submission: ArtworkSubmission, files: List[SeedFile])

  /** Description of one demo artwork; its files are generated from it, so every fixture is real, verifiable bytes. */
  private final case class DemoProof(
      id: String,
      orderId: String,
      fileName: String,
      title: String,
      subtitle: String,
      accentHex: String,
      widthMm: Int,
      heightMm: Int,
      dpi: Int,
      colorSpace: ColorSpace,
      bleedMm: Int,
      pageCount: Int
  ):
    def files: (SeedFile, SeedFile) =
      val folder = s"artwork/$id"
      (
        SeedFile(s"$folder/r1-original.pdf", FileFormat.Pdf, demoPdf(this)),
        SeedFile(s"$folder/r1-preview.svg", FileFormat.Svg, proofSvg(this).getBytes(StandardCharsets.UTF_8))
      )

  /** A self-contained SVG print proof (crop marks, bleed frame, trim box and spec metadata), used as the preview. */
  private def proofSvg(p: DemoProof): String =
    def esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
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
       |  <rect x="64" y="54" width="512" height="72" fill="${p.accentHex}"/>
       |  <text x="92" y="96" font-family="system-ui,-apple-system,sans-serif" font-size="22" font-weight="700" fill="#FFFFFF">${esc(
        p.title
      )}</text>
       |  <text x="92" y="158" font-family="system-ui,-apple-system,sans-serif" font-size="15" font-weight="600" fill="#1E293B">${esc(
        p.subtitle
      )}</text>
       |  <rect x="92" y="184" width="456" height="84" rx="8" fill="#F8FAFC" stroke="#E2E8F0"/>
       |  <text x="112" y="214" font-family="monospace" font-size="13" fill="#334155">TRIM: ${p.widthMm} × ${p.heightMm} mm   |   BLEED: ${p.bleedMm} mm</text>
       |  <text x="112" y="242" font-family="monospace" font-size="13" fill="#334155">RESOLUTION: ${p.dpi} DPI   |   COLOR: ${p.colorSpace}</text>
       |  <rect x="92" y="294" width="44" height="16" rx="3" fill="#00AEEF"/>
       |  <rect x="142" y="294" width="44" height="16" rx="3" fill="#EC008C"/>
       |  <rect x="192" y="294" width="44" height="16" rx="3" fill="#FFF200" stroke="#CBD5E1"/>
       |  <rect x="242" y="294" width="44" height="16" rx="3" fill="#111827"/>
       |  <text x="92" y="338" font-family="system-ui,-apple-system,sans-serif" font-size="11" fill="#64748B">PRINTCRAFT DEMO PROOF · TRIM BOX (SOLID) / BLEED (DASHED)</text>
       |</svg>""".stripMargin

  /** A minimal valid one-page PDF (Helvetica text on a page of the trim size) standing in for the print file. */
  private def demoPdf(p: DemoProof): Array[Byte] =
    def pt(mm: Int): Long = math.round(mm * 72.0 / 25.4)
    def ascii(s: String)  =
      s.map(c => if c >= ' ' && c <= '~' then c else '?').replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")
    val (w, h) = (pt(p.widthMm), pt(p.heightMm))
    val size   = math.max(6L, w / 24)
    val lines  = List(
      p.title,
      p.fileName,
      s"${p.widthMm} x ${p.heightMm} mm, ${p.dpi} DPI, ${p.colorSpace}, bleed ${p.bleedMm} mm"
    )
    val content = lines.zipWithIndex
      .map((line, i) => s"BT /F1 $size Tf ${size * 2} ${h - size * (3 + 2 * i)} Td (${ascii(line)}) Tj ET")
      .mkString("\n")
    val objects = List(
      "<< /Type /Catalog /Pages 2 0 R >>",
      "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
      s"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $w $h] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>",
      "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
      s"<< /Length ${content.length} >>\nstream\n$content\nendstream"
    )
    val header = "%PDF-1.4\n"
    // Every byte is ASCII, so string lengths are byte offsets.
    val (body, offsets) = objects.zipWithIndex.foldLeft((header, Vector.empty[Int])) { case ((acc, offs), (obj, i)) =>
      (acc + s"${i + 1} 0 obj\n$obj\nendobj\n", offs :+ acc.length)
    }
    val xref =
      s"xref\n0 ${objects.size + 1}\n0000000000 65535 f \n" + offsets.map(o => f"$o%010d 00000 n \n").mkString
    val trailer = s"trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n${body.length}\n%%EOF\n"
    (body + xref + trailer).getBytes(StandardCharsets.US_ASCII)

  private def seed(
      proof: DemoProof,
      requirement: PreflightRequirement,
      uploadedAt: Instant,
      hasUnflattenedTransparency: Boolean = false
  )(review: ArtworkSubmission => Either[ArtworkError, ArtworkSubmission]): SeedArtwork =
    val (original, preview) = proof.files
    val trim                = Dimension2D(PositiveMm.unsafe(proof.widthMm), PositiveMm.unsafe(proof.heightMm))
    val submission          = ArtworkSubmission
      .create(
        id = ArtworkId.unsafe(proof.id),
        owner = ArtworkOwner.OrderLineRef(OrderId.unsafe(proof.orderId), 0),
        componentKey = ComponentKey.Main,
        file = AssetFileMetadata(NonEmptyString.unsafe(proof.fileName), original.stored, Some(preview.stored)),
        specs = ExtractedFileSpecs(
          resolutionDpi = proof.dpi,
          trimSize = trim,
          bleed = NonNegativeMm.unsafe(proof.bleedMm),
          colorSpace = proof.colorSpace,
          pageCount = proof.pageCount,
          fontsEmbedded = true,
          hasUnflattenedTransparency = hasUnflattenedTransparency
        ),
        requirement = Some(requirement),
        now = uploadedAt
      )
      .flatMap(review)
      .fold(e => throw new IllegalStateException(s"Invalid demo artwork '${proof.id}': ${e.message}"), identity)
    SeedArtwork(submission, List(original, preview))

  private def requirement(widthMm: Int, heightMm: Int, minDpi: Int, pages: Int) = PreflightRequirement(
    expectedTrimSize = Dimension2D(PositiveMm.unsafe(widthMm), PositiveMm.unsafe(heightMm)),
    requiredBleed = NonNegativeMm.unsafe(3),
    minResolutionDpi = minDpi,
    expectedPageCount = Some(pages)
  )

  private val prepress = EmployeeId.unsafe("emp-prepress")

  /** The demo artworks attached to the seeded demo orders, with the files they reference. */
  private lazy val demoArtworks: List[SeedArtwork] = List(
    seed(
      DemoProof(
        "art-seed-0901",
        "ord-seed-0901",
        "dvorak-business-cards-v1.pdf",
        "Dvořák Business Cards",
        "dvorak-business-cards-v1.pdf · 2 pages",
        "#4F46E5",
        90,
        50,
        240,
        ColorSpace.RGB,
        3,
        2
      ),
      requirement(90, 50, 300, 2),
      baseInstant
    )(Right(_)),
    seed(
      DemoProof(
        "art-seed-0902",
        "ord-seed-0902",
        "printshoppro-a5-flyers-spring.pdf",
        "Spring Promo Flyers A5",
        "printshoppro-a5-flyers-spring.pdf · Low DPI & Bleed",
        "#D97706",
        148,
        210,
        180,
        ColorSpace.RGB,
        1,
        2
      ),
      requirement(148, 210, 300, 2),
      baseInstant.plusSeconds(3600),
      hasUnflattenedTransparency = true
    )(_.requestChanges(NonEmptyString.unsafe("Please re-export at 300 DPI with 3 mm bleed and CMYK color profile."))),
    seed(
      DemoProof(
        "art-seed-0903",
        "ord-seed-0903",
        "megacorp-brochure-final-cmyk.pdf",
        "MegaCorp Product Brochure",
        "megacorp-brochure-final-cmyk.pdf · Approved Press-Ready",
        "#059669",
        210,
        297,
        300,
        ColorSpace.CMYK,
        3,
        4
      ),
      requirement(210, 297, 300, 4),
      baseInstant.plusSeconds(7200)
    )(_.approve(prepress, overrideFailures = false, baseInstant.plusSeconds(9000))),
    seed(
      DemoProof(
        "art-seed-0904",
        "ord-seed-0904",
        "graphicdesign-rollups-cmyk.pdf",
        "GraphicDesign Roll-up Banner",
        "graphicdesign-rollups-cmyk.pdf · Approved Large Format",
        "#0284C7",
        850,
        2000,
        300,
        ColorSpace.CMYK,
        5,
        1
      ),
      requirement(850, 2000, 150, 1),
      baseInstant.plusSeconds(10800)
    )(_.approve(prepress, overrideFailures = false, baseInstant.plusSeconds(12000)))
  )

  /** The demo artwork submissions (pure fixtures); their files are written by [[seedFiles]]. */
  private[artwork] def seedArtworks: Map[ArtworkId, ArtworkSubmission] =
    demoArtworks.map(a => a.submission.id -> a.submission).toMap

  /** Writes the files the demo artworks reference into `blobs` (idempotent: same keys, same bytes). */
  def seedFiles(blobs: BlobStorage)(using Frame): Unit < (Async & Abort[BlobError]) =
    Kyo.foreachDiscard(demoArtworks.flatMap(_.files)) { f =>
      blobs.put(f.stored.key, f.stored.format.mediaType, BlobStorage.streamOf(f.bytes)).unit
    }

  def repository(seedSampleArtworks: Boolean = true): InMemoryArtworkRepository < Sync =
    val init = if seedSampleArtworks then seedArtworks else Map.empty[ArtworkId, ArtworkSubmission]
    AtomicRef.init(init).map(new InMemoryArtworkRepository(_))

  /** In-memory `ArtworkService` over `blobs`; with `seedSampleArtworks` the demo artworks and their files are seeded.
    * Bytes always travel through the API here (no direct uploads).
    */
  def service(
      eventBus: EventBus,
      blobs: BlobStorage,
      policy: ArtworkStoragePolicy,
      seedSampleArtworks: Boolean = true
  )(using Frame): ArtworkService < (Async & Abort[BlobError]) =
    for
      _       <- Effects.when(seedSampleArtworks)(seedFiles(blobs))
      repo    <- repository(seedSampleArtworks)
      uploads <- StagedUploadRepository.inMemory
    yield ArtworkServiceLive.make(repo, uploads, eventBus, blobs, policy, directUploads = None)
