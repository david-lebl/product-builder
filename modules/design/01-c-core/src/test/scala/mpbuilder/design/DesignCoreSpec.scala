package mpbuilder.design

import mpbuilder.design.core.*
import mpbuilder.shared.*
import kyo.*
import kyo.test.*

class DesignCoreSpec extends Test[Any]:

  private val ctxEn = TemplateContext(Language.En, year = 2027)
  private val ctxCs = TemplateContext(Language.Cs, year = 2027)

  private def close(a: Double, b: Double, eps: Double = 0.02): Boolean = math.abs(a - b) <= eps

  private final case class TestDesignEnv(
      design: DesignService,
      production: DesignProductionService,
      blobs: BlobStorage
  )

  private def makeTestEnv(renderer: PdfRenderer = StubPdfRenderer): TestDesignEnv < Sync =
    for
      projRef  <- AtomicRef.init(Map.empty[DesignId, DesignProject])
      assetRef <- AtomicRef.init(Map.empty[AssetId, DesignAssetRecord])
      ownerRef <- AtomicRef.init(Map.empty[Shopper, Set[AssetId]])
      snapRef  <- AtomicRef.init(Map.empty[DesignSnapshotId, DesignSnapshot])
      outRef   <- AtomicRef.init(Map.empty[ProductionOutputId, ProductionOutput])
      blobs    <- BlobStorage.inMemory
    yield
      val repo = new DesignRepository:
        def findById(id: DesignId): AppIO[Option[DesignProject]]    = projRef.get.map(_.get(id))
        def findByOwner(owner: Shopper): AppIO[List[DesignProject]] =
          projRef.get.map(_.values.filter(_.owner == owner).toList)
        def save(project: DesignProject): AppIO[Unit] = projRef.update(_ + (project.id -> project))
        def delete(id: DesignId): AppIO[Unit]         = projRef.update(_ - id)

      val assetRepo = new DesignAssetRepository:
        def save(asset: DesignAssetRecord, owner: Shopper): AppIO[Unit] =
          assetRef.update(_ + (asset.id -> asset)) *>
            ownerRef.update(m => m.updated(owner, m.getOrElse(owner, Set.empty) + asset.id))
        def findOwnedById(owner: Shopper, id: AssetId): AppIO[Option[DesignAssetRecord]] =
          for
            owned <- ownerRef.get.map(_.getOrElse(owner, Set.empty))
            rec   <- if owned.contains(id) then assetRef.get.map(_.get(id)) else Kyo.lift(None)
          yield rec
        def findOwnedBySha256s(owner: Shopper, sha256s: List[Sha256Digest]): AppIO[List[DesignAssetRecord]] =
          val wanted = sha256s.toSet
          for
            owned <- ownerRef.get.map(_.getOrElse(owner, Set.empty))
            all   <- assetRef.get
          yield owned.toList.flatMap(all.get).filter(a => wanted.contains(a.sha256))
        def findByIds(ids: Set[AssetId]): AppIO[Map[AssetId, DesignAssetRecord]] =
          assetRef.get.map(_.view.filterKeys(ids.contains).toMap)
        def transferOwner(from: Shopper, to: Shopper): AppIO[Int] =
          ownerRef.modify { m =>
            val moving = m.getOrElse(from, Set.empty)
            if moving.isEmpty then (0, m)
            else (moving.size, (m - from).updated(to, m.getOrElse(to, Set.empty) ++ moving))
          }

      val snapRepo = new DesignSnapshotRepository:
        def insert(snapshot: DesignSnapshot): AppIO[Unit] = snapRef.update(_ + (snapshot.id -> snapshot))
        def findById(id: DesignSnapshotId): AppIO[Option[DesignSnapshot]] = snapRef.get.map(_.get(id))
        def findByOrder(orderId: OrderId): AppIO[List[DesignSnapshot]]    =
          snapRef.get.map(_.values.filter(_.orderId == orderId).toList)

      val outRepo = new ProductionOutputRepository:
        def save(output: ProductionOutput): AppIO[Unit]                       = outRef.update(_ + (output.id -> output))
        def findById(id: ProductionOutputId): AppIO[Option[ProductionOutput]] = outRef.get.map(_.get(id))
        def findByOrder(orderId: OrderId): AppIO[List[ProductionOutput]]      =
          outRef.get.map(_.values.filter(_.orderId == orderId).toList)
        def claimQueued(limit: Int): AppIO[List[ProductionOutput]] =
          outRef.modify { m =>
            val toClaim = m.values
              .filter(_.status == ProductionOutputStatus.Queued)
              .toList
              .sortBy(o => (o.createdAt, o.id.value))
              .take(math.max(1, limit))
              .map(_.copy(status = ProductionOutputStatus.Generating))
            val updated = toClaim.foldLeft(m)((acc, o) => acc + (o.id -> o))
            (toClaim, updated)
          }
        def requeueStaleGenerating(olderThan: java.time.Instant): AppIO[Int] =
          outRef.modify { m =>
            var n       = 0
            val updated = m.map { case (id, o) =>
              if o.status == ProductionOutputStatus.Generating && o.createdAt.isBefore(olderThan) then
                n += 1
                id -> o.copy(status = ProductionOutputStatus.Queued)
              else id -> o
            }
            (n, updated)
          }

      TestDesignEnv(
        DesignServiceLive.make(repo, assetRepo, snapRepo, blobs),
        DesignProductionServiceLive.make(snapRepo, assetRepo, outRepo, blobs, renderer),
        blobs
      )

  "Design model & geometry" - {
    "colours parse, normalise and reject garbage" in {
      assert(DesignColor.parse("#ABC").toOption.map(_.hex).contains("#aabbcc"))
      assert(DesignColor.parse(" #4F46E5 ").toOption.map(_.hex).contains("#4f46e5"))
      assert(DesignColor.parse("red").isFailure)
      assert(DesignColor.parse("#12345g").isFailure)
      assert(DesignColor.fromRgb(255, 0, 16).hex == "#ff0010")
    }

    "format boxes include bleed, safe margin and the binding strip" in {
      val f = DesignPresets.format(DesignProductKind.WallCalendar)
      assert(f.bleedBox == Rect(-3, -3, 216, 303))
      assert(f.safeBox.y == 10.0) // binding (10 mm) is deeper than the 8 mm safe margin
      assert(f.bindingZone.exists(_.height == 13.0))
    }

    "rotated frames report correct bounds and hit-testing" in {
      val fr = Placement(0, 0, 20, 10, rotation = 90)
      val b  = fr.bounds
      assert(close(b.width, 10) && close(b.height, 20))
      assert(close(b.x, 5) && close(b.y, -5))
      assert(fr.contains(Point(10, -4)))
      assert(!fr.contains(Point(1, 1)))
    }

    "resizing an unrotated frame from the SE handle keeps the NW corner" in {
      val start = Placement(10, 10, 40, 20)
      val res   = DesignGeometry.resize(start, Handle.SE, Point(70, 50), keepAspect = false, fromCenter = false)
      assert(res == Placement(10, 10, 60, 40))
    }

    "aspect-locked corner resize scales uniformly" in {
      val start = Placement(0, 0, 40, 20)
      val res   = DesignGeometry.resize(start, Handle.SE, Point(80, 25), keepAspect = true, fromCenter = false)
      assert(close(res.width / res.height, 2.0))
      assert(res.x == 0.0 && res.y == 0.0)
    }

    "resizing a rotated frame keeps the opposite corner fixed in page space" in {
      val start   = Placement(50, 50, 40, 20, rotation = 30)
      val anchor  = start.corners.head // NW corner stays put when dragging SE
      val pointer = DesignGeometry.rotateAround(Point(start.x + 60, start.y + 35), start.center, 30)
      val res     = DesignGeometry.resize(start, Handle.SE, pointer, keepAspect = false, fromCenter = false)
      val newNw   = res.corners.head
      assert(close(newNw.x, anchor.x, 0.05) && close(newNw.y, anchor.y, 0.05))
      assert(close(res.width, 60, 0.05) && close(res.height, 35, 0.05))
    }

    "rotation snaps to right angles and 15° steps" in {
      val fr = Placement(0, 0, 10, 10)
      assert(DesignGeometry.rotate(fr, Point(5, -20), snap = false).rotation == 0.0)
      assert(DesignGeometry.rotate(fr, Point(30, 6), snap = false).rotation == 90.0)
      assert(DesignGeometry.rotate(fr, Point(20, -9), snap = true).rotation == 45.0)
    }

    "snapping pulls a moving box onto the page centre line" in {
      val f     = DesignPresets.format(DesignProductKind.Flyer)
      val lines = DesignGeometry.snapLines(f, Nil)
      val box   = Rect(10, 10, 20, 20)
      val res   = DesignGeometry.snapMove(box, 53.5, 0, lines, tolerance = 2)
      assert(close(box.centerX + res.dx, f.trimWidthMm / 2))
      assert(res.guides.exists(_.axis == GuideAxis.Vertical))
    }

    "image placement covers the frame and reports effective DPI" in {
      val fr = Placement(0, 0, 100, 50)
      val p  = DesignGeometry.imagePlacement(fr, ImageCrop(), 2000, 2000)
      assert(close(p.width, 100) && close(p.height, 100))
      assert(close(p.y, -25))
      // 2000 px over 100 mm (3.94 in) ≈ 508 DPI
      assert(DesignGeometry.effectiveDpi(fr, ImageCrop(), 2000, 2000) == 508)
      assert(DesignGeometry.effectiveDpi(fr, ImageCrop(zoom = 2.0), 2000, 2000) == 254)
    }
  }

  "Calendar math" - {
    "month grids start on the right weekday and know ISO weeks" in {
      val spec = CalendarSpec(year = 2027, month = 2, weekStart = WeekStart.Monday)
      val rows = CalendarMath.monthGrid(spec)
      // 1 Feb 2027 is a Monday
      assert(rows.head.cells.head.day.contains(1))
      assert(rows.flatMap(_.cells.flatMap(_.day)).size == 28)
      assert(rows.head.isoWeek == 5)
      val sunday = CalendarMath.monthGrid(spec.copy(weekStart = WeekStart.Sunday))
      assert(sunday.head.cells(1).day.contains(1))
    }

    "Czech holidays include Easter Monday and Good Friday" in {
      val h = CalendarMath.czechHolidays(2027)
      assert(CalendarMath.easterSunday(2027) == java.time.LocalDate.of(2027, 3, 28))
      assert(h.contains(java.time.LocalDate.of(2027, 3, 29)))
      assert(h.contains(java.time.LocalDate.of(2027, 3, 26)))
      assert(h.contains(java.time.LocalDate.of(2027, 10, 28)))
      assert(h.size == 13)
    }

    "labels are localised" in {
      assert(CalendarMath.monthName(3, Language.Cs) == "Březen")
      assert(CalendarMath.weekdayLabel(WeekStart.Monday, 0, Language.En) == "Mo")
      assert(CalendarMath.weekdayLabel(WeekStart.Sunday, 0, Language.Cs) == "Ne")
    }
  }

  "Templates" - {
    "every template builds a valid document in both languages" in {
      DesignTemplates.all.foreach { t =>
        List(ctxEn, ctxCs).foreach { ctx =>
          val doc = DesignTemplates.instantiate(t, ctx)
          assert(DesignValidation.validate(doc).isSuccess, s"${t.key} invalid: ${DesignValidation.validate(doc)}")
          assert(doc.pagePolicy.allows(doc.pages.size) || doc.pagePolicy.isFixed, t.key)
        }
      }
    }

    "wall calendar has a cover and 12 consecutive months" in {
      val doc =
        DesignTemplates.instantiate(DesignTemplates.find("wall-calendar-photo").get, ctxCs.copy(startMonth = 11))
      assert(doc.pages.size == 13)
      val months = doc.allElements.collect { case DesignElement(_, _, ElementContent.Calendar(s), _, _, _) =>
        (s.year, s.month)
      }
      assert(months.head == (2027, 11))
      assert(months(2) == (2028, 1))
      assert(
        doc.allElements
          .collect { case DesignElement(_, _, ElementContent.Calendar(s), _, _, _) => s.holidays }
          .forall(_ == HolidaySet.Czech)
      )
    }

    "templates adapt to the configured format and single-sided page count" in {
      val fmt = DesignFormat(90, 50, bleedMm = 2, safeMarginMm = 3)
      val doc = DesignTemplates.instantiate(
        DesignTemplates.find("bc-classic").get,
        ctxEn.copy(
          format = Some(fmt),
          pageCount = Some(1),
          product = Some(ProductBinding(DesignProductKind.BusinessCard, Some(CategoryId.unsafe("cat-business-cards"))))
        )
      )
      assert(doc.format == fmt)
      assert(doc.pages.size == 1 && doc.pagePolicy.isFixed)
      assert(doc.product.categoryId.contains(CategoryId.unsafe("cat-business-cards")))
      assert(doc.allElements.forall(_.frame.x < 90))
    }

    "category ids map to editor product kinds" in {
      assert(DesignPresets.kindForCategory("cat-business-cards") == DesignProductKind.BusinessCard)
      assert(DesignPresets.kindForCategory("cat-calendars") == DesignProductKind.WallCalendar)
      assert(DesignPresets.kindForCategory("cat-roll-ups") == DesignProductKind.Poster)
      assert(DesignPresets.kindForCategory("cat-stickers") == DesignProductKind.Sticker)
      assert(DesignPresets.kindForCategory("cat-cups") == DesignProductKind.Custom)
    }
  }

  "Die-cut geometry & contour tracing" - {
    def makeMask(w: Int, h: Int, bounds: Rect)(opaque: (Int, Int) => Boolean): AlphaMask =
      val bytes = new Array[Byte](w * h)
      var y     = 0
      while y < h do
        var x = 0
        while x < w do
          bytes(y * w + x) = if opaque(x, y) then 255.toByte else 0.toByte
          x += 1
        y += 1
      AlphaMask(w, h, bytes, bounds)

    "parametric cut shapes produce closed contours fitting the trim box" in {
      val box    = Rect(0, 0, 80, 60)
      val shapes = List(
        CutShape.Rectangle(0),
        CutShape.Rectangle(8),
        CutShape.Ellipse,
        CutShape.Pill,
        CutShape.Polygon(6, 0),
        CutShape.Polygon(6, 4),
        CutShape.Star(5, 0.5),
        CutShape.Heart,
        CutShape.Arch,
        CutShape.ScallopedBadge(12)
      )
      shapes.foreach { s =>
        val path = CutGeometry.shapePath(s, box)
        assert(path.nonEmpty, s.toString)
        assert(CutGeometry.outerLoopCount(path) == 1, s.toString)
        val b = CutGeometry.bounds(path).get
        assert(b.width > 50 && b.height > 40, s"$s bounds $b")
        assert(CutGeometry.containsPoint(path, Point(box.centerX, box.centerY)), s"$s should contain center")
        val d = CutGeometry.toSvgPathD(path)
        assert(d.startsWith("M") && d.endsWith("Z"), s.toString)
      }
      // Circle area ≈ π r² (r = 40 -> ~5026.5 mm²)
      val circle = CutGeometry.shapePath(CutShape.Ellipse, Rect(0, 0, 80, 80))
      val area   = CutGeometry.area(circle.contours.head)
      assert(math.abs(area - math.Pi * 40 * 40) < 25.0, s"circle area $area")
    }

    "auto-contour traces a transparent shape with accurate outward offset and live field reuse" in {
      // 100x100 px covering 100x100 mm (1 px/mm): centered 40x40 mm opaque square at [30..70, 30..70]
      val mask  = makeMask(100, 100, Rect(0, 0, 100, 100))((x, y) => x >= 30 && x < 70 && y >= 30 && y < 70)
      val field = ContourTracer.buildDistanceField(mask, maxExpandMm = 10.0)
      val r1 = ContourTracer.traceFromField(field, TraceOptions(offsetMm = 1.0, bridgeGapsMm = 0.0, smoothingMm = 0.25))
      val r2 = ContourTracer.traceFromField(field, TraceOptions(offsetMm = 5.0, bridgeGapsMm = 0.0, smoothingMm = 0.25))

      assert(r1.hasTransparency && r1.islandCount == 1 && r1.holeCount == 0)
      assert(r2.islandCount == 1)
      val b1 = CutGeometry.bounds(r1.path).get
      val b2 = CutGeometry.bounds(r2.path).get
      // 40 mm square + 2*offset on each axis
      assert(math.abs(b1.width - 42.0) < 2.0 && math.abs(b1.height - 42.0) < 2.0, s"b1=$b1")
      assert(math.abs(b2.width - 50.0) < 2.0 && math.abs(b2.height - 50.0) < 2.0, s"b2=$b2")
      assert(CutGeometry.area(r2.path.contours.head) > CutGeometry.area(r1.path.contours.head))
    }

    "auto-contour bridges gaps between nearby islands when bridgeGapsMm is enabled" in {
      // Two 20x20 mm squares separated by a 4 mm gap (x in [20..40) and [44..64), y in [40..60))
      val mask = makeMask(100, 100, Rect(0, 0, 100, 100)) { (x, y) =>
        y >= 40 && y < 60 && ((x >= 20 && x < 40) || (x >= 44 && x < 64))
      }
      val separate = ContourTracer.trace(mask, TraceOptions(offsetMm = 0.5, bridgeGapsMm = 0.0))
      val merged   = ContourTracer.trace(mask, TraceOptions(offsetMm = 1.0, bridgeGapsMm = 3.0))
      assert(separate.islandCount == 2, s"expected 2 separate islands, got ${separate.islandCount}")
      assert(merged.islandCount == 1, s"expected merged single island, got ${merged.islandCount}")
    }

    "auto-contour handles interior holes, fully opaque images and empty masks" in {
      // Thick ring: outer radius 32 mm, inner hole radius 14 mm centered at (50, 50)
      val ring = makeMask(100, 100, Rect(0, 0, 100, 100)) { (x, y) =>
        val d = math.hypot(x - 50.0, y - 50.0)
        d <= 32.0 && d >= 14.0
      }
      val noHoles   = ContourTracer.trace(ring, TraceOptions(offsetMm = 1.0, bridgeGapsMm = 0.0, includeHoles = false))
      val withHoles = ContourTracer.trace(ring, TraceOptions(offsetMm = 1.0, bridgeGapsMm = 0.0, includeHoles = true))
      assert(noHoles.islandCount == 1 && noHoles.holeCount == 0 && noHoles.path.contours.size == 1)
      assert(withHoles.islandCount == 1 && withHoles.holeCount == 1 && withHoles.path.contours.size == 2)

      val opaque = makeMask(40, 40, Rect(0, 0, 40, 40))((_, _) => true)
      val rOp    = ContourTracer.trace(opaque, TraceOptions(offsetMm = 0.0, bridgeGapsMm = 0.0))
      assert(!rOp.hasTransparency && rOp.islandCount == 1)

      val empty = makeMask(40, 40, Rect(0, 0, 40, 40))((_, _) => false)
      val rEm   = ContourTracer.trace(empty)
      assert(rEm.path.isEmpty && rEm.islandCount == 0)
    }

    "preflight checks empty cut paths, disconnected islands, sharp corners and shaped safe area" in {
      val baseDoc = DesignTemplates.blank(ctxEn, DesignProductKind.Sticker)

      // 1. Empty AutoContour → Error
      val emptyCut    = DesignOps.setCutShape(baseDoc, CutShape.AutoContour())
      val emptyIssues = DesignPreflight.check(emptyCut)
      assert(emptyIssues.exists(i => i.severity == IssueSeverity.Error && i.kind == IssueKind.EmptyCutPath))

      // 2. Disconnected islands: flagged on ThruCut, allowed on KissCut
      val twoLoops = VectorPath(
        Vector(
          CutGeometry.roundedRect(Rect(5, 25, 25, 25), 2),
          CutGeometry.roundedRect(Rect(50, 25, 25, 25), 2)
        )
      )
      val thruIslands = DesignOps.updateAutoContourPath(emptyCut, twoLoops)
      assert(DesignPreflight.check(thruIslands).exists(_.kind == IssueKind.DisconnectedCutIslands(2)))
      val kissIslands = DesignOps.setCutKind(thruIslands, CutKind.KissCut)
      assert(!DesignPreflight.check(kissIslands).exists(_.kind.isInstanceOf[IssueKind.DisconnectedCutIslands]))

      // 3. Sharp star tips → SharpCutCorners warning
      val spiky = DesignOps.setCutShape(baseDoc, CutShape.Star(points = 8, innerRatio = 0.2))
      assert(DesignPreflight.check(spiky).exists(_.kind.isInstanceOf[IssueKind.SharpCutCorners]))

      // 4. Shaped safe area: text in corner of an 80x80 circular sticker is inside rectangular safeBox [3..77]
      //    but outside the circle!
      val cornerText = DesignElement(
        ElementId.unsafe("corner-txt"),
        Placement(5, 5, 12, 8),
        ElementContent.Text("Hi", TextStyle(sizePt = 10))
      )
      val centerText = DesignElement(
        ElementId.unsafe("center-txt"),
        Placement(25, 35, 30, 10),
        ElementContent.Text("Ok", TextStyle(sizePt = 10))
      )
      val withTexts = DesignOps.addElement(
        DesignOps.addElement(baseDoc, baseDoc.pages.head.id, cornerText),
        baseDoc.pages.head.id,
        centerText
      )
      val safeIssues = DesignPreflight.check(withTexts).filter(_.kind == IssueKind.OutsideSafeArea)
      assert(safeIssues.map(_.elementId).contains(Some(cornerText.id)))
      assert(!safeIssues.map(_.elementId).contains(Some(centerText.id)))
    }

    "SVG renderer clips preview to cut contour, shows kiss-cut backing and toggles cut-line layer" in {
      val doc  = DesignTemplates.instantiate(DesignTemplates.find("sticker-rounded-label").get, ctxEn)
      val page = doc.pages.head
      val prev =
        DesignSvg.renderPage(doc, page, RenderOptions(_ => None, RenderMode.Preview, idPrefix = "s", clipToTrim = true))
      assert(prev.contains("""clip-rule="evenodd""""))
      assert(prev.contains("stroke-dasharray")) // kiss-cut preview outline
      assert(!prev.contains("""data-ve-layer="cut""""))

      val printClean = DesignSvg.renderPage(doc, page, RenderOptions(_ => None, RenderMode.Print, idPrefix = "p"))
      assert(!printClean.contains("""data-ve-layer="cut""""))

      val withCut = DesignSvg.renderPage(
        doc,
        page,
        RenderOptions(_ => None, RenderMode.Editor, idPrefix = "e", includeCutLines = true)
      )
      assert(withCut.contains("""data-ve-layer="cut""""))
      assert(withCut.contains("""data-ve-cut="kiss-cut""""))
      assert(withCut.contains("""data-ve-cut="backing""""))
    }

    "validation rejects invalid cut specifications" in {
      val base = DesignTemplates.blank(ctxEn, DesignProductKind.Sticker)
      assert(DesignValidation.validate(DesignOps.setCutShape(base, CutShape.Polygon(2, 0))).isFailure)
      assert(DesignValidation.validate(DesignOps.setCutShape(base, CutShape.Star(5, 1.5))).isFailure)
      assert(DesignValidation.validate(DesignOps.setCutShape(base, CutShape.Rectangle(-2))).isFailure)
      val nanPath = VectorPath(Vector(VectorContour(Point(Double.NaN, 0), Vector(PathSegment.LineTo(Point(10, 10))))))
      assert(
        DesignValidation.validate(DesignOps.setCutShape(base, CutShape.AutoContour(cachedPath = nanPath))).isFailure
      )
    }
  }

  "Operations" - {
    val base  = DesignTemplates.instantiate(DesignTemplates.find("photobook-classic").get, ctxEn)
    val page1 = base.pages.head

    "duplicate, move, reorder and delete keep ids unique" in {
      val ids           = page1.elements.take(2).map(_.id).toSet
      val (dup, newIds) = DesignOps.duplicateElements(base, page1.id, ids)
      assert(newIds.size == 2)
      assert(DesignValidation.validate(dup).isSuccess)
      val moved = DesignOps.moveElements(dup, page1.id, newIds.toSet, 5, -5)
      val back  = DesignOps.reorder(moved, page1.id, newIds.head, LayerMove.ToBack)
      assert(back.page(page1.id).get.elements.head.id == newIds.head)
      val removed = DesignOps.removeElements(back, page1.id, newIds.toSet)
      assert(removed.page(page1.id).get.elements.size == page1.elements.size)
    }

    "photo book pages are added and removed in sheet pairs within the policy" in {
      val (added, _) = DesignOps.addPages(base, page1.id).toOption.get
      assert(added.pages.size == base.pages.size + 2)
      val removed = DesignOps.removePage(added, added.pages(3).id).toOption.get
      assert(removed.pages.size == base.pages.size)
      assert(DesignOps.removePage(base, page1.id).isLeft) // already at minimum
    }

    "aligning a single element centres it on the trim box" in {
      val el  = page1.elements.last
      val doc = DesignOps.align(base, page1.id, Set(el.id), AlignMode.CenterH)
      val b   = doc.page(page1.id).get.element(el.id).get.frame.bounds
      assert(close(b.centerX, base.format.trimWidthMm / 2))
    }

    "layouts keep placed photos and calendar start re-targets all months" in {
      val asset  = ImageAsset(AssetId.unsafe("img-1"), "a.jpg", "image/jpeg", 3000, 2000, 1000)
      val inner  = base.pages(1)
      val slot   = DesignOps.firstEmptySlot(inner).get
      val placed = DesignOps.placeImage(DesignOps.addAsset(base, asset), inner.id, slot, asset.id)
      val grid   = PageLayouts.apply(placed, inner.id, PageLayout.Grid4, Language.En)
      val images =
        grid.page(inner.id).get.elements.collect { case DesignElement(_, _, i: ElementContent.Image, _, _, _) => i }
      assert(images.size == 4)
      assert(images.head.asset.contains(asset.id))
      assert(DesignValidation.validate(grid).isSuccess)

      val cal = DesignTemplates.instantiate(DesignTemplates.find("desk-calendar").get, ctxEn)
      val re  = DesignOps.setCalendarStart(cal, 2028, 7)
      val ms  = re.allElements.collect { case DesignElement(_, _, ElementContent.Calendar(s), _, _, _) =>
        (s.year, s.month)
      }
      assert(ms.head == (2028, 7) && ms.last == (2029, 6))
    }
  }

  "Preflight & rendering" - {
    "preflight flags empty slots, low resolution, unsafe text and missing bleed" in {
      val f    = DesignPresets.format(DesignProductKind.Flyer)
      val low  = ImageAsset(AssetId.unsafe("low"), "low.jpg", "image/jpeg", 400, 300, 1000)
      val page = DesignPage(
        PageId.unsafe("p"),
        PageRole.Single,
        elements = Vector(
          DesignElement(ElementId.unsafe("e1"), Placement(10, 10, 50, 40), ElementContent.Image(None)),
          DesignElement(ElementId.unsafe("e2"), Placement(10, 60, 120, 90), ElementContent.Image(Some(low.id))),
          DesignElement(
            ElementId.unsafe("e3"),
            Placement(1, 160, 100, 20),
            ElementContent.Text("Hello", TextStyle(sizePt = 5))
          ),
          DesignElement(
            ElementId.unsafe("e4"),
            Placement(0, 190, 148, 20),
            ElementContent.Shape(ShapeKind.Rectangle, Fill.Solid(DesignColor.Black))
          )
        )
      )
      val doc =
        DesignDocument(1, ProductBinding(DesignProductKind.Flyer), f, PagePolicy(1, 1), Vector(page), Vector(low))
      val kinds = DesignPreflight.check(doc).map(i => (i.elementId.map(_.value), i.kind))
      assert(kinds.contains((Some("e1"), IssueKind.EmptyPhotoSlot)))
      assert(kinds.exists { case (Some("e2"), IssueKind.VeryLowResolution(_)) => true; case _ => false })
      assert(kinds.contains((Some("e3"), IssueKind.OutsideSafeArea)))
      assert(kinds.contains((Some("e3"), IssueKind.TextTooSmall(5))))
      assert(kinds.contains((Some("e4"), IssueKind.ExtendToBleed)))
      assert(DesignPreflight.minimumDpi(doc).exists(_ < 150))
    }

    "SVG renderer emits trim-relative geometry, escapes text and resolves assets" in {
      val asset = ImageAsset(AssetId.unsafe("ph"), "p.jpg", "image/jpeg", 1200, 800, 1000)
      val page  = DesignPage(
        PageId.unsafe("p"),
        PageRole.Single,
        Fill.Gradient(DesignColor.White, DesignColor.Black, 90),
        Vector(
          DesignElement(
            ElementId.unsafe("t"),
            Placement(10, 10, 50, 10, rotation = 15),
            ElementContent.Text("Tom & <Jerry>", TextStyle(fontKey = "playfair"))
          ),
          DesignElement(
            ElementId.unsafe("i"),
            Placement(0, 20, 60, 40),
            ElementContent.Image(Some(asset.id), filter = ImageFilter.Grayscale)
          ),
          DesignElement(
            ElementId.unsafe("c"),
            Placement(0, 70, 80, 60),
            ElementContent.Calendar(CalendarSpec(2027, 5, Language.Cs, holidays = HolidaySet.Czech))
          ),
          DesignElement(
            ElementId.unsafe("s"),
            Placement(5, 5, 10, 10),
            ElementContent.Clipart(ClipartKind.Heart, DesignColor.unsafe("#ff0000"))
          )
        )
      )
      val doc = DesignDocument(
        1,
        ProductBinding(DesignProductKind.Poster),
        DesignFormat(100, 150),
        PagePolicy(1, 1),
        Vector(page),
        Vector(asset)
      )
      val svg = DesignSvg.renderPage(
        doc,
        page,
        RenderOptions(id => Option.when(id == asset.id)("blob:photo-1"), RenderMode.Editor, idPrefix = "x")
      )
      assert(svg.startsWith("<svg"))
      assert(svg.contains("""viewBox="-30 -30 1060 1560""""))
      assert(svg.contains("Tom &amp; &lt;Jerry&gt;"))
      assert(svg.contains("Playfair Display"))
      assert(svg.contains("""rotate(15 350 150)"""))
      assert(svg.contains("blob:photo-1"))
      assert(svg.contains("url(#x-gray)"))
      assert(svg.contains("Květen 2027"))
      assert(svg.contains("""data-ve-el="i""""))
      val print = DesignSvg.renderPage(doc, page, RenderOptions(_ => None, RenderMode.Print))
      assert(!print.contains("data-ve-el"))
      assert(DesignSvg.svgDataUrl("<svg/>") == "data:image/svg+xml;base64,PHN2Zy8+")
    }
  }

  "DesignService" - {
    val guest    = Shopper.Guest(GuestId.unsafe("guest-1"))
    val customer = Shopper.Customer(CustomerId.unsafe("cust-1"))
    val doc      = DesignTemplates.instantiate(DesignTemplates.find("bc-classic").get, ctxEn)

    "saves with optimistic revisions, rejects stale writes and foreign owners" in {
      val id = DesignId.unsafe("d-1")
      CallContext.asSystem("test") {
        for
          env     <- makeTestEnv()
          created <- env.design.create(CreateDesignCmd(id, guest, "My card", doc))
          saved   <- env.design.save(SaveDesignCmd(id, guest, 1, "My card v2", doc))
          stale   <- env.design.save(SaveDesignCmd(id, guest, 1, "Stale", doc)).either
          foreign <- env.design.get(id, customer).either
          dup     <- env.design.create(CreateDesignCmd(id, guest, "x", doc)).either
          badName <- env.design.save(SaveDesignCmd(id, guest, 2, "  ", doc)).either
        yield
          assert(created.revision == 1 && saved.revision == 2 && saved.name == "My card v2")
          assert(stale == Left(DesignError.RevisionConflict(id, 1, 2)))
          assert(foreign == Left(DesignError.AccessDenied(id)))
          assert(dup == Left(DesignError.AlreadyExists(id)))
          assert(badName.isLeft)
      }
    }

    "invalid documents are rejected with all errors" in {
      val broken = doc.copy(pages = doc.pages.map(p => p.copy(elements = p.elements.map(_.copy(opacity = 3)))))
      CallContext.asSystem("test") {
        for
          env <- makeTestEnv()
          res <- env.design.create(CreateDesignCmd(DesignId.unsafe("d-x"), guest, "x", broken)).either
        yield res match
          case Left(DesignError.InvalidDocument(errs)) => assert(errs.size >= 2)
          case other                                   => assert(false, other.toString)
      }
    }

    "guest designs and assets transfer to customer on sign-in, submitted designs are frozen and archived on delete" in {
      val id  = DesignId.unsafe("d-2")
      val sha = Sha256.digest("sample-photo".getBytes("UTF-8"))
      val key = DesignAssetArea.assetKey(sha).toOption.get
      CallContext.asSystem("test") {
        for
          env <- makeTestEnv()
          _   <- env.blobs.put(key, MediaType.Png, Stream.init(Seq(Span.from("sample-photo".getBytes("UTF-8")))))
          rec <- env.design.registerAsset(
            RegisterDesignAssetCmd(
              guest,
              NonEmptyString.unsafe("photo.png"),
              key,
              FileFormat.Png,
              ByteSize.fromBytes(12),
              sha,
              1200,
              800
            )
          )
          _          <- env.design.create(CreateDesignCmd(id, guest, "Calendar", doc))
          otherCheck <- env.design.checkAssets(customer, List(sha))
          moved      <- env.design.transferDesigns(guest, customer)
          afterCheck <- env.design.checkAssets(customer, List(sha))
          mine       <- env.design.listByOwner(customer)
          left       <- env.design.listByOwner(guest)
          submitted  <- env.design.markSubmitted(id, customer, ArtworkId.unsafe("art-9"))
          locked     <- env.design.save(SaveDesignCmd(id, customer, submitted.revision, "edit", doc)).either
          _          <- env.design.delete(id, customer)
          afterDel   <- env.design.listByOwner(customer)
          prod       <- env.design.getForProduction(id)
        yield
          assert(otherCheck.isEmpty) // privacy: customer cannot see guest's asset before transfer
          assert(moved == 1 && mine.map(_.id) == List(id) && left.isEmpty)
          assert(afterCheck.get(sha).contains(rec))
          assert(locked == Left(DesignError.NotEditable(id)))
          assert(afterDel.isEmpty)
          assert(prod.status == DesignStatus.Archived)
      }
    }

    "createSnapshot rejects designs with pending DeviceOnly photos and freezes uploaded designs immutably" in {
      val id       = DesignId.unsafe("d-snap")
      val poster   = DesignTemplates.instantiate(DesignTemplates.find("poster-photo").get, ctxEn)
      val slot     = DesignOps.firstEmptySlot(poster.pages.head).get
      val sha      = Sha256.digest("hi-res-image".getBytes("UTF-8"))
      val assetId  = DesignAssetRecord.idForSha256(sha)
      val localImg =
        ImageAsset(assetId, "hero.jpg", "image/jpeg", 3000, 2000, 1024L, Some(sha.value), AssetStorage.DeviceOnly)
      val docLocal = DesignOps.placeImage(DesignOps.addAsset(poster, localImg), poster.pages.head.id, slot, assetId)
      val key      = DesignAssetArea.assetKey(sha).toOption.get
      val uploaded = localImg.copy(storage = AssetStorage.Uploaded(key.value))
      val docUp    = docLocal.copy(assets = Vector(uploaded))
      val snapCmd  = CreateSnapshotCmd(
        DesignSnapshotId.unsafe("snap-1"),
        id,
        customer,
        OrderId.unsafe("ord-1"),
        0,
        ComponentKey.Main,
        ArtworkId.unsafe("art-1")
      )
      CallContext.asSystem("test") {
        for
          env     <- makeTestEnv()
          _       <- env.design.create(CreateDesignCmd(id, customer, "Hero Poster", docLocal))
          blocked <- env.design.createSnapshot(snapCmd).either
          _       <- env.design.save(SaveDesignCmd(id, customer, 1, "Hero Poster", docUp))
          snap    <- env.design.createSnapshot(snapCmd)
          // Customer can still edit their draft afterwards without changing the frozen snapshot
          _      <- env.design.save(SaveDesignCmd(id, customer, 2, "Hero Poster v2", docUp))
          stored <- env.design.getSnapshot(snap.id)
        yield
          assert(blocked == Left(DesignError.PendingAssetUploads(id, List(assetId))))
          assert(
            snap.sourceRevision == 2L && stored.name == "Hero Poster" && stored.document == DesignOps.pruneAssets(docUp)
          )
      }
    }
  }

  "DesignProductionService & Multi-RIP Profiles" - {
    val customer = Shopper.Customer(CustomerId.unsafe("cust-1"))

    "recommends Press PDF/X-4 for rectangular prints and Mimaki RasterLink for die-cut stickers" in {
      val card    = DesignTemplates.instantiate(DesignTemplates.find("bc-classic").get, ctxEn)
      val sticker = DesignTemplates.blank(ctxEn, DesignProductKind.Sticker)
      assert(ProductionProfiles.recommendFor(card).id == ProductionProfiles.GenericPressPdfX4.id)
      assert(ProductionProfiles.recommendFor(sticker).id == ProductionProfiles.MimakiRasterLink.id)
    }

    "generates Combined PDF for RasterLink and Split Print+Cut PDFs for Summa GoSign stored under production/" in {
      val sticker  = DesignTemplates.blank(ctxEn, DesignProductKind.Sticker)
      val designId = DesignId.unsafe("d-sticker")
      val snapId   = DesignSnapshotId.unsafe("snap-sticker")
      val orderId  = OrderId.unsafe("ord-42")
      CallContext.asSystem("test") {
        for
          env <- makeTestEnv()
          _   <- env.design.create(CreateDesignCmd(designId, customer, "Logo Sticker", sticker))
          _   <- env.design.createSnapshot(
            CreateSnapshotCmd(snapId, designId, customer, orderId, 0, ComponentKey.Main, ArtworkId.unsafe("art-42"))
          )
          rlOut <- env.production.generate(
            GenerateProductionPdfCmd(
              ProductionOutputId.unsafe("out-rl"),
              snapId,
              ProductionProfiles.MimakiRasterLink.id,
              requestedBy = Some(EmployeeId.unsafe("emp-1"))
            )
          )
          gsOut <- env.production.generate(
            GenerateProductionPdfCmd(
              ProductionOutputId.unsafe("out-gs"),
              snapId,
              ProductionProfiles.SummaGoSignSplit.id,
              requestedBy = Some(EmployeeId.unsafe("emp-1"))
            )
          )
          (printFile, printBlob) <- env.production.openFile(gsOut.id, ProductionFileRole.Print)
          (cutFile, cutBlob)     <- env.production.openFile(gsOut.id, ProductionFileRole.Cut)
          printBytes             <- BlobStorage.collect(printBlob.body)
          cutBytes               <- BlobStorage.collect(cutBlob.body)
          orderOutputs           <- env.production.listByOrder(orderId)
        yield
          assert(rlOut.status == ProductionOutputStatus.Ready)
          assert(rlOut.files.map(_.role) == List(ProductionFileRole.Combined))
          assert(ProductionArea.contains(rlOut.files.head.blobKey))
          assert(gsOut.status == ProductionOutputStatus.Ready)
          assert(gsOut.files.map(_.role) == List(ProductionFileRole.Print, ProductionFileRole.Cut))
          assert(new String(printBytes, "ISO-8859-1").startsWith("%PDF-1.4"))
          assert(new String(cutBytes, "ISO-8859-1").startsWith("%PDF-1.4"))
          assert(printFile.fileName.value.endsWith("-print.pdf") && cutFile.fileName.value.endsWith("-cut.pdf"))
          assert(orderOutputs.size == 2)
      }
    }

    "marks output Failed without losing record when PdfRenderer aborts" in {
      val failingRenderer = new PdfRenderer:
        def render(req: RenderProductionPdfRequest): List[RenderedPdfFile] < (App & Abort[String]) =
          Abort.fail("Ghostscript exited with code 1")
      val card     = DesignTemplates.instantiate(DesignTemplates.find("bc-classic").get, ctxEn)
      val designId = DesignId.unsafe("d-fail")
      val snapId   = DesignSnapshotId.unsafe("snap-fail")
      CallContext.asSystem("test") {
        for
          env <- makeTestEnv(failingRenderer)
          _   <- env.design.create(CreateDesignCmd(designId, customer, "Card", card))
          _   <- env.design.createSnapshot(
            CreateSnapshotCmd(
              snapId,
              designId,
              customer,
              OrderId.unsafe("ord-fail"),
              0,
              ComponentKey.Main,
              ArtworkId.unsafe("art-f")
            )
          )
          out <- env.production.generate(
            GenerateProductionPdfCmd(
              ProductionOutputId.unsafe("out-f"),
              snapId,
              ProductionProfiles.GenericPressPdfX4.id
            )
          )
        yield assert(out.status == ProductionOutputStatus.Failed("Ghostscript exited with code 1") && out.files.isEmpty)
      }
    }

    "CutGeometry.insetPath shrinks contours inward by chokeMm and drops collapsed shapes" in {
      val rect    = CutGeometry.shapePath(CutShape.Rectangle(0.0), Rect(0.0, 0.0, 80.0, 60.0))
      val choked  = CutGeometry.insetPath(rect, 0.25)
      val pts     = CutGeometry.sampleContour(choked.contours.head, 4)
      val minX    = pts.map(_.x).min
      val maxX    = pts.map(_.x).max
      val minY    = pts.map(_.y).min
      val maxY    = pts.map(_.y).max
      val tiny    = CutGeometry.shapePath(CutShape.Rectangle(0.0), Rect(0.0, 0.0, 0.4, 0.4))
      val dropped = CutGeometry.insetPath(tiny, 0.5)
      assert(math.abs(minX - 0.25) < 0.02 && math.abs(maxX - 79.75) < 0.02)
      assert(math.abs(minY - 0.25) < 0.02 && math.abs(maxY - 59.75) < 0.02)
      assert(dropped.isEmpty)
    }

    "enqueue persists Queued without invoking PdfRenderer, and processQueued drains queued jobs asynchronously" in {
      CallContext.asSystem("test") {
        for
          renderCalls <- AtomicRef.init(0)
          whiteFlags  <- AtomicRef.init(List.empty[Boolean])
          countingRenderer = new PdfRenderer:
            def render(req: RenderProductionPdfRequest): List[RenderedPdfFile] < (App & Abort[String]) =
              for
                _     <- renderCalls.update(_ + 1)
                _     <- whiteFlags.update(req.includeWhiteUnderprint :: _)
                files <- StubPdfRenderer.render(req)
              yield files
          env <- makeTestEnv(countingRenderer)
          sticker  = DesignTemplates.blank(ctxEn, DesignProductKind.Sticker)
          designId = DesignId.unsafe("d-bg-q")
          snapId   = DesignSnapshotId.unsafe("snap-bg-q")
          outId    = ProductionOutputId.unsafe("out-bg-q")
          _ <- env.design.create(CreateDesignCmd(designId, customer, "Queued Sticker", sticker))
          _ <- env.design.createSnapshot(
            CreateSnapshotCmd(
              snapId,
              designId,
              customer,
              OrderId.unsafe("ord-bg-q"),
              0,
              ComponentKey.Main,
              ArtworkId.unsafe("art-bg-q")
            )
          )
          queued <- env.production.enqueue(
            GenerateProductionPdfCmd(
              outputId = outId,
              snapshotId = snapId,
              profileId = ProductionProfiles.MimakiRasterLink.id,
              includeWhiteUnderprint = true
            )
          )
          callsBefore <- renderCalls.get
          report1     <- env.production.processQueued()
          callsAfter  <- renderCalls.get
          report2     <- env.production.processQueued()
          ready       <- env.production.getOutput(outId)
          seenWhite   <- whiteFlags.get
        yield
          assert(
            queued.status == ProductionOutputStatus.Queued && queued.files.isEmpty && queued.includeWhiteUnderprint
          )
          assert(callsBefore == 0)
          assert(report1 == ProductionDispatchReport(processed = 1, ready = 1, failed = 0))
          assert(callsAfter == 1 && seenWhite == List(true))
          assert(report2 == ProductionDispatchReport(processed = 0, ready = 0, failed = 0))
          assert(ready.status == ProductionOutputStatus.Ready && ready.files.size == 1 && ready.completedAt.isDefined)
      }
    }
  }
