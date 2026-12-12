package mpbuilder.artwork

import mpbuilder.artwork.core.*
import mpbuilder.shared.*
import kyo.*
import kyo.test.*
import java.time.Instant

class ArtworkDomainSpec extends Test[Any]:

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

  private def inMemoryRepo(failSaves: Boolean): ArtworkRepository < Sync =
    AtomicRef.init(Map.empty[ArtworkId, ArtworkSubmission]).map { ref =>
      new ArtworkRepository:
        override def findById(id: ArtworkId): AppIO[Option[ArtworkSubmission]] =
          ref.get.map(_.get(id))
        override def save(submission: ArtworkSubmission): AppIO[Unit] =
          if failSaves then Sync.defer[Unit, Any](throw new IllegalStateException("database down"))
          else ref.update(_ + (submission.id -> submission))
        override def delete(id: ArtworkId): AppIO[Unit] =
          ref.update(_ - id)
        override def findByOwner(owner: ArtworkOwner): AppIO[List[ArtworkSubmission]] =
          ref.get.map(_.values.filter(_.owner == owner).toList.sortBy(_.id.value))
    }

  /** A store that runs `beforePut` before every `put` and `afterOpen` after every `open` (to interleave a
    * "concurrent" request or a client at exactly that point), and counts the opens.
    */
  private final class HookedBlobs(
      underlying: BlobStorage,
      opens: AtomicInt,
      beforePut: BlobKey => Unit < Async,
      afterOpen: BlobKey => Unit < Async
  ) extends BlobStorage:
    def put(key: BlobKey, contentType: MediaType, body: ByteStream)(using
        Frame
    ): BlobInfo < (Async & Abort[BlobError]) =
      beforePut(key).andThen(underlying.put(key, contentType, body))
    def stat(key: BlobKey)(using Frame): Option[BlobInfo] < (Async & Abort[BlobError])    = underlying.stat(key)
    def open(key: BlobKey)(using Frame): Option[BlobContent] < (Async & Abort[BlobError]) =
      opens.incrementAndGet.andThen(underlying.open(key)).map(opened => afterOpen(key).as(opened))
    def copy(from: BlobKey, to: BlobKey)(using Frame): BlobInfo < (Async & Abort[BlobError]) = underlying.copy(from, to)
    def move(from: BlobKey, to: BlobKey, contentType: MediaType)(using Frame): BlobInfo < (Async & Abort[BlobError]) =
      underlying.move(from, to, contentType)
    def delete(key: BlobKey)(using Frame): Unit < (Async & Abort[BlobError]) = underlying.delete(key)

  /** Presigns fake URLs; the test then plays the client by writing the bytes straight into the store. */
  private object FakeDirectUploads extends DirectUploads:
    override def presignUpload(key: BlobKey, size: ByteSize, expiresAt: Instant)(using
        Frame
    ): PresignedRequest < (Async & Abort[BlobError]) =
      PresignedRequest(
        TransferMethod.Put,
        s"https://store.example/${key.value}",
        Map("x-size" -> size.toBytes.toString),
        expiresAt
      )

  private final case class Env(
      svc: ArtworkService,
      bus: EventBus,
      blobs: BlobStorage,
      uploads: StagedUploadRepository,
      /** How often the service opened a stored object. */
      opens: AtomicInt
  )

  private def env(
      policy: ArtworkStoragePolicy = ArtworkStoragePolicy.default,
      direct: Option[DirectUploads] = None,
      failSaves: Boolean = false,
      beforePut: (StagedUploadRepository, BlobStorage) => BlobKey => Unit < Async = (_, _) => _ => Kyo.unit,
      afterOpen: (StagedUploadRepository, BlobStorage) => BlobKey => Unit < Async = (_, _) => _ => Kyo.unit
  ): Env < Sync =
    for
      bus     <- EventBus.init
      repo    <- inMemoryRepo(failSaves)
      uploads <- StagedUploadRepository.inMemory
      store   <- BlobStorage.inMemory
      opens   <- AtomicInt.init(0)
      blobs = HookedBlobs(store, opens, beforePut(uploads, store), afterOpen(uploads, store))
    yield Env(ArtworkServiceLive.make(repo, uploads, bus, blobs, policy, direct), bus, store, uploads, opens)

  private def begin(
      e: Env,
      bytes: Array[Byte],
      owner: UploadOwner = guest,
      purpose: UploadPurpose = UploadPurpose.Original,
      uploader: Uploader = Uploader.Standard
  ): UploadTicket < (App & Abort[ArtworkError]) =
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
  ): ReceivedUpload < (App & Abort[ArtworkError]) =
    Kyo.foreach(partsOf(ticket).all)(n => sendPart(e, ticket, bytes, n.value, owner)).map(_.last).map {
      case UploadProgress.Complete(received) => received
      case other                             => throw new IllegalStateException(s"incomplete upload: $other")
    }

  /** Begins an upload and sends its bytes through the API. */
  private def stage(
      e: Env,
      bytes: Array[Byte] = pdf,
      owner: UploadOwner = guest,
      purpose: UploadPurpose = UploadPurpose.Original
  ): UploadId < (App & Abort[ArtworkError]) =
    begin(e, bytes, owner, purpose).map(t => sendAll(e, t, bytes, owner).as(t.id))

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
    stage(e).map(u => e.svc.upload(uploadCmd(id, owner, FileUpload(u), specs)))

  private def revisePdf(e: Env, id: ArtworkId, uploader: Uploader = Uploader.Standard) =
    stage(e).map(u => e.svc.uploadRevision(revisionCmd(id, FileUpload(u), uploader)))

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
      val artId = ArtworkId.unsafe("art-1")
      val opId  = EmployeeId.unsafe("emp-prepress")
      CallContext.asSystem("test") {
        for
          e         <- env()
          queue     <- e.bus.subscribe
          v1        <- uploadPdf(e, artId, orderLine, badSpecs)
          blockAppr <- e.svc.approve(artId, opId, overrideWarningsOrFailures = false).either
          chg       <- e.svc.requestChanges(artId, NonEmptyString.unsafe("Please add 3mm bleed and embed fonts"))
          v2        <- revisePdf(e, artId)
          approved  <- e.svc.approve(artId, opId)
          noMoreRev <- revisePdf(e, artId).either
          events    <- queue.drain
        yield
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
    }

    "requestChanges and reject announce distinct events carrying the component" in {
      val opId = EmployeeId.unsafe("emp-prepress")
      val a1   = ArtworkId.unsafe("art-review-1")
      val a2   = ArtworkId.unsafe("art-review-2")
      CallContext.asSystem("test") {
        for
          e      <- env()
          queue  <- e.bus.subscribe
          _      <- uploadPdf(e, a1, orderLine)
          _      <- uploadPdf(e, a2, orderLine)
          _      <- e.svc.requestChanges(a1, NonEmptyString.unsafe("Add bleed"))
          _      <- e.svc.reject(a2, opId, NonEmptyString.unsafe("Wrong product"))
          events <- queue.drain
        yield
          assert(
            events.collect { case e: ArtworkChangesRequested => (e.artworkId, e.componentKey, e.notes.value) } ==
              Chunk((a1, ComponentKey.Main, "Add bleed"))
          )
          assert(
            events.collect { case e: ArtworkRejected => (e.artworkId, e.rejectedBy, e.reason.value) } ==
              Chunk((a2, opId, "Wrong product"))
          )
      }
    }

    "begin → receive → upload: verified file moves from staging to an unguessable artwork key" in {
      val id = ArtworkId.unsafe("art-happy")
      CallContext.asSystem("test") {
        for
          e        <- env()
          ticket   <- begin(e, pdf)
          received <- sendAll(e, ticket, pdf)
          staged   <- e.blobs.stat(stagingKey(ticket.id))
          view     <- e.svc.upload(uploadCmd(id, draft, FileUpload(ticket.id)))
          stored = view.latestRevision.file.original
          finalBlob  <- e.blobs.open(stored.key).map(_.get).map(c => BlobStorage.collect(c.body).map(c.info -> _))
          stagedGone <- e.blobs.stat(stagingKey(ticket.id))
          record     <- e.uploads.find(ticket.id)
          again      <- e.svc.upload(uploadCmd(ArtworkId.unsafe("art-again"), draft, FileUpload(ticket.id))).either
        yield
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
    }

    "a preview upload is claimed alongside the original; purposes cannot be swapped" in {
      CallContext.asSystem("test") {
        for
          e        <- env()
          original <- stage(e)
          preview  <- stage(e, png, purpose = UploadPurpose.Preview)
          swapped  <- e.svc
            .upload(uploadCmd(ArtworkId.unsafe("art-swap"), draft, FileUpload(preview, Some(original))))
            .either
          swapped2 <- e.svc
            .upload(uploadCmd(ArtworkId.unsafe("art-swap"), draft, FileUpload(original, Some(original))))
            .either
          view <- e.svc.upload(uploadCmd(ArtworkId.unsafe("art-prev"), draft, FileUpload(original, Some(preview))))
          files = view.latestRevision.file
          stored <- Kyo.foreach(files.storedFiles)(f => e.blobs.stat(f.key))
        yield
          assert(swapped == Left(ArtworkError.UploadPurposeMismatch(preview, UploadPurpose.Original)))
          assert(swapped2 == Left(ArtworkError.UploadPurposeMismatch(original, UploadPurpose.Preview)))
          assert(files.preview.map(_.format).contains(FileFormat.Png))
          assert(files.previewOrOriginal.key == key(s"artwork/art-prev/r1-${preview.value}"))
          assert(stored.forall(_.isDefined))
      }
    }

    "beginUpload refuses empty files and sizes over the uploader's limit for the purpose" in {
      val p                                                               = ArtworkStoragePolicy.default
      def cmd(size: ByteSize, purpose: UploadPurpose, uploader: Uploader) =
        BeginUploadCmd(guest, purpose, NonEmptyString.unsafe("f.pdf"), size, uploader)
      CallContext.asSystem("test") {
        for
          e       <- env()
          empty   <- e.svc.beginUpload(cmd(ByteSize.Zero, UploadPurpose.Original, Uploader.Standard)).either
          tooBig  <- e.svc.beginUpload(cmd(51.mib, UploadPurpose.Original, Uploader.Standard)).either
          b2bOk   <- e.svc.beginUpload(cmd(51.mib, UploadPurpose.Original, Uploader.B2b)).either
          preview <- e.svc.beginUpload(cmd(3.mib, UploadPurpose.Preview, Uploader.Staff)).either
        yield
          assert(empty == Left(ArtworkError.FileRejected(ContentRejection.Empty)))
          assert(tooBig == Left(ArtworkError.FileTooLarge(51.mib, p.standard.maxFileBytes)))
          assert(b2bOk.isRight)
          assert(preview == Left(ArtworkError.FileTooLarge(3.mib, p.maxPreviewBytes)))
      }
    }

    "receiveUpload refuses other owners, wrong formats and size mismatches — and keeps nothing it refused" in {
      val first = PartNumber.First
      CallContext.asSystem("test") {
        for
          e        <- env()
          t        <- begin(e, pdf)
          stranger <- e.svc.receiveUpload(t.id, other, first, BlobStorage.streamOf(pdf)).either
          unknown  <- e.svc
            .receiveUpload(UploadId.unsafe("upl_" + "0" * 32), guest, first, BlobStorage.streamOf(pdf))
            .either
          shortBody     <- e.svc.receiveUpload(t.id, guest, first, BlobStorage.streamOf(pdf.take(100))).either
          htmlTicket    <- begin(e, html)
          htmlBody      <- e.svc.receiveUpload(htmlTicket.id, guest, first, BlobStorage.streamOf(html)).either
          noHtml        <- Kyo.foreach(List(stagingKey(htmlTicket.id), partKey(htmlTicket.id, 0)))(e.blobs.stat)
          noShort       <- Kyo.foreach(List(stagingKey(t.id), partKey(t.id, 0)))(e.blobs.stat)
          ok            <- e.svc.receiveUpload(t.id, guest, first, BlobStorage.streamOf(pdf)).either
          strangerAgain <- e.svc.receiveUpload(t.id, other, first, BlobStorage.streamOf(pdf)).either
          notYet        <- begin(e, pdf).map(t2 =>
            e.svc.upload(uploadCmd(ArtworkId.unsafe("art-early"), draft, FileUpload(t2.id))).either.map(t2.id -> _)
          )
        yield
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
    }

    "expired uploads can be neither received nor claimed, and are purged with their bytes" in {
      val expiring = ArtworkStoragePolicy.default.copy(uploadTtl = Duration.Zero)
      CallContext.asSystem("test") {
        for
          e       <- env(expiring, direct = Some(FakeDirectUploads))
          t       <- begin(e, pdf)
          receive <- e.svc.receiveUpload(t.id, guest, PartNumber.First, BlobStorage.streamOf(pdf)).either
          _       <- e.blobs.put(stagingKey(t.id), MediaType.OctetStream, BlobStorage.streamOf(pdf))
          claim   <- e.svc.upload(uploadCmd(ArtworkId.unsafe("art-late"), draft, FileUpload(t.id))).either
          live    <- env().map(fresh => stage(fresh).map(id => fresh.svc.purgeExpiredUploads.map(n => (n, id, fresh))))
          purged  <- e.svc.purgeExpiredUploads
          bytes   <- e.blobs.stat(stagingKey(t.id))
          record  <- e.uploads.find(t.id)
          (livePurged, liveId, fresh) = live
          liveKept <- fresh.uploads.find(liveId)
        yield
          assert(receive == Left(ArtworkError.UploadExpired(t.id)))
          assert(claim == Left(ArtworkError.UploadExpired(t.id)))
          assert(purged == 1 && bytes.isEmpty && record.isEmpty)
          assert(livePurged == 0 && liveKept.isDefined)
      }
    }

    "only the owner may claim an upload; a claim refused by the aggregate leaves the upload claimable" in {
      CallContext.asSystem("test") {
        for
          e      <- env()
          u      <- stage(e)
          stolen <- e.svc
            .upload(uploadCmd(ArtworkId.unsafe("art-x"), draft, FileUpload(u)).copy(uploadedBy = other))
            .either
          badIndex <- e.svc
            .upload(uploadCmd(ArtworkId.unsafe("art-x"), draft, FileUpload(u)).copy(versionIndex = 0))
            .either
          staged  <- e.blobs.stat(stagingKey(u))
          noFinal <- e.blobs.stat(key(s"artwork/art-x/r1-${u.value}"))
          claimed <- e.svc.upload(uploadCmd(ArtworkId.unsafe("art-x"), draft, FileUpload(u)))
        yield
          assert(stolen == Left(ArtworkError.UploadNotFound(u)))
          assert(badIndex == Left(ArtworkError.InvalidVersionIndex(0)))
          assert(staged.isDefined && noFinal.isEmpty)
          assert(claimed.latestRevision.file.original.key == key(s"artwork/art-x/r1-${u.value}"))
      }
    }

    "uploadRevision caps revisions per uploader tier (staff are not capped); a capped revision claims nothing" in {
      val id     = ArtworkId.unsafe("art-capped")
      val policy = ArtworkStoragePolicy.default.copy(standard =
        ArtworkStoragePolicy.default.standard.copy(maxRevisionsPerArtwork = 2)
      )
      CallContext.asSystem("test") {
        for
          e      <- env(policy)
          _      <- uploadPdf(e, id, orderLine)
          second <- revisePdf(e, id)
          u3     <- stage(e)
          third  <- e.svc.uploadRevision(revisionCmd(id, FileUpload(u3))).either
          kept   <- e.blobs.stat(stagingKey(u3))
          record <- e.uploads.find(u3)
          staffR <- e.svc.uploadRevision(revisionCmd(id, FileUpload(u3), Uploader.Staff))
        yield
          assert(second.revisionCount == 2)
          assert(third == Left(ArtworkError.TooManyRevisions(id, 2)))
          assert(kept.isDefined && record.isDefined)
          assert(staffR.revisionCount == 3)
          assert(staffR.latestRevision.file.original.key == key(s"artwork/art-capped/r3-${u3.value}"))
      }
    }

    "when recording the submission fails, the bytes are moved back and the upload stays claimable" in {
      CallContext.asSystem("test") {
        for
          e      <- env(failSaves = true)
          u      <- stage(e)
          result <- Abort.run[ArtworkError](e.svc.upload(uploadCmd(ArtworkId.unsafe("art-fail"), draft, FileUpload(u))))
          moved  <- e.blobs.stat(key(s"artwork/art-fail/r1-${u.value}"))
          back   <- e.blobs.stat(stagingKey(u))
          record <- e.uploads.find(u)
        yield
          assert(result.isPanic)
          assert(moved.isEmpty && back.isDefined)
          assert(record.exists(_.state.isInstanceOf[StagedUploadState.Received]))
      }
    }

    "reassignOwner (Draft -> OrderLine) and the deleteDraft guard; deleting a draft removes its files" in {
      val draftId1 = ArtworkId.unsafe("art-draft-1")
      val draftId2 = ArtworkId.unsafe("art-draft-2")
      CallContext.asSystem("test") {
        for
          e          <- env()
          _          <- uploadPdf(e, draftId1, draft)
          original   <- stage(e)
          preview    <- stage(e, png, purpose = UploadPurpose.Preview)
          u2         <- e.svc.upload(uploadCmd(draftId2, draft, FileUpload(original, Some(preview))))
          _          <- e.svc.deleteDraft(draftId2)
          afterDel   <- e.svc.getById(draftId2).either
          filesGone  <- Kyo.foreach(u2.latestRevision.file.storedFiles)(f => e.blobs.stat(f.key))
          reassigned <- e.svc.reassignOwner(draftId1, orderLine)
          delBlocked <- e.svc.deleteDraft(draftId1).either
          stolen     <- e.svc.reassignOwner(draftId1, ArtworkOwner.OrderLineRef(OrderId.unsafe("ord-evil"), 0)).either
        yield
          assert(stolen == Left(ArtworkError.NotADraft(draftId1, orderLine)))
          assert(afterDel == Left(ArtworkError.NotFound(draftId2)))
          assert(filesGone.size == 2 && filesGone.forall(_.isEmpty))
          assert(reassigned.owner == orderLine)
          assert(delBlocked == Left(ArtworkError.CannotDeleteNonDraft(draftId1, orderLine)))
      }
    }

    "transferDrafts moves only the guest's drafts to the customer" in {
      val guestShopper = Shopper.Guest(GuestId.unsafe("guest-1"))
      val otherShopper = Shopper.Guest(GuestId.unsafe("guest-2"))
      val customer     = Shopper.Customer(CustomerId.unsafe("cust-1"))
      CallContext.asSystem("test") {
        for
          e      <- env()
          _      <- uploadPdf(e, ArtworkId.unsafe("art-g1"), ArtworkOwner.Draft(guestShopper))
          _      <- uploadPdf(e, ArtworkId.unsafe("art-g2"), ArtworkOwner.Draft(guestShopper))
          _      <- uploadPdf(e, ArtworkId.unsafe("art-o1"), ArtworkOwner.Draft(otherShopper))
          _      <- uploadPdf(e, ArtworkId.unsafe("art-ord"), orderLine)
          moved  <- e.svc.transferDrafts(guestShopper, customer)
          mine   <- e.svc.listByOwner(ArtworkOwner.Draft(customer))
          left   <- e.svc.listByOwner(ArtworkOwner.Draft(guestShopper))
          others <- e.svc.listByOwner(ArtworkOwner.Draft(otherShopper))
        yield
          assert(moved == 2)
          assert(mine.map(_.id.value) == List("art-g1", "art-g2"))
          assert(left.isEmpty)
          assert(others.map(_.id.value) == List("art-o1"))
      }
    }

    "copyDraft copies the latest revision's files server-side into an independent draft" in {
      CallContext.asSystem("test") {
        for
          e          <- env()
          original   <- stage(e)
          preview    <- stage(e, png, purpose = UploadPurpose.Preview)
          source     <- e.svc.upload(uploadCmd(ArtworkId.unsafe("art-src"), draft, FileUpload(original, Some(preview))))
          copy       <- e.svc.copyDraft(source.id, ArtworkId.unsafe("art-copy"))
          _          <- e.svc.deleteDraft(source.id)
          sourceGone <- Kyo.foreach(source.latestRevision.file.storedFiles)(f => e.blobs.stat(f.key))
          copyKept   <- Kyo.foreach(copy.latestRevision.file.storedFiles)(f => e.blobs.stat(f.key))
          _          <- e.svc.reassignOwner(copy.id, orderLine)
          claimed    <- e.svc.copyDraft(copy.id, ArtworkId.unsafe("art-late")).either
        yield
          val (src, cp) = (source.latestRevision.file, copy.latestRevision.file)
          assert(copy.owner == draft && copy.componentKey == source.componentKey)
          assert(copy.status == source.status && copy.revisionCount == 1)
          assert(copy.latestRevision.preflight == source.latestRevision.preflight)
          assert(cp.original == src.original.copy(key = key(s"artwork/art-copy/r1-${original.value}")))
          assert(cp.preview == src.preview.map(_.copy(key = key(s"artwork/art-copy/r1-${preview.value}"))))
          assert(sourceGone.forall(_.isEmpty) && copyKept.size == 2 && copyKept.forall(_.isDefined))
          assert(claimed.left.exists { case ArtworkError.NotADraft(_, _) => true; case _ => false })
      }
    }

    "direct mode: bytes go straight to the store and are verified when claimed; parts are refused" in {
      CallContext.asSystem("test") {
        for
          e       <- env(direct = Some(FakeDirectUploads))
          ticket  <- begin(e, pdf)
          viaApi  <- e.svc.receiveUpload(ticket.id, guest, PartNumber.First, BlobStorage.streamOf(pdf)).either
          missing <- e.svc.upload(uploadCmd(ArtworkId.unsafe("art-direct"), draft, FileUpload(ticket.id))).either
          // The client PUTs the bytes to the presigned URL:
          _    <- e.blobs.put(stagingKey(ticket.id), MediaType.OctetStream, BlobStorage.streamOf(pdf))
          view <- e.svc.upload(uploadCmd(ArtworkId.unsafe("art-direct"), draft, FileUpload(ticket.id)))
          badT <- begin(e, pdf)
          _    <- e.blobs.put(
            stagingKey(badT.id),
            MediaType.OctetStream,
            BlobStorage.streamOf(html ++ Array.fill[Byte](pdf.length - html.length)(32))
          )
          bad      <- e.svc.upload(uploadCmd(ArtworkId.unsafe("art-bad"), draft, FileUpload(badT.id))).either
          badFinal <- e.blobs.stat(key(s"artwork/art-bad/r1-${badT.id.value}"))
          badLeft  <- Kyo.foreach(List(stagingKey(badT.id), key(s"staging/${badT.id.value}.claimed")))(e.blobs.stat)
          // The client may upload a corrected file to its URL and claim again.
          _     <- e.blobs.put(stagingKey(badT.id), MediaType.OctetStream, BlobStorage.streamOf(pdf))
          fixed <- e.svc.upload(uploadCmd(ArtworkId.unsafe("art-bad"), draft, FileUpload(badT.id)))
        yield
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
    }

    "direct mode: bytes swapped at the upload URL after verification are never promoted" in {
      val evil = html ++ Array.fill[Byte](pdf.length - html.length)(32)
      val swapAfterVerification: (StagedUploadRepository, BlobStorage) => BlobKey => Unit < Async =
        (_, store) =>
          opened =>
            // The client re-uploads to its (now empty) URL right after the server read the quarantined copy.
            if opened.value.endsWith(".claimed") then
              Abort
                .run[BlobError](
                  store
                    .put(key(opened.value.stripSuffix(".claimed")), MediaType.OctetStream, BlobStorage.streamOf(evil))
                )
                .unit
            else Kyo.unit
      CallContext.asSystem("test") {
        for
          e      <- env(direct = Some(FakeDirectUploads), afterOpen = swapAfterVerification)
          ticket <- begin(e, pdf)
          _      <- e.blobs.put(stagingKey(ticket.id), MediaType.OctetStream, BlobStorage.streamOf(pdf))
          view   <- e.svc.upload(uploadCmd(ArtworkId.unsafe("art-swap"), draft, FileUpload(ticket.id)))
          final_ <- e.blobs.open(view.latestRevision.file.original.key).map(_.get).map(c => BlobStorage.collect(c.body))
          swapped <- e.blobs.stat(stagingKey(ticket.id))
        yield
          assert(final_.sameElements(pdf))
          assert(view.latestRevision.file.original.sha256 == Sha256.digest(pdf))
          // The swapped object was never used, and is deleted with the claimed upload's leftovers.
          assert(swapped.isEmpty)
      }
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
      CallContext.asSystem("test") {
        for
          e         <- env(smallParts)
          ticket    <- begin(e, pdf3)
          p0        <- sendPart(e, ticket, pdf3, 0)
          p1        <- sendPart(e, ticket, pdf3, 1)
          stored    <- Kyo.foreach(List(0, 1))(n => e.blobs.stat(partKey(ticket.id, n)))
          p2        <- sendPart(e, ticket, pdf3, 2)
          partsGone <- Kyo.foreach(List(0, 1, 2))(n => e.blobs.stat(partKey(ticket.id, n)))
          whole     <- e.blobs.open(stagingKey(ticket.id)).map(_.get).map(c => BlobStorage.collect(c.body))
          view      <- e.svc.upload(uploadCmd(ArtworkId.unsafe("art-parts"), draft, FileUpload(ticket.id)))
        yield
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
    }

    "multi-part: parts arrive in order; the previous part may be sent again" in {
      CallContext.asSystem("test") {
        for
          e        <- env(smallParts)
          ticket   <- begin(e, pdf3)
          early    <- sendPart(e, ticket, pdf3, 1).either
          _        <- sendPart(e, ticket, pdf3, 0)
          skipped  <- sendPart(e, ticket, pdf3, 2).either
          retried  <- sendPart(e, ticket, pdf3, 0)
          _        <- sendPart(e, ticket, pdf3, 1)
          retried1 <- sendPart(e, ticket, pdf3, 1)
          beyond   <- e.svc.receiveUpload(ticket.id, guest, part(3), BlobStorage.streamOf(pdf3.take(10))).either
          done     <- sendPart(e, ticket, pdf3, 2)
          again    <- sendPart(e, ticket, pdf3, 1).either
        yield
          assert(early == Left(ArtworkError.UnexpectedPart(ticket.id, part(1), part(0))))
          assert(skipped == Left(ArtworkError.UnexpectedPart(ticket.id, part(2), part(1))))
          assert(retried == UploadProgress.PartStored(ticket.id, part(1)))
          assert(retried1 == UploadProgress.PartStored(ticket.id, part(2)))
          assert(beyond == Left(ArtworkError.UnexpectedPart(ticket.id, part(3), part(2))))
          assert(done.isInstanceOf[UploadProgress.Complete])
          assert(again == Left(ArtworkError.UploadAlreadyReceived(ticket.id)))
      }
    }

    "multi-part: a part of the wrong size is refused and not kept" in {
      CallContext.asSystem("test") {
        for
          e      <- env(smallParts)
          ticket <- begin(e, pdf3)
          short0 <- e.svc.receiveUpload(ticket.id, guest, part(0), BlobStorage.streamOf(pdf3.take(partSize - 1))).either
          no0    <- e.blobs.stat(partKey(ticket.id, 0))
          _      <- sendPart(e, ticket, pdf3, 0)
          long1  <- e.svc
            .receiveUpload(ticket.id, guest, part(1), BlobStorage.streamOf(pdf3.slice(partSize, 2 * partSize + 1)))
            .either
          no1    <- e.blobs.stat(partKey(ticket.id, 1))
          p1     <- sendPart(e, ticket, pdf3, 1)
          short2 <- e.svc
            .receiveUpload(ticket.id, guest, part(2), BlobStorage.streamOf(pdf3.drop(2 * partSize + 1)))
            .either
          record <- e.uploads.find(ticket.id)
        yield
          def mismatch(expected: Int, got: Int) =
            Left(ArtworkError.FileRejected(ContentRejection.SizeMismatch(expected.bytes, got.bytes)))
          assert(short0 == mismatch(partSize, partSize - 1) && no0.isEmpty)
          assert(long1 == mismatch(partSize, partSize + 1) && no1.isEmpty)
          assert(p1 == UploadProgress.PartStored(ticket.id, part(2)))
          assert(short2 == mismatch(1000, 999))
          assert(record.map(_.state).contains(StagedUploadState.Receiving(part(2))))
      }
    }

    "multi-part: a wrong file type is refused with the first part" in {
      val fake = html ++ Array.fill[Byte](2 * partSize)(' '.toByte)
      CallContext.asSystem("test") {
        for
          e      <- env(smallParts)
          ticket <- begin(e, fake)
          first  <- sendPart(e, ticket, fake, 0).either
          kept   <- e.blobs.stat(partKey(ticket.id, 0))
          next   <- sendPart(e, ticket, fake, 1).either
        yield
          assert(first.left.exists {
            case ArtworkError.FileRejected(_: ContentRejection.UnsupportedFormat) => true; case _ => false
          })
          assert(kept.isEmpty)
          assert(next == Left(ArtworkError.UnexpectedPart(ticket.id, part(1), part(0))))
      }
    }

    "multi-part: a file refused once assembled discards its parts and starts over" in {
      val svg =
        utf8("""<svg xmlns="http://www.w3.org/2000/svg">""" + " " * (2 * partSize) + "<script>alert(1)</script></svg>")
      CallContext.asSystem("test") {
        for
          e        <- env(smallParts)
          ticket   <- begin(e, svg)
          _        <- sendPart(e, ticket, svg, 0)
          _        <- sendPart(e, ticket, svg, 1)
          last     <- sendPart(e, ticket, svg, 2).either
          leftover <- Kyo.foreach(
            List(stagingKey(ticket.id), partKey(ticket.id, 0), partKey(ticket.id, 1), partKey(ticket.id, 2))
          )(e.blobs.stat)
          record  <- e.uploads.find(ticket.id)
          restart <- sendPart(e, ticket, svg, 0)
        yield
          assert(last.left.exists {
            case ArtworkError.FileRejected(_: ContentRejection.UnsafeContent) => true; case _ => false
          })
          assert(leftover.forall(_.isEmpty))
          assert(record.map(_.state).contains(StagedUploadState.Receiving(PartNumber.First)))
          assert(restart == UploadProgress.PartStored(ticket.id, part(1)))
      }
    }

    "purging an expired upload deletes the parts it received" in {
      CallContext.asSystem("test") {
        for
          e      <- env(smallParts)
          ticket <- begin(e, pdf3)
          _      <- sendPart(e, ticket, pdf3, 0)
          _      <- sendPart(e, ticket, pdf3, 1)
          staged <- e.uploads.find(ticket.id).map(_.get)
          _      <- e.uploads.remove(ticket.id)
          _      <- e.uploads.insert(staged.copy(expiresAt = Instant.EPOCH))
          // A part that landed without being recorded (e.g. its request lost a race) is deleted too.
          _      <- e.blobs.put(partKey(ticket.id, 2), MediaType.OctetStream, BlobStorage.streamOf(pdf3.take(10)))
          purged <- e.svc.purgeExpiredUploads
          parts  <- Kyo.foreach(List(0, 1, 2))(n => e.blobs.stat(partKey(ticket.id, n)))
        yield assert(purged == 1 && parts.forall(_.isEmpty))
      }
    }

    "signing in hands the guest's unclaimed uploads to the customer" in {
      val guestShopper = Shopper.Guest(GuestId.unsafe("guest-1"))
      val customer     = UploadOwner.Shopper(Shopper.Customer(CustomerId.unsafe("cust-1")))
      CallContext.asSystem("test") {
        for
          e        <- env(smallParts)
          received <- stage(e, pdf)
          ticket   <- begin(e, pdf3)
          _        <- sendPart(e, ticket, pdf3, 0)
          _        <- e.svc.transferDrafts(guestShopper, Shopper.Customer(CustomerId.unsafe("cust-1")))
          asGuest  <- sendPart(e, ticket, pdf3, 1).either
          _        <- sendPart(e, ticket, pdf3, 1, customer)
          _        <- sendPart(e, ticket, pdf3, 2, customer)
          claimed  <- e.svc.upload(
            uploadCmd(
              ArtworkId.unsafe("art-signed-in"),
              ArtworkOwner.Draft(Shopper.Customer(CustomerId.unsafe("cust-1"))),
              FileUpload(ticket.id, None)
            ).copy(uploadedBy = customer)
          )
          stolen <- e.svc.upload(uploadCmd(ArtworkId.unsafe("art-guest"), draft, FileUpload(received))).either
        yield
          assert(asGuest == Left(ArtworkError.UploadNotFound(ticket.id)))
          assert(claimed.latestRevision.file.original.sha256 == Sha256.digest(pdf3))
          assert(stolen == Left(ArtworkError.UploadNotFound(received)))
      }
    }

    "the last part sent again after completion (its answer was lost) answers Complete again, storing nothing" in {
      CallContext.asSystem("test") {
        for
          one      <- env()
          single   <- begin(one, pdf)
          first    <- sendPart(one, single, pdf, 0)
          replay   <- one.svc.receiveUpload(single.id, guest, PartNumber.First, BlobStorage.streamOf(pdf))
          stranger <- one.svc.receiveUpload(single.id, other, PartNumber.First, BlobStorage.streamOf(pdf)).either
          e        <- env(smallParts)
          multi    <- begin(e, pdf3)
          _        <- sendPart(e, multi, pdf3, 0)
          _        <- sendPart(e, multi, pdf3, 1)
          done     <- sendPart(e, multi, pdf3, 2)
          opened   <- e.opens.get
          replay2  <- sendPart(e, multi, pdf3, 2)
          reopened <- e.opens.get
          middle   <- sendPart(e, multi, pdf3, 1).either
          leftover <- Kyo.foreach(List(0, 1, 2))(n => e.blobs.stat(partKey(multi.id, n)))
          claimed  <- e.svc.upload(uploadCmd(ArtworkId.unsafe("art-replayed"), draft, FileUpload(multi.id)))
        yield
          assert(first.isInstanceOf[UploadProgress.Complete] && replay == first)
          assert(stranger == Left(ArtworkError.UploadNotFound(single.id)))
          assert(done.isInstanceOf[UploadProgress.Complete] && replay2 == done && reopened == opened)
          assert(middle == Left(ArtworkError.UploadAlreadyReceived(multi.id)))
          assert(leftover.forall(_.isEmpty))
          assert(claimed.latestRevision.file.original.sha256 == Sha256.digest(pdf3))
      }
    }

    "a one-part upload is promoted by moving its verified part, without reading it back" in {
      CallContext.asSystem("test") {
        for
          e      <- env()
          ticket <- begin(e, pdf)
          done   <- sendPart(e, ticket, pdf, 0)
          opened <- e.opens.get
          part   <- e.blobs.stat(partKey(ticket.id, 0))
          whole  <- e.blobs.open(stagingKey(ticket.id)).map(_.get).map(c => BlobStorage.collect(c.body))
        yield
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
    }

    "a part whose upload is purged while its bytes are stored is not recorded, and its bytes are deleted" in {
      val purgeMidPart: (StagedUploadRepository, BlobStorage) => BlobKey => Unit < Async =
        (uploads, _) =>
          written =>
            if written.value.endsWith(".part1") then
              CallContext.asSystem("test") {
                uploads
                  .find(UploadId.unsafe(written.value.stripPrefix("staging/").stripSuffix(".part1")))
                  .map(found => Kyo.foreachDiscard(found.toList)(u => uploads.remove(u.id)))
              }
            else Kyo.unit
      CallContext.asSystem("test") {
        for
          e      <- env(smallParts, beforePut = purgeMidPart)
          ticket <- begin(e, pdf3)
          _      <- sendPart(e, ticket, pdf3, 0)
          late   <- sendPart(e, ticket, pdf3, 1).either
          record <- e.uploads.find(ticket.id)
          bytes  <- e.blobs.stat(partKey(ticket.id, 1))
        yield
          assert(late == Left(ArtworkError.UploadNotFound(ticket.id)))
          assert(record.isEmpty && bytes.isEmpty)
      }
    }

    "a part that loses the race to a concurrent request: fine when it got the upload there too, a conflict otherwise" in {
      def racing(to: PartNumber => StagedUploadState): (StagedUploadRepository, BlobStorage) => BlobKey => Unit <
        Async =
        (uploads, _) =>
          written =>
            if written.value.endsWith(".part1") then
              val id = UploadId.unsafe(written.value.stripPrefix("staging/").stripSuffix(".part1"))
              CallContext.asSystem("test")(
                uploads.transition(id, StagedUploadState.Receiving(part(1)), to(part(1))).unit
              )
            else Kyo.unit
      CallContext.asSystem("test") {
        for
          retried    <- env(smallParts, beforePut = racing(p => StagedUploadState.Receiving(p.next)))
          t1         <- begin(retried, pdf3)
          _          <- sendPart(retried, t1, pdf3, 0)
          sameResult <- sendPart(retried, t1, pdf3, 1)
          restarted  <- env(smallParts, beforePut = racing(_ => StagedUploadState.Receiving(PartNumber.First)))
          t2         <- begin(restarted, pdf3)
          _          <- sendPart(restarted, t2, pdf3, 0)
          conflict   <- sendPart(restarted, t2, pdf3, 1).either
          state2     <- restarted.uploads.find(t2.id).map(_.map(_.state))
        yield
          assert(sameResult == UploadProgress.PartStored(t1.id, part(2)))
          assert(conflict == Left(ArtworkError.UnexpectedPart(t2.id, part(1), PartNumber.First)))
          assert(state2.contains(StagedUploadState.Receiving(PartNumber.First)))
      }
    }

    "an upload reserved by another claim cannot be claimed; the claim's other uploads are released" in {
      CallContext.asSystem("test") {
        for
          e        <- env()
          original <- stage(e)
          preview  <- stage(e, png, purpose = UploadPurpose.Preview)
          busy     <- e.uploads.find(preview).map(_.get.state)
          content = busy match
            case StagedUploadState.Received(c) => c
            case other                         => throw new IllegalStateException(s"not received: $other")
          _    <- e.uploads.transition(preview, busy, StagedUploadState.Claiming(content))
          lost <- e.svc
            .upload(uploadCmd(ArtworkId.unsafe("art-race"), draft, FileUpload(original, Some(preview))))
            .either
          origRec <- e.uploads.find(original).map(_.map(_.state))
          alone   <- e.svc.upload(uploadCmd(ArtworkId.unsafe("art-race"), draft, FileUpload(original)))
        yield
          assert(lost == Left(ArtworkError.UploadNotFound(preview)))
          assert(origRec.exists(_.isInstanceOf[StagedUploadState.Received]))
          assert(alone.latestRevision.file.preview.isEmpty)
      }
    }

    "a through-API upload that never completed is never verified from the store at claim time" in {
      CallContext.asSystem("test") {
        for
          e      <- env(smallParts)
          ticket <- begin(e, pdf3)
          _      <- sendPart(e, ticket, pdf3, 0)
          // Bytes appear under the staging key without the parts having been received:
          _     <- e.blobs.put(stagingKey(ticket.id), MediaType.OctetStream, BlobStorage.streamOf(pdf3))
          claim <- e.svc.upload(uploadCmd(ArtworkId.unsafe("art-early"), draft, FileUpload(ticket.id))).either
        yield assert(claim == Left(ArtworkError.UploadNotReceived(ticket.id)))
      }
    }

    "an owner may have only so many open uploads; expired and other owners' uploads do not count" in {
      val two = ArtworkStoragePolicy.default.copy(maxOpenUploads = 2)
      CallContext.asSystem("test") {
        for
          e        <- env(two)
          _        <- begin(e, pdf)
          _        <- begin(e, pdf)
          third    <- begin(e, pdf).either
          others   <- begin(e, pdf, owner = other).either
          lapsed   <- env(two.copy(uploadTtl = Duration.Zero))
          _        <- begin(lapsed, pdf)
          _        <- begin(lapsed, pdf)
          afterTtl <- begin(lapsed, pdf).either
        yield
          assert(third == Left(ArtworkError.TooManyOpenUploads(2)))
          assert(others.isRight && afterTtl.isRight)
      }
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
