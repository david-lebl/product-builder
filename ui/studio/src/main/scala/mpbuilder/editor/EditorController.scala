package mpbuilder.editor

import com.raquo.laminar.api.L.Signal
import mpbuilder.design.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.ToastState
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.concurrent.duration.{DurationInt, FiniteDuration}
import scala.util.control.NonFatal

/** Undo/redo stacks of immutable document snapshots (cheap thanks to structural sharing). */
final case class History(
    past: List[DesignDocument],
    future: List[DesignDocument],
    lastKey: Option[String],
    lastAt: Long
)

private final case class ActiveGesture(
    kind: GestureKind,
    origin: Point,
    starts: List[(ElementId, Placement)],
    snapLines: (List[Double], List[Double])
)

private enum GestureKind:
  case Move
  case Resize(handle: Handle, keepAspectDefault: Boolean)
  case Rotate

/** Session metadata of the design being edited (the document itself lives in `doc`). */
final case class EditingSession(
    id: DesignId,
    name: String,
    owner: Shopper,
    createdAt: java.time.Instant,
    revision: Long,
    syncedRevision: Option[Long]
) derives CanEqual

/** All Visual Editor state and behaviour (`VarRef` + `Future`, no direct DOM manipulation): views render from its
  * signals and the browser bridge feeds pointer / keyboard input through [[pointerDown]] / [[pointerMove]] /
  * [[pointerUp]] / [[run]].
  */
