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
    requireEmbeddedFonts = true,
  )

  /** Metadata only (no bytes): nothing is stored, the declared type and size are kept. */
  private val goodFile = FileUpload(
    fileName = NonEmptyString.unsafe("flyer-v1.pdf"),
    declaredMimeType = NonEmptyString.unsafe("application/pdf"),
    declaredSizeBytes = 2_400_000L,
  )

  private val pdfUrl = NonEmptyString.unsafe(DataUrl.encode("application/pdf", Chunk.from("%PDF-1.7\n%%EOF".getBytes("UTF-8"))))

  private val badSpecs = ExtractedFileSpecs(
    resolutionDpi = 120,                   // FAIL (< 200)
    trimSize = Dimension2D.A4,             // FAIL (expected A5)
    bleed = NonNegativeMm.zero,            // FAIL (< 3mm)
    colorSpace = ColorSpace.RGB,           // WARNING
    pageCount = 1,                         // FAIL (expected 2)
    fontsEmbedded = false,                 // FAIL
  )

  private val goodSpecs = ExtractedFileSpecs(
    resolutionDpi = 300,
    trimSize = Dimension2D.A5.rotated,     // rotated A5 still matches!
    bleed = NonNegativeMm.unsafe(3),
    colorSpace = ColorSpace.CMYK,
    pageCount = 2,
    fontsEmbedded = true,
  )

  private def inMemoryRepo: ArtworkRepository < Sync =
    AtomicRef.init(Map.empty[ArtworkId, ArtworkSubmission]).map { ref =>
      new ArtworkRepository:
        override def findById(id: ArtworkId): Option[ArtworkSubmission] < Async =
          ref.get.map(_.get(id))
        override def save(submission: ArtworkSubmission): Unit < Async =
          ref.update(_ + (submission.id -> submission))
        override def delete(id: ArtworkId): Unit < Async =
          ref.update(_ - id)
        override def findByOwner(owner: ArtworkOwner): List[ArtworkSubmission] < Async =
          ref.get.map(_.values.filter(_.owner == owner).toList.sortBy(_.id.value))
    }

  private def servicesWith(policy: ArtworkStoragePolicy): (ArtworkService, EventBus, BlobStorage) < Sync =
    for
      bus   <- EventBus.init
      repo  <- inMemoryRepo
      blobs <- BlobStorage.inMemory()
    yield (ArtworkServiceLive.make(repo, bus, blobs, policy), bus, blobs)

  private def services: (ArtworkService, EventBus) < Sync =
    servicesWith(ArtworkStoragePolicy.default).map((svc, bus, _) => (svc, bus))

  private def upload(id: ArtworkId, owner: ArtworkOwner, file: FileUpload = goodFile, specs: ExtractedFileSpecs = goodSpecs) =
    UploadArtworkCmd(id, owner, ComponentKey.Main, file, specs, Some(a5Req), Uploader.Standard)

  private def revision(id: ArtworkId, file: FileUpload = goodFile, uploader: Uploader = Uploader.Standard) =
    UploadRevisionCmd(id, file, goodSpecs, Some(a5Req), uploader)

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
          (svc, bus) <- services
          queue     <- bus.subscribe
          v1        <- svc.upload(upload(artId, owner, specs = badSpecs))
          blockAppr <- svc.approve(artId, opId, overrideWarningsOrFailures = false).either
          chg       <- svc.requestChanges(artId, NonEmptyString.unsafe("Please add 3mm bleed and embed fonts"))
          v2        <- svc.uploadRevision(revision(artId, goodFile.copy(fileName = NonEmptyString.unsafe("flyer-v2.pdf"))))
          approved  <- svc.approve(artId, opId)
          noMoreRev <- svc.uploadRevision(revision(artId)).either
          events    <- queue.drain
          ev1        = events(0)
          ev2        = events(1)
          ev3        = events(2)
          ev4        = events(3)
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

    "requestChanges and reject announce distinct events carrying the component" in {
      val owner = ArtworkOwner.OrderLineRef(OrderId.unsafe("ord-2"), lineIndex = 0)
      val opId  = EmployeeId.unsafe("emp-prepress")
      val a1    = ArtworkId.unsafe("art-review-1")
      val a2    = ArtworkId.unsafe("art-review-2")
      for
        (svc, bus) <- services
        queue      <- bus.subscribe
        _          <- svc.upload(upload(a1, owner))
        _          <- svc.upload(upload(a2, owner))
        _          <- svc.requestChanges(a1, NonEmptyString.unsafe("Add bleed"))
        _          <- svc.reject(a2, opId, NonEmptyString.unsafe("Wrong product"))
        events     <- queue.drain
      yield
        assert(events.collect { case e: ArtworkChangesRequested => (e.artworkId, e.componentKey, e.notes.value) } ==
          Chunk((a1, ComponentKey.Main, "Add bleed")))
        assert(events.collect { case e: ArtworkRejected => (e.artworkId, e.rejectedBy, e.reason.value) } ==
          Chunk((a2, opId, "Wrong product")))
    }

    "URL metadata, reassignOwner (Draft -> OrderLine), and deleteDraft guard work cleanly" in {
      val draftId1  = ArtworkId.unsafe("art-draft-1")
      val draftId2  = ArtworkId.unsafe("art-draft-2")
      val draftOwn  = ArtworkOwner.Draft(Shopper.Guest(GuestId.unsafe("guest-42")))
      val lineOwner = ArtworkOwner.OrderLineRef(OrderId.unsafe("ord-42"), lineIndex = 0)
      val fileWithUrls = goodFile.copy(
        downloadUrl = Some(NonEmptyString.unsafe("blob:https://shop.example/flyer-v1")),
        previewUrl = Some(NonEmptyString.unsafe("data:image/svg+xml;base64,PHN2Zz48L3N2Zz4=")),
      )

      for
        (svc, _)   <- services
        u1         <- svc.upload(upload(draftId1, draftOwn, fileWithUrls))
        u2         <- svc.upload(upload(draftId2, draftOwn))
        // Delete draft2 succeeds
        _          <- svc.deleteDraft(draftId2)
        afterDel   <- svc.getById(draftId2).either
        // Reassign draft1 to OrderLineRef succeeds
        reassigned <- svc.reassignOwner(draftId1, lineOwner)
        // Deleting an order-owned artwork fails with CannotDeleteNonDraft
        delBlocked <- svc.deleteDraft(draftId1).either
        // An artwork already claimed by an order can never be moved to another owner
        stolen     <- svc.reassignOwner(draftId1, ArtworkOwner.OrderLineRef(OrderId.unsafe("ord-evil"), 0)).either
      yield {
        assert(stolen == Left(ArtworkError.NotADraft(draftId1, lineOwner)))
        assert(u1.latestRevision.file.shareableUrl == "blob:https://shop.example/flyer-v1")
        assert(u2.latestRevision.file.shareableUrl == "https://assets.printcraft.demo/artwork/art-draft-2/r1-flyer-v1.pdf")
        assert(
          u2.latestRevision.file.copy(downloadUrl = Some(NonEmptyString.unsafe("/api/v1/blobs/artwork/art-draft-2/r1-flyer-v1.pdf"))).shareableUrl ==
            "/api/v1/blobs/artwork/art-draft-2/r1-flyer-v1.pdf"
        )
        assert(afterDel == Left(ArtworkError.NotFound(draftId2)))
        assert(reassigned.owner == lineOwner)
        assert(delBlocked == Left(ArtworkError.CannotDeleteNonDraft(draftId1, lineOwner)))
      }
    }

    "transferDrafts moves only the guest's drafts to the customer" in {
      val guest    = Shopper.Guest(GuestId.unsafe("guest-1"))
      val other    = Shopper.Guest(GuestId.unsafe("guest-2"))
      val customer = Shopper.Customer(CustomerId.unsafe("cust-1"))
      def up(id: String, owner: ArtworkOwner) = upload(ArtworkId.unsafe(id), owner)
      for
        (svc, _) <- services
        _        <- svc.upload(up("art-g1", ArtworkOwner.Draft(guest)))
        _        <- svc.upload(up("art-g2", ArtworkOwner.Draft(guest)))
        _        <- svc.upload(up("art-o1", ArtworkOwner.Draft(other)))
        _        <- svc.upload(up("art-ord", ArtworkOwner.OrderLineRef(OrderId.unsafe("ord-1"), 0)))
        moved    <- svc.transferDrafts(guest, customer)
        mine     <- svc.listByOwner(ArtworkOwner.Draft(customer))
        left     <- svc.listByOwner(ArtworkOwner.Draft(guest))
        others   <- svc.listByOwner(ArtworkOwner.Draft(other))
      yield {
        assert(moved == 2)
        assert(mine.map(_.id.value) == List("art-g1", "art-g2"))
        assert(left.isEmpty)
        assert(others.map(_.id.value) == List("art-o1"))
      }
    }

    "uploadRevision caps revisions per uploader tier (staff are not capped); a capped revision stores nothing" in {
      val id     = ArtworkId.unsafe("art-capped")
      val owner  = ArtworkOwner.OrderLineRef(OrderId.unsafe("ord-7"), lineIndex = 0)
      val policy = ArtworkStoragePolicy.default.copy(standard = ArtworkStoragePolicy.default.standard.copy(maxRevisionsPerArtwork = 2))
      val withBytes = goodFile.copy(downloadUrl = Some(pdfUrl))
      for
        (svc, _, blobs) <- servicesWith(policy)
        _               <- svc.upload(upload(id, owner, withBytes))
        second          <- svc.uploadRevision(revision(id, withBytes))
        third           <- svc.uploadRevision(revision(id, withBytes)).either
        orphan          <- blobs.get("artwork/art-capped/r3-flyer-v1.pdf")
        staff           <- svc.uploadRevision(revision(id, withBytes, Uploader.Staff))
      yield {
        assert(second.revisionCount == 2)
        assert(third == Left(ArtworkError.TooManyRevisions(id, 2)))
        assert(orphan.isEmpty)
        assert(staff.revisionCount == 3)
      }
    }

    "stored files: refused formats and failed records leave nothing behind; deleting a draft removes its files" in {
      val draft = ArtworkOwner.Draft(Shopper.Guest(GuestId.unsafe("guest-9")))
      val html  = NonEmptyString.unsafe(DataUrl.encode("text/html", Chunk.from("<html><script>x</script></html>".getBytes("UTF-8"))))
      for
        (svc, _, blobs) <- servicesWith(ArtworkStoragePolicy.default)
        refused         <- svc.upload(upload(ArtworkId.unsafe("art-html"), draft, goodFile.copy(downloadUrl = Some(html)))).either
        noHtml          <- blobs.get("artwork/art-html/r1-flyer-v1.pdf")
        badIndex        <- svc.upload(upload(ArtworkId.unsafe("art-bad"), draft, goodFile.copy(downloadUrl = Some(pdfUrl))).copy(versionIndex = 0)).either
        noBad           <- blobs.get("artwork/art-bad/r1-flyer-v1.pdf")
        kept            <- svc.upload(upload(ArtworkId.unsafe("art-ok"), draft, goodFile.copy(downloadUrl = Some(pdfUrl))))
        stored          <- blobs.get("artwork/art-ok/r1-flyer-v1.pdf")
        _               <- svc.deleteDraft(kept.id)
        deleted         <- blobs.get("artwork/art-ok/r1-flyer-v1.pdf")
      yield {
        assert(refused.left.exists { case ArtworkError.FileRejected(_: BlobError.UnsupportedFormat) => true; case _ => false })
        assert(noHtml.isEmpty)
        assert(badIndex == Left(ArtworkError.InvalidVersionIndex(0)))
        assert(noBad.isEmpty)
        assert(kept.latestRevision.file.mimeType.value == "application/pdf")
        assert(stored.isDefined)
        assert(deleted.isEmpty)
      }
    }

    "copyDraft duplicates the latest revision and its stored file into an independent draft" in {
      val draft = ArtworkOwner.Draft(Shopper.Guest(GuestId.unsafe("guest-7")))
      for
        (svc, _, blobs) <- servicesWith(ArtworkStoragePolicy.default)
        source          <- svc.upload(upload(ArtworkId.unsafe("art-src"), draft, goodFile.copy(downloadUrl = Some(pdfUrl))))
        copy            <- svc.copyDraft(source.id, ArtworkId.unsafe("art-copy"))
        copiedBlob      <- blobs.get("artwork/art-copy/r1-flyer-v1.pdf")
        _               <- svc.deleteDraft(source.id)
        sourceGone      <- blobs.get("artwork/art-src/r1-flyer-v1.pdf")
        copyKept        <- blobs.get("artwork/art-copy/r1-flyer-v1.pdf")
        metaOnly        <- svc.upload(upload(ArtworkId.unsafe("art-meta"), draft))
        metaCopy        <- svc.copyDraft(metaOnly.id, ArtworkId.unsafe("art-meta-copy"))
        _               <- svc.reassignOwner(metaOnly.id, ArtworkOwner.OrderLineRef(OrderId.unsafe("ord-1"), 0))
        claimed         <- svc.copyDraft(metaOnly.id, ArtworkId.unsafe("art-late")).either
      yield {
        assert(copy.owner == draft && copy.componentKey == source.componentKey)
        assert(copy.status == source.status && copy.revisionCount == 1)
        assert(copy.latestRevision.preflight == source.latestRevision.preflight)
        assert(copy.latestRevision.file.storageKey.value == "artwork/art-copy/r1-flyer-v1.pdf")
        assert(copiedBlob.isDefined && sourceGone.isEmpty && copyKept.isDefined)
        assert(metaCopy.latestRevision.file.sizeBytes == metaOnly.latestRevision.file.sizeBytes)
        assert(claimed.left.exists { case ArtworkError.NotADraft(_, _) => true; case _ => false })
      }
    }

    "storage policy: defaults are sane, B2B gets more, ingest rules and request ceiling derive from it" in {
      val p = ArtworkStoragePolicy.default
      assert(p.allowedFormats.nonEmpty && p.maxPreviewBytes > 0 && p.standard.maxFileBytes > 0)
      assert(p.standard.maxRevisionsPerArtwork >= 1)
      assert(p.maxUploadRequestBytes <= Int.MaxValue)
      assert(p.b2b.maxFileBytes > p.standard.maxFileBytes)
      assert(p.b2b.maxRevisionsPerArtwork > p.standard.maxRevisionsPerArtwork)
      assert(p.revisionCap(Uploader.B2b).contains(p.b2b.maxRevisionsPerArtwork) && p.revisionCap(Uploader.Staff).isEmpty)
      assert(p.maxFileBytes(Uploader.Staff) == p.b2b.maxFileBytes)
      assert(p.ingestRules(Uploader.Standard).original.maxBytes == p.standard.maxFileBytes)
      assert(p.ingestRules(Uploader.Standard).preview.allowedFormats == p.previewFormats.toSet)
      assert(p.maxUploadRequestBytes > p.b2b.maxFileBytes * 4 / 3)
    }
  }
