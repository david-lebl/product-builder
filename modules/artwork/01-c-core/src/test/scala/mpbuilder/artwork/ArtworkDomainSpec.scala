package mpbuilder.artwork

import mpbuilder.artwork.core.*
import mpbuilder.shared.*
import mpbuilder.testkit.*

import java.time.Instant
import java.util.concurrent.atomic.AtomicReference
import scala.concurrent.duration.*
import scala.util.Try

class ArtworkDomainSpec extends OxSpec:

  private val now = Instant.parse("2026-03-10T10:00:00Z")

  private val a5Req = PreflightRequirement(
    expectedTrimSize = Dimension2D.A5,
    dimensionToleranceMm = NonNegativeMm.unsafe(1),
    requiredBleed = NonNegativeMm.unsafe(3),
    minResolutionDpi = 300,
    expectedPageCount = Some(2),
    requireEmbeddedFonts = true
  )

  private val badSpecs = ExtractedFileSpecs(
    resolutionDpi = 120,         // FAIL (< 200)
    trimSize = Dimension2D.A4,   // FAIL (expected A5)
    bleed = NonNegativeMm.zero,  // FAIL (< 3mm)
    colorSpace = ColorSpace.RGB, // WARNING
    pageCount = 1,               // FAIL (expected 2)
    fontsEmbedded = false        // FAIL
  )

  private val goodSpecs = ExtractedFileSpecs(
    resolutionDpi = 300,
    trimSize = Dimension2D.A5.rotated, // rotated A5 still matches!
    bleed = NonNegativeMm.unsafe(3),
    colorSpace = ColorSpace.CMYK,
    pageCount = 2,
    fontsEmbedded = true
  )

  // ── Files ────────────────────────────────────────────────────────────────────

  private def utf8(s: String): Array[Byte]           = s.getBytes("UTF-8")
  private def sizeOf(bytes: Array[Byte]): ByteSize   = ByteSize.fromBytes(bytes.length.toLong)
  private def key(raw: String): BlobKey              = BlobKey.unsafe(raw)
  private def stagingKey(id: UploadId): BlobKey      = key(s"staging/${id.value}")
  private def partKey(id: UploadId, n: Int): BlobKey = key(s"staging/${id.value}.part$n")
  private def part(n: Int): PartNumber               = PartNumber(n).toOption.get

  private val pdf  = utf8("%PDF-1.7\n" + "x" * 5000 + "\n%%EOF")
  private val png  = Array(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a).map(_.toByte) ++ Array.fill[Byte](200)(1)
  private val html = utf8("<html><script>alert(1)</script></html>")

  private val guest = UploadOwner.Shopper(Shopper.Guest(GuestId.unsafe("guest-1")))
  private val other = UploadOwner.Shopper(Shopper.Guest(GuestId.unsafe("guest-2")))
  private val staff = UploadOwner.Staff(EmployeeId.unsafe("emp-prepress"))

  // ── Test adapters ────────────────────────────────────────────────────────────

  private def inMemoryRepo(failSaves: Boolean): ArtworkRepository =
    val ref = new AtomicReference(Map.empty[ArtworkId, ArtworkSubmission])
    new ArtworkRepository:
      override def findById(id: ArtworkId): Option[ArtworkSubmission] =
        ref.get().get(id)
      override def save(submission: ArtworkSubmission): Unit =
        if failSaves then throw new IllegalStateException("database down")
        else ref.update(_ + (submission.id -> submission))
      override def delete(id: ArtworkId): Unit =
        ref.update(_ - id)
      override def findByOwner(owner: ArtworkOwner): List[ArtworkSubmission] =
        ref.get().values.filter(_.owner == owner).toList.sortBy(_.id.value)

  /** A store that runs `beforePut` before every `put` and `afterOpen` after every `open` (to interleave a
    * "concurrent" request or a client at exactly that point), and counts the opens.
    */
  private final class HookedBlobs(
      underlying: BlobStorage,
      opens: AtomicReference[Int],
      beforePut: BlobKey => Unit,
      afterOpen: BlobKey => Unit
  ) extends BlobStorage:
    def put(key: BlobKey, contentType: MediaType, body: ByteStream): Either[BlobError, BlobInfo] =
      beforePut(key)
      underlying.put(key, contentType, body)
    def stat(key: BlobKey): Either[BlobError, Option[BlobInfo]]    = underlying.stat(key)
    def open(key: BlobKey): Either[BlobError, Option[BlobContent]] =
      opens.update(_ + 1)
      val opened = underlying.open(key)
      opened.foreach(_ => afterOpen(key))
      opened
    def copy(from: BlobKey, to: BlobKey): Either[BlobError, BlobInfo]                         = underlying.copy(from, to)
    def move(from: BlobKey, to: BlobKey, contentType: MediaType): Either[BlobError, BlobInfo] =
      underlying.move(from, to, contentType)
    def delete(key: BlobKey): Either[BlobError, Unit] = underlying.delete(key)

  /** Presigns fake URLs; the test then plays the client by writing the bytes straight into the store. */
  private object FakeDirectUploads extends DirectUploads:
    override def presignUpload(key: BlobKey, size: ByteSize, expiresAt: Instant): Either[BlobError, PresignedRequest] =
      Right(
        PresignedRequest(
          TransferMethod.Put,
          s"https://store.example/${key.value}",
          Map("x-size" -> size.toBytes.toString),
          expiresAt
        )
      )

  private final case class Env(
      svc: ArtworkService,
      bus: EventBus,
      blobs: BlobStorage,
      uploads: StagedUploadRepository,
      /** How often the service opened a stored object. */
      opens: AtomicReference[Int]
  )

  private def env(
      policy: ArtworkStoragePolicy = ArtworkStoragePolicy.default,
      direct: Option[DirectUploads] = None,
      failSaves: Boolean = false,
      beforePut: (StagedUploadRepository, BlobStorage) => BlobKey => Unit = (_, _) => _ => (),
      afterOpen: (StagedUploadRepository, BlobStorage) => BlobKey => Unit = (_, _) => _ => ()
  ): Env =
    val bus     = EventBus.init()
    val repo    = inMemoryRepo(failSaves)
    val uploads = StagedUploadRepository.inMemory
    val store   = BlobStorage.inMemory()
    val opens   = new AtomicReference(0)
    val blobs   = HookedBlobs(store, opens, beforePut(uploads, store), afterOpen(uploads, store))
    Env(ArtworkServiceLive.make(repo, uploads, bus, blobs, policy, direct), bus, store, uploads, opens)

  private def begin(
      e: Env,
      bytes: Array[Byte],
      owner: UploadOwner = guest,
      purpose: UploadPurpose = UploadPurpose.Original,
      uploader: Uploader = Uploader.Standard
  ): Either[ArtworkError, UploadTicket] =
    e.svc.beginUpload(BeginUploadCmd(owner, purpose, NonEmptyString.unsafe("flyer.pdf"), sizeOf(bytes), uploader))

  /** The parts `ticket`'s bytes are sent through the API in. */
  private def partsOf(ticket: UploadTicket): UploadParts = ticket.target match
    case UploadTarget.ThroughApi(partSize) => UploadParts(ticket.size, partSize)
    case UploadTarget.Direct(_)            => throw new IllegalStateException("not a through-API upload")

  /** Part `n` of `bytes` as `ticket`'s parts slice it. */
  private def partBytes(ticket: UploadTicket, bytes: Array[Byte], n: Int): Array[Byte] =
    val parts  = partsOf(ticket)
    val offset = parts.offsetOf(part(n)).toInt
    bytes.slice(offset, offset + parts.partSize.toBytes.toInt)

  private def sendPart(e: Env, ticket: UploadTicket, bytes: Array[Byte], n: Int, owner: UploadOwner = guest) =
    e.svc.receiveUpload(ticket.id, owner, part(n), BlobStorage.streamOf(partBytes(ticket, bytes, n)))

  /** Sends every part of `bytes` through the API, in order. */
  private def sendAll(
      e: Env,
      ticket: UploadTicket,
      bytes: Array[Byte],
      owner: UploadOwner = guest
  ): Either[ArtworkError, ReceivedUpload] =
    Effects.traverse(partsOf(ticket).all)(n => sendPart(e, ticket, bytes, n.value, owner)).map(_.last).map {
      case UploadProgress.Complete(received) => received
      case other                             => throw new IllegalStateException(s"incomplete upload: $other")
    }

  /** Begins an upload and sends its bytes through the API. */
  private def stage(
      e: Env,
      bytes: Array[Byte] = pdf,
      owner: UploadOwner = guest,
      purpose: UploadPurpose = UploadPurpose.Original
  ): Either[ArtworkError, UploadId] =
    begin(e, bytes, owner, purpose).flatMap(t => sendAll(e, t, bytes, owner).map(_ => t.id))

  /** Parts of 4 KiB (the least that still holds a whole format sniff). */
  private val smallParts = ArtworkStoragePolicy.default.copy(uploadPartSize = FileFormat.SniffBytes.bytes)
  private val partSize   = FileFormat.SniffBytes

  /** A PDF of three parts (two full ones and a 1000-byte rest). */
  private val pdf3 = utf8("%PDF-1.7\n" + "y" * (2 * partSize + 1000 - 15) + "\n%%EOF")

  private def uploadCmd(id: ArtworkId, owner: ArtworkOwner, file: FileUpload, specs: ExtractedFileSpecs = goodSpecs) =
    UploadArtworkCmd(id, owner, ComponentKey.Main, file, specs, Some(a5Req), Uploader.Standard, guest)

  private def revisionCmd(id: ArtworkId, file: FileUpload, uploader: Uploader = Uploader.Standard) =
    UploadRevisionCmd(id, file, goodSpecs, Some(a5Req), uploader, guest)

  /** Stages a PDF and uploads it as a new artwork. */
  private def uploadPdf(e: Env, id: ArtworkId, owner: ArtworkOwner, specs: ExtractedFileSpecs = goodSpecs) =
    stage(e).flatMap(u => e.svc.upload(uploadCmd(id, owner, FileUpload(u), specs)))

  private def revisePdf(e: Env, id: ArtworkId, uploader: Uploader = Uploader.Standard) =
    stage(e).flatMap(u => e.svc.uploadRevision(revisionCmd(id, FileUpload(u), uploader)))

  private val orderLine = ArtworkOwner.OrderLineRef(OrderId.unsafe("ord-1"), lineIndex = 0)
  private val draft     = ArtworkOwner.Draft(Shopper.Guest(GuestId.unsafe("guest-1")))

  "ArtworkDomainSpec" - {
    "PreflightEvaluator catches low DPI, missing bleed, wrong trim size, wrong page count, unembedded fonts, and passes rotated match" in {
      val badReport  = PreflightEvaluator.evaluate(badSpecs, a5Req, now)
      val goodReport = PreflightEvaluator.evaluate(goodSpecs, a5Req, now)
      assert(badReport.hasFailures)
      assert(badReport.checks.count(_.outcome.isInstanceOf[CheckOutcome.Failed]) == 5)
      assert(goodReport.isCleanPass)
      assert(!goodReport.hasFailures)
    }

    "approval is blocked on failed preflight unless overridden, and revision upload preserves immutable history" in {
      val artId     = ArtworkId.unsafe("art-1")
      val opId      = EmployeeId.unsafe("emp-prepress")
      val e         = env()
      val queue     = autoClose(e.bus.subscribe())
      val v1        = uploadPdf(e, artId, orderLine, badSpecs).orDieAny
      val blockAppr = e.svc.approve(artId, opId, overrideWarningsOrFailures = false)
      val chg       = e.svc.requestChanges(artId, NonEmptyString.unsafe("Please add 3mm bleed and embed fonts")).orDieAny
      val v2        = revisePdf(e, artId).orDieAny
      val approved  = e.svc.approve(artId, opId).orDieAny
      val noMoreRev = revisePdf(e, artId)
      val events    = queue.drain()
      assert(v1.status == ArtworkStatus.PreflightFailed)
      assert(blockAppr == Left(ArtworkError.CannotApproveFailedPreflight(artId)))
      assert(chg.status.isInstanceOf[ArtworkStatus.ChangesRequested])
      assert(v2.status == ArtworkStatus.PreflightPassed)
      assert(v2.revisionCount == 2 && v2.allRevisions.map(_.revisionNumber) == List(1, 2))
      assert(v2.createdAt == v1.latestRevision.uploadedAt)
      assert(approved.status.isInstanceOf[ArtworkStatus.OperatorApproved])
      assert(noMoreRev.left.exists(_.isInstanceOf[ArtworkError.AlreadyFinalized]))
      assert(events(0).isInstanceOf[ArtworkUploaded])
      assert(events(1).isInstanceOf[ArtworkChangesRequested])
      assert(events(2).isInstanceOf[ArtworkUploaded])
      assert(events(3).isInstanceOf[ArtworkApproved])
    }

    "requestChanges and reject announce distinct events carrying the component" in {
      val opId   = EmployeeId.unsafe("emp-prepress")
      val a1     = ArtworkId.unsafe("art-review-1")
      val a2     = ArtworkId.unsafe("art-review-2")
      val e      = env()
      val queue  = autoClose(e.bus.subscribe())
      val _      = uploadPdf(e, a1, orderLine).orDieAny
      val _      = uploadPdf(e, a2, orderLine).orDieAny
      val _      = e.svc.requestChanges(a1, NonEmptyString.unsafe("Add bleed")).orDieAny
      val _      = e.svc.reject(a2, opId, NonEmptyString.unsafe("Wrong product")).orDieAny
      val events = queue.drain()
      assert(
        events.collect { case e: ArtworkChangesRequested => (e.artworkId, e.componentKey, e.notes.value) } ==
          Vector((a1, ComponentKey.Main, "Add bleed"))
      )
      assert(
        events.collect { case e: ArtworkRejected => (e.artworkId, e.rejectedBy, e.reason.value) } ==
          Vector((a2, opId, "Wrong product"))
      )
    }

    "begin → receive → upload: verified file moves from staging to an unguessable artwork key" in {
      val id         = ArtworkId.unsafe("art-happy")
      val e          = env()
      val ticket     = begin(e, pdf).orDieAny
      val received   = sendAll(e, ticket, pdf).orDieAny
      val staged     = e.blobs.stat(stagingKey(ticket.id)).orDieAny
      val view       = e.svc.upload(uploadCmd(id, draft, FileUpload(ticket.id))).orDieAny
      val stored     = view.latestRevision.file.original
      val opened     = e.blobs.open(stored.key).orDieAny.get
      val finalBlob  = opened.info -> BlobStorage.collect(opened.body).orDieAny
      val stagedGone = e.blobs.stat(stagingKey(ticket.id)).orDieAny
      val record     = e.uploads.find(ticket.id)
      val again      = e.svc.upload(uploadCmd(ArtworkId.unsafe("art-again"), draft, FileUpload(ticket.id)))
      assert(
        ticket.target == UploadTarget.ThroughApi(
          ArtworkStoragePolicy.default.uploadPartSize
        ) && ticket.size == sizeOf(pdf)
      )
      assert(UploadId(ticket.id.value).isSuccess && ticket.id.value.length == 36)
      assert(ticket.expiresAt.isAfter(Instant.now().plusSeconds(23 * 3600)))
      assert(received.content == VerifiedContent(FileFormat.Pdf, sizeOf(pdf), Sha256.digest(pdf)))
      assert(staged.exists(_.contentType == MediaType.OctetStream))
      assert(view.latestRevision.file.fileName.value == "flyer.pdf" && view.latestRevision.file.preview.isEmpty)
      assert(
        stored == StoredFile(
          key(s"artwork/art-happy/r1-${ticket.id.value}"),
          FileFormat.Pdf,
          sizeOf(pdf),
          Sha256.digest(pdf)
        )
      )
      assert(view.latestRevision.file.previewOrOriginal == stored)
      val (info, bytes) = finalBlob
      assert(info.contentType == FileFormat.Pdf.mediaType && bytes.sameElements(pdf))
      assert(stagedGone.isEmpty && record.isEmpty)
      assert(again == Left(ArtworkError.UploadNotFound(ticket.id)))
    }

    "a preview upload is claimed alongside the original; purposes cannot be swapped" in {
      val e        = env()
      val original = stage(e).orDieAny
      val preview  = stage(e, png, purpose = UploadPurpose.Preview).orDieAny
      val swapped  = e.svc.upload(uploadCmd(ArtworkId.unsafe("art-swap"), draft, FileUpload(preview, Some(original))))
      val swapped2 = e.svc.upload(uploadCmd(ArtworkId.unsafe("art-swap"), draft, FileUpload(original, Some(original))))
      val view     = e.svc.upload(uploadCmd(ArtworkId.unsafe("art-prev"), draft, FileUpload(original, Some(preview)))).orDieAny
      val files    = view.latestRevision.file
      val stored   = files.storedFiles.map(f => e.blobs.stat(f.key).orDieAny)
      assert(swapped == Left(ArtworkError.UploadPurposeMismatch(preview, UploadPurpose.Original)))
      assert(swapped2 == Left(ArtworkError.UploadPurposeMismatch(original, UploadPurpose.Preview)))
      assert(files.preview.map(_.format).contains(FileFormat.Png))
      assert(files.previewOrOriginal.key == key(s"artwork/art-prev/r1-${preview.value}"))
      assert(stored.forall(_.isDefined))
    }

    "beginUpload refuses empty files and sizes over the uploader's limit for the purpose" in {
      val p                                                               = ArtworkStoragePolicy.default
      def cmd(size: ByteSize, purpose: UploadPurpose, uploader: Uploader) =
        BeginUploadCmd(guest, purpose, NonEmptyString.unsafe("f.pdf"), size, uploader)
      val e       = env()
      val empty   = e.svc.beginUpload(cmd(ByteSize.Zero, UploadPurpose.Original, Uploader.Standard))
      val tooBig  = e.svc.beginUpload(cmd(51.mib, UploadPurpose.Original, Uploader.Standard))
      val b2bOk   = e.svc.beginUpload(cmd(51.mib, UploadPurpose.Original, Uploader.B2b))
      val preview = e.svc.beginUpload(cmd(3.mib, UploadPurpose.Preview, Uploader.Staff))
      assert(empty == Left(ArtworkError.FileRejected(ContentRejection.Empty)))
      assert(tooBig == Left(ArtworkError.FileTooLarge(51.mib, p.standard.maxFileBytes)))
      assert(b2bOk.isRight)
      assert(preview == Left(ArtworkError.FileTooLarge(3.mib, p.maxPreviewBytes)))
    }

    "receiveUpload refuses other owners, wrong formats and size mismatches — and keeps nothing it refused" in {
      val first         = PartNumber.First
      val e             = env()
      val t             = begin(e, pdf).orDieAny
      val stranger      = e.svc.receiveUpload(t.id, other, first, BlobStorage.streamOf(pdf))
      val unknown       = e.svc.receiveUpload(UploadId.unsafe("upl_" + "0" * 32), guest, first, BlobStorage.streamOf(pdf))
      val shortBody     = e.svc.receiveUpload(t.id, guest, first, BlobStorage.streamOf(pdf.take(100)))
      val htmlTicket    = begin(e, html).orDieAny
      val htmlBody      = e.svc.receiveUpload(htmlTicket.id, guest, first, BlobStorage.streamOf(html))
      val noHtml        = List(stagingKey(htmlTicket.id), partKey(htmlTicket.id, 0)).map(e.blobs.stat(_).orDieAny)
      val noShort       = List(stagingKey(t.id), partKey(t.id, 0)).map(e.blobs.stat(_).orDieAny)
      val ok            = e.svc.receiveUpload(t.id, guest, first, BlobStorage.streamOf(pdf))
      val strangerAgain = e.svc.receiveUpload(t.id, other, first, BlobStorage.streamOf(pdf))
      val t2            = begin(e, pdf).orDieAny
      val notYet        = t2.id -> e.svc.upload(uploadCmd(ArtworkId.unsafe("art-early"), draft, FileUpload(t2.id)))
      assert(stranger == Left(ArtworkError.UploadNotFound(t.id)))
      assert(unknown.left.exists(_.isInstanceOf[ArtworkError.UploadNotFound]))
      assert(
        shortBody == Left(
          ArtworkError.FileRejected(ContentRejection.SizeMismatch(sizeOf(pdf), ByteSize.fromBytes(100)))
        )
      )
      assert(htmlBody.left.exists {
        case ArtworkError.FileRejected(_: ContentRejection.UnsupportedFormat) => true; case _ => false
      })
      assert(noHtml.forall(_.isEmpty) && noShort.forall(_.isEmpty))
      assert(ok.exists { case UploadProgress.Complete(r) => r.id == t.id; case _ => false })
      assert(strangerAgain == Left(ArtworkError.UploadNotFound(t.id)))
      assert(notYet._2 == Left(ArtworkError.UploadNotReceived(notYet._1)))
    }

    "expired uploads can be neither received nor claimed, and are purged with their bytes" in {
      val expiring   = ArtworkStoragePolicy.default.copy(uploadTtl = Duration.Zero)
      val e          = env(expiring, direct = Some(FakeDirectUploads))
      val t          = begin(e, pdf).orDieAny
      val receive    = e.svc.receiveUpload(t.id, guest, PartNumber.First, BlobStorage.streamOf(pdf))
      val _          = e.blobs.put(stagingKey(t.id), MediaType.OctetStream, BlobStorage.streamOf(pdf)).orDieAny
      val claim      = e.svc.upload(uploadCmd(ArtworkId.unsafe("art-late"), draft, FileUpload(t.id)))
      val fresh      = env()
      val liveId     = stage(fresh).orDieAny
      val livePurged = fresh.svc.purgeExpiredUploads
      val purged     = e.svc.purgeExpiredUploads
      val bytes      = e.blobs.stat(stagingKey(t.id)).orDieAny
      val record     = e.uploads.find(t.id)
      val liveKept   = fresh.uploads.find(liveId)
      assert(receive == Left(ArtworkError.UploadExpired(t.id)))
      assert(claim == Left(ArtworkError.UploadExpired(t.id)))
      assert(purged == 1 && bytes.isEmpty && record.isEmpty)
      assert(livePurged == 0 && liveKept.isDefined)
    }

    "only the owner may claim an upload; a claim refused by the aggregate leaves the upload claimable" in {
      val e        = env()
      val u        = stage(e).orDieAny
      val stolen   = e.svc.upload(uploadCmd(ArtworkId.unsafe("art-x"), draft, FileUpload(u)).copy(uploadedBy = other))
      val badIndex = e.svc.upload(uploadCmd(ArtworkId.unsafe("art-x"), draft, FileUpload(u)).copy(versionIndex = 0))
      val staged   = e.blobs.stat(stagingKey(u)).orDieAny
      val noFinal  = e.blobs.stat(key(s"artwork/art-x/r1-${u.value}")).orDieAny
      val claimed  = e.svc.upload(uploadCmd(ArtworkId.unsafe("art-x"), draft, FileUpload(u))).orDieAny
      assert(stolen == Left(ArtworkError.UploadNotFound(u)))
      assert(badIndex == Left(ArtworkError.InvalidVersionIndex(0)))
      assert(staged.isDefined && noFinal.isEmpty)
      assert(claimed.latestRevision.file.original.key == key(s"artwork/art-x/r1-${u.value}"))
    }

    "uploadRevision caps revisions per uploader tier (staff are not capped); a capped revision claims nothing" in {
      val id     = ArtworkId.unsafe("art-capped")
      val policy = ArtworkStoragePolicy.default.copy(standard =
        ArtworkStoragePolicy.default.standard.copy(maxRevisionsPerArtwork = 2)
      )
      val e      = env(policy)
      val _      = uploadPdf(e, id, orderLine).orDieAny
      val second = revisePdf(e, id).orDieAny
      val u3     = stage(e).orDieAny
      val third  = e.svc.uploadRevision(revisionCmd(id, FileUpload(u3)))
      val kept   = e.blobs.stat(stagingKey(u3)).orDieAny
      val record = e.uploads.find(u3)
      val staffR = e.svc.uploadRevision(revisionCmd(id, FileUpload(u3), Uploader.Staff)).orDieAny
      assert(second.revisionCount == 2)
      assert(third == Left(ArtworkError.TooManyRevisions(id, 2)))
      assert(kept.isDefined && record.isDefined)
      assert(staffR.revisionCount == 3)
      assert(staffR.latestRevision.file.original.key == key(s"artwork/art-capped/r3-${u3.value}"))
    }

    "when recording the submission fails, the bytes are moved back and the upload stays claimable" in {
      val e      = env(failSaves = true)
      val u      = stage(e).orDieAny
      val result = Try(e.svc.upload(uploadCmd(ArtworkId.unsafe("art-fail"), draft, FileUpload(u))))
      val moved  = e.blobs.stat(key(s"artwork/art-fail/r1-${u.value}")).orDieAny
      val back   = e.blobs.stat(stagingKey(u)).orDieAny
      val record = e.uploads.find(u)
      assert(result.failed.toOption.exists(_.isInstanceOf[IllegalStateException]))
      assert(moved.isEmpty && back.isDefined)
      assert(record.exists(_.state.isInstanceOf[StagedUploadState.Received]))
    }

    "reassignOwner (Draft -> OrderLine) and the deleteDraft guard; deleting a draft removes its files" in {
      val draftId1   = ArtworkId.unsafe("art-draft-1")
      val draftId2   = ArtworkId.unsafe("art-draft-2")
      val e          = env()
      val _          = uploadPdf(e, draftId1, draft).orDieAny
      val original   = stage(e).orDieAny
      val preview    = stage(e, png, purpose = UploadPurpose.Preview).orDieAny
      val u2         = e.svc.upload(uploadCmd(draftId2, draft, FileUpload(original, Some(preview)))).orDieAny
      e.svc.deleteDraft(draftId2).orDieAny
      val afterDel   = e.svc.getById(draftId2)
      val filesGone  = u2.latestRevision.file.storedFiles.map(f => e.blobs.stat(f.key).orDieAny)
      val reassigned = e.svc.reassignOwner(draftId1, orderLine).orDieAny
      val delBlocked = e.svc.deleteDraft(draftId1)
      val stolen     = e.svc.reassignOwner(draftId1, ArtworkOwner.OrderLineRef(OrderId.unsafe("ord-evil"), 0))
      assert(stolen == Left(ArtworkError.NotADraft(draftId1, orderLine)))
      assert(afterDel == Left(ArtworkError.NotFound(draftId2)))
      assert(filesGone.size == 2 && filesGone.forall(_.isEmpty))
      assert(reassigned.owner == orderLine)
      assert(delBlocked == Left(ArtworkError.CannotDeleteNonDraft(draftId1, orderLine)))
    }

    "transferDrafts moves only the guest's drafts to the customer" in {
      val guestShopper = Shopper.Guest(GuestId.unsafe("guest-1"))
      val otherShopper = Shopper.Guest(GuestId.unsafe("guest-2"))
      val customer     = Shopper.Customer(CustomerId.unsafe("cust-1"))
      val e            = env()
      val _            = uploadPdf(e, ArtworkId.unsafe("art-g1"), ArtworkOwner.Draft(guestShopper)).orDieAny
      val _            = uploadPdf(e, ArtworkId.unsafe("art-g2"), ArtworkOwner.Draft(guestShopper)).orDieAny
      val _            = uploadPdf(e, ArtworkId.unsafe("art-o1"), ArtworkOwner.Draft(otherShopper)).orDieAny
      val _            = uploadPdf(e, ArtworkId.unsafe("art-ord"), orderLine).orDieAny
      val moved        = e.svc.transferDrafts(guestShopper, customer)
      val mine         = e.svc.listByOwner(ArtworkOwner.Draft(customer))
      val left         = e.svc.listByOwner(ArtworkOwner.Draft(guestShopper))
      val others       = e.svc.listByOwner(ArtworkOwner.Draft(otherShopper))
      assert(moved == 2)
      assert(mine.map(_.id.value) == List("art-g1", "art-g2"))
      assert(left.isEmpty)
      assert(others.map(_.id.value) == List("art-o1"))
    }

    "copyDraft copies the latest revision's files server-side into an independent draft" in {
      val e          = env()
      val original   = stage(e).orDieAny
      val preview    = stage(e, png, purpose = UploadPurpose.Preview).orDieAny
      val source     = e.svc.upload(uploadCmd(ArtworkId.unsafe("art-src"), draft, FileUpload(original, Some(preview)))).orDieAny
      val copy       = e.svc.copyDraft(source.id, ArtworkId.unsafe("art-copy")).orDieAny
      e.svc.deleteDraft(source.id).orDieAny
      val sourceGone = source.latestRevision.file.storedFiles.map(f => e.blobs.stat(f.key).orDieAny)
      val copyKept   = copy.latestRevision.file.storedFiles.map(f => e.blobs.stat(f.key).orDieAny)
      val _          = e.svc.reassignOwner(copy.id, orderLine).orDieAny
      val claimed    = e.svc.copyDraft(copy.id, ArtworkId.unsafe("art-late"))
      val (src, cp)  = (source.latestRevision.file, copy.latestRevision.file)
      assert(copy.owner == draft && copy.componentKey == source.componentKey)
      assert(copy.status == source.status && copy.revisionCount == 1)
      assert(copy.latestRevision.preflight == source.latestRevision.preflight)
      assert(cp.original == src.original.copy(key = key(s"artwork/art-copy/r1-${original.value}")))
      assert(cp.preview == src.preview.map(_.copy(key = key(s"artwork/art-copy/r1-${preview.value}"))))
      assert(sourceGone.forall(_.isEmpty) && copyKept.size == 2 && copyKept.forall(_.isDefined))
      assert(claimed.left.exists { case ArtworkError.NotADraft(_, _) => true; case _ => false })
    }

    "direct mode: bytes go straight to the store and are verified when claimed; parts are refused" in {
      val e       = env(direct = Some(FakeDirectUploads))
      val ticket  = begin(e, pdf).orDieAny
      val viaApi  = e.svc.receiveUpload(ticket.id, guest, PartNumber.First, BlobStorage.streamOf(pdf))
      val missing = e.svc.upload(uploadCmd(ArtworkId.unsafe("art-direct"), draft, FileUpload(ticket.id)))
      // The client PUTs the bytes to the presigned URL:
      val _    = e.blobs.put(stagingKey(ticket.id), MediaType.OctetStream, BlobStorage.streamOf(pdf)).orDieAny
      val view = e.svc.upload(uploadCmd(ArtworkId.unsafe("art-direct"), draft, FileUpload(ticket.id))).orDieAny
      val badT = begin(e, pdf).orDieAny
      val _    = e.blobs
        .put(
          stagingKey(badT.id),
          MediaType.OctetStream,
          BlobStorage.streamOf(html ++ Array.fill[Byte](pdf.length - html.length)(32))
        )
        .orDieAny
      val bad      = e.svc.upload(uploadCmd(ArtworkId.unsafe("art-bad"), draft, FileUpload(badT.id)))
      val badFinal = e.blobs.stat(key(s"artwork/art-bad/r1-${badT.id.value}")).orDieAny
      val badLeft  = List(stagingKey(badT.id), key(s"staging/${badT.id.value}.claimed")).map(e.blobs.stat(_).orDieAny)
      // The client may upload a corrected file to its URL and claim again.
      val _     = e.blobs.put(stagingKey(badT.id), MediaType.OctetStream, BlobStorage.streamOf(pdf)).orDieAny
      val fixed = e.svc.upload(uploadCmd(ArtworkId.unsafe("art-bad"), draft, FileUpload(badT.id))).orDieAny
      ticket.target match
        case UploadTarget.Direct(request) =>
          assert(
            request.url == s"https://store.example/staging/${ticket.id.value}" && request.expiresAt == ticket.expiresAt
          )
        case UploadTarget.ThroughApi(_) => fail("expected a direct upload target")
      assert(viaApi == Left(ArtworkError.UploadTransferMismatch(ticket.id)))
      assert(missing == Left(ArtworkError.UploadNotReceived(ticket.id)))
      assert(
        view.latestRevision.file.original ==
          StoredFile(
            key(s"artwork/art-direct/r1-${ticket.id.value}"),
            FileFormat.Pdf,
            sizeOf(pdf),
            Sha256.digest(pdf)
          )
      )
      assert(bad.left.exists {
        case ArtworkError.FileRejected(_: ContentRejection.UnsupportedFormat) => true; case _ => false
      })
      assert(badFinal.isEmpty && badLeft.forall(_.isEmpty))
      assert(fixed.latestRevision.file.original.sha256 == Sha256.digest(pdf))
    }

    "direct mode: bytes swapped at the upload URL after verification are never promoted" in {
      val evil = html ++ Array.fill[Byte](pdf.length - html.length)(32)
      val swapAfterVerification: (StagedUploadRepository, BlobStorage) => BlobKey => Unit =
        (_, store) =>
          opened =>
            // The client re-uploads to its (now empty) URL right after the server read the quarantined copy.
            if opened.value.endsWith(".claimed") then {
              val _ =
                store.put(key(opened.value.stripSuffix(".claimed")), MediaType.OctetStream, BlobStorage.streamOf(evil))
            }
      val e       = env(direct = Some(FakeDirectUploads), afterOpen = swapAfterVerification)
      val ticket  = begin(e, pdf).orDieAny
      val _       = e.blobs.put(stagingKey(ticket.id), MediaType.OctetStream, BlobStorage.streamOf(pdf)).orDieAny
      val view    = e.svc.upload(uploadCmd(ArtworkId.unsafe("art-swap"), draft, FileUpload(ticket.id))).orDieAny
      val final_  = BlobStorage.collect(e.blobs.open(view.latestRevision.file.original.key).orDieAny.get.body).orDieAny
      val swapped = e.blobs.stat(stagingKey(ticket.id)).orDieAny
      assert(final_.sameElements(pdf))
      assert(view.latestRevision.file.original.sha256 == Sha256.digest(pdf))
      // The swapped object was never used, and is deleted with the claimed upload's leftovers.
      assert(swapped.isEmpty)
    }

    "parts: sizes, offsets and counts follow the declared size and the part size" in {
      val parts = UploadParts(ByteSize.fromBytes(10), ByteSize.fromBytes(4))
      val exact = UploadParts(ByteSize.fromBytes(8), ByteSize.fromBytes(4))
      assert(parts.count == 3 && parts.all.map(_.value) == List(0, 1, 2))
      assert(parts.all.map(parts.sizeOf) == List(4L, 4L, 2L).map(n => Some(ByteSize.fromBytes(n))))
      assert(parts.sizeOf(part(3)).isEmpty && parts.isLast(part(2)) && !parts.isLast(part(1)))
      assert(parts.offsetOf(part(2)) == 8L)
      assert(exact.count == 2 && exact.sizeOf(part(1)).contains(ByteSize.fromBytes(4)))
      assert(UploadParts(ByteSize.fromBytes(1), 8.mib).count == 1)
      assert(PartNumber.parse("12").toOption.map(_.value).contains(12))
      assert(PartNumber.parse("-1").isFailure && PartNumber.parse("+1").isFailure && PartNumber.parse("x").isFailure)
    }

    "multi-part: parts are stored one by one, the last assembles and verifies the whole file, and the parts go" in {
      val e         = env(smallParts)
      val ticket    = begin(e, pdf3).orDieAny
      val p0        = sendPart(e, ticket, pdf3, 0).orDieAny
      val p1        = sendPart(e, ticket, pdf3, 1).orDieAny
      val stored    = List(0, 1).map(n => e.blobs.stat(partKey(ticket.id, n)).orDieAny)
      val p2        = sendPart(e, ticket, pdf3, 2).orDieAny
      val partsGone = List(0, 1, 2).map(n => e.blobs.stat(partKey(ticket.id, n)).orDieAny)
      val whole     = BlobStorage.collect(e.blobs.open(stagingKey(ticket.id)).orDieAny.get.body).orDieAny
      val view      = e.svc.upload(uploadCmd(ArtworkId.unsafe("art-parts"), draft, FileUpload(ticket.id))).orDieAny
      assert(partsOf(ticket).count == 3)
      assert(
        p0 == UploadProgress.PartStored(ticket.id, part(1)) && p1 == UploadProgress.PartStored(ticket.id, part(2))
      )
      assert(stored.map(_.map(_.size)) == List(Some(partSize.bytes), Some(partSize.bytes)))
      val content = VerifiedContent(FileFormat.Pdf, sizeOf(pdf3), Sha256.digest(pdf3))
      assert(p2 == UploadProgress.Complete(ReceivedUpload(ticket.id, NonEmptyString.unsafe("flyer.pdf"), content)))
      assert(partsGone.forall(_.isEmpty) && whole.sameElements(pdf3))
      assert(view.latestRevision.file.original.sha256 == Sha256.digest(pdf3))
    }

    "multi-part: parts arrive in order; the previous part may be sent again" in {
      val e        = env(smallParts)
      val ticket   = begin(e, pdf3).orDieAny
      val early    = sendPart(e, ticket, pdf3, 1)
      val _        = sendPart(e, ticket, pdf3, 0).orDieAny
      val skipped  = sendPart(e, ticket, pdf3, 2)
      val retried  = sendPart(e, ticket, pdf3, 0).orDieAny
      val _        = sendPart(e, ticket, pdf3, 1).orDieAny
      val retried1 = sendPart(e, ticket, pdf3, 1).orDieAny
      val beyond   = e.svc.receiveUpload(ticket.id, guest, part(3), BlobStorage.streamOf(pdf3.take(10)))
      val done     = sendPart(e, ticket, pdf3, 2).orDieAny
      val again    = sendPart(e, ticket, pdf3, 1)
      assert(early == Left(ArtworkError.UnexpectedPart(ticket.id, part(1), part(0))))
      assert(skipped == Left(ArtworkError.UnexpectedPart(ticket.id, part(2), part(1))))
      assert(retried == UploadProgress.PartStored(ticket.id, part(1)))
      assert(retried1 == UploadProgress.PartStored(ticket.id, part(2)))
      assert(beyond == Left(ArtworkError.UnexpectedPart(ticket.id, part(3), part(2))))
      assert(done.isInstanceOf[UploadProgress.Complete])
      assert(again == Left(ArtworkError.UploadAlreadyReceived(ticket.id)))
    }

    "multi-part: a part of the wrong size is refused and not kept" in {
      val e      = env(smallParts)
      val ticket = begin(e, pdf3).orDieAny
      val short0 = e.svc.receiveUpload(ticket.id, guest, part(0), BlobStorage.streamOf(pdf3.take(partSize - 1)))
      val no0    = e.blobs.stat(partKey(ticket.id, 0)).orDieAny
      val _      = sendPart(e, ticket, pdf3, 0).orDieAny
      val long1  = e.svc.receiveUpload(ticket.id, guest, part(1), BlobStorage.streamOf(pdf3.slice(partSize, 2 * partSize + 1)))
      val no1    = e.blobs.stat(partKey(ticket.id, 1)).orDieAny
      val p1     = sendPart(e, ticket, pdf3, 1).orDieAny
      val short2 = e.svc.receiveUpload(ticket.id, guest, part(2), BlobStorage.streamOf(pdf3.drop(2 * partSize + 1)))
      val record = e.uploads.find(ticket.id)
      def mismatch(expected: Int, got: Int) =
        Left(ArtworkError.FileRejected(ContentRejection.SizeMismatch(expected.bytes, got.bytes)))
      assert(short0 == mismatch(partSize, partSize - 1) && no0.isEmpty)
      assert(long1 == mismatch(partSize, partSize + 1) && no1.isEmpty)
      assert(p1 == UploadProgress.PartStored(ticket.id, part(2)))
      assert(short2 == mismatch(1000, 999))
      assert(record.map(_.state).contains(StagedUploadState.Receiving(part(2))))
    }

    "multi-part: a wrong file type is refused with the first part" in {
      val fake   = html ++ Array.fill[Byte](2 * partSize)(' '.toByte)
      val e      = env(smallParts)
      val ticket = begin(e, fake).orDieAny
      val first  = sendPart(e, ticket, fake, 0)
      val kept   = e.blobs.stat(partKey(ticket.id, 0)).orDieAny
      val next   = sendPart(e, ticket, fake, 1)
      assert(first.left.exists {
        case ArtworkError.FileRejected(_: ContentRejection.UnsupportedFormat) => true; case _ => false
      })
      assert(kept.isEmpty)
      assert(next == Left(ArtworkError.UnexpectedPart(ticket.id, part(1), part(0))))
    }

    "multi-part: a file refused once assembled discards its parts and starts over" in {
      val svg =
        utf8("""<svg xmlns="http://www.w3.org/2000/svg">""" + " " * (2 * partSize) + "<script>alert(1)</script></svg>")
      val e        = env(smallParts)
      val ticket   = begin(e, svg).orDieAny
      val _        = sendPart(e, ticket, svg, 0).orDieAny
      val _        = sendPart(e, ticket, svg, 1).orDieAny
      val last     = sendPart(e, ticket, svg, 2)
      val leftover = List(stagingKey(ticket.id), partKey(ticket.id, 0), partKey(ticket.id, 1), partKey(ticket.id, 2))
        .map(e.blobs.stat(_).orDieAny)
      val record  = e.uploads.find(ticket.id)
      val restart = sendPart(e, ticket, svg, 0).orDieAny
      assert(last.left.exists {
        case ArtworkError.FileRejected(_: ContentRejection.UnsafeContent) => true; case _ => false
      })
      assert(leftover.forall(_.isEmpty))
      assert(record.map(_.state).contains(StagedUploadState.Receiving(PartNumber.First)))
      assert(restart == UploadProgress.PartStored(ticket.id, part(1)))
    }

    "purging an expired upload deletes the parts it received" in {
      val e      = env(smallParts)
      val ticket = begin(e, pdf3).orDieAny
      val _      = sendPart(e, ticket, pdf3, 0).orDieAny
      val _      = sendPart(e, ticket, pdf3, 1).orDieAny
      val staged = e.uploads.find(ticket.id).get
      val _      = e.uploads.remove(ticket.id)
      e.uploads.insert(staged.copy(expiresAt = Instant.EPOCH))
      // A part that landed without being recorded (e.g. its request lost a race) is deleted too.
      val _      = e.blobs.put(partKey(ticket.id, 2), MediaType.OctetStream, BlobStorage.streamOf(pdf3.take(10))).orDieAny
      val purged = e.svc.purgeExpiredUploads
      val parts  = List(0, 1, 2).map(n => e.blobs.stat(partKey(ticket.id, n)).orDieAny)
      assert(purged == 1 && parts.forall(_.isEmpty))
    }

    "signing in hands the guest's unclaimed uploads to the customer" in {
      val guestShopper = Shopper.Guest(GuestId.unsafe("guest-1"))
      val customer     = UploadOwner.Shopper(Shopper.Customer(CustomerId.unsafe("cust-1")))
      val e            = env(smallParts)
      val received     = stage(e, pdf).orDieAny
      val ticket       = begin(e, pdf3).orDieAny
      val _            = sendPart(e, ticket, pdf3, 0).orDieAny
      val _            = e.svc.transferDrafts(guestShopper, Shopper.Customer(CustomerId.unsafe("cust-1")))
      val asGuest      = sendPart(e, ticket, pdf3, 1)
      val _            = sendPart(e, ticket, pdf3, 1, customer).orDieAny
      val _            = sendPart(e, ticket, pdf3, 2, customer).orDieAny
      val claimed      = e.svc
        .upload(
          uploadCmd(
            ArtworkId.unsafe("art-signed-in"),
            ArtworkOwner.Draft(Shopper.Customer(CustomerId.unsafe("cust-1"))),
            FileUpload(ticket.id, None)
          ).copy(uploadedBy = customer)
        )
        .orDieAny
      val stolen = e.svc.upload(uploadCmd(ArtworkId.unsafe("art-guest"), draft, FileUpload(received)))
      assert(asGuest == Left(ArtworkError.UploadNotFound(ticket.id)))
      assert(claimed.latestRevision.file.original.sha256 == Sha256.digest(pdf3))
      assert(stolen == Left(ArtworkError.UploadNotFound(received)))
    }

    "the last part sent again after completion (its answer was lost) answers Complete again, storing nothing" in {
      val one      = env()
      val single   = begin(one, pdf).orDieAny
      val first    = sendPart(one, single, pdf, 0).orDieAny
      val replay   = one.svc.receiveUpload(single.id, guest, PartNumber.First, BlobStorage.streamOf(pdf)).orDieAny
      val stranger = one.svc.receiveUpload(single.id, other, PartNumber.First, BlobStorage.streamOf(pdf))
      val e        = env(smallParts)
      val multi    = begin(e, pdf3).orDieAny
      val _        = sendPart(e, multi, pdf3, 0).orDieAny
      val _        = sendPart(e, multi, pdf3, 1).orDieAny
      val done     = sendPart(e, multi, pdf3, 2).orDieAny
      val opened   = e.opens.get()
      val replay2  = sendPart(e, multi, pdf3, 2).orDieAny
      val reopened = e.opens.get()
      val middle   = sendPart(e, multi, pdf3, 1)
      val leftover = List(0, 1, 2).map(n => e.blobs.stat(partKey(multi.id, n)).orDieAny)
      val claimed  = e.svc.upload(uploadCmd(ArtworkId.unsafe("art-replayed"), draft, FileUpload(multi.id))).orDieAny
      assert(first.isInstanceOf[UploadProgress.Complete] && replay == first)
      assert(stranger == Left(ArtworkError.UploadNotFound(single.id)))
      assert(done.isInstanceOf[UploadProgress.Complete] && replay2 == done && reopened == opened)
      assert(middle == Left(ArtworkError.UploadAlreadyReceived(multi.id)))
      assert(leftover.forall(_.isEmpty))
      assert(claimed.latestRevision.file.original.sha256 == Sha256.digest(pdf3))
    }

    "a one-part upload is promoted by moving its verified part, without reading it back" in {
      val e      = env()
      val ticket = begin(e, pdf).orDieAny
      val done   = sendPart(e, ticket, pdf, 0).orDieAny
      val opened = e.opens.get()
      val part   = e.blobs.stat(partKey(ticket.id, 0)).orDieAny
      val whole  = BlobStorage.collect(e.blobs.open(stagingKey(ticket.id)).orDieAny.get.body).orDieAny
      assert(partsOf(ticket).count == 1 && opened == 0)
      assert(
        done == UploadProgress.Complete(
          ReceivedUpload(
            ticket.id,
            NonEmptyString.unsafe("flyer.pdf"),
            VerifiedContent(FileFormat.Pdf, sizeOf(pdf), Sha256.digest(pdf))
          )
        )
      )
      assert(part.isEmpty && whole.sameElements(pdf))
    }

    "a part whose upload is purged while its bytes are stored is not recorded, and its bytes are deleted" in {
      val purgeMidPart: (StagedUploadRepository, BlobStorage) => BlobKey => Unit =
        (uploads, _) =>
          written =>
            if written.value.endsWith(".part1") then
              uploads
                .find(UploadId.unsafe(written.value.stripPrefix("staging/").stripSuffix(".part1")))
                .foreach { u => val _ = uploads.remove(u.id) }
      val e      = env(smallParts, beforePut = purgeMidPart)
      val ticket = begin(e, pdf3).orDieAny
      val _      = sendPart(e, ticket, pdf3, 0).orDieAny
      val late   = sendPart(e, ticket, pdf3, 1)
      val record = e.uploads.find(ticket.id)
      val bytes  = e.blobs.stat(partKey(ticket.id, 1)).orDieAny
      assert(late == Left(ArtworkError.UploadNotFound(ticket.id)))
      assert(record.isEmpty && bytes.isEmpty)
    }

    "a part that loses the race to a concurrent request: fine when it got the upload there too, a conflict otherwise" in {
      def racing(to: PartNumber => StagedUploadState): (StagedUploadRepository, BlobStorage) => BlobKey => Unit =
        (uploads, _) =>
          written =>
            if written.value.endsWith(".part1") then {
              val id = UploadId.unsafe(written.value.stripPrefix("staging/").stripSuffix(".part1"))
              val _  = uploads.transition(id, StagedUploadState.Receiving(part(1)), to(part(1)))
            }
      val retried    = env(smallParts, beforePut = racing(p => StagedUploadState.Receiving(p.next)))
      val t1         = begin(retried, pdf3).orDieAny
      val _          = sendPart(retried, t1, pdf3, 0).orDieAny
      val sameResult = sendPart(retried, t1, pdf3, 1).orDieAny
      val restarted  = env(smallParts, beforePut = racing(_ => StagedUploadState.Receiving(PartNumber.First)))
      val t2         = begin(restarted, pdf3).orDieAny
      val _          = sendPart(restarted, t2, pdf3, 0).orDieAny
      val conflict   = sendPart(restarted, t2, pdf3, 1)
      val state2     = restarted.uploads.find(t2.id).map(_.state)
      assert(sameResult == UploadProgress.PartStored(t1.id, part(2)))
      assert(conflict == Left(ArtworkError.UnexpectedPart(t2.id, part(1), PartNumber.First)))
      assert(state2.contains(StagedUploadState.Receiving(PartNumber.First)))
    }

    "an upload reserved by another claim cannot be claimed; the claim's other uploads are released" in {
      val e        = env()
      val original = stage(e).orDieAny
      val preview  = stage(e, png, purpose = UploadPurpose.Preview).orDieAny
      val busy     = e.uploads.find(preview).get.state
      val content  = busy match
        case StagedUploadState.Received(c) => c
        case other                         => throw new IllegalStateException(s"not received: $other")
      val _       = e.uploads.transition(preview, busy, StagedUploadState.Claiming(content))
      val lost    = e.svc.upload(uploadCmd(ArtworkId.unsafe("art-race"), draft, FileUpload(original, Some(preview))))
      val origRec = e.uploads.find(original).map(_.state)
      val alone   = e.svc.upload(uploadCmd(ArtworkId.unsafe("art-race"), draft, FileUpload(original))).orDieAny
      assert(lost == Left(ArtworkError.UploadNotFound(preview)))
      assert(origRec.exists(_.isInstanceOf[StagedUploadState.Received]))
      assert(alone.latestRevision.file.preview.isEmpty)
    }

    "a through-API upload that never completed is never verified from the store at claim time" in {
      val e      = env(smallParts)
      val ticket = begin(e, pdf3).orDieAny
      val _      = sendPart(e, ticket, pdf3, 0).orDieAny
      // Bytes appear under the staging key without the parts having been received:
      val _     = e.blobs.put(stagingKey(ticket.id), MediaType.OctetStream, BlobStorage.streamOf(pdf3)).orDieAny
      val claim = e.svc.upload(uploadCmd(ArtworkId.unsafe("art-early"), draft, FileUpload(ticket.id)))
      assert(claim == Left(ArtworkError.UploadNotReceived(ticket.id)))
    }

    "an owner may have only so many open uploads; expired and other owners' uploads do not count" in {
      val two      = ArtworkStoragePolicy.default.copy(maxOpenUploads = 2)
      val e        = env(two)
      val _        = begin(e, pdf).orDieAny
      val _        = begin(e, pdf).orDieAny
      val third    = begin(e, pdf)
      val others   = begin(e, pdf, owner = other)
      val lapsed   = env(two.copy(uploadTtl = Duration.Zero))
      val _        = begin(lapsed, pdf).orDieAny
      val _        = begin(lapsed, pdf).orDieAny
      val afterTtl = begin(lapsed, pdf)
      assert(third == Left(ArtworkError.TooManyOpenUploads(2)))
      assert(others.isRight && afterTtl.isRight)
    }

    "the staging area is recognised by its first segment, whatever its case" in {
      assert(StagingArea.contains(key("staging/upl_1")) && StagingArea.contains(key("Staging/upl_1.part0")))
      assert(StagingArea.contains(key("STAGING/x")) && StagingArea.contains(key("staging")))
      assert(!StagingArea.contains(key("artwork/staging/x")) && !StagingArea.contains(key("stagingx/y")))
    }

    "storage policy: defaults are sane, B2B gets more, content rules follow purpose and declared size" in {
      val p = ArtworkStoragePolicy.default
      assert(p.allowedFormats.nonEmpty && p.standard.maxRevisionsPerArtwork >= 1)
      assert(p.b2b.maxFileBytes > p.standard.maxFileBytes)
      assert(p.b2b.maxRevisionsPerArtwork > p.standard.maxRevisionsPerArtwork)
      assert(
        p.revisionCap(Uploader.B2b).contains(p.b2b.maxRevisionsPerArtwork) && p.revisionCap(Uploader.Staff).isEmpty
      )
      assert(p.maxFileBytes(UploadPurpose.Original, Uploader.Staff) == p.b2b.maxFileBytes)
      assert(p.maxFileBytes(UploadPurpose.Preview, Uploader.Staff) == p.maxPreviewBytes)
      assert(p.uploadPartSize.toBytes >= FileFormat.SniffBytes && p.uploadPartSize < p.standard.maxFileBytes)
      assert(UploadParts(p.b2b.maxFileBytes, p.uploadPartSize).count == 13)
      val rules = p.contentRules(UploadPurpose.Preview, 1.mib)
      assert(
        rules.allowedFormats == p.previewFormats.toSet && rules.limit == 1.mib && rules.maxSvgSize == p.maxSvgBytes
      )
      assert(p.contentRules(UploadPurpose.Original, 1.mib).allowedFormats == p.allowedFormats.toSet)
    }
  }
