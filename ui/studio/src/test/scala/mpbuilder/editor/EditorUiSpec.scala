package mpbuilder.editor

import kyo.*
import kyo.test.*
import mpbuilder.design.*
import mpbuilder.editor.i18n.EditorTranslations
import mpbuilder.editor.theme.EditorTheme
import mpbuilder.editor.views.EditorWidgets
import mpbuilder.shared.*
import mpbuilder.ui.kit.form.NumberBindings
import mpbuilder.ui.kit.i18n.AppI18n

class EditorUiSpec extends Test[Any]:

  private def boot(
      launch: EditorLaunch = EditorLaunch(),
      lang: Language = Language.En
  ): (EditorController, AppI18n[Language], DesignStore) < Async =
    for
      i18n  <- EditorTranslations.init(lang)
      store <- InMemoryDesignStore.make
      ctrl  <- I18n.let(i18n.handle)(EditorController.init(i18n, EditorHost("device-test", store), launch))
    yield (ctrl, i18n, store)

  private def html(ui: UI, i18n: AppI18n[Language]): String < Async =
    I18n.let(i18n.handle)(UI.runRender(ui).take(1).run.map(_.headMaybe.getOrElse("")))

  private def noMissingKeys(s: String): Boolean = !s.contains("‹") && !s.contains("›")

  "Visual Editor" - {
    "home screen lists templates and renders cleanly in EN and CS" in {
      for
        (ctrl, i18n, _) <- boot()
        en              <- html(EditorApp.render(ctrl), i18n)
        _               <- i18n.setLanguage(Language.Cs)
        cs              <- html(EditorApp.render(ctrl), i18n)
      yield
        assert(en.contains("Design Studio") && en.contains("Start a new design"))
        assert(cs.contains("Návrhové studio") && cs.contains("Nový návrh"))
        assert(en.contains("<svg")) // live template previews
        assert(noMissingKeys(en) && noMissingKeys(cs))
    }

    "launching for a configured product creates a design in the product's format and autosaves it" in {
      val fmt    = DesignFormat(90, 50, bleedMm = 2)
      val launch = EditorLaunch(
        Some(ProductBinding(DesignProductKind.BusinessCard, Some(CategoryId.unsafe("cat-business-cards")))),
        Some(fmt),
        Some(2),
        title = Some("Business Cards")
      )
      for
        (ctrl, i18n, store) <- boot(launch)
        _      <- I18n.let(i18n.handle)(ctrl.createFromTemplate(Some("bc-classic"), DesignProductKind.BusinessCard))
        doc    <- ctrl.doc.get
        screen <- ctrl.screen.get
        saved  <- store.list
        ui     <- html(EditorApp.render(ctrl), i18n)
      yield
        assert(screen == EditorScreen.Editing)
        assert(doc.format == fmt && doc.pages.size == 2)
        assert(saved.size == 1 && saved.head.project.name == "Business Cards")
        assert(ui.contains("data-ve-canvas") && ui.contains("data-ve-el=") && ui.contains("ve-overlay"))
        assert(noMissingKeys(ui))
    }

    "adding, editing, undo and redo work as single history steps" in {
      for
        (ctrl, i18n, _) <- boot()
        _               <- I18n.let(i18n.handle)(ctrl.createFromTemplate(None, DesignProductKind.Poster))
        _               <- ctrl.addText(TextPreset.Heading)
        sel             <- ctrl.selection.get
        _               <- ctrl.updateSelectedContent(
          { case t: ElementContent.Text => t.copy(text = "Hello"); case o => o },
          Some("text")
        )
        _ <- ctrl.updateSelectedContent(
          { case t: ElementContent.Text => t.copy(text = "Hello world"); case o => o },
          Some("text")
        )
        after  <- ctrl.doc.get
        _      <- ctrl.undo
        undone <- ctrl.doc.get
        _      <- ctrl.undo
        empty  <- ctrl.doc.get
        _      <- ctrl.redo
        redone <- ctrl.doc.get
      yield
        assert(sel.size == 1)
        val texts = (d: DesignDocument) =>
          d.allElements.collect { case DesignElement(_, _, ElementContent.Text(t, _), _, _, _) => t }
        assert(texts(after) == Vector("Hello world"))
        assert(texts(undone) == Vector("Heading")) // both keystrokes coalesced into one step
        assert(texts(empty).isEmpty)
        assert(texts(redone) == Vector("Heading"))
    }

    "pointer gestures move with snapping, resize via handles and commit once" in {
      for
        (ctrl, i18n, _) <- boot()
        _               <- I18n.let(i18n.handle)(ctrl.createFromTemplate(None, DesignProductKind.Flyer))
        _               <- ctrl.addShape(ShapeKind.Rectangle)
        id              <- ctrl.selection.get.map(_.head)
        start           <- ctrl.selectedElements.map(_.head.frame).current
        _     <- ctrl.pointerDown(CanvasTarget.Element(id), Point(start.centerX, start.centerY), shift = false)
        prev  <- ctrl.pointerMove(Point(start.centerX + 10.3, start.centerY), shift = false, alt = true)
        hist0 <- ctrl.history.get
        _     <- ctrl.pointerUp(Point(start.centerX + 10.3, start.centerY), shift = false, alt = true)
        moved <- ctrl.selectedElements.map(_.head.frame).current
        hist1 <- ctrl.history.get
        _     <- ctrl.pointerDown(
          CanvasTarget.ResizeHandle(Handle.SE),
          Point(moved.x + moved.width, moved.y + moved.height),
          shift = false
        )
        _ <- ctrl.pointerUp(Point(moved.x + moved.width + 5, moved.y + moved.height + 7), shift = false, alt = false)
        sized <- ctrl.selectedElements.map(_.head.frame).current
        _     <- ctrl.pointerDown(CanvasTarget.Background, Point(1, 1), shift = false)
        sel   <- ctrl.selection.get
      yield
        assert(prev.size == 1 && math.abs(prev.head.current.x - (start.x + 10.3)) < 0.011)
        assert(hist0.past.size == hist1.past.size - 1) // nothing committed until pointer up
        assert(math.abs(moved.x - (start.x + 10.3)) < 0.011)
        assert(math.abs(sized.width - (moved.width + 5)) < 0.01 && math.abs(sized.height - (moved.height + 7)) < 0.01)
        assert(sel.isEmpty)
    }

    "photos land in empty slots, drop points pick the slot under the pointer" in {
      val asset = ImageAsset(AssetId.unsafe("img-a"), "a.jpg", "image/jpeg", 3000, 2000, 1000)
      for
        (ctrl, i18n, _) <- boot()
        _  <- I18n.let(i18n.handle)(ctrl.createFromTemplate(Some("photobook-classic"), DesignProductKind.PhotoBook))
        d0 <- ctrl.doc.get
        _  <- ctrl.selectPage(d0.pages(3).id) // Grid4 page
        slots  = d0.pages(3).elements.filter(_.isImage)
        target = slots(3)
        _      <- ctrl.addPhoto(asset, "blob:a", Some(target.frame.center))
        d1     <- ctrl.doc.get
        urls   <- ctrl.assetUrls.get
        canvas <- html(EditorApp.render(ctrl), i18n)
      yield
        assert(d1.page(d0.pages(3).id).get.element(target.id).exists {
          case DesignElement(_, _, ElementContent.Image(Some(a), _, _, _, _), _, _, _) => a == asset.id
          case _                                                                       => false
        })
        assert(urls.get(asset.id).contains("blob:a"))
        assert(canvas.contains("blob:a"))
    }

    "keyboard shortcuts map to commands" in {
      assert(EditorShortcuts.resolve("z", ctrlOrMeta = true, shift = false, alt = false).contains(EditorCommand.Undo))
      assert(EditorShortcuts.resolve("Z", ctrlOrMeta = true, shift = true, alt = false).contains(EditorCommand.Redo))
      assert(
        EditorShortcuts
          .resolve("ArrowLeft", ctrlOrMeta = false, shift = true, alt = false)
          .contains(EditorCommand.Nudge(-10, 0))
      )
      assert(
        EditorShortcuts.resolve("Delete", ctrlOrMeta = false, shift = false, alt = false).contains(EditorCommand.Delete)
      )
      assert(EditorShortcuts.resolve("q", ctrlOrMeta = false, shift = false, alt = false).isEmpty)
    }

    "completing hands the host a proof and preflight summary" in {
      for
        i18n   <- EditorTranslations.init(Language.Cs)
        store  <- InMemoryDesignStore.make
        result <- AtomicRef.init[Option[EditorResult]](None)
        host = EditorHost("dev", store, onComplete = Some(r => result.set(Some(r))))
        ctrl <- I18n.let(i18n.handle)(
          EditorController.init(
            i18n,
            host,
            EditorLaunch(product = Some(ProductBinding(DesignProductKind.WallCalendar)))
          )
        )
        _ <- I18n.let(i18n.handle)(ctrl.createFromTemplate(Some("wall-calendar-photo"), DesignProductKind.WallCalendar))
        _ <- ctrl.openReview
        review <- html(EditorApp.render(ctrl), i18n)
        _      <- ctrl.complete
        res    <- result.get
      yield
        assert(review.contains("Zkontrolujte svůj návrh") && noMissingKeys(review))
        assert(
          res.exists(r =>
            r.proofDataUrl.startsWith("data:image/svg+xml;base64,") && r.project.document.pages.size == 13
          )
        )
        assert(res.exists(_.issues.exists(_.kind == IssueKind.EmptyPhotoSlot)))
    }

    "reopening a stored design restores it, inspector renders for every element kind" in {
      for
        (ctrl, i18n, store) <- boot()
        _       <- I18n.let(i18n.handle)(ctrl.createFromTemplate(Some("desk-calendar"), DesignProductKind.DeskCalendar))
        _       <- ctrl.addClipart(ClipartKind.Heart)
        _       <- ctrl.addShape(ShapeKind.Ellipse)
        _       <- ctrl.saveNow
        id      <- ctrl.session.get.map(_.get.id)
        d       <- ctrl.doc.get
        stored  <- store.load(id)
        renders <- Kyo.foreach(d.pages(1).elements.toList ++ d.pages.head.elements.toList) { el =>
          ctrl
            .selectPage(d.pages.find(_.element(el.id).isDefined).get.id)
            .andThen(ctrl.select(List(el.id)))
            .andThen(html(EditorApp.render(ctrl), i18n))
        }
      yield
        assert(stored.exists(_.project.document == d))
        assert(renders.forall(noMissingKeys))
        assert(renders.exists(_.contains(s"id=\"${EditorBridge.TextInputId}\"")))
        assert(renders.exists(_.contains("Month grid")))
    }

    "inspector fields show the element's numbers with units, follow undo and are read-only while it is locked" in {
      for
        (ctrl, i18n, _) <- boot()
        _               <- I18n.let(i18n.handle)(ctrl.createFromTemplate(None, DesignProductKind.Poster))
        _               <- ctrl.addShape(ShapeKind.Rectangle)
        _               <- ctrl.setSelectedPlacement(_.copy(x = 12.345, width = 81))
        ui = EditorApp.render(ctrl)
        moved  <- html(ui, i18n)
        _      <- ctrl.undo
        undone <- html(ui, i18n)
        _      <- ctrl.updateSelected(_.copy(locked = true))
        locked <- html(ui, i18n)
      yield
        assert(moved.contains("value=\"12.3\"") && moved.contains("value=\"81\""))
        assert(moved.contains(">mm<") && moved.contains(">°<") && !moved.contains("readonly"))
        assert(!undone.contains("value=\"81\""))
        assert(locked.contains("readonly"))
    }

    "a number field changes the design while typing, but never to a value out of range" in {
      for
        width <- Signal.initRef(40.04)
        field = EditorWidgets
          .numberField(NumberBindings(), ElementId.unsafe("e"), "w", Signal.initConst("Width"), width, 0.5, 100)(
            width.set(_)
          )
          .port
        shown  <- field.raw.current
        _      <- field.edit("62,")
        typing <- field.raw.current
        whole  <- width.get
        _      <- field.edit("620")
        _      <- field.blur
        issue  <- field.issue.current
        kept   <- width.get
        _      <- width.set(55)
        reset  <- field.raw.current
      yield
        assert(shown == "40")
        assert(typing == "62," && whole == 62)
        assert(issue.isDefined && kept == 62)
        assert(reset == "55")
    }

    "editor stylesheet covers the workspace and responsive breakpoints" in {
      val css = EditorTheme.css
      assert(
        css.contains(".ve-canvas") && css.contains(".ve-handle-rotate") && css.contains("@media (max-width:640px)")
      )
      assert(css.contains(".ve-auto-cta") && css.contains(".ve-auto-box") && css.contains(".ve-page-wrap-cut"))
    }

    "sticker cut panel, auto-contour tracing, cut preview and CutContour download render cleanly in EN and CS" in {
      // Synthetic 80x80 px alpha mask (1 px/mm) with a centered 40x40 mm opaque square
      val maskBytes = Array.tabulate(80 * 80) { i =>
        val x = i % 80
        val y = i / 80
        if x >= 20 && x < 60 && y >= 20 && y < 60 then 255.toByte else 0.toByte
      }
      val fakeExtractor = new ContourExtractor:
        def extractMask(
            doc: DesignDocument,
            page: DesignPage,
            source: ContourSource,
            assetUrls: Map[AssetId, String],
            removeSolidBg: Boolean
        ): Option[AlphaMask] < Async = Some(AlphaMask(80, 80, maskBytes, doc.format.trimBox))

      for
        i18n  <- EditorTranslations.init(Language.En)
        store <- InMemoryDesignStore.make
        host = EditorHost("dev-stk", store, contourExtractor = fakeExtractor)
        ctrl  <- I18n.let(i18n.handle)(EditorController.init(i18n, host, EditorLaunch()))
        _     <- I18n.let(i18n.handle)(ctrl.createFromTemplate(Some("sticker-circle-badge"), DesignProductKind.Sticker))
        p0    <- ctrl.panel.get
        cutEn <- html(EditorApp.render(ctrl), i18n)
        _     <- ctrl.enableAutoContour(ContourSource.WholePage)
        st1   <- ctrl.autoContourStatus.get
        doc1  <- ctrl.doc.get
        _     <- ctrl.updateAutoContour(_.copy(offsetMm = 5.0), coalesceKey = Some("ac-offset"))
        doc2  <- ctrl.doc.get
        _     <- ctrl.togglePreviewCut
        prevEn <- html(EditorApp.render(ctrl), i18n)
        _      <- i18n.setLanguage(Language.Cs)
        cutCs  <- html(EditorApp.render(ctrl), i18n)
        _      <- ctrl.openReview
        revCs  <- html(EditorApp.render(ctrl), i18n)
      yield
        assert(p0.contains(LeftPanel.Cut))
        assert(cutEn.contains("Auto-contour from artwork") && cutEn.contains("Standard shape") && noMissingKeys(cutEn))
        assert(st1 == AutoContourStatus.Ready(1, 0, hasTransparency = true))
        val path1 = CutGeometry.resolvePath(doc1.format).get
        val path2 = CutGeometry.resolvePath(doc2.format).get
        assert(path1.nonEmpty && path2.nonEmpty)
        assert(CutGeometry.area(path2.contours.head) > CutGeometry.area(path1.contours.head))
        assert(prevEn.contains("ve-page-wrap-cut") && noMissingKeys(prevEn))
        assert(cutCs.contains("Tvar výseku") && cutCs.contains("Přepočítat obrys") && noMissingKeys(cutCs))
        assert(
          revCs.contains("data-ve-download-preview") && !revCs.contains("sticker-cutcontour.svg") && noMissingKeys(
            revCs
          )
        )
    }

    "server sync pushes designs on save and pulls designs created on another device" in {
      val remoteDoc =
        DesignTemplates.instantiate(DesignTemplates.find("bc-classic").get, TemplateContext(Language.En, 2027))
      val now      = java.time.Instant.parse("2026-12-08T10:00:00Z")
      val remoteId = DesignId.unsafe("design-remote-1")
      val remote   = DesignProject(
        remoteId,
        "From Laptop",
        Shopper.Customer(CustomerId.unsafe("c-1")),
        remoteDoc,
        3L,
        DesignStatus.Draft,
        now,
        now
      )
      for
        serverRef <- AtomicRef.init(Map(remoteId -> remote))
        sync = new DesignSync:
          def push(design: LocalDesign): Either[DesignProject, DesignProject] < (Async & Abort[DesignError]) =
            serverRef.modify { m =>
              val p = design.project
              m.get(p.id) match
                case Some(cur) if design.syncedRevision.exists(_ != cur.revision) => (Left(cur), m)
                case Some(cur)                                                    =>
                  val next = p.copy(revision = cur.revision + 1)
                  (Right(next), m + (p.id -> next))
                case None =>
                  val created = p.copy(revision = 1L)
                  (Right(created), m + (p.id -> created))
            }
          def list: List[DesignSummary] < (Async & Abort[DesignError]) =
            serverRef.get.map(_.values.map(_.summary).toList)
          def pull(id: DesignId): DesignProject < (Async & Abort[DesignError]) =
            serverRef.get.map(_.get(id)).someOrFail(DesignError.NotFound(id))
          def delete(id: DesignId): Unit < (Async & Abort[DesignError]) =
            serverRef.update(_ - id)

        i18n  <- EditorTranslations.init(Language.En)
        store <- InMemoryDesignStore.make
        host = EditorHost("dev-sync", store, sync = Some(sync), customerId = Some(CustomerId.unsafe("c-1")))
        ctrl   <- I18n.let(i18n.handle)(EditorController.init(i18n, host, EditorLaunch()))
        listed <- ctrl.designs.get
        _      <- I18n.let(i18n.handle)(ctrl.openDesign(remoteId))
        _      <- ctrl.rename("Edited on Tablet")
        _      <- ctrl.saveNow
        saved  <- serverRef.get.map(_.get(remoteId))
      yield
        assert(listed.exists(_.project.id == remoteId))
        assert(saved.exists(p => p.name == "Edited on Tablet" && p.revision == 4L))
    }

    "background asset uploader deduplicates and uploads used photos while gating complete on failures" in {
      val sha1 = Sha256.digest("used-photo-1".getBytes("UTF-8"))
      val sha2 = Sha256.digest("unused-photo-2".getBytes("UTF-8"))
      val a1   = ImageAsset(
        DesignAssetRecord.idForSha256(sha1),
        "used.png",
        "image/png",
        1600,
        1200,
        4096L,
        Some(sha1.value),
        AssetStorage.DeviceOnly
      )
      val a2 = ImageAsset(
        DesignAssetRecord.idForSha256(sha2),
        "unused.png",
        "image/png",
        1600,
        1200,
        4096L,
        Some(sha2.value),
        AssetStorage.DeviceOnly
      )
      for
        uploadedRef <- AtomicRef.init(List.empty[AssetId])
        doneRef     <- AtomicRef.init[Option[EditorResult]](None)
        uploader = new AssetUploader:
          def check(sha256s: List[Sha256Digest]): Map[Sha256Digest, DesignAssetRecord] < (Async & Abort[String]) =
            Map.empty
          def upload(asset: ImageAsset): DesignAssetRecord < (Async & Abort[String]) =
            val sha = Sha256Digest.unsafe(asset.sha256.get)
            val key = DesignAssetArea.assetKey(sha).toOption.get
            uploadedRef
              .update(asset.id :: _)
              .as(
                DesignAssetRecord(
                  asset.id,
                  sha,
                  key,
                  NonEmptyString.unsafe(asset.fileName),
                  FileFormat.Png,
                  asset.pixelWidth,
                  asset.pixelHeight,
                  ByteSize.fromBytes(asset.sizeBytes),
                  java.time.Instant.EPOCH
                )
              )

        i18n  <- EditorTranslations.init(Language.En)
        store <- InMemoryDesignStore.make
        host = EditorHost(
          "dev-up",
          store,
          assetUploader = Some(uploader),
          onComplete = Some(r => doneRef.set(Some(r)))
        )
        ctrl <- I18n.let(i18n.handle)(EditorController.init(i18n, host, EditorLaunch()))
        _    <- I18n.let(i18n.handle)(ctrl.createFromTemplate(Some("poster-photo"), DesignProductKind.Poster))
        // Add a1 (lands in empty photo slot -> used) and add a2 to library only (unused)
        _ <- ctrl.addPhoto(a1, "blob:1", None)
        _ <- ctrl.commit(d => DesignOps.addAsset(d, a2))
        _ <- ctrl.uploadPendingUsedAssets(retryFailed = true)
        d <- ctrl.doc.get
        u <- uploadedRef.get
        _ <- ctrl.complete
        r <- doneRef.get
      yield
        assert(u == List(a1.id)) // only the used photo uploaded; unused tray photo skipped
        assert(d.asset(a1.id).exists(_.storage.isInstanceOf[AssetStorage.Uploaded]))
        assert(d.asset(a2.id).exists(_.storage == AssetStorage.DeviceOnly))
        assert(r.isDefined)
    }
  }