final class EditorController private (
    val i18n: AppI18n[Language],
    val host: EditorHost,
    val launch: EditorLaunch,
    val screen: VarRef[EditorScreen],
    val doc: VarRef[DesignDocument],
    val session: VarRef[Option[EditingSession]],
    val pageId: VarRef[PageId],
    val selection: VarRef[List[ElementId]],
    val panel: VarRef[Option[LeftPanel]],
    val zoom: VarRef[Double],
    val zoomMode: VarRef[ZoomMode],
    val preview: VarRef[List[GesturePreview]],
    val guides: VarRef[List[SnapGuide]],
    val saveStatus: VarRef[SaveStatus],
    val uploadStatus: VarRef[AssetUploadStatus],
    val assetUrls: VarRef[Map[AssetId, String]],
    val designs: VarRef[List[LocalDesign]],
    val history: VarRef[History],
    val showGuides: VarRef[Boolean],
    val toast: ToastState,
    val reviewOpen: VarRef[Boolean],
    val homeKind: VarRef[Option[DesignProductKind]],
    val confirmTemplate: VarRef[Option[String]],
    val removeSolidBg: VarRef[Boolean],
    val autoContourStatus: VarRef[AutoContourStatus],
    val previewCut: VarRef[Boolean]
):

  import EditorController.*

  private var gesture: Option[ActiveGesture]                     = None
  private var clipboard: List[DesignElement]                     = Nil
  private var dirtyTicket: Long                                  = 0L
  private var retraceTicket: Long                                = 0L
  private var viewport: (Double, Double)                         = (960.0, 680.0)
  private var contourFieldCache: Option[(String, CachedDistanceField)] = None
  private var uploadChain: Future[Unit]                          = Future.unit
  private var failedUploads: Set[AssetId]                        = Set.empty

  private def withUploadMutex(op: => Future[Unit]): Future[Unit] =
    val next = uploadChain
      .recover { case _ => () }
      .flatMap { _ =>
        try op
        catch case NonFatal(e) => Future.failed(e)
      }
    uploadChain = next
    next

  // ── Derived signals ──────────────────────────────────────────────────────

  def currentPage: Signal[Option[DesignPage]] =
    doc.combineLatest(pageId).map((d, id) => d.page(id).orElse(d.pages.headOption))

  def selectedElements: Signal[List[DesignElement]] =
    currentPage.combineLatest(selection).map { (page, sel) =>
      page.toList.flatMap(p => sel.flatMap(id => p.element(id)))
    }

  def issues: Signal[List[DesignIssue]] = doc.map(d => DesignPreflight.check(d))

  def language: Signal[Language] = i18n.language

  def canUndo: Signal[Boolean] = history.map(_.past.nonEmpty)
  def canRedo: Signal[Boolean] = history.map(_.future.nonEmpty)

  // ── Document commits & history ───────────────────────────────────────────

  /** Applies a change as one undo step. `coalesce` merges rapid edits of the same field (typing, sliders). */
  def commit(f: DesignDocument => DesignDocument, coalesce: Option[String] = None): Unit =
    val current = doc.get
    val next    = f(current)
    if next != current then
      val now = java.lang.System.currentTimeMillis()
      history.update { h =>
        val merge = coalesce.isDefined && h.lastKey == coalesce && now - h.lastAt < 1500
        if merge then h.copy(lastAt = now, future = Nil)
        else History((current :: h.past).take(MaxHistory), Nil, coalesce, now)
      }
      doc.set(next)
      markDirty()
      if host.assetUploader.isDefined && next.pendingUploads.nonEmpty then
        UiRuntime.run(uploadPendingUsedAssets(retryFailed = false))
      if coalesce != Some("auto-contour-path") && next.pages != current.pages &&
        next.format.cut.exists(_.shape.isInstanceOf[CutShape.AutoContour]) &&
        host.contourExtractor != ContourExtractor.none
      then scheduleAutoRetrace()

  private def scheduleAutoRetrace(): Unit =
    retraceTicket += 1
    val ticket = retraceTicket
    val _      = dom.window.setTimeout(
      () => if retraceTicket == ticket then UiRuntime.run(retraceAutoContour(forceMask = false)),
      AutoRetraceDelay.toMillis.toDouble
    )

  def undo: Unit =
    val h   = history.get
    val cur = doc.get
    h.past match
      case prev :: rest =>
        history.set(History(rest, cur :: h.future, None, 0L))
        doc.set(prev)
        fixSelection()
        markDirty()
      case Nil => ()

  def redo: Unit =
    val h   = history.get
    val cur = doc.get
    h.future match
      case next :: rest =>
        history.set(History(cur :: h.past, rest, None, 0L))
        doc.set(next)
        fixSelection()
        markDirty()
      case Nil => ()

  private def fixSelection(): Unit =
    val d   = doc.get
    val pid = pageId.get
    if d.page(pid).isEmpty then pageId.set(d.pages.head.id)
    val p = pageId.get
    selection.update(sel => sel.filter(id => d.page(p).exists(_.element(id).isDefined)))

  // ── Autosave ─────────────────────────────────────────────────────────────

  private def markDirty(): Unit =
    dirtyTicket += 1
    val ticket = dirtyTicket
    saveStatus.set(SaveStatus.Dirty)
    val _ = dom.window.setTimeout(
      () => if dirtyTicket == ticket then UiRuntime.run(saveNow),
      AutosaveDelay.toMillis.toDouble
    )

  /** Persists the current design locally (and pushes it to the server when sync is available). */
  def saveNow: Future[Unit] =
    session.get match
      case None    => Future.unit
      case Some(s) =>
        saveStatus.set(SaveStatus.Saving)
        val d       = doc.get
        val now     = java.time.Instant.now()
        val rev     = s.revision + 1
        val project = DesignProject(s.id, s.name, s.owner, d, rev, DesignStatus.Draft, s.createdAt, now)
        val local   = LocalDesign(project, s.syncedRevision, pendingPush = true)
        for
          _ <- host.store.save(local)
          _ = session.set(Some(s.copy(revision = rev)))
          _ <- host.sync match
            case None =>
              saveStatus.set(SaveStatus.Saved)
              Future.unit
            case Some(sync) =>
              sync
                .push(local)
                .recover { case err =>
                  Left(DesignError.StorageUnavailable(Option(err.getMessage).getOrElse(err.toString)))
                }
                .flatMap {
                  case Right(Right(remote)) =>
                    host.store.save(LocalDesign(remote, Some(remote.revision), pendingPush = false)).map { _ =>
                      session.set(Some(s.copy(revision = remote.revision, syncedRevision = Some(remote.revision))))
                      saveStatus.set(SaveStatus.Saved)
                    }
                  case Right(Left(remote)) =>
                    // Revision conflict from another device: keep server copy AND preserve local edits under a new id.
                    val conflictId   = newDesignId
                    val lang         = i18n.currentLanguage
                    val suffix       = if lang == Language.Cs then "konflikt" else "conflict"
                    val conflictProj =
                      project.copy(id = conflictId, name = s"${project.name} ($suffix)", revision = 1L)
                    for
                      _ <- host.store.save(LocalDesign(remote, Some(remote.revision), pendingPush = false))
                      _ <- host.store.save(LocalDesign(conflictProj, None, pendingPush = true))
                    yield
                      session.set(
                        Some(s.copy(id = conflictId, name = conflictProj.name, revision = 1L, syncedRevision = None))
                      )
                      saveStatus.set(SaveStatus.Saved)
                      toastMessage("ve-toast-sync-conflict")
                  case Left(err) =>
                    saveStatus.set(SaveStatus.Failed(err.message))
                    Future.unit
                }
          _ <- refreshDesigns
        yield ()

  /** Background upload of used `DeviceOnly` photos (content-addressed dedup + bounded concurrency 2).
    * Serialized by `uploadChain` so concurrent background triggers and `complete` never race or double-upload.
    */
  def uploadPendingUsedAssets(retryFailed: Boolean = false): Future[Unit] =
    host.assetUploader match
      case None           => Future.unit
      case Some(uploader) =>
        withUploadMutex {
          if retryFailed then failedUploads = Set.empty
          val d      = doc.get
          val failed = failedUploads
          val todo   = d.pendingUploads.filterNot(a => failed.contains(a.id))
          if todo.isEmpty then
            val remFailed = failed.intersect(d.usedAssetIds)
            if remFailed.nonEmpty then uploadStatus.set(AssetUploadStatus.Failed(remFailed.size))
            else if d.usedAssetIds.nonEmpty && d.pendingUploads.isEmpty then
              uploadStatus.set(AssetUploadStatus.Synced)
            Future.unit
          else
            uploadStatus.set(AssetUploadStatus.Uploading(0, todo.size))
            // Step 1: batch SHA-256 deduplication check
            val shaPairs = todo.flatMap(a => a.sha256.flatMap(Sha256Digest(_).toOption).map(_ -> a))
            val existingFut: Future[Map[Sha256Digest, DesignAssetRecord]] =
              if shaPairs.isEmpty then Future.successful(Map.empty)
              else
                uploader
                  .check(shaPairs.map(_._1).toList)
                  .map(_.getOrElse(Map.empty))
                  .recover { case _ => Map.empty }
            existingFut.flatMap { existing =>
              val deduped = shaPairs.flatMap { case (sha, a) => existing.get(sha).map(a.id -> _) }.toMap
              deduped.foreach { case (aid, rec) => markAssetUploaded(aid, rec.storageKey.value) }
              val remaining = todo.filterNot(a => deduped.contains(a.id))
              var done      = deduped.size
              uploadStatus.set(AssetUploadStatus.Uploading(done, todo.size))
              // Step 2: upload remaining used photos with bounded concurrency = 2
              val uploadAll = remaining.grouped(2).toList.foldLeft(Future.unit) { (acc, batch) =>
                acc.flatMap { _ =>
                  val futs = batch.toList.map { asset =>
                    uploader
                      .upload(asset)
                      .map {
                        case Right(rec) =>
                          markAssetUploaded(asset.id, rec.storageKey.value)
                          done += 1
                          uploadStatus.set(AssetUploadStatus.Uploading(done, todo.size))
                        case Left(_) =>
                          failedUploads += asset.id
                      }
                      .recover { case _ =>
                        failedUploads += asset.id
                      }
                  }
                  Future.sequence(futs).map(_ => ())
                }
              }
              uploadAll.map { _ =>
                val afterDoc  = doc.get
                val afterFail = failedUploads.intersect(afterDoc.usedAssetIds)
                if afterFail.nonEmpty then uploadStatus.set(AssetUploadStatus.Failed(afterFail.size))
                else if afterDoc.pendingUploads.isEmpty then uploadStatus.set(AssetUploadStatus.Synced)
                else uploadStatus.set(AssetUploadStatus.Idle)
                if deduped.nonEmpty || remaining.nonEmpty then markDirty()
              }
            }
        }

  def retryFailedAssetUploads: Future[Unit] =
    uploadPendingUsedAssets(retryFailed = true)

  private def markAssetUploaded(assetId: AssetId, storageKey: String): Unit =
    doc.update { d =>
      val updated = d.assets.map { a =>
        if a.id == assetId then a.copy(storage = AssetStorage.Uploaded(storageKey)) else a
      }
      d.copy(assets = updated)
    }

  def refreshDesigns: Future[Unit] =
    for
      local  <- host.store.list
      merged <- host.sync match
        case None       => Future.successful(local)
        case Some(sync) =>
          sync.list
            .recover { case err =>
              Left(DesignError.StorageUnavailable(Option(err.getMessage).getOrElse(err.toString)))
            }
            .flatMap {
              case Right(remoteSummaries) =>
                val localById  = local.map(l => l.project.id -> l).toMap
                val missingIds = remoteSummaries
                  .filterNot(s => s.status == DesignStatus.Archived)
                  .filter(s => localById.get(s.id).forall(l => !l.pendingPush && l.project.revision < s.revision))
                  .map(_.id)
                val pullAll = missingIds.foldLeft(Future.unit) { (acc, id) =>
                  acc.flatMap { _ =>
                    sync
                      .pull(id)
                      .recover { case _ => Left(DesignError.NotFound(id)) }
                      .flatMap {
                        case Right(p) =>
                          host.store.save(LocalDesign(p, Some(p.revision), pendingPush = false))
                        case Left(_) => Future.unit
                      }
                  }
                }
                pullAll.flatMap(_ => host.store.list)
              case Left(_) => Future.successful(local)
            }
    yield designs.set(merged.filterNot(_.project.status == DesignStatus.Archived))

  // ── Opening / creating designs ───────────────────────────────────────────

  private def newDesignId: DesignId =
    val stamp = java.lang.Long.toString(java.lang.System.currentTimeMillis(), 36)
    val rnd   = scala.util.Random.alphanumeric.filter(_.isLetterOrDigit).take(6).mkString.toLowerCase
    DesignId.unsafe(s"design-$stamp-$rnd")

  def templateContext: TemplateContext =
    val lang  = i18n.currentLanguage
    val today = java.time.Instant
      .ofEpochMilli(java.lang.System.currentTimeMillis())
      .atOffset(java.time.ZoneOffset.UTC)
      .toLocalDate
    // From September on, customers design next year's calendar.
    val year = launch.year.getOrElse(today.getYear + (if today.getMonthValue >= 9 then 1 else 0))
    TemplateContext(lang, year, 1, launch.format, launch.pageCount, launch.product)

  /** Starts a new design from a template (or blank) and opens the editor. */
  def createFromTemplate(templateKey: Option[String], kind: DesignProductKind): Future[Unit] =
    val ctx      = templateContext
    val id       = newDesignId
    val now      = java.time.Instant.now()
    val lang     = i18n.currentLanguage
    val document = templateKey.flatMap(DesignTemplates.find) match
      case Some(t) => DesignTemplates.instantiate(t, ctx)
      case None    => DesignTemplates.blank(ctx, kind)
    val name = launch.title.getOrElse(DesignPresets.kindLabel(document.product.kind)(lang))
    for
      _ <- openDocument(EditingSession(id, name, host.owner, now, 0L, None), document)
      _ <- saveNow
    yield ()

  /** Opens a stored design for editing (pulling from the server if opened on another device).
    * Submitted designs are duplicated first (they are frozen).
    */
  def openDesign(id: DesignId): Future[Unit] =
    for
      localOpt <- host.store.load(id)
      resolved <- (localOpt, host.sync) match
        case (Some(local), Some(sync)) if !local.pendingPush =>
          sync
            .pull(id)
            .recover { case _ => Left(DesignError.NotFound(id)) }
            .flatMap {
              case Right(remote) if remote.revision > local.project.revision =>
                val fresh = LocalDesign(remote, Some(remote.revision), pendingPush = false)
                host.store.save(fresh).map(_ => Some(fresh))
              case _ => Future.successful(Some(local))
            }
        case (Some(local), _)   => Future.successful(Some(local))
        case (None, Some(sync)) =>
          sync
            .pull(id)
            .recover { case _ => Left(DesignError.NotFound(id)) }
            .flatMap {
              case Right(remote) =>
                val fresh = LocalDesign(remote, Some(remote.revision), pendingPush = false)
                host.store.save(fresh).map(_ => Some(fresh))
              case _ => Future.successful(None)
            }
        case (None, None) => Future.successful(None)
      _ <- resolved match
        case None =>
          toastMessage("ve-toast-not-found")
          Future.unit
        case Some(local) =>
          val p = local.project
          if p.isEditable then
            openDocument(
              EditingSession(p.id, p.name, p.owner, p.createdAt, p.revision, local.syncedRevision),
              p.document
            )
          else
            val newId = newDesignId
            val now   = java.time.Instant.now()
            val lang  = i18n.currentLanguage
            for
              _ <- openDocument(
                EditingSession(
                  newId,
                  s"${p.name} (${if lang == Language.Cs then "kopie" else "copy"})",
                  host.owner,
                  now,
                  0L,
                  None
                ),
                p.document
              )
              _ <- saveNow
            yield ()
    yield ()

  private def openDocument(s: EditingSession, d: DesignDocument): Future[Unit] =
    session.set(Some(s))
    doc.set(d)
    pageId.set(d.pages.head.id)
    selection.set(Nil)
    preview.set(Nil)
    guides.set(Nil)
    history.set(History(Nil, Nil, None, 0L))
    contourFieldCache = None
    autoContourStatus.set(AutoContourStatus.Idle)
    previewCut.set(false)
    val initialPanel =
      if d.product.kind == DesignProductKind.Sticker || d.format.cut.isDefined then LeftPanel.Cut
      else if d.allElements.exists(_.isImage) then LeftPanel.Photos
      else LeftPanel.Text
    panel.set(Some(initialPanel))
    saveStatus.set(SaveStatus.Saved)
    zoomMode.set(ZoomMode.Fit)
    applyFit
    resolveAssets(d).map { _ =>
      failedUploads = Set.empty
      uploadStatus.set(
        if d.pendingUploads.isEmpty && d.usedAssetIds.nonEmpty && host.assetUploader.isDefined then
          AssetUploadStatus.Synced
        else AssetUploadStatus.Idle
      )
      screen.set(EditorScreen.Editing)
      if host.assetUploader.isDefined && d.pendingUploads.nonEmpty then
        UiRuntime.run(uploadPendingUsedAssets(retryFailed = false))
    }

  def goHome: Future[Unit] =
    for
      _ <- if saveStatus.get == SaveStatus.Dirty then saveNow else Future.unit
      _ = reviewOpen.set(false)
      _ = screen.set(EditorScreen.Home)
      _ <- refreshDesigns
    yield ()

  def deleteDesign(id: DesignId): Future[Unit] =
    for
      _ <- host.store.delete(id)
      _ <- host.sync match
        case Some(sync) => sync.delete(id).recover { case _ => Right(()) }.map(_ => ())
        case None       => Future.unit
      _ <- refreshDesigns
    yield ()

  def duplicateDesign(id: DesignId): Future[Unit] =
    host.store.load(id).flatMap {
      case None        => Future.unit
      case Some(local) =>
        val newId = newDesignId
        val now   = java.time.Instant.now()
        val lang  = i18n.currentLanguage
        val copy  = local.project.copy(
          id = newId,
          name = s"${local.project.name} (${if lang == Language.Cs then "kopie" else "copy"})",
          owner = host.owner,
          revision = 1,
          status = DesignStatus.Draft,
          createdAt = now,
          updatedAt = now
        )
        for
          _ <- host.store.save(LocalDesign(copy))
          _ <- refreshDesigns
        yield ()
    }

  def rename(name: String): Unit =
    val trimmed = name.trim.take(120)
    if trimmed.nonEmpty then
      session.update(_.map(_.copy(name = trimmed)))
      markDirty()

  /** Replaces the current document with another template, carrying the customer's photos over into its slots. */
  def applyTemplate(key: String): Unit =
    DesignTemplates.find(key).foreach { t =>
      val ctx     = templateContext
      val cur     = doc.get
      val fresh   = DesignTemplates.instantiate(t, ctx.copy(format = Some(cur.format), product = Some(cur.product)))
      val carried = carryPhotos(cur, fresh)
      commit(_ => carried)
      pageId.set(carried.pages.head.id)
      selection.set(Nil)
      confirmTemplate.set(None)
    }

  private def carryPhotos(from: DesignDocument, to: DesignDocument): DesignDocument =
    val used = from.allElements.collect {
      case DesignElement(_, _, ElementContent.Image(Some(a), _, _, _, _), _, _, _) => a
    }.distinct
    val withAssets = from.assets.foldLeft(to)((d, a) => DesignOps.addAsset(d, a))
    used.foldLeft(withAssets) { (d, assetId) =>
      d.pages.iterator.flatMap(p => DesignOps.firstEmptySlot(p).map(p.id -> _)).nextOption() match
        case Some((pid, slot)) => DesignOps.placeImage(d, pid, slot, assetId)
        case None              => d
    }

  // ── Pages ────────────────────────────────────────────────────────────────

  def selectPage(id: PageId): Unit =
    pageId.set(id)
    selection.set(Nil)

  def stepPage(delta: Int): Unit =
    val d   = doc.get
    val pid = pageId.get
    val idx = d.pageIndex(pid)
    val to  = math.max(0, math.min(d.pages.size - 1, idx + delta))
    selectPage(d.pages(to).id)

  def addPage: Unit =
    val d   = doc.get
    val pid = pageId.get
    DesignOps.addPages(d, pid) match
      case Right((next, newId)) =>
        commit(_ => next)
        selectPage(newId)
      case Left(_) => toastMessage("ve-toast-page-limit")

  def duplicatePage: Unit =
    val d   = doc.get
    val pid = pageId.get
    DesignOps.duplicatePage(d, pid) match
      case Right((next, newId)) =>
        commit(_ => next)
        selectPage(newId)
      case Left(_) => toastMessage("ve-toast-page-limit")

  def removePage: Unit =
    val d   = doc.get
    val pid = pageId.get
    val idx = d.pageIndex(pid)
    DesignOps.removePage(d, pid) match
      case Right(next) =>
        commit(_ => next)
        selectPage(next.pages(math.max(0, math.min(next.pages.size - 1, idx))).id)
      case Left(_) => toastMessage("ve-toast-page-limit")

  def movePage(delta: Int): Unit =
    val pid = pageId.get
    commit(d => DesignOps.movePage(d, pid, delta))

  // ── Selection & element editing ──────────────────────────────────────────

  def select(ids: List[ElementId]): Unit = selection.set(ids)
  def clearSelection: Unit               = selection.set(Nil)

  def updateSelected(f: DesignElement => DesignElement, coalesce: Option[String] = None): Unit =
    val pid = pageId.get
    val sel = selection.get
    commit(
      d => DesignOps.updateElements(d, pid, sel.toSet)(e => if e.locked && !lockNeutral(e, f) then e else f(e)),
      coalesce
    )

  /** Locking itself must still be toggleable on a locked element. */
  private def lockNeutral(e: DesignElement, f: DesignElement => DesignElement): Boolean =
    val after = f(e)
    after.copy(locked = e.locked) == e

  def updateSelectedContent(f: ElementContent => ElementContent, coalesce: Option[String] = None): Unit =
    updateSelected(e => e.copy(content = f(e.content)), coalesce)

  def setSelectedPlacement(f: Placement => Placement): Unit =
    updateSelected(e => e.copy(frame = f(e.frame)), Some("placement"))

  def addElement(content: ElementContent, width: Double, height: Double, name: Option[String] = None): Unit =
    val d   = doc.get
    val pid = pageId.get
    val id  = DesignIds.freshElementId(d)
    val fmt = d.format
    val w   = math.min(width, fmt.trimWidthMm * 0.9)
    val h   = math.min(height, fmt.trimHeightMm * 0.9)
    // Cascade new elements slightly so repeated clicks don't stack exactly.
    val n  = d.page(pid).map(_.elements.size).getOrElse(0) % 5
    val el = DesignElement(
      id,
      Placement((fmt.trimWidthMm - w) / 2 + n * 3, (fmt.trimHeightMm - h) / 2 + n * 3, w, h),
      content,
      name = name
    )
    commit(dd => DesignOps.addElement(dd, pid, el))
    selection.set(List(id))

  def addText(kind: TextPreset): Unit =
    val d               = doc.get
    val lang            = i18n.currentLanguage
    val short           = math.min(d.format.trimWidthMm, d.format.trimHeightMm)
    val (txt, style, h) = kind match
      case TextPreset.Heading =>
        (
          if lang == Language.Cs then "Nadpis" else "Heading",
          TextStyle(fontKey = "montserrat", sizePt = math.max(10, Units.mmToPt(short * 0.09)), weight = 700),
          short * 0.14
        )
      case TextPreset.Subheading =>
        (
          if lang == Language.Cs then "Podnadpis" else "Subheading",
          TextStyle(fontKey = "montserrat", sizePt = math.max(8, Units.mmToPt(short * 0.05)), weight = 600),
          short * 0.09
        )
      case TextPreset.Body =>
        (
          if lang == Language.Cs then "Sem napište svůj text." else "Write your text here.",
          TextStyle(sizePt = math.max(7, Units.mmToPt(short * 0.032)), lineHeight = 1.4),
          short * 0.12
        )
      case TextPreset.Script =>
        (
          if lang == Language.Cs then "S láskou" else "With love",
          TextStyle(fontKey = "dancing", sizePt = math.max(10, Units.mmToPt(short * 0.08)), weight = 700),
          short * 0.13
        )
    addElement(ElementContent.Text(txt, style), d.format.trimWidthMm * 0.7, h)

  def addShape(kind: ShapeKind): Unit =
    val d = doc.get
    val s = math.min(d.format.trimWidthMm, d.format.trimHeightMm) * 0.3
    kind match
      case ShapeKind.Line => addElement(ElementContent.Shape(kind, Fill.Solid(DesignColor.Ink), None), s * 1.5, 0.6)
      case _              => addElement(ElementContent.Shape(kind, Fill.Solid(DesignColor.unsafe("#4f46e5"))), s, s)

  def addClipart(kind: ClipartKind): Unit =
    val d = doc.get
    val s = math.min(d.format.trimWidthMm, d.format.trimHeightMm) * 0.22
    addElement(ElementContent.Clipart(kind, DesignColor.unsafe("#f97316")), s, s)

  def addPhotoSlot: Unit =
    val d = doc.get
    addElement(ElementContent.Image(None), d.format.trimWidthMm * 0.5, d.format.trimHeightMm * 0.35)

  def addCalendar: Unit =
    val ctx = templateContext
    val d   = doc.get
    addElement(
      ElementContent.Calendar(
        CalendarSpec(
          ctx.year,
          1,
          ctx.language,
          holidays = if ctx.language == Language.Cs then HolidaySet.Czech else HolidaySet.NoHolidays
        )
      ),
      d.format.safeBox.width,
      d.format.safeBox.height * 0.4
    )

  def deleteSelected: Unit =
    val pid = pageId.get
    val sel = selection.get
    commit(d => DesignOps.removeElements(d, pid, sel.toSet))
    fixSelection()

  def duplicateSelected: Unit =
    val pid         = pageId.get
    val sel         = selection.get
    val d           = doc.get
    val (next, ids) = DesignOps.duplicateElements(d, pid, sel.toSet)
    commit(_ => next)
    selection.set(ids)

  def reorderSelected(move: LayerMove): Unit =
    val pid = pageId.get
    val sel = selection.get
    commit(d => sel.foldLeft(d)((acc, id) => DesignOps.reorder(acc, pid, id, move)))

  def alignSelected(mode: AlignMode): Unit =
    val pid = pageId.get
    val sel = selection.get
    commit(d => DesignOps.align(d, pid, sel.toSet, mode))

  def nudge(dx: Double, dy: Double): Unit =
    val pid = pageId.get
    val sel = selection.get
    commit(d => DesignOps.moveElements(d, pid, sel.toSet, dx, dy), Some(s"nudge-${sel.mkString}"))

  def setBackground(fill: Fill, allPages: Boolean): Unit =
    val pid = pageId.get
    commit(
      d => if allPages then DesignOps.setBackgroundAll(d, fill) else DesignOps.setBackground(d, pid, fill),
      Some("background")
    )

  def applyLayout(layout: PageLayout): Unit =
    val pid  = pageId.get
    val lang = i18n.currentLanguage
    commit(d => PageLayouts.apply(d, pid, layout, lang))
    selection.set(Nil)

  // ── Photos ───────────────────────────────────────────────────────────────

  /** Registers a picked/dropped photo (bytes already stored by the platform) and places it. */
  def addPhoto(asset: ImageAsset, displayUrl: String, dropPoint: Option[Point] = None): Unit =
    assetUrls.update(_ + (asset.id -> displayUrl))
    commit(d => DesignOps.addAsset(d, asset))
    placePhoto(asset.id, dropPoint)

  /** Puts a photo into: the slot under the drop point, the selected photo slot, the first empty slot, or a new frame. */
  def placePhoto(assetId: AssetId, dropPoint: Option[Point] = None): Unit =
    val d      = doc.get
    val pid    = pageId.get
    val sel    = selection.get
    val page   = d.page(pid)
    val asset  = d.asset(assetId)
    val target = page.flatMap { p =>
      dropPoint
        .flatMap(pt => p.elements.reverse.find(e => e.isImage && !e.locked && e.frame.contains(pt)).map(_.id))
        .orElse(sel.flatMap(p.element).find(e => e.isImage && !e.locked).map(_.id))
        .orElse(DesignOps.firstEmptySlot(p))
    }
    target match
      case Some(id) =>
        commit(dd => DesignOps.placeImage(dd, pid, id, assetId))
        selection.set(List(id))
      case None =>
        val aspect = asset.map(_.aspect).getOrElse(1.5)
        val w      = d.format.trimWidthMm * 0.6
        addElement(ElementContent.Image(Some(assetId)), w, w / aspect)

  def registerAssetUrl(id: AssetId, url: String): Unit = assetUrls.update(_ + (id -> url))

  private def resolveAssets(d: DesignDocument): Future[Unit] =
    val known   = assetUrls.get
    val missing = d.assets.filterNot(a => known.contains(a.id))
    if missing.isEmpty then Future.unit
    else
      Future
        .sequence(missing.map(a => host.assets.resolve(a).map(_.map(a.id -> _))))
        .map(resolved => assetUrls.update(_ ++ resolved.flatten))

  // ── Calendar (document-wide) ─────────────────────────────────────────────

  def calendarStart: Signal[Option[(Int, Int)]] =
    doc.map(_.allElements.collectFirst { case DesignElement(_, _, ElementContent.Calendar(s), _, _, _) =>
      (s.year, s.month)
    })

  def setCalendarStart(year: Int, month: Int): Unit =
    commit(d => DesignOps.setCalendarStart(d, year, month))

  def updateCalendars(f: CalendarSpec => CalendarSpec): Unit =
    commit(d => DesignOps.updateAllCalendars(d)(f), Some("calendar-all"))

  // ── Die-cut / kiss-cut & auto-contour ────────────────────────────────────

  def setCutSpec(cut: Option[CutSpec]): Unit =
    commit(d => DesignOps.setCutSpec(d, cut))
    if cut.isEmpty then previewCut.set(false)

  def togglePreviewCut: Unit =
    previewCut.update(!_)

  /** Quick-fix for disconnected cut islands: increases `bridgeGapsMm` and retraces. */
  def mergeAutoContourIslands: Future[Unit] =
    updateAutoContour(
      ac => ac.copy(bridgeGapsMm = math.min(10.0, DesignGeometry.round2(ac.bridgeGapsMm + 2.0))),
      coalesceKey = Some("ac-bridge")
    )

  def setCutKind(kind: CutKind): Unit =
    commit(d => DesignOps.setCutKind(d, kind))

  def setCutShape(shape: CutShape): Unit =
    commit(d => DesignOps.setCutShape(d, shape))

  def setCutBorderFill(fill: BorderFill): Unit =
    commit(d => DesignOps.setCutBorderFill(d, fill), Some("cut-border-fill"))

  def setCutBackingPadding(padMm: Double): Unit =
    val clamped = math.max(0.0, math.min(25.0, DesignGeometry.round2(padMm)))
    commit(d => DesignOps.updateCutSpec(d)(_.copy(backingPaddingMm = clamped)), Some("cut-backing-pad"))

  def enableAutoContour(source: ContourSource = ContourSource.WholePage): Future[Unit] =
    val d         = doc.get
    val nextShape = d.format.cut.map(_.shape) match
      case Some(ac: CutShape.AutoContour) => ac.copy(source = source)
      case _                              => CutShape.AutoContour(source = source)
    setCutShape(nextShape)
    retraceAutoContour(forceMask = true)

  def updateAutoContour(
      f: CutShape.AutoContour => CutShape.AutoContour,
      coalesceKey: Option[String] = None,
      forceMask: Boolean = false
  ): Future[Unit] =
    commit(
      d =>
        DesignOps.updateCutSpec(d) { spec =>
          spec.shape match
            case ac: CutShape.AutoContour => spec.copy(shape = f(ac))
            case _                        => spec
        },
      coalesceKey
    )
    retraceAutoContour(forceMask = forceMask)

  def setRemoveSolidBg(enabled: Boolean): Future[Unit] =
    removeSolidBg.set(enabled)
    contourFieldCache = None
    doc.get.format.cut.map(_.shape) match
      case Some(_: CutShape.AutoContour) => retraceAutoContour(forceMask = true)
      case _                             => Future.unit

  private def autoContourFingerprint(
      d: DesignDocument,
      page: DesignPage,
      ac: CutShape.AutoContour,
      stripBg: Boolean
  ): String =
    val srcKey = ac.source match
      case ContourSource.WholePage =>
        page.elements.map(e => s"${e.id.value}:${e.frame.hashCode}:${e.content.hashCode}").mkString("|")
      case ContourSource.Element(eid) =>
        page.element(eid).map(e => s"${e.id.value}:${e.frame.hashCode}:${e.content.hashCode}").getOrElse("missing")
    s"${d.format.trimWidthMm}x${d.format.trimHeightMm}|${page.id.value}|$stripBg|$srcKey"

  /** Traces the active `AutoContour` shape, reusing the cached distance field when only offset/smoothing changed. */
  def retraceAutoContour(forceMask: Boolean = false): Future[Unit] =
    val d = doc.get
    d.format.cut.map(_.shape) match
      case Some(ac: CutShape.AutoContour) =>
        val pid     = pageId.get
        val urls    = assetUrls.get
        val stripBg = removeSolidBg.get
        val page    = d.page(pid).getOrElse(d.pages.head)
        val fp      = autoContourFingerprint(d, page, ac, stripBg)
        autoContourStatus.set(AutoContourStatus.Tracing)
        val fieldFut: Future[Option[CachedDistanceField]] = contourFieldCache match
          case Some((oldFp, field)) if !forceMask && oldFp == fp =>
            Future.successful(Some(field))
          case _ =>
            host.contourExtractor.extractMask(d, page, ac.source, urls, stripBg).map {
              case None       => None
              case Some(mask) =>
                val maxExpand = math.max(14.0, ac.offsetMm + ac.bridgeGapsMm + 4.0)
                val field     = ContourTracer.buildDistanceField(mask, maxExpandMm = maxExpand)
                Some(field)
            }
        fieldFut.map {
          case None =>
            autoContourStatus.set(AutoContourStatus.Unavailable)
          case Some(field) =>
            contourFieldCache = Some((fp, field))
            val opts = TraceOptions(
              offsetMm = ac.offsetMm,
              smoothingMm = ac.smoothingMm,
              bridgeGapsMm = ac.bridgeGapsMm,
              includeHoles = ac.includeHoles
            )
            val res = ContourTracer.traceFromField(field, opts)
            if res.path.isEmpty then
              commit(
                dd => DesignOps.updateAutoContourPath(dd, VectorPath()),
                Some("auto-contour-path")
              )
              autoContourStatus.set(AutoContourStatus.NoArtwork)
            else
              commit(
                dd => DesignOps.updateAutoContourPath(dd, res.path),
                Some("auto-contour-path")
              )
              autoContourStatus.set(
                AutoContourStatus.Ready(res.islandCount, res.holeCount, res.hasTransparency)
              )
        }
      case _ => Future.unit

  // ── Zoom & viewport ──────────────────────────────────────────────────────

  def setViewport(width: Double, height: Double): Unit =
    viewport = (width, height)
    if zoomMode.get == ZoomMode.Fit then applyFit

  private def fitZoom(d: DesignDocument, vp: (Double, Double)): Double =
    val b      = d.format.bleedBox
    val (w, h) = vp
    val z      = math.min((w - 56) / b.width, (h - 56) / b.height)
    math.max(MinZoom, math.min(MaxZoom, z))

  def applyFit: Unit =
    zoom.set(fitZoom(doc.get, viewport))
    zoomMode.set(ZoomMode.Fit)

  def zoomBy(factor: Double): Unit =
    zoom.update(z => math.max(MinZoom, math.min(MaxZoom, z * factor)))
    zoomMode.set(ZoomMode.Manual)

  // ── Pointer gestures (called synchronously by the browser bridge) ───────

  def pointerDown(target: CanvasTarget, point: Point, shift: Boolean): Unit =
    val d    = doc.get
    val pid  = pageId.get
    val sel  = selection.get
    val page = d.page(pid)
    target match
      case CanvasTarget.Background =>
        gesture = None
        if !shift then selection.set(Nil)
      case CanvasTarget.Element(id) =>
        page.flatMap(_.element(id)) match
          case None    => ()
          case Some(_) =>
            if shift then
              gesture = None
              selection.set(if sel.contains(id) then sel.filterNot(_ == id) else sel :+ id)
            else
              val newSel = if sel.contains(id) then sel else List(id)
              val starts =
                newSel.flatMap(i => page.flatMap(_.element(i))).filterNot(_.locked).map(e => e.id -> e.frame)
              val others = page.toList.flatMap(_.elements).filterNot(e => newSel.contains(e.id)).map(_.frame.bounds)
              selection.set(newSel)
              gesture = Option.when(starts.nonEmpty)(
                ActiveGesture(GestureKind.Move, point, starts, DesignGeometry.snapLines(d.format, others))
              )
      case CanvasTarget.ResizeHandle(handle) =>
        sel.flatMap(i => page.flatMap(_.element(i))) match
          case el :: Nil if !el.locked =>
            val aspect = el.content match
              case _: ElementContent.Clipart => true
              case _: ElementContent.Image   => false
              case _                         => false
            gesture = Some(
              ActiveGesture(GestureKind.Resize(handle, aspect), point, List(el.id -> el.frame), (Nil, Nil))
            )
          case _ => gesture = None
      case CanvasTarget.RotateHandle =>
        sel.flatMap(i => page.flatMap(_.element(i))) match
          case el :: Nil if !el.locked =>
            gesture = Some(ActiveGesture(GestureKind.Rotate, point, List(el.id -> el.frame), (Nil, Nil)))
          case _ => gesture = None

  /** Updates the live preview; returns the previews so the bridge can transform the drawn elements directly. */
  def pointerMove(point: Point, shift: Boolean, alt: Boolean): List[GesturePreview] =
    gesture match
      case None    => Nil
      case Some(g) =>
        val (previews, snapGuides) = computePreview(g, point, shift, alt)
        preview.set(previews)
        guides.set(snapGuides)
        previews

  def zoomTolerance: Double = 6.0 / math.max(0.1, zoom.get)

  private def computePreview(
      g: ActiveGesture,
      point: Point,
      shift: Boolean,
      alt: Boolean
  ): (List[GesturePreview], List[SnapGuide]) =
    g.kind match
      case GestureKind.Move =>
        val dx     = point.x - g.origin.x
        val dy     = point.y - g.origin.y
        val bounds = g.starts.map(_._2.bounds).reduce((a, b) => a.union(b))
        val snap   =
          if alt then SnapResult(dx, dy, Nil)
          else DesignGeometry.snapMove(bounds, dx, dy, g.snapLines, tolerance = 1.6)
        val (fdx, fdy) =
          if shift then (if math.abs(snap.dx) >= math.abs(snap.dy) then (snap.dx, 0.0) else (0.0, snap.dy))
          else (snap.dx, snap.dy)
        (
          g.starts.map((id, s) =>
            GesturePreview(id, s, s.moveBy(DesignGeometry.round2(fdx), DesignGeometry.round2(fdy)))
          ),
          snap.guides
        )
      case GestureKind.Resize(handle, aspectDefault) =>
        val (id, s) = g.starts.head
        val keep    = if handle.isCorner then aspectDefault != shift else false
        (List(GesturePreview(id, s, DesignGeometry.resize(s, handle, point, keepAspect = keep, fromCenter = alt))), Nil)
      case GestureKind.Rotate =>
        val (id, s) = g.starts.head
        (List(GesturePreview(id, s, DesignGeometry.rotate(s, point, snap = shift))), Nil)

  def pointerUp(point: Point, shift: Boolean, alt: Boolean): Unit =
    val active = gesture
    gesture = None
    active match
      case None =>
        preview.set(Nil)
        guides.set(Nil)
      case Some(g) =>
        val (previews, _) = computePreview(g, point, shift, alt)
        val moved         = previews.exists(p => p.start != p.current && distance(p.start, p.current) > 0.05)
        val pid           = pageId.get
        if moved then commit(d => previews.foldLeft(d)((acc, p) => DesignOps.setFrame(acc, pid, p.id, p.current)))
        preview.set(Nil)
        guides.set(Nil)

  def pointerCancel: Unit =
    gesture = None
    preview.set(Nil)
    guides.set(Nil)

  def gestureActive: Boolean = gesture.isDefined

  private def distance(a: Placement, b: Placement): Double =
    math.abs(a.x - b.x) + math.abs(a.y - b.y) + math.abs(a.width - b.width) + math.abs(a.height - b.height) + math.abs(
      a.rotation - b.rotation
    )

  // ── Commands (keyboard & toolbar) ────────────────────────────────────────

  def run(cmd: EditorCommand): Future[Unit] =
    cmd match
      case EditorCommand.Save => saveNow
      case other              =>
        other match
          case EditorCommand.Undo      => undo
          case EditorCommand.Redo      => redo
          case EditorCommand.Delete    => deleteSelected
          case EditorCommand.Duplicate => duplicateSelected
          case EditorCommand.Copy      => clipboard = selectedNow
          case EditorCommand.Paste     =>
            val els    = clipboard
            val pid    = pageId.get
            val d      = doc.get
            val ids    = DesignIds.freshElementIds(d, els.size)
            val copies = els.zip(ids).map((e, id) => e.copy(id = id, locked = false, frame = e.frame.moveBy(4, 4)))
            if copies.nonEmpty then
              commit(dd => copies.foldLeft(dd)((acc, e) => DesignOps.addElement(acc, pid, e)))
              selection.set(ids)
            clipboard = copies
          case EditorCommand.Deselect  => clearSelection
          case EditorCommand.SelectAll =>
            selection.set(currentPageNow.toList.flatMap(_.elements.filterNot(_.locked).map(_.id)))
          case EditorCommand.NextPage      => stepPage(1)
          case EditorCommand.PrevPage      => stepPage(-1)
          case EditorCommand.ZoomIn        => zoomBy(1.2)
          case EditorCommand.ZoomOut       => zoomBy(1 / 1.2)
          case EditorCommand.ZoomFit       => applyFit
          case EditorCommand.Nudge(dx, dy) => nudge(dx, dy)
          case EditorCommand.Save          => ()
        Future.unit

  private def selectedNow: List[DesignElement] =
    val sel = selection.get
    currentPageNow.toList.flatMap(pg => sel.flatMap(pg.element))

  private def currentPageNow: Option[DesignPage] =
    doc.get.page(pageId.get)

  // ── Review & completion ──────────────────────────────────────────────────

  def openReview: Future[Unit] = saveNow.map(_ => reviewOpen.set(true))

  /** Final hand-off to the host ("Use this design"): ensures used photos are uploaded, syncs design, and emits a
    * low-res preview proof (never a print/cut vector PDF) + preflight summary.
    */
  def complete: Future[Unit] =
    host.onComplete match
      case None =>
        reviewOpen.set(false)
        Future.unit
      case Some(callback) =>
        val before     = doc.get
        val uploadStep =
          if host.assetUploader.isDefined && before.pendingUploads.nonEmpty then
            uploadPendingUsedAssets(retryFailed = true)
          else Future.unit
        uploadStep.flatMap { _ =>
          val after = doc.get
          if host.assetUploader.isDefined && after.pendingUploads.nonEmpty then
            toastMessage("ve-toast-asset-upload-required")
            Future.unit
          else
            for
              _ <- saveNow
              _ <- session.get match
                case None       => Future.unit
                case Some(sess) =>
                  val d        = doc.get
                  val urls     = assetUrls.get
                  val now      = java.time.Instant.now()
                  val proofSvg = DesignSvg.renderPage(
                    d,
                    d.pages.head,
                    RenderOptions(urls.get, RenderMode.Preview, idPrefix = "proof", clipToTrim = true)
                  )
                  val project =
                    DesignProject(
                      sess.id,
                      sess.name,
                      sess.owner,
                      d,
                      sess.revision,
                      DesignStatus.Draft,
                      sess.createdAt,
                      now
                    )
                  host.previewRasterizer.rasterizePreview(d, d.pages.head, urls).map { rasterUrl =>
                    val proofUrl = rasterUrl.getOrElse(DesignSvg.svgDataUrl(proofSvg))
                    reviewOpen.set(false)
                    callback(
                      EditorResult(
                        project,
                        proofSvg,
                        proofUrl,
                        DesignPreflight.check(d),
                        DesignPreflight.minimumDpi(d)
                      )
                    )
                  }
            yield ()
        }

  def close: Future[Unit] =
    for
      _ <- if saveStatus.get == SaveStatus.Dirty then saveNow else Future.unit
      _ <- host.onClose match
        case Some(cb) =>
          cb()
          Future.unit
        case None => goHome
    yield ()

  /** Shows a transient message (an i18n key, translated by the view). */
  def toastMessage(key: String): Unit =
    toast.show(key)

  def dismissToast: Unit =
    toast.dismiss

