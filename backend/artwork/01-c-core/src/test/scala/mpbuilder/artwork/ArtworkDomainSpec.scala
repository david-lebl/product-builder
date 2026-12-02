package mpbuilder.artwork

import mpbuilder.artwork.core.*
import mpbuilder.shared.*
import kyo.*
import kyo.test.*
import java.nio.charset.StandardCharsets
import java.time.Instant

class ArtworkDomainSpec extends Test[Any]:

  private val now      = Instant.parse("2026-03-10T10:00:00Z")
  private val pdfBytes =
    Chunk.from("%PDF-1.4\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF\n".getBytes(StandardCharsets.UTF_8))
  private val pngBytes = Chunk.from(
    Array(
      0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x00, 0x00, 0x00, 0x0d, 0x49, 0x48, 0x44, 0x52, 0x00, 0x00, 0x00,
      0x01, 0x00, 0x00, 0x00, 0x01, 0x08, 0x06, 0x00, 0x00, 0x00, 0x1f, 0x15, 0xc4, 0x89, 0x00, 0x00, 0x00, 0x0a, 0x49,
      0x44, 0x41, 0x54, 0x78, 0x9c, 0x63, 0x00, 0x01, 0x00, 0x00, 0x05, 0x00, 0x01, 0x0d, 0x0a, 0x2d, 0xb4, 0x00, 0x00,
      0x00, 0x00, 0x49, 0x45, 0x4e, 0x44, 0xae, 0x42, 0x60, 0x82
    ).map(_.toByte)
  )
  private val pdfDataUrl = NonEmptyString.unsafe(DataUrl.encode("application/pdf", pdfBytes))
  private val pngDataUrl = NonEmptyString.unsafe(DataUrl.encode("image/png", pngBytes))
  private val svgDataUrl = NonEmptyString.unsafe("data:image/svg+xml;base64,PHN2Zz48L3N2Zz4=")

  private val a5Req = PreflightRequirement(
    expectedTrimSize = Dimension2D.A5,
    dimensionToleranceMm = NonNegativeMm.unsafe(1),
    requiredBleed = NonNegativeMm.unsafe(3),
    minResolutionDpi = 300,
    expectedPageCount = Some(2),
    requireEmbeddedFonts = true
  )

  private val goodFile = ArtworkFileUpload(
    fileName = NonEmptyString.unsafe("flyer-v1.pdf"),
    mimeType = NonEmptyString.unsafe("application/pdf"),
    sizeBytes = pdfBytes.size.toLong,
    downloadUrl = Some(pdfDataUrl)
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

  private def inMemoryRepo: ArtworkRepository < Sync =
    AtomicRef.init(Map.empty[ArtworkId, ArtworkSubmission]).map { ref =>
      new ArtworkRepository:
        override def findById(id: ArtworkId): Option[ArtworkSubmission] < Async =
          ref.get.map(_.get(id))
        override def findByOwner(owner: ArtworkOwner): List[ArtworkSubmission] < Async =
          ref.get.map(_.values.filter(_.owner == owner).toList)
        override def save(submission: ArtworkSubmission): Unit < Async =
          ref.update(_ + (submission.id -> submission))
        override def delete(id: ArtworkId): Unit < Async =
          ref.update(_ - id)
        override def reassignDraftOwner(from: Shopper, to: Shopper): Int < Async =
          val fromOwner = ArtworkOwner.Draft(from)
          val toOwner   = ArtworkOwner.Draft(to)
          ref
            .getAndUpdate(_.view.mapValues(s => if s.owner == fromOwner then s.withOwner(toOwner) else s).toMap)
            .map(_.values.count(_.owner == fromOwner))
    }

  private def servicesWith(
      policy: ArtworkStoragePolicy = ArtworkStoragePolicy.default,
      publicBaseUrl: Option[String] = None
  ): (ArtworkService, BlobStorage, EventBus) < Sync =
    for
      bus   <- EventBus.init
      repo  <- inMemoryRepo
      blobs <- BlobStorage.inMemory(publicBaseUrl = publicBaseUrl, maxBytes = policy.maxAllowedFileBytes)
    yield (ArtworkServiceLive.make(repo, blobs, bus, policy), blobs, bus)

  private def services: (ArtworkService, BlobStorage, EventBus) < Sync =
    servicesWith()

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
      val owner = ArtworkOwner.OrderLineRef(OrderId.unsafe("ord-1"), lineIndex = 0)

      locally {
        for
          (svc, _, bus) <- services
          queue         <- bus.subscribe
          v1        <- svc.upload(UploadArtworkCmd(artId, owner, ComponentKey.Main, 1, goodFile, badSpecs, Some(a5Req)))
          blockAppr <- svc.approve(artId, opId, overrideWarningsOrFailures = false).either
          chg       <- svc.requestChanges(artId, NonEmptyString.unsafe("Please add 3mm bleed and embed fonts"))
          v2        <- svc.uploadRevision(
            UploadRevisionCmd(
              artId,
              goodFile.copy(fileName = NonEmptyString.unsafe("flyer-v2.pdf")),
              goodSpecs,
              Some(a5Req)
            )
          )
          approved  <- svc.approve(artId, opId)
          noMoreRev <- svc.uploadRevision(UploadRevisionCmd(artId, goodFile, goodSpecs, Some(a5Req))).either
          events    <- queue.drain
          ev1 = events(0)
          ev2 = events(1)
          ev3 = events(2)
          ev4 = events(3)
        yield {
          assert(v1.status == ArtworkStatus.PreflightFailed)
          assert(blockAppr == Left(ArtworkError.CannotApproveFailedPreflight(artId)))
          assert(chg.status.isInstanceOf[ArtworkStatus.ChangesRequested])
          assert(v2.status == ArtworkStatus.PreflightPassed)
          assert(v2.revisionCount == 2)
          assert(v2.allRevisions.size == 2)
          assert(v2.allRevisions.map(_.revisionNumber) == List(1, 2))
          assert(v2.createdAt == v1.latestRevision.uploadedAt)
          assert(v2.latestRevision.revisionNumber == 2)
          assert(approved.status.isInstanceOf[ArtworkStatus.OperatorApproved])
          assert(noMoreRev.isLeft)
          assert(ev1.isInstanceOf[ArtworkUploaded])
          assert(ev2.isInstanceOf[ArtworkChangesRequested])
          assert(ev3.isInstanceOf[ArtworkUploaded])
          assert(ev4.isInstanceOf[ArtworkApproved])
        }
      }
    }

    "URL metadata, reassignOwner (Draft -> OrderLine), transferDrafts, and deleteDraft guard work cleanly" in {
      val draftId1        = ArtworkId.unsafe("art-draft-1")
      val draftId2        = ArtworkId.unsafe("art-draft-2")
      val guestOwn        = ArtworkOwner.Draft(Shopper.Guest(GuestId.unsafe("guest-42")))
      val custShopper     = Shopper.Customer(CustomerId.unsafe("cust-42"))
      val custOwn         = ArtworkOwner.Draft(custShopper)
      val lineOwner       = ArtworkOwner.OrderLineRef(OrderId.unsafe("ord-42"), lineIndex = 0)
      val fileWithPreview = goodFile.copy(previewUrl = Some(svgDataUrl))

      for
        (svc, _, _) <- servicesWith(publicBaseUrl = Some("/api/v1/blobs"))
        u1          <- svc.upload(
          UploadArtworkCmd(draftId1, guestOwn, ComponentKey.Main, 1, fileWithPreview, goodSpecs, Some(a5Req))
        )
        u2 <- svc.upload(UploadArtworkCmd(draftId2, guestOwn, ComponentKey.Main, 1, goodFile, goodSpecs, Some(a5Req)))
        moved      <- svc.transferDrafts(Shopper.Guest(GuestId.unsafe("guest-42")), custShopper)
        afterMove  <- svc.listByOwner(custOwn)
        _          <- svc.deleteDraft(draftId2)
        afterDel   <- svc.getById(draftId2).either
        reassigned <- svc.reassignOwner(draftId1, lineOwner)
        notADraft  <- svc.reassignOwner(draftId1, custOwn).either
        delBlocked <- svc.deleteDraft(draftId1).either
      yield {
        assert(u1.latestRevision.file.downloadUrl.exists(_.value.startsWith("/api/v1/blobs/artwork/")))
        assert(u1.latestRevision.file.previewUrl.exists(_.value.endsWith(".preview")))
        assert(
          u2.latestRevision.file.shareableUrl == s"https://assets.printcraft.demo/artwork/${draftId2.value}/r1-flyer-v1.pdf"
        )
        assert(moved == 2)
        assert(afterMove.map(_.id).toSet == Set(draftId1, draftId2))
        assert(afterDel == Left(ArtworkError.NotFound(draftId2)))
        assert(reassigned.owner == lineOwner)
        assert(notADraft == Left(ArtworkError.NotADraft(draftId1, lineOwner)))
        assert(delBlocked == Left(ArtworkError.CannotDeleteNonDraft(draftId1, lineOwner)))
      }
    }

    "storage policy rejects non-data URLs, unknown formats, unsafe SVGs, and PDF previews, and stores detected MIME" in {
      val owner      = ArtworkOwner.Draft(Shopper.Guest(GuestId.unsafe("sess-sec")))
      val tinyPolicy = ArtworkStoragePolicy(
        maxPreviewBytes = 80L,
        standardMaxFileBytes = 100L,
        b2bMaxFileBytes = 200L
      )

      val extUrlFile  = goodFile.copy(downloadUrl = Some(NonEmptyString.unsafe("https://evil.example/a.pdf")))
      val blobUrlFile = goodFile.copy(downloadUrl = Some(NonEmptyString.unsafe("blob:https://shop.example/123")))
      val htmlBytes   = Chunk.from("<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8))
      val htmlFile    =
        goodFile.copy(downloadUrl = Some(NonEmptyString.unsafe(DataUrl.encode("application/pdf", htmlBytes))))
      val evilSvg     = Chunk.from("<svg><script>alert(1)</script></svg>".getBytes(StandardCharsets.UTF_8))
      val evilSvgFile =
        goodFile.copy(downloadUrl = Some(NonEmptyString.unsafe(DataUrl.encode("image/svg+xml", evilSvg))))
      val pdfPreviewFile = goodFile.copy(previewUrl = Some(pdfDataUrl))
      val spoofedMimePng = ArtworkFileUpload(
        fileName = NonEmptyString.unsafe("photo.png"),
        mimeType = NonEmptyString.unsafe("text/html"),
        sizeBytes = pngBytes.size.toLong,
        downloadUrl = Some(NonEmptyString.unsafe(DataUrl.encode("text/html", pngBytes)))
      )
      // Invalid base64 '@' characters that estimate > 100 bytes MUST fail with TooLarge BEFORE decoding!
      val overMaxInvalidB64 = NonEmptyString.unsafe("data:application/pdf;base64," + ("@" * 140))
      val oversizedStandard = goodFile.copy(downloadUrl = Some(overMaxInvalidB64))
      val oversizedPreview  =
        goodFile.copy(previewUrl = Some(NonEmptyString.unsafe(DataUrl.encode("image/png", Chunk.fill(90)(0.toByte)))))

      for
        (svc, blobs, _) <- servicesWith(policy = tinyPolicy, publicBaseUrl = Some("/api/v1/blobs"))
        rExt            <- svc
          .upload(UploadArtworkCmd(ArtworkId.unsafe("a-ext"), owner, ComponentKey.Main, 1, extUrlFile, goodSpecs))
          .either
        rBlob <- svc
          .upload(UploadArtworkCmd(ArtworkId.unsafe("a-blob"), owner, ComponentKey.Main, 1, blobUrlFile, goodSpecs))
          .either
        rHtml <- svc
          .upload(UploadArtworkCmd(ArtworkId.unsafe("a-html"), owner, ComponentKey.Main, 1, htmlFile, goodSpecs))
          .either
        rSvg <- svc
          .upload(UploadArtworkCmd(ArtworkId.unsafe("a-svg"), owner, ComponentKey.Main, 1, evilSvgFile, goodSpecs))
          .either
        rPrev <- svc
          .upload(UploadArtworkCmd(ArtworkId.unsafe("a-prev"), owner, ComponentKey.Main, 1, pdfPreviewFile, goodSpecs))
          .either
        rBig <- svc
          .upload(
            UploadArtworkCmd(ArtworkId.unsafe("a-big"), owner, ComponentKey.Main, 1, oversizedStandard, goodSpecs)
          )
          .either
        rPrevB <- svc
          .upload(UploadArtworkCmd(ArtworkId.unsafe("a-pb"), owner, ComponentKey.Main, 1, oversizedPreview, goodSpecs))
          .either
        okPng <- svc.upload(
          UploadArtworkCmd(ArtworkId.unsafe("a-png"), owner, ComponentKey.Main, 1, spoofedMimePng, goodSpecs)
        )
        stored <- blobs.get(okPng.latestRevision.file.storageKey.value)
      yield {
        assert(rExt == Left(ArtworkError.FileRejected(BlobError.UnsupportedUrl("only data: URLs are allowed"))))
        assert(rBlob == Left(ArtworkError.FileRejected(BlobError.UnsupportedUrl("only data: URLs are allowed"))))
        assert(rHtml.left.exists {
          case ArtworkError.FileRejected(_: BlobError.UnsupportedFormat) => true; case _ => false
        })
        assert(rSvg.left.exists { case ArtworkError.FileRejected(_: BlobError.UnsafeContent) => true; case _ => false })
        assert(rPrev.left.exists {
          case ArtworkError.FileRejected(_: BlobError.UnsupportedFormat) => true; case _ => false
        })
        assert(rBig.left.exists { case ArtworkError.FileRejected(_: BlobError.TooLarge) => true; case _ => false })
        assert(rPrevB.left.exists { case ArtworkError.FileRejected(_: BlobError.TooLarge) => true; case _ => false })
        assert(okPng.latestRevision.file.mimeType.value == "image/png")
        assert(stored.map(_.meta.mimeType).contains("image/png"))
      }
    }

    "revision caps are enforced before storing for Standard and B2B, and Staff has no cap" in {
      val owner  = ArtworkOwner.OrderLineRef(OrderId.unsafe("ord-cap"), lineIndex = 0)
      val policy = ArtworkStoragePolicy(standardMaxRevisions = 2, b2bMaxRevisions = 3)
      val artStd = ArtworkId.unsafe("art-cap-std")
      val artB2b = ArtworkId.unsafe("art-cap-b2b")
      val artStf = ArtworkId.unsafe("art-cap-stf")

      for
        (svc, blobs, _) <- servicesWith(policy = policy)
        // Standard: 2 revisions allowed, 3rd rejected before storing blob
        _ <- svc.upload(
          UploadArtworkCmd(artStd, owner, ComponentKey.Main, 1, goodFile, goodSpecs, uploader = Uploader.Standard)
        )
        _    <- svc.uploadRevision(UploadRevisionCmd(artStd, goodFile, goodSpecs, uploader = Uploader.Standard))
        std3 <- svc.uploadRevision(UploadRevisionCmd(artStd, goodFile, goodSpecs, uploader = Uploader.Standard)).either
        stdBlob3 <- blobs.get(s"artwork/${artStd.value}/r3-flyer-v1.pdf")
        // B2B: 3 revisions allowed, 4th rejected before storing blob
        _ <- svc.upload(
          UploadArtworkCmd(artB2b, owner, ComponentKey.Main, 1, goodFile, goodSpecs, uploader = Uploader.B2b)
        )
        _    <- svc.uploadRevision(UploadRevisionCmd(artB2b, goodFile, goodSpecs, uploader = Uploader.B2b))
        _    <- svc.uploadRevision(UploadRevisionCmd(artB2b, goodFile, goodSpecs, uploader = Uploader.B2b))
        b2b4 <- svc.uploadRevision(UploadRevisionCmd(artB2b, goodFile, goodSpecs, uploader = Uploader.B2b)).either
        // Staff: unlimited revisions
        _ <- svc.upload(
          UploadArtworkCmd(artStf, owner, ComponentKey.Main, 1, goodFile, goodSpecs, uploader = Uploader.Staff)
        )
        _    <- svc.uploadRevision(UploadRevisionCmd(artStf, goodFile, goodSpecs, uploader = Uploader.Staff))
        _    <- svc.uploadRevision(UploadRevisionCmd(artStf, goodFile, goodSpecs, uploader = Uploader.Staff))
        stf4 <- svc.uploadRevision(UploadRevisionCmd(artStf, goodFile, goodSpecs, uploader = Uploader.Staff))
      yield {
        assert(std3 == Left(ArtworkError.RevisionLimitExceeded(artStd, 2)))
        assert(stdBlob3.isEmpty)
        assert(b2b4 == Left(ArtworkError.RevisionLimitExceeded(artB2b, 3)))
        assert(stf4.revisionCount == 4)
      }
    }

    "no orphaned blobs remain on rejected preview, failed repository save, or draft deletion" in {
      val owner           = ArtworkOwner.Draft(Shopper.Guest(GuestId.unsafe("sess-orphan")))
      val idBadPrev       = ArtworkId.unsafe("art-bad-prev")
      val idSaveFail      = ArtworkId.unsafe("art-save-fail")
      val idDraft         = ArtworkId.unsafe("art-del-blobs")
      val badPreviewFile  = goodFile.copy(previewUrl = Some(pdfDataUrl))
      val goodWithPreview = goodFile.copy(previewUrl = Some(svgDataUrl))

      val failingRepo = new ArtworkRepository:
        override def findById(id: ArtworkId): Option[ArtworkSubmission] < Async          = None
        override def findByOwner(owner: ArtworkOwner): List[ArtworkSubmission] < Async = Nil
        override def save(submission: ArtworkSubmission): Unit < Async =
          Abort.panic(new RuntimeException("simulated DB failure"))
        override def delete(id: ArtworkId): Unit < Async                         = Kyo.unit
        override def reassignDraftOwner(from: Shopper, to: Shopper): Int < Async = 0

      for
        (svc, blobs, _) <- services
        bus             <- EventBus.init
        blobsOnFail     <- BlobStorage.inMemory(maxBytes = ArtworkStoragePolicy.default.maxAllowedFileBytes)
        failingSvc = ArtworkServiceLive.make(failingRepo, blobsOnFail, bus)

        // 1. Rejected preview deletes the already-stored original
        badPrevRes <- svc
          .upload(UploadArtworkCmd(idBadPrev, owner, ComponentKey.Main, 1, badPreviewFile, goodSpecs))
          .either
        origAfterPrevFail <- blobs.get(s"artwork/${idBadPrev.value}/r1-flyer-v1.pdf")

        // 2. Database write failure deletes both original and preview blobs
        saveFailRes <- Abort.run[Throwable](
          failingSvc.upload(UploadArtworkCmd(idSaveFail, owner, ComponentKey.Main, 1, goodWithPreview, goodSpecs))
        )
        origAfterSaveFail <- blobsOnFail.get(s"artwork/${idSaveFail.value}/r1-flyer-v1.pdf")
        prevAfterSaveFail <- blobsOnFail.get(s"artwork/${idSaveFail.value}/r1-flyer-v1.pdf.preview")

        // 3. Deleting a multi-revision draft removes all revision originals & previews
        _ <- svc.upload(UploadArtworkCmd(idDraft, owner, ComponentKey.Main, 1, goodWithPreview, goodSpecs))
        _ <- svc.uploadRevision(
          UploadRevisionCmd(idDraft, goodWithPreview.copy(fileName = NonEmptyString.unsafe("flyer-v2.pdf")), goodSpecs)
        )
        _      <- svc.deleteDraft(idDraft)
        r1Orig <- blobs.get(s"artwork/${idDraft.value}/r1-flyer-v1.pdf")
        r1Prev <- blobs.get(s"artwork/${idDraft.value}/r1-flyer-v1.pdf.preview")
        r2Orig <- blobs.get(s"artwork/${idDraft.value}/r2-flyer-v2.pdf")
        r2Prev <- blobs.get(s"artwork/${idDraft.value}/r2-flyer-v2.pdf.preview")
      yield {
        assert(badPrevRes.isLeft)
        assert(origAfterPrevFail.isEmpty)
        assert(saveFailRes.isPanic)
        assert(origAfterSaveFail.isEmpty)
        assert(prevAfterSaveFail.isEmpty)
        assert(r1Orig.isEmpty && r1Prev.isEmpty && r2Orig.isEmpty && r2Prev.isEmpty)
      }
    }
  }
