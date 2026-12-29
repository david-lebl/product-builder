package mpbuilder.editor

import com.raquo.laminar.api.L.Signal
import zio.*
import mpbuilder.ui.kit.dsl.{combineLatest, mapDistinct}
import mpbuilder.ui.kit.reactive.*

import mpbuilder.design.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.{ConfirmDialog, ToastState, Tone}
import mpbuilder.ui.kit.i18n.AppI18n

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

/** All Visual Editor state and behaviour (ZIO + `VarRef`, no direct DOM manipulation): views render from its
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
    val confirm: ConfirmDialog.Handle,
    val reviewOpen: VarRef[Boolean],
    val homeKind: VarRef[Option[DesignProductKind]],
    val confirmTemplate: VarRef[Option[String]],
    val removeSolidBg: VarRef[Boolean],
    val autoContourStatus: VarRef[AutoContourStatus],
    val previewCut: VarRef[Boolean],
    private val gesture: Ref[Option[ActiveGesture]],
    private val clipboard: Ref[List[DesignElement]],
    private val dirtyTicket: Ref[Long],
    private val retraceTicket: Ref[Long],
    private val viewport: Ref[(Double, Double)],
    private val contourFieldCache: Ref[Option[(String, CachedDistanceField)]],
    private val uploadMutex: Semaphore,
    private val failedUploads: Ref[Set[AssetId]]
):

  import EditorController.*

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
  def commit(f: DesignDocument => DesignDocument, coalesce: Option[String] = None): UIO[Unit] =
    for
      current <- doc.get
      next = f(current)
      _ <-
        if next == current then ZIO.unit
        else
          for
            now <- ZIO.succeed(java.lang.System.currentTimeMillis())
            _   <- history.getAndUpdate { h =>
              val merge = coalesce.isDefined && h.lastKey == coalesce && now - h.lastAt < 1500
              if merge then h.copy(lastAt = now, future = Nil)
              else History((current :: h.past).take(MaxHistory), Nil, coalesce, now)
            }.unit
            _ <- doc.set(next)
            _ <- markDirty
            _ <-
              if host.assetUploader.isDefined && next.pendingUploads.nonEmpty then
                (uploadPendingUsedAssets(retryFailed = false)).forkDaemon.unit
              else ZIO.unit
            _ <-
              if coalesce != Some(AutoContourPathKey) && next.pages != current.pages &&
                next.format.cut.exists(_.shape.isInstanceOf[CutShape.AutoContour]) &&
                host.contourExtractor != ContourExtractor.none
              then scheduleAutoRetrace
              else ZIO.unit
          yield ()
    yield ()

  private def scheduleAutoRetrace: UIO[Unit] =
    for
      ticket <- retraceTicket.updateAndGet(_ + 1)
      _      <- (ZIO.sleep(AutoRetraceDelay) *> retraceIfTicket(ticket)).forkDaemon.unit
    yield ()

  private def retraceIfTicket(ticket: Long): UIO[Unit] =
    retraceTicket.get.flatMap(current => if current == ticket then retraceAutoContour(forceMask = false) else ZIO.unit)

  def undo: UIO[Unit] =
    for
      h   <- history.get
      cur <- doc.get
      _   <- h.past match
        case prev :: rest =>
          ((history
            .set(History(rest, cur :: h.future, None, 0L)) *> doc.set(prev)) *> fixSelection) *> markDirty
        case Nil => ZIO.unit
    yield ()

  def redo: UIO[Unit] =
    for
      h   <- history.get
      cur <- doc.get
      _   <- h.future match
        case next :: rest =>
          ((history
            .set(History(cur :: h.past, rest, None, 0L)) *> doc.set(next)) *> fixSelection) *> markDirty
        case Nil => ZIO.unit
    yield ()

  private def fixSelection: UIO[Unit] =
    for
      d   <- doc.get
      pid <- pageId.get
      _   <- if d.page(pid).isEmpty then pageId.set(d.pages.head.id) else ZIO.unit
      p   <- pageId.get
      _   <- selection.getAndUpdate(sel => sel.filter(id => d.page(p).exists(_.element(id).isDefined))).unit
    yield ()

  // ── Autosave ─────────────────────────────────────────────────────────────

  private def markDirty: UIO[Unit] =
    for
      ticket <- dirtyTicket.updateAndGet(_ + 1)
      _      <- saveStatus.set(SaveStatus.Dirty)
      _      <- (ZIO.sleep(AutosaveDelay) *> saveIfTicket(ticket)).forkDaemon.unit
    yield ()

  private def saveIfTicket(ticket: Long): UIO[Unit] =
    dirtyTicket.get.flatMap(current => if current == ticket then saveNow else ZIO.unit)

  /** Persists the current design locally (and pushes it to the server when sync is available). */
  def saveNow: UIO[Unit] =
    session.get.flatMap {
      case None    => ZIO.unit
      case Some(s) =>
        for
          _   <- saveStatus.set(SaveStatus.Saving)
          d   <- doc.get
          now <- Clock.instant
          rev     = s.revision + 1
          project = DesignProject(s.id, s.name, s.owner, d, rev, DesignStatus.Draft, s.createdAt, now)
          local   = LocalDesign(project, s.syncedRevision, pendingPush = true)
          _ <- host.store.save(local)
          _ <- session.set(Some(s.copy(revision = rev)))
          _ <- host.sync match
            case None       => saveStatus.set(SaveStatus.Saved)
            case Some(sync) =>
              sync.push(local).either.flatMap {
                case Right(Right(remote)) =>
                  host.store.save(LocalDesign(remote, Some(remote.revision), pendingPush = false)) *>
                    session.set(Some(s.copy(revision = remote.revision, syncedRevision = Some(remote.revision)))) *>
                    saveStatus.set(SaveStatus.Saved)
                case Right(Left(remote)) =>
                  // Revision conflict from another device: keep server copy AND preserve local edits under a new id.
                  for
                    conflictId <- newDesignId
                    lang       <- i18n.currentLanguage
                    suffix       = if lang == Language.Cs then "konflikt" else "conflict"
                    conflictProj = project.copy(id = conflictId, name = s"${project.name} ($suffix)", revision = 1L)
                    _ <- host.store.save(LocalDesign(remote, Some(remote.revision), pendingPush = false))
                    _ <- host.store.save(LocalDesign(conflictProj, None, pendingPush = true))
                    _ <- session.set(
                      Some(s.copy(id = conflictId, name = conflictProj.name, revision = 1L, syncedRevision = None))
                    )
                    _ <- saveStatus.set(SaveStatus.Saved)
                    _ <- toastMessage("ve-toast-sync-conflict", Tone.Info)
                  yield ()
                case Left(err) =>
                  saveStatus.set(SaveStatus.Failed(err.message))
              }
          _ <- refreshDesigns
        yield ()
    }

  /** Background upload of used `DeviceOnly` photos (content-addressed dedup + bounded concurrency 2).
    * Serialized by `uploadMutex` so concurrent background triggers and `complete` never race or double-upload.
    */
  def uploadPendingUsedAssets(retryFailed: Boolean = false): UIO[Unit] =
    host.assetUploader match
      case None           => ZIO.unit
      case Some(uploader) =>
        (uploadMutex.withPermit {
          for
            _      <- if retryFailed then failedUploads.set(Set.empty) else ZIO.unit
            d      <- doc.get
            failed <- failedUploads.get
            todo = d.pendingUploads.filterNot(a => failed.contains(a.id))
            _ <-
              if todo.isEmpty then
                val remFailed = failed.intersect(d.usedAssetIds)
                if remFailed.nonEmpty then uploadStatus.set(AssetUploadStatus.Failed(remFailed.size))
                else if d.usedAssetIds.nonEmpty && d.pendingUploads.isEmpty then
                  uploadStatus.set(AssetUploadStatus.Synced)
                else ZIO.unit
              else
                for
                  _ <- uploadStatus.set(AssetUploadStatus.Uploading(0, todo.size))
                  // Step 1: batch SHA-256 deduplication check
                  shaPairs = todo.flatMap(a => a.sha256.flatMap(Sha256Digest(_).toOption).map(_ -> a))
                  existing <- (
                    if shaPairs.isEmpty then ZIO.succeed(Map.empty[Sha256Digest, DesignAssetRecord])
                    else uploader.check(shaPairs.map(_._1).toList)
                  ).either
                    .map {
                      case Right(m) => m
                      case _        => Map.empty[Sha256Digest, DesignAssetRecord]
                    }
                  deduped = shaPairs.flatMap { case (sha, a) => existing.get(sha).map(a.id -> _) }.toMap
                  _ <- ZIO.foreachDiscard(deduped.toList) { case (aid, rec) =>
                    markAssetUploaded(aid, rec.storageKey.value)
                  }
                  remaining = todo.filterNot(a => deduped.contains(a.id))
                  doneRef <- Ref.make(deduped.size)
                  _       <- uploadStatus.set(AssetUploadStatus.Uploading(deduped.size, todo.size))
                  // Step 2: upload remaining used photos with bounded concurrency = 2
                  _ <- ZIO.foreachDiscard(remaining.grouped(2).toList) { batch =>
                    ZIO
                      .foreach(batch.toList) { asset =>
                        (uploader
                          .upload(asset)
                          .either
                          .flatMap {
                            case Right(rec) =>
                              markAssetUploaded(asset.id, rec.storageKey.value) *>
                                doneRef
                                  .updateAndGet(_ + 1)
                                  .flatMap(done => uploadStatus.set(AssetUploadStatus.Uploading(done, todo.size)))
                            case _ =>
                              failedUploads.update(_ + asset.id)
                          })
                          .forkDaemon
                      }
                      .flatMap(fibers => ZIO.foreachDiscard(fibers)(_.join))
                  }
                  afterDoc  <- doc.get
                  afterFail <- failedUploads.get.map(_.intersect(afterDoc.usedAssetIds))
                  _         <-
                    if afterFail.nonEmpty then uploadStatus.set(AssetUploadStatus.Failed(afterFail.size))
                    else if afterDoc.pendingUploads.isEmpty then uploadStatus.set(AssetUploadStatus.Synced)
                    else uploadStatus.set(AssetUploadStatus.Idle)
                  _ <- if deduped.nonEmpty || remaining.nonEmpty then markDirty else ZIO.unit
                yield ()
          yield ()
        })

  def retryFailedAssetUploads: UIO[Unit] =
    uploadPendingUsedAssets(retryFailed = true)

  private def markAssetUploaded(assetId: AssetId, storageKey: String): UIO[Unit] =
    doc.getAndUpdate { d =>
      val updated = d.assets.map { a =>
        if a.id == assetId then a.copy(storage = AssetStorage.Uploaded(storageKey)) else a
      }
      d.copy(assets = updated)
    }.unit

  def refreshDesigns: UIO[Unit] =
    for
      local  <- host.store.list
      merged <- host.sync match
        case None       => ZIO.succeed(local)
        case Some(sync) =>
          sync.list.either.flatMap {
            case Right(remoteSummaries) =>
              val localById  = local.map(l => l.project.id -> l).toMap
              val missingIds = remoteSummaries
                .filterNot(s => s.status == DesignStatus.Archived)
                .filter(s => localById.get(s.id).forall(l => !l.pendingPush && l.project.revision < s.revision))
                .map(_.id)
              for
                pulled <- ZIO.foreach(missingIds) { id =>
                  sync.pull(id).either.flatMap {
                    case Right(p) =>
                      val entry = LocalDesign(p, Some(p.revision), pendingPush = false)
                      host.store.save(entry).as(Some(entry))
                    case _ => ZIO.succeed(None)
                  }
                }
                all <- host.store.list
              yield all
            case _ => ZIO.succeed(local)
          }
      _ <- designs.set(merged.filterNot(_.project.status == DesignStatus.Archived))
    yield ()

  // ── Opening / creating designs ───────────────────────────────────────────

  private def newDesignId: UIO[DesignId] =
    ZIO.succeed {
      val stamp = java.lang.Long.toString(java.lang.System.currentTimeMillis(), 36)
      val rnd   = scala.util.Random.alphanumeric.filter(_.isLetterOrDigit).take(6).mkString.toLowerCase
      DesignId.unsafe(s"design-$stamp-$rnd")
    }

  def templateContext: UIO[TemplateContext] =
    for
      lang <- i18n.currentLanguage
      year <- ZIO.succeed {
        val today = java.time.Instant
          .ofEpochMilli(java.lang.System.currentTimeMillis())
          .atOffset(java.time.ZoneOffset.UTC)
          .toLocalDate
        // From September on, customers design next year's calendar.
        launch.year.getOrElse(today.getYear + (if today.getMonthValue >= 9 then 1 else 0))
      }
    yield TemplateContext(lang, year, 1, launch.format, launch.pageCount, launch.product)

  /** Starts a new design from a template (or blank) and opens the editor. */
  def createFromTemplate(templateKey: Option[String], kind: DesignProductKind): UIO[Unit] =
    for
      ctx  <- templateContext
      id   <- newDesignId
      now  <- Clock.instant
      lang <- i18n.currentLanguage
      document = templateKey.flatMap(DesignTemplates.find) match
        case Some(t) => DesignTemplates.instantiate(t, ctx)
        case None    => DesignTemplates.blank(ctx, kind)
      name = launch.title.getOrElse(DesignPresets.kindLabel(document.product.kind)(lang))
      _ <- openDocument(EditingSession(id, name, host.owner, now, 0L, None), document)
      _ <- saveNow
    yield ()

  /** Opens a stored design for editing (pulling from the server if opened on another device).
    * Submitted designs are duplicated first (they are frozen).
    */
  def openDesign(id: DesignId): UIO[Unit] =
    for
      localOpt <- host.store.load(id)
      resolved <- (localOpt, host.sync) match
        case (Some(local), Some(sync)) if !local.pendingPush =>
          sync.pull(id).either.flatMap {
            case Right(remote) if remote.revision > local.project.revision =>
              val fresh = LocalDesign(remote, Some(remote.revision), pendingPush = false)
              host.store.save(fresh).as(Some(fresh))
            case _ => ZIO.succeed(Some(local))
          }
        case (Some(local), _)   => ZIO.succeed(Some(local))
        case (None, Some(sync)) =>
          sync.pull(id).either.flatMap {
            case Right(remote) =>
              val fresh = LocalDesign(remote, Some(remote.revision), pendingPush = false)
              host.store.save(fresh).as(Some(fresh))
            case _ => ZIO.succeed(None)
          }
        case (None, None) => ZIO.succeed(None)
      _ <- resolved match
        case None        => toastMessage("ve-toast-not-found")
        case Some(local) =>
          val p = local.project
          if p.isEditable then
            openDocument(
              EditingSession(p.id, p.name, p.owner, p.createdAt, p.revision, local.syncedRevision),
              p.document
            )
          else
            for
              newId <- newDesignId
              now   <- Clock.instant
              lang  <- i18n.currentLanguage
              _     <- openDocument(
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

  private def openDocument(s: EditingSession, d: DesignDocument): UIO[Unit] =
    for
      _ <- session.set(Some(s))
      _ <- doc.set(d)
      _ <- pageId.set(d.pages.head.id)
      _ <- selection.set(Nil)
      _ <- preview.set(Nil)
      _ <- guides.set(Nil)
      _ <- history.set(History(Nil, Nil, None, 0L))
      _ <- contourFieldCache.set(None)
      _ <- autoContourStatus.set(AutoContourStatus.Idle)
      _ <- previewCut.set(false)
      initialPanel =
        if d.product.kind == DesignProductKind.Sticker || d.format.cut.isDefined then LeftPanel.Cut
        else if d.allElements.exists(_.isImage) then LeftPanel.Photos
        else LeftPanel.Text
      _ <- panel.set(Some(initialPanel))
      _ <- saveStatus.set(SaveStatus.Saved)
      _ <- zoomMode.set(ZoomMode.Fit)
      _ <- applyFit
      _ <- resolveAssets(d)
      _ <- failedUploads.set(Set.empty)
      _ <- uploadStatus.set(
        if d.pendingUploads.isEmpty && d.usedAssetIds.nonEmpty && host.assetUploader.isDefined then
          AssetUploadStatus.Synced
        else AssetUploadStatus.Idle
      )
      _ <- screen.set(EditorScreen.Editing)
      _ <-
        if host.assetUploader.isDefined && d.pendingUploads.nonEmpty then
          (uploadPendingUsedAssets(retryFailed = false)).forkDaemon.unit
        else ZIO.unit
    yield ()

  def goHome: UIO[Unit] =
    for
      status <- saveStatus.get
      _      <- if status == SaveStatus.Dirty then saveNow else ZIO.unit
      _      <- reviewOpen.set(false)
      _      <- screen.set(EditorScreen.Home)
      _      <- refreshDesigns
    yield ()

  def deleteDesign(id: DesignId): UIO[Unit] =
    val remoteDelete = host.sync match
      case Some(sync) => (sync.delete(id)).either.unit
      case None       => ZIO.unit
    host.store.delete(id) *> remoteDelete *> refreshDesigns

  def duplicateDesign(id: DesignId): UIO[Unit] =
    host.store.load(id).flatMap {
      case None        => ZIO.unit
      case Some(local) =>
        for
          newId <- newDesignId
          now   <- Clock.instant
          lang  <- i18n.currentLanguage
          copy = local.project.copy(
            id = newId,
            name = s"${local.project.name} (${if lang == Language.Cs then "kopie" else "copy"})",
            owner = host.owner,
            revision = 1,
            status = DesignStatus.Draft,
            createdAt = now,
            updatedAt = now
          )
          _ <- host.store.save(LocalDesign(copy))
          _ <- refreshDesigns
        yield ()
    }

  def rename(name: String): UIO[Unit] =
    val trimmed = name.trim.take(120)
    if trimmed.isEmpty then ZIO.unit
    else session.getAndUpdate(_.map(_.copy(name = trimmed))) *> markDirty

  /** Replaces the current document with another template, carrying the customer's photos over into its slots. */
  def applyTemplate(key: String): UIO[Unit] =
    DesignTemplates.find(key) match
      case None    => ZIO.unit
      case Some(t) =>
        for
          ctx <- templateContext
          cur <- doc.get
          fresh   = DesignTemplates.instantiate(t, ctx.copy(format = Some(cur.format), product = Some(cur.product)))
          carried = carryPhotos(cur, fresh)
          _ <- commit(_ => carried)
          _ <- pageId.set(carried.pages.head.id)
          _ <- selection.set(Nil)
          _ <- confirmTemplate.set(None)
        yield ()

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

  def selectPage(id: PageId): UIO[Unit] =
    pageId.set(id) *> selection.set(Nil)

  def stepPage(delta: Int): UIO[Unit] =
    for
      d   <- doc.get
      pid <- pageId.get
      idx = d.pageIndex(pid)
      to  = math.max(0, math.min(d.pages.size - 1, idx + delta))
      _ <- selectPage(d.pages(to).id)
    yield ()

  def addPage: UIO[Unit] =
    for
      d   <- doc.get
      pid <- pageId.get
      _   <- DesignOps.addPages(d, pid) match
        case Right((next, newId)) => commit(_ => next) *> selectPage(newId)
        case Left(_)              => toastMessage("ve-toast-page-limit")
    yield ()

  def duplicatePage: UIO[Unit] =
    for
      d   <- doc.get
      pid <- pageId.get
      _   <- DesignOps.duplicatePage(d, pid) match
        case Right((next, newId)) => commit(_ => next) *> selectPage(newId)
        case Left(_)              => toastMessage("ve-toast-page-limit")
    yield ()

  def removePage(id: PageId): UIO[Unit] =
    for
      d <- doc.get
      idx = d.pageIndex(id)
      _ <- DesignOps.removePage(d, id) match
        case Right(next) =>
          commit(_ => next) *> selectPage(next.pages(math.max(0, math.min(next.pages.size - 1, idx))).id)
        case Left(_) => toastMessage("ve-toast-page-limit")
    yield ()

  def movePage(delta: Int): UIO[Unit] =
    pageId.get.flatMap(pid => commit(d => DesignOps.movePage(d, pid, delta)))

  // ── Selection & element editing ──────────────────────────────────────────

  def select(ids: List[ElementId]): UIO[Unit] = selection.set(ids)
  def clearSelection: UIO[Unit]               = selection.set(Nil)

  private def withPage[A](f: (DesignDocument, PageId) => UIO[A]): UIO[A] =
    doc.get.zip(pageId.get).flatMap((d, pid) => f(d, pid))

  def updateSelected(f: DesignElement => DesignElement, coalesce: Option[String] = None): UIO[Unit] =
    for
      pid <- pageId.get
      sel <- selection.get
      _   <- commit(
        d => DesignOps.updateElements(d, pid, sel.toSet)(e => if e.locked && !lockNeutral(e, f) then e else f(e)),
        coalesce
      )
    yield ()

  /** Locking itself must still be toggleable on a locked element. */
  private def lockNeutral(e: DesignElement, f: DesignElement => DesignElement): Boolean =
    val after = f(e)
    after.copy(locked = e.locked) == e

  def updateSelectedContent(f: ElementContent => ElementContent, coalesce: Option[String] = None): UIO[Unit] =
    updateSelected(e => e.copy(content = f(e.content)), coalesce)

  def setSelectedPlacement(f: Placement => Placement): UIO[Unit] =
    updateSelected(e => e.copy(frame = f(e.frame)), Some("placement"))

  def addElement(content: ElementContent, width: Double, height: Double, name: Option[String] = None): UIO[Unit] =
    for
      d   <- doc.get
      pid <- pageId.get
      id  = DesignIds.freshElementId(d)
      fmt = d.format
      w   = math.min(width, fmt.trimWidthMm * 0.9)
      h   = math.min(height, fmt.trimHeightMm * 0.9)
      // Cascade new elements slightly so repeated clicks don't stack exactly.
      n  = d.page(pid).map(_.elements.size).getOrElse(0) % 5
      el = DesignElement(
        id,
        Placement((fmt.trimWidthMm - w) / 2 + n * 3, (fmt.trimHeightMm - h) / 2 + n * 3, w, h),
        content,
        name = name
      )
      _ <- commit(dd => DesignOps.addElement(dd, pid, el))
      _ <- selection.set(List(id))
    yield ()

  def addText(kind: TextPreset): UIO[Unit] =
    for
      d    <- doc.get
      lang <- i18n.currentLanguage
      short           = math.min(d.format.trimWidthMm, d.format.trimHeightMm)
      (txt, style, h) = kind match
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
      _ <- addElement(ElementContent.Text(txt, style), d.format.trimWidthMm * 0.7, h)
    yield ()

  def addShape(kind: ShapeKind): UIO[Unit] =
    doc.get.flatMap { d =>
      val s = math.min(d.format.trimWidthMm, d.format.trimHeightMm) * 0.3
      kind match
        case ShapeKind.Line => addElement(ElementContent.Shape(kind, Fill.Solid(DesignColor.Ink), None), s * 1.5, 0.6)
        case _              => addElement(ElementContent.Shape(kind, Fill.Solid(DesignColor.unsafe("#4f46e5"))), s, s)
    }

  def addClipart(kind: ClipartKind): UIO[Unit] =
    doc.get.flatMap { d =>
      val s = math.min(d.format.trimWidthMm, d.format.trimHeightMm) * 0.22
      addElement(ElementContent.Clipart(kind, DesignColor.unsafe("#f97316")), s, s)
    }

  def addPhotoSlot: UIO[Unit] =
    doc.get.flatMap(d =>
      addElement(ElementContent.Image(None), d.format.trimWidthMm * 0.5, d.format.trimHeightMm * 0.35)
    )

  def addCalendar: UIO[Unit] =
    for
      ctx <- templateContext
      d   <- doc.get
      _   <- addElement(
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
    yield ()

  def deleteSelected: UIO[Unit] =
    for
      pid <- pageId.get
      sel <- selection.get
      _   <- commit(d => DesignOps.removeElements(d, pid, sel.toSet))
      _   <- fixSelection
    yield ()

  def duplicateSelected: UIO[Unit] =
    for
      pid <- pageId.get
      sel <- selection.get
      d   <- doc.get
      (next, ids) = DesignOps.duplicateElements(d, pid, sel.toSet)
      _ <- commit(_ => next)
      _ <- selection.set(ids)
    yield ()

  def reorderSelected(move: LayerMove): UIO[Unit] =
    for
      pid <- pageId.get
      sel <- selection.get
      _   <- commit(d => sel.foldLeft(d)((acc, id) => DesignOps.reorder(acc, pid, id, move)))
    yield ()

  def alignSelected(mode: AlignMode): UIO[Unit] =
    for
      pid <- pageId.get
      sel <- selection.get
      _   <- commit(d => DesignOps.align(d, pid, sel.toSet, mode))
    yield ()

  def nudge(dx: Double, dy: Double): UIO[Unit] =
    for
      pid <- pageId.get
      sel <- selection.get
      _   <- commit(d => DesignOps.moveElements(d, pid, sel.toSet, dx, dy), Some(s"nudge-${sel.mkString}"))
    yield ()

  def setBackground(fill: Fill, allPages: Boolean): UIO[Unit] =
    pageId.get.flatMap(pid =>
      commit(
        d => if allPages then DesignOps.setBackgroundAll(d, fill) else DesignOps.setBackground(d, pid, fill),
        Some("background")
      )
    )

  def applyLayout(layout: PageLayout): UIO[Unit] =
    for
      pid  <- pageId.get
      lang <- i18n.currentLanguage
      _    <- commit(d => PageLayouts.apply(d, pid, layout, lang))
      _    <- selection.set(Nil)
    yield ()

  // ── Photos ───────────────────────────────────────────────────────────────

  /** Registers a picked/dropped photo (bytes already stored by the platform) and places it. */
  def addPhoto(asset: ImageAsset, displayUrl: String, dropPoint: Option[Point] = None): UIO[Unit] =
    for
      _ <- assetUrls.getAndUpdate(_ + (asset.id -> displayUrl)).unit
      _ <- commit(d => DesignOps.addAsset(d, asset))
      _ <- placePhoto(asset.id, dropPoint)
    yield ()

  /** Puts a photo into: the slot under the drop point, the selected photo slot, the first empty slot, or a new frame. */
  def placePhoto(assetId: AssetId, dropPoint: Option[Point] = None): UIO[Unit] =
    for
      d   <- doc.get
      pid <- pageId.get
      sel <- selection.get
      page   = d.page(pid)
      asset  = d.asset(assetId)
      target = page.flatMap { p =>
        dropPoint
          .flatMap(pt => p.elements.reverse.find(e => e.isImage && !e.locked && e.frame.contains(pt)).map(_.id))
          .orElse(sel.flatMap(p.element).find(e => e.isImage && !e.locked).map(_.id))
          .orElse(DesignOps.firstEmptySlot(p))
      }
      _ <- target match
        case Some(id) => commit(dd => DesignOps.placeImage(dd, pid, id, assetId)) *> selection.set(List(id))
        case None     =>
          val aspect = asset.map(_.aspect).getOrElse(1.5)
          val w      = d.format.trimWidthMm * 0.6
          addElement(ElementContent.Image(Some(assetId)), w, w / aspect)
    yield ()

  def registerAssetUrl(id: AssetId, url: String): UIO[Unit] = assetUrls.getAndUpdate(_ + (id -> url)).unit

  private def resolveAssets(d: DesignDocument): UIO[Unit] =
    for
      known <- assetUrls.get
      missing = d.assets.filterNot(a => known.contains(a.id))
      resolved <- ZIO.foreach(missing)(a => host.assets.resolve(a).map(_.map(a.id -> _)))
      _        <- assetUrls.getAndUpdate(_ ++ resolved.flatten).unit
    yield ()

  // ── Calendar (document-wide) ─────────────────────────────────────────────

  def calendarStart: Signal[Option[(Int, Int)]] =
    doc.map(_.allElements.collectFirst { case DesignElement(_, _, ElementContent.Calendar(s), _, _, _) =>
      (s.year, s.month)
    })

  def setCalendarStart(year: Int, month: Int): UIO[Unit] =
    commit(d => DesignOps.setCalendarStart(d, year, month))

  def updateCalendars(f: CalendarSpec => CalendarSpec): UIO[Unit] =
    commit(d => DesignOps.updateAllCalendars(d)(f), Some("calendar-all"))

  // ── Die-cut / kiss-cut & auto-contour ────────────────────────────────────

  def setCutSpec(cut: Option[CutSpec]): UIO[Unit] =
    commit(d => DesignOps.setCutSpec(d, cut)) *> ZIO.when(cut.isEmpty)(previewCut.set(false)).unit

  def togglePreviewCut: UIO[Unit] =
    previewCut.getAndUpdate(!_).unit

  /** Quick-fix for disconnected cut islands: increases `bridgeGapsMm` and retraces. */
  def mergeAutoContourIslands: UIO[Unit] =
    updateAutoContour(
      ac => ac.copy(bridgeGapsMm = math.min(10.0, DesignGeometry.round2(ac.bridgeGapsMm + 2.0))),
      coalesceKey = Some("ac-bridge")
    )

  def setCutKind(kind: CutKind): UIO[Unit] =
    commit(d => DesignOps.setCutKind(d, kind))

  def setCutShape(shape: CutShape): UIO[Unit] =
    commit(d => DesignOps.setCutShape(d, shape))

  /** Changes a measure of the current shape, e.g. from a slider: rapid changes with the same `key` are one undo step. A
    * shape `f` is not defined for stays as it is.
    */
  def adjustCutShape(key: String)(f: PartialFunction[CutShape, CutShape]): UIO[Unit] =
    commit(
      d => DesignOps.updateCutSpec(d)(spec => spec.copy(shape = f.applyOrElse(spec.shape, identity[CutShape]))),
      Some(key)
    )

  def setCutBorderFill(fill: BorderFill): UIO[Unit] =
    commit(d => DesignOps.setCutBorderFill(d, fill), Some("cut-border-fill"))

  def setCutBackingPadding(padMm: Double): UIO[Unit] =
    val clamped = math.max(0.0, math.min(25.0, DesignGeometry.round2(padMm)))
    commit(d => DesignOps.updateCutSpec(d)(_.copy(backingPaddingMm = clamped)), Some("cut-backing-pad"))

  def enableAutoContour(source: ContourSource = ContourSource.WholePage): UIO[Unit] =
    for
      d <- doc.get
      nextShape = d.format.cut.map(_.shape) match
        case Some(ac: CutShape.AutoContour) => ac.copy(source = source)
        case _                              => CutShape.AutoContour(source = source)
      _ <- setCutShape(nextShape)
      _ <- retraceAutoContour(forceMask = true)
    yield ()

  def updateAutoContour(
      f: CutShape.AutoContour => CutShape.AutoContour,
      coalesceKey: Option[String] = None,
      forceMask: Boolean = false
  ): UIO[Unit] =
    for
      _ <- commit(
        d =>
          DesignOps.updateCutSpec(d) { spec =>
            spec.shape match
              case ac: CutShape.AutoContour => spec.copy(shape = f(ac))
              case _                        => spec
          },
        coalesceKey
      )
      // The new path belongs to the same undo step as the setting it follows from.
      _ <- retraceAutoContour(forceMask = forceMask, coalesceKey = coalesceKey.getOrElse(AutoContourPathKey))
    yield ()

  def setRemoveSolidBg(enabled: Boolean): UIO[Unit] =
    for
      _ <- removeSolidBg.set(enabled)
      _ <- contourFieldCache.set(None)
      d <- doc.get
      _ <- d.format.cut.map(_.shape) match
        case Some(_: CutShape.AutoContour) => retraceAutoContour(forceMask = true)
        case _                             => ZIO.unit
    yield ()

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
  def retraceAutoContour(forceMask: Boolean = false, coalesceKey: String = AutoContourPathKey): UIO[Unit] =
    for
      d <- doc.get
      _ <- d.format.cut.map(_.shape) match
        case Some(ac: CutShape.AutoContour) =>
          for
            pid     <- pageId.get
            urls    <- assetUrls.get
            stripBg <- removeSolidBg.get
            page = d.page(pid).getOrElse(d.pages.head)
            fp   = autoContourFingerprint(d, page, ac, stripBg)
            cached   <- contourFieldCache.get
            _        <- autoContourStatus.set(AutoContourStatus.Tracing)
            fieldOpt <- cached match
              case Some((oldFp, field)) if !forceMask && oldFp == fp =>
                ZIO.succeed(Some(field): Option[CachedDistanceField])
              case _ =>
                host.contourExtractor.extractMask(d, page, ac.source, urls, stripBg).map {
                  case None       => None
                  case Some(mask) =>
                    val maxExpand = math.max(14.0, ac.offsetMm + ac.bridgeGapsMm + 4.0)
                    val field     = ContourTracer.buildDistanceField(mask, maxExpandMm = maxExpand)
                    Some(field)
                }
            _ <- fieldOpt match
              case None =>
                autoContourStatus.set(AutoContourStatus.Unavailable)
              case Some(field) =>
                for
                  _ <- contourFieldCache.set(Some((fp, field)))
                  // A slider may have moved on while the mask was extracted.
                  now <- doc.get.map(_.format.cut.map(_.shape).collect { case c: CutShape.AutoContour => c })
                  latest = now.getOrElse(ac)
                  opts   = TraceOptions(
                    offsetMm = latest.offsetMm,
                    smoothingMm = latest.smoothingMm,
                    bridgeGapsMm = latest.bridgeGapsMm,
                    includeHoles = latest.includeHoles
                  )
                  res = ContourTracer.traceFromField(field, opts)
                  _ <-
                    if res.path.isEmpty then
                      commit(
                        dd => DesignOps.updateAutoContourPath(dd, VectorPath()),
                        Some(coalesceKey)
                      ) *> autoContourStatus.set(AutoContourStatus.NoArtwork)
                    else
                      commit(
                        dd => DesignOps.updateAutoContourPath(dd, res.path),
                        Some(coalesceKey)
                      ) *> autoContourStatus.set(
                        AutoContourStatus.Ready(res.islandCount, res.holeCount, res.hasTransparency)
                      )
                yield ()
          yield ()
        case _ => ZIO.unit
    yield ()

  // ── Zoom & viewport ──────────────────────────────────────────────────────

  def setViewport(width: Double, height: Double): UIO[Unit] =
    viewport.set((width, height)) *> zoomMode.get.flatMap(m => if m == ZoomMode.Fit then applyFit else ZIO.unit)

  private def fitZoom(d: DesignDocument, vp: (Double, Double)): Double =
    val b      = d.format.bleedBox
    val (w, h) = vp
    val z      = math.min((w - 56) / b.width, (h - 56) / b.height)
    math.max(MinZoom, math.min(MaxZoom, z))

  def applyFit: UIO[Unit] =
    for
      d  <- doc.get
      vp <- viewport.get
      _  <- zoom.set(fitZoom(d, vp))
      _  <- zoomMode.set(ZoomMode.Fit)
    yield ()

  def zoomBy(factor: Double): UIO[Unit] =
    zoom.getAndUpdate(z => math.max(MinZoom, math.min(MaxZoom, z * factor))) *> zoomMode.set(ZoomMode.Manual)

  // ── Pointer gestures (called synchronously by the browser bridge) ───────

  def pointerDown(target: CanvasTarget, point: Point, shift: Boolean): UIO[Unit] =
    for
      d   <- doc.get
      pid <- pageId.get
      sel <- selection.get
      page = d.page(pid)
      _ <- target match
        case CanvasTarget.Background =>
          gesture.set(None) *> ZIO.unless(shift)(selection.set(Nil)).unit
        case CanvasTarget.Element(id) =>
          page.flatMap(_.element(id)) match
            case None     => ZIO.unit
            case Some(el) =>
              if shift then
                gesture.set(None) *> selection.set(if sel.contains(id) then sel.filterNot(_ == id) else sel :+ id)
              else
                val newSel = if sel.contains(id) then sel else List(id)
                val starts =
                  newSel.flatMap(i => page.flatMap(_.element(i))).filterNot(_.locked).map(e => e.id -> e.frame)
                val others = page.toList.flatMap(_.elements).filterNot(e => newSel.contains(e.id)).map(_.frame.bounds)
                selection.set(newSel) *> gesture.set(
                  Option.when(starts.nonEmpty)(
                    ActiveGesture(GestureKind.Move, point, starts, DesignGeometry.snapLines(d.format, others))
                  )
                )
        case CanvasTarget.ResizeHandle(handle) =>
          sel.flatMap(i => page.flatMap(_.element(i))) match
            case el :: Nil if !el.locked =>
              val aspect = el.content match
                case _: ElementContent.Clipart => true
                case _: ElementContent.Image   => false
                case _                         => false
              gesture.set(
                Some(ActiveGesture(GestureKind.Resize(handle, aspect), point, List(el.id -> el.frame), (Nil, Nil)))
              )
            case _ => gesture.set(None)
        case CanvasTarget.RotateHandle =>
          sel.flatMap(i => page.flatMap(_.element(i))) match
            case el :: Nil if !el.locked =>
              gesture.set(Some(ActiveGesture(GestureKind.Rotate, point, List(el.id -> el.frame), (Nil, Nil))))
            case _ => gesture.set(None)
    yield ()

  /** Updates the live preview; returns the previews so the bridge can transform the drawn elements directly. */
  def pointerMove(point: Point, shift: Boolean, alt: Boolean): UIO[List[GesturePreview]] =
    gesture.get.flatMap {
      case None    => ZIO.succeed(Nil)
      case Some(g) =>
        val (previews, snapGuides) = computePreview(g, point, shift, alt)
        (preview.set(previews) *> guides.set(snapGuides)).as(previews)
    }

  def zoomTolerance: UIO[Double] = zoom.get.map(z => 6.0 / math.max(0.1, z))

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

  def pointerUp(point: Point, shift: Boolean, alt: Boolean): UIO[Unit] =
    gesture.getAndSet(None).flatMap {
      case None    => preview.set(Nil) *> guides.set(Nil)
      case Some(g) =>
        val (previews, _) = computePreview(g, point, shift, alt)
        val moved         = previews.exists(p => p.start != p.current && distance(p.start, p.current) > 0.05)
        for
          pid <- pageId.get
          _   <-
            if moved then commit(d => previews.foldLeft(d)((acc, p) => DesignOps.setFrame(acc, pid, p.id, p.current)))
            else ZIO.unit
          _ <- preview.set(Nil)
          _ <- guides.set(Nil)
        yield ()
    }

  def pointerCancel: UIO[Unit] =
    (gesture.set(None) *> preview.set(Nil)) *> guides.set(Nil)

  def gestureActive: UIO[Boolean] = gesture.get.map(_.isDefined)

  private def distance(a: Placement, b: Placement): Double =
    math.abs(a.x - b.x) + math.abs(a.y - b.y) + math.abs(a.width - b.width) + math.abs(a.height - b.height) + math.abs(
      a.rotation - b.rotation
    )

  // ── Commands (keyboard & toolbar) ────────────────────────────────────────

  def run(cmd: EditorCommand): UIO[Unit] =
    cmd match
      case EditorCommand.Undo      => undo
      case EditorCommand.Redo      => redo
      case EditorCommand.Delete    => deleteSelected
      case EditorCommand.Duplicate => duplicateSelected
      case EditorCommand.Copy      =>
        selectedNow.flatMap(els => clipboard.set(els))
      case EditorCommand.Paste =>
        for
          els <- clipboard.get
          pid <- pageId.get
          d   <- doc.get
          ids    = DesignIds.freshElementIds(d, els.size)
          copies = els.zip(ids).map((e, id) => e.copy(id = id, locked = false, frame = e.frame.moveBy(4, 4)))
          _ <-
            if copies.isEmpty then ZIO.unit
            else commit(dd => copies.foldLeft(dd)((acc, e) => DesignOps.addElement(acc, pid, e))) *> selection.set(ids)
          _ <- clipboard.set(copies)
        yield ()
      case EditorCommand.Deselect  => clearSelection
      case EditorCommand.SelectAll =>
        currentPageNow.flatMap(p => selection.set(p.toList.flatMap(_.elements.filterNot(_.locked).map(_.id))))
      case EditorCommand.NextPage      => stepPage(1)
      case EditorCommand.PrevPage      => stepPage(-1)
      case EditorCommand.ZoomIn        => zoomBy(1.2)
      case EditorCommand.ZoomOut       => zoomBy(1 / 1.2)
      case EditorCommand.ZoomFit       => applyFit
      case EditorCommand.Save          => saveNow
      case EditorCommand.Nudge(dx, dy) => nudge(dx, dy)

  private def selectedNow: UIO[List[DesignElement]] =
    for
      p   <- currentPageNow
      sel <- selection.get
    yield p.toList.flatMap(pg => sel.flatMap(pg.element))

  private def currentPageNow: UIO[Option[DesignPage]] =
    doc.get.zipWith(pageId.get)((d, pid) => d.page(pid))

  // ── Review & completion ──────────────────────────────────────────────────

  def openReview: UIO[Unit] = saveNow *> reviewOpen.set(true)

  /** Final hand-off to the host ("Use this design"): ensures used photos are uploaded, syncs design, and emits a
    * low-res preview proof (never a print/cut vector PDF) + preflight summary.
    */
  def complete: UIO[Unit] =
    host.onComplete match
      case None           => reviewOpen.set(false)
      case Some(callback) =>
        for
          before <- doc.get
          _      <-
            if host.assetUploader.isDefined && before.pendingUploads.nonEmpty then
              uploadPendingUsedAssets(retryFailed = true)
            else ZIO.unit
          after <- doc.get
          _     <-
            if host.assetUploader.isDefined && after.pendingUploads.nonEmpty then
              toastMessage("ve-toast-asset-upload-required")
            else
              for
                _    <- saveNow
                s    <- session.get
                d    <- doc.get
                urls <- assetUrls.get
                now  <- Clock.instant
                _    <- s match
                  case None       => ZIO.unit
                  case Some(sess) =>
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
                    for
                      rasterUrl <- host.previewRasterizer.rasterizePreview(d, d.pages.head, urls)
                      proofUrl = rasterUrl.getOrElse(DesignSvg.svgDataUrl(proofSvg))
                      _ <- reviewOpen.set(false)
                      _ <- callback(
                        EditorResult(
                          project,
                          proofSvg,
                          proofUrl,
                          DesignPreflight.check(d),
                          DesignPreflight.minimumDpi(d)
                        )
                      )
                    yield ()
              yield ()
        yield ()

  def close: UIO[Unit] =
    for
      status <- saveStatus.get
      _      <- if status == SaveStatus.Dirty then saveNow else ZIO.unit
      _      <- host.onClose match
        case Some(cb) => cb()
        case None     => goHome
    yield ()

  /** Shows a transient message (an i18n key). Most of them say why something was not done. */
  def toastMessage(key: String, tone: Tone = Tone.Warning): UIO[Unit] =
    toast.show(i18n.t(key), tone)

end EditorController

enum TextPreset derives CanEqual:
  case Heading, Subheading, Body, Script

object EditorController:

  val MaxHistory: Int            = 100
  val AutoContourPathKey: String = "auto-contour-path"
  val MinZoom: Double            = 0.4
  val MaxZoom: Double            = 16.0
  val AutosaveDelay: Duration    = 900.millis
  val AutoRetraceDelay: Duration = 220.millis

  /** Placeholder document shown before a design is opened. */
  def placeholderDocument: DesignDocument =
    DesignTemplates.blank(TemplateContext(Language.En, 2027), DesignProductKind.Custom)

  def init(i18n: AppI18n[Language], host: EditorHost, launch: EditorLaunch): UIO[EditorController] =
    for
      screen    <- VarRef.make[EditorScreen](EditorScreen.Home)
      doc       <- VarRef.make(placeholderDocument)
      session   <- VarRef.make[Option[EditingSession]](None)
      pageId    <- VarRef.make(placeholderDocument.pages.head.id)
      selection <- VarRef.make[List[ElementId]](Nil)
      panel     <- VarRef.make[Option[LeftPanel]](Some(LeftPanel.Text))
      zoom      <- VarRef.make(2.0)
      zoomMode  <- VarRef.make[ZoomMode](ZoomMode.Fit)
      preview   <- VarRef.make[List[GesturePreview]](Nil)
      guides    <- VarRef.make[List[SnapGuide]](Nil)
      status    <- VarRef.make[SaveStatus](SaveStatus.Idle)
      upStatus  <- VarRef.make[AssetUploadStatus](AssetUploadStatus.Idle)
      urls      <- VarRef.make(Map.empty[AssetId, String])
      designs   <- VarRef.make[List[LocalDesign]](Nil)
      history   <- VarRef.make(History(Nil, Nil, None, 0L))
      showGuide <- VarRef.make(true)
      toast     <- ToastState.init()
      confirm   <- ConfirmDialog.Handle.make
      review    <- VarRef.make(false)
      homeKind  <- VarRef.make[Option[DesignProductKind]](launch.kind)
      confirmT  <- VarRef.make[Option[String]](None)
      stripBg   <- VarRef.make(false)
      acStatus  <- VarRef.make[AutoContourStatus](AutoContourStatus.Idle)
      prevCut   <- VarRef.make(false)
      gesture   <- Ref.make[Option[ActiveGesture]](None)
      clip      <- Ref.make[List[DesignElement]](Nil)
      ticket    <- Ref.make(0L)
      rtTicket  <- Ref.make(0L)
      viewport  <- Ref.make((960.0, 680.0))
      acCache   <- Ref.make[Option[(String, CachedDistanceField)]](None)
      upMutex   <- Semaphore.make(1)
      failUp    <- Ref.make(Set.empty[AssetId])
      ctrl = new EditorController(
        i18n,
        host,
        launch,
        screen,
        doc,
        session,
        pageId,
        selection,
        panel,
        zoom,
        zoomMode,
        preview,
        guides,
        status,
        upStatus,
        urls,
        designs,
        history,
        showGuide,
        toast,
        confirm,
        review,
        homeKind,
        confirmT,
        stripBg,
        acStatus,
        prevCut,
        gesture,
        clip,
        ticket,
        rtTicket,
        viewport,
        acCache,
        upMutex,
        failUp
      )
      _ <- ctrl.refreshDesigns
      _ <- launch.designId match
        case Some(id) => ctrl.openDesign(id)
        case None     => ZIO.unit
    yield ctrl