end EditorController

enum TextPreset derives CanEqual:
  case Heading, Subheading, Body, Script

object EditorController:

  val MaxHistory: Int                  = 100
  val MinZoom: Double                  = 0.4
  val MaxZoom: Double                  = 16.0
  val AutosaveDelay: FiniteDuration    = 900.millis
  val AutoRetraceDelay: FiniteDuration = 220.millis

  /** Placeholder document shown before a design is opened. */
  def placeholderDocument: DesignDocument =
    DesignTemplates.blank(TemplateContext(Language.En, 2027), DesignProductKind.Custom)

  def init(i18n: AppI18n[Language], host: EditorHost, launch: EditorLaunch): Future[EditorController] =
    val ctrl = new EditorController(
      i18n = i18n,
      host = host,
      launch = launch,
      screen = VarRef.make[EditorScreen](EditorScreen.Home),
      doc = VarRef.make(placeholderDocument),
      session = VarRef.make[Option[EditingSession]](None),
      pageId = VarRef.make(placeholderDocument.pages.head.id),
      selection = VarRef.make[List[ElementId]](Nil),
      panel = VarRef.make[Option[LeftPanel]](Some(LeftPanel.Text)),
      zoom = VarRef.make(2.0),
      zoomMode = VarRef.make[ZoomMode](ZoomMode.Fit),
      preview = VarRef.make[List[GesturePreview]](Nil),
      guides = VarRef.make[List[SnapGuide]](Nil),
      saveStatus = VarRef.make[SaveStatus](SaveStatus.Idle),
      uploadStatus = VarRef.make[AssetUploadStatus](AssetUploadStatus.Idle),
      assetUrls = VarRef.make(Map.empty[AssetId, String]),
      designs = VarRef.make[List[LocalDesign]](Nil),
      history = VarRef.make(History(Nil, Nil, None, 0L)),
      showGuides = VarRef.make(true),
      toast = ToastState.init(),
      reviewOpen = VarRef.make(false),
      homeKind = VarRef.make[Option[DesignProductKind]](launch.kind),
      confirmTemplate = VarRef.make[Option[String]](None),
      removeSolidBg = VarRef.make(false),
      autoContourStatus = VarRef.make[AutoContourStatus](AutoContourStatus.Idle),
      previewCut = VarRef.make(false)
    )
    for
      _ <- ctrl.refreshDesigns
      _ <- launch.designId match
        case Some(id) => ctrl.openDesign(id)
        case None     => Future.unit
    yield ctrl
