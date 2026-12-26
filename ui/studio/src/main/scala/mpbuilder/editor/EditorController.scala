package mpbuilder.editor

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.IO
import cats.effect.std.Mutex
import cats.effect.syntax.all.*
import cats.data.EitherT
import cats.syntax.all.*
import scala.concurrent.duration.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.design.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.{ToastState, Tone}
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

/** All Visual Editor state and behaviour. Pure `IO` (no DOM): views render from its signals and the browser
  * bridge feeds pointer / keyboard input through [[pointerDown]] / [[pointerMove]] / [[pointerUp]] / [[run]].
  */
final class EditorController private (
    val i18n: AppI18n[Language],
    val host: EditorHost,
    val launch: EditorLaunch,
    val screen: Ref[EditorScreen],
    val doc: Ref[DesignDocument],
    val session: Ref[Option[EditingSession]],
    val pageId: Ref[PageId],
    val selection: Ref[List[ElementId]],
    val panel: Ref[Option[LeftPanel]],
    val zoom: Ref[Double],
    val zoomMode: Ref[ZoomMode],
    val preview: Ref[List[GesturePreview]],
    val guides: Ref[List[SnapGuide]],
    val saveStatus: Ref[SaveStatus],
    val uploadStatus: Ref[AssetUploadStatus],
    val assetUrls: Ref[Map[AssetId, String]],
    val designs: Ref[List[LocalDesign]],
    val history: Ref[History],
    val showGuides: Ref[Boolean],
    val toast: ToastState,
    val reviewOpen: Ref[Boolean],
    val homeKind: Ref[Option[DesignProductKind]],
    val confirmTemplate: Ref[Option[String]],
    val removeSolidBg: Ref[Boolean],
    val autoContourStatus: Ref[AutoContourStatus],
    val previewCut: Ref[Boolean],
    private val gesture: Ref[Option[ActiveGesture]],
    private val clipboard: Ref[List[DesignElement]],
    private val dirtyTicket: Ref[Long],
    private val retraceTicket: Ref[Long],
    private val viewport: Ref[(Double, Double)],
    private val contourFieldCache: Ref[Option[(String, CachedDistanceField)]],
    private val uploadMutex: Mutex[IO],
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
  def commit(f: DesignDocument => DesignDocument, coalesce: Option[String] = None): IO[Unit] =
    for
      current <- doc.get
      next = f(current)
      _ <-
        if next == current then IO.unit
        else
          for
            now <- IO(java.lang.System.currentTimeMillis())
            _   <- history.update { h =>
              val merge = coalesce.isDefined && h.lastKey == coalesce && now - h.lastAt < 1500
              if merge then h.copy(lastAt = now, future = Nil)
              else History((current :: h.past).take(MaxHistory), Nil, coalesce, now)
            }
            _ <- doc.set(next)
            _ <- markDirty
            _ <-
              if host.assetUploader.isDefined && next.pendingUploads.nonEmpty then
                uploadPendingUsedAssets(retryFailed = false).start.void
              else IO.unit
            _ <-
              if coalesce != Some("auto-contour-path") && next.pages != current.pages &&
                next.format.cut.exists(_.shape.isInstanceOf[CutShape.AutoContour]) &&
                host.contourExtractor != ContourExtractor.none
              then scheduleAutoRetrace
              else IO.unit
          yield ()
    yield ()

  private def scheduleAutoRetrace: IO[Unit] =
    for
      ticket <- retraceTicket.updateAndGet(_ + 1)
      _      <- (IO.sleep(AutoRetraceDelay) *> retraceIfTicket(ticket)).start
    yield ()

  private def retraceIfTicket(ticket: Long): IO[Unit] =
    retraceTicket.get.flatMap(current => if current == ticket then retraceAutoContour(forceMask = false) else IO.unit)

  def undo: IO[Unit] =
    for
      h   <- history.get
      cur <- doc.get
      _   <- h.past match
        case prev :: rest =>
          history.set(History(rest, cur :: h.future, None, 0L)) *> doc.set(prev) *> fixSelection *> markDirty
        case Nil => IO.unit
    yield ()

  def redo: IO[Unit] =
    for
      h   <- history.get
      cur <- doc.get
      _   <- h.future match
        case next :: rest =>
          history.set(History(cur :: h.past, rest, None, 0L)) *> doc.set(next) *> fixSelection *> markDirty
        case Nil => IO.unit
    yield ()

  private def fixSelection: IO[Unit] =
    for
      d   <- doc.get
      pid <- pageId.get
      _   <- if d.page(pid).isEmpty then pageId.set(d.pages.head.id) else IO.unit
      p   <- pageId.get
      _   <- selection.update(sel => sel.filter(id => d.page(p).exists(_.element(id).isDefined)))
    yield ()

  // ── Autosave ─────────────────────────────────────────────────────────────

  private def markDirty: IO[Unit] =
    for
      ticket <- dirtyTicket.updateAndGet(_ + 1)
      _      <- saveStatus.set(SaveStatus.Dirty)
      _      <- (IO.sleep(AutosaveDelay) *> saveIfTicket(ticket)).start
    yield ()

  private def saveIfTicket(ticket: Long): IO[Unit] =
    dirtyTicket.get.flatMap(current => if current == ticket then saveNow else IO.unit)

  /** Persists the current design locally (and pushes it to the server when sync is available). */
  def saveNow: IO[Unit] =
    session.get.flatMap {
      case None    => IO.unit
      case Some(s) =>
        for
          _   <- saveStatus.set(SaveStatus.Saving)
          d   <- doc.get
          now <- Effects.now
          rev     = s.revision + 1
          project = DesignProject(s.id, s.name, s.owner, d, rev, DesignStatus.Draft, s.createdAt, now)
          local   = LocalDesign(project, s.syncedRevision, pendingPush = true)
          _ <- host.store.save(local)
          _ <- session.set(Some(s.copy(revision = rev)))
          _ <- host.sync match
            case None       => saveStatus.set(SaveStatus.Saved)
            case Some(sync) =>
              sync.push(local).value.attempt.flatMap {
                case Right(Right(Right(remote))) =>
                  host.store.save(LocalDesign(remote, Some(remote.revision), pendingPush = false)) *>
                    session.set(Some(s.copy(revision = remote.revision, syncedRevision = Some(remote.revision)))) *>
                    saveStatus.set(SaveStatus.Saved)
                case Right(Right(Left(remote))) =>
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
                case Right(Left(err)) =>
                  saveStatus.set(SaveStatus.Failed(err.message))
                case Left(ex) =>
                  saveStatus.set(SaveStatus.Failed(Option(ex.getMessage).getOrElse("Sync error")))
              }
          _ <- refreshDesigns
        yield ()
    }

  /** Background upload of used `DeviceOnly` photos (content-addressed dedup + bounded concurrency 2).
    * Serialized by `uploadMutex` so concurrent background triggers and `complete` never race or double-upload.
    */
  def uploadPendingUsedAssets(retryFailed: Boolean = false): IO[Unit] =
    host.assetUploader match
      case None           => IO.unit
      case Some(uploader) =>
        uploadMutex.lock.surround {
          for
            _      <- if retryFailed then failedUploads.set(Set.empty) else IO.unit
            d      <- doc.get
            failed <- failedUploads.get
            todo = d.pendingUploads.filterNot(a => failed.contains(a.id))
            _ <-
              if todo.isEmpty then
                val remFailed = failed.intersect(d.usedAssetIds)
                if remFailed.nonEmpty then uploadStatus.set(AssetUploadStatus.Failed(remFailed.size))
                else if d.usedAssetIds.nonEmpty && d.pendingUploads.isEmpty then
                  uploadStatus.set(AssetUploadStatus.Synced)
                else IO.unit
              else
                for
                  _ <- uploadStatus.set(AssetUploadStatus.Uploading(0, todo.size))
                  // Step 1: batch SHA-256 deduplication check
                  shaPairs = todo.flatMap(a => a.sha256.flatMap(Sha256Digest(_).toOption).map(_ -> a))
                  existing <-
                    if shaPairs.isEmpty then IO.pure(Map.empty[Sha256Digest, DesignAssetRecord])
                    else
                      uploader.check(shaPairs.map(_._1).toList).value.attempt.map {
                        case Right(Right(m)) => m
                        case _               => Map.empty[Sha256Digest, DesignAssetRecord]
                      }
                  deduped = shaPairs.flatMap { case (sha, a) => existing.get(sha).map(a.id -> _) }.toMap
                  _ <- deduped.toList.traverse_ { case (aid, rec) =>
                    markAssetUploaded(aid, rec.storageKey.value)
                  }
                  remaining = todo.filterNot(a => deduped.contains(a.id))
                  doneRef   = Ref.make(deduped.size)
                  _ <- uploadStatus.set(AssetUploadStatus.Uploading(deduped.size, todo.size))
                  // Step 2: upload remaining used photos with bounded concurrency = 2
                  _ <- remaining.grouped(2).toList.traverse_ { batch =>
                    batch.toList.parTraverse_ { asset =>
                      uploader.upload(asset).value.attempt.flatMap {
                        case Right(Right(rec)) =>
                          markAssetUploaded(asset.id, rec.storageKey.value) *>
                            doneRef
                              .updateAndGet(_ + 1)
                              .flatMap(done => uploadStatus.set(AssetUploadStatus.Uploading(done, todo.size)))
                        case _ =>
                          failedUploads.update(_ + asset.id)
                      }
                    }
                  }
                  afterDoc  <- doc.get
                  afterFail <- failedUploads.get.map(_.intersect(afterDoc.usedAssetIds))
                  _         <-
                    if afterFail.nonEmpty then uploadStatus.set(AssetUploadStatus.Failed(afterFail.size))
                    else if afterDoc.pendingUploads.isEmpty then uploadStatus.set(AssetUploadStatus.Synced)
                    else uploadStatus.set(AssetUploadStatus.Idle)
                  _ <- if deduped.nonEmpty || remaining.nonEmpty then markDirty else IO.unit
                yield ()
          yield ()
        }

  def retryFailedAssetUploads: IO[Unit] =
    uploadPendingUsedAssets(retryFailed = true)

  private def markAssetUploaded(assetId: AssetId, storageKey: String): IO[Unit] =
    doc.update { d =>
      val updated = d.assets.map { a =>
        if a.id == assetId then a.copy(storage = AssetStorage.Uploaded(storageKey)) else a
      }
      d.copy(assets = updated)
    }

  def refreshDesigns: IO[Unit] =
    for
      local  <- host.store.list
      merged <- host.sync match
        case None       => IO.pure(local)
        case Some(sync) =>
          sync.list.value.attempt.flatMap {
            case Right(Right(remoteSummaries)) =>
              val localById  = local.map(l => l.project.id -> l).toMap
              val missingIds = remoteSummaries
                .filterNot(s => s.status == DesignStatus.Archived)
                .filter(s => localById.get(s.id).forall(l => !l.pendingPush && l.project.revision < s.revision))
                .map(_.id)
              for
                pulled <- missingIds.traverse { id =>
                  sync.pull(id).value.attempt.flatMap {
                    case Right(Right(p)) =>
                      val entry = LocalDesign(p, Some(p.revision), pendingPush = false)
                      host.store.save(entry).as(Some(entry))
                    case _ => IO.pure(None)
                  }
                }
                all <- host.store.list
              yield all
            case _ => IO.pure(local)
          }
      _ <- designs.set(merged.filterNot(_.project.status == DesignStatus.Archived))
    yield ()

  // ── Opening / creating designs ───────────────────────────────────────────

  private def newDesignId: IO[DesignId] =
    IO {
      val stamp = java.lang.Long.toString(java.lang.System.currentTimeMillis(), 36)
      val rnd   = scala.util.Random.alphanumeric.filter(_.isLetterOrDigit).take(6).mkString.toLowerCase
      DesignId.unsafe(s"design-$stamp-$rnd")
    }

  def templateContext: IO[TemplateContext] =
    for
      lang <- i18n.currentLanguage
      year <- IO {
        val today = java.time.Instant
          .ofEpochMilli(java.lang.System.currentTimeMillis())
          .atOffset(java.time.ZoneOffset.UTC)
          .toLocalDate
        // From September on, customers design next year's calendar.
        launch.year.getOrElse(today.getYear + (if today.getMonthValue >= 9 then 1 else 0))
      }
    yield TemplateContext(lang, year, 1, launch.format, launch.pageCount, launch.product)

  /** Starts a new design from a template (or blank) and opens the editor. */
  def createFromTemplate(templateKey: Option[String], kind: DesignProductKind): IO[Unit] =
    for
      ctx  <- templateContext
      id   <- newDesignId
      now  <- Effects.now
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
  def openDesign(id: DesignId): IO[Unit] =
    for
      localOpt <- host.store.load(id)
      resolved <- (localOpt, host.sync) match
        case (Some(local), Some(sync)) if !local.pendingPush =>
          sync.pull(id).value.attempt.flatMap {
            case Right(Right(remote)) if remote.revision > local.project.revision =>
              val fresh = LocalDesign(remote, Some(remote.revision), pendingPush = false)
              host.store.save(fresh).as(Some(fresh))
            case _ => IO.pure(Some(local))
          }
        case (Some(local), _)   => IO.pure(Some(local))
        case (None, Some(sync)) =>
          sync.pull(id).value.attempt.flatMap {
            case Right(Right(remote)) =>
              val fresh = LocalDesign(remote, Some(remote.revision), pendingPush = false)
              host.store.save(fresh).as(Some(fresh))
            case _ => IO.pure(None)
          }
        case (None, None) => IO.pure(None)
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
              now   <- Effects.now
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

  private def openDocument(s: EditingSession, d: DesignDocument): IO[Unit] =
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
          uploadPendingUsedAssets(retryFailed = false).start.void
        else IO.unit
    yield ()

  def goHome: IO[Unit] =
    for
      status <- saveStatus.get
      _      <- if status == SaveStatus.Dirty then saveNow else IO.unit
      _      <- reviewOpen.set(false)
      _      <- screen.set(EditorScreen.Home)
      _      <- refreshDesigns
    yield ()

  def deleteDesign(id: DesignId): IO[Unit] =
    val remoteDelete = host.sync match
      case Some(sync) => sync.delete(id).value.void
      case None       => IO.unit
    host.store.delete(id) *> remoteDelete *> refreshDesigns

  def duplicateDesign(id: DesignId): IO[Unit] =
    host.store.load(id).flatMap {
      case None        => IO.unit
      case Some(local) =>
        for
          newId <- newDesignId
          now   <- Effects.now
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

  def rename(name: String): IO[Unit] =
    val trimmed = name.trim.take(120)
    if trimmed.isEmpty then IO.unit
    else session.update(_.map(_.copy(name = trimmed))) *> markDirty

  /** Replaces the current document with another template, carrying the customer's photos over into its slots. */
  def applyTemplate(key: String): IO[Unit] =
    DesignTemplates.find(key) match
      case None    => IO.unit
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

  def selectPage(id: PageId): IO[Unit] =
    pageId.set(id).flatMap(_ => selection.set(Nil))

  def stepPage(delta: Int): IO[Unit] =
    for
      d   <- doc.get
      pid <- pageId.get
      idx = d.pageIndex(pid)
      to  = math.max(0, math.min(d.pages.size - 1, idx + delta))
      _ <- selectPage(d.pages(to).id)
    yield ()

  def addPage: IO[Unit] =
    for
      d   <- doc.get
      pid <- pageId.get
      _   <- DesignOps.addPages(d, pid) match
        case Right((next, newId)) => commit(_ => next).flatMap(_ => selectPage(newId))
        case Left(_)              => toastMessage("ve-toast-page-limit")
    yield ()

  def duplicatePage: IO[Unit] =
    for
      d   <- doc.get
      pid <- pageId.get
      _   <- DesignOps.duplicatePage(d, pid) match
        case Right((next, newId)) => commit(_ => next).flatMap(_ => selectPage(newId))
        case Left(_)              => toastMessage("ve-toast-page-limit")
    yield ()

  def removePage: IO[Unit] =
    for
      d   <- doc.get
      pid <- pageId.get
      idx = d.pageIndex(pid)
      _ <- DesignOps.removePage(d, pid) match
        case Right(next) =>
          commit(_ => next).flatMap(_ => selectPage(next.pages(math.max(0, math.min(next.pages.size - 1, idx))).id))
        case Left(_) => toastMessage("ve-toast-page-limit")
    yield ()

  def movePage(delta: Int): IO[Unit] =
    pageId.get.flatMap(pid => commit(d => DesignOps.movePage(d, pid, delta)))

  // ── Selection & element editing ──────────────────────────────────────────

  def select(ids: List[ElementId]): IO[Unit] = selection.set(ids)
  def clearSelection: IO[Unit]               = selection.set(Nil)

  private def withPage[A](f: (DesignDocument, PageId) => IO[A]): IO[A] =
    doc.get.flatMap(d => pageId.get.flatMap(pid => f(d, pid)))

  def updateSelected(f: DesignElement => DesignElement, coalesce: Option[String] = None): IO[Unit] =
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

  def updateSelectedContent(f: ElementContent => ElementContent, coalesce: Option[String] = None): IO[Unit] =
    updateSelected(e => e.copy(content = f(e.content)), coalesce)

  def setSelectedPlacement(f: Placement => Placement): IO[Unit] =
    updateSelected(e => e.copy(frame = f(e.frame)), Some("placement"))

  def addElement(content: ElementContent, width: Double, height: Double, name: Option[String] = None): IO[Unit] =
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

  def addText(kind: TextPreset): IO[Unit] =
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

  def addShape(kind: ShapeKind): IO[Unit] =
    doc.get.flatMap { d =>
      val s = math.min(d.format.trimWidthMm, d.format.trimHeightMm) * 0.3
      kind match
        case ShapeKind.Line => addElement(ElementContent.Shape(kind, Fill.Solid(DesignColor.Ink), None), s * 1.5, 0.6)
        case _              => addElement(ElementContent.Shape(kind, Fill.Solid(DesignColor.unsafe("#4f46e5"))), s, s)
    }

  def addClipart(kind: ClipartKind): IO[Unit] =
    doc.get.flatMap { d =>
      val s = math.min(d.format.trimWidthMm, d.format.trimHeightMm) * 0.22
      addElement(ElementContent.Clipart(kind, DesignColor.unsafe("#f97316")), s, s)
    }

  def addPhotoSlot: IO[Unit] =
    doc.get.flatMap(d =>
      addElement(ElementContent.Image(None), d.format.trimWidthMm * 0.5, d.format.trimHeightMm * 0.35)
    )

  def addCalendar: IO[Unit] =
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

  def deleteSelected: IO[Unit] =
    for
      pid <- pageId.get
      sel <- selection.get
      _   <- commit(d => DesignOps.removeElements(d, pid, sel.toSet))
      _   <- fixSelection
    yield ()

  def duplicateSelected: IO[Unit] =
    for
      pid <- pageId.get
      sel <- selection.get
      d   <- doc.get
      (next, ids) = DesignOps.duplicateElements(d, pid, sel.toSet)
      _ <- commit(_ => next)
      _ <- selection.set(ids)
    yield ()

  def reorderSelected(move: LayerMove): IO[Unit] =
    for
      pid <- pageId.get
      sel <- selection.get
      _   <- commit(d => sel.foldLeft(d)((acc, id) => DesignOps.reorder(acc, pid, id, move)))
    yield ()

  def alignSelected(mode: AlignMode): IO[Unit] =
    for
      pid <- pageId.get
      sel <- selection.get
      _   <- commit(d => DesignOps.align(d, pid, sel.toSet, mode))
    yield ()

  def nudge(dx: Double, dy: Double): IO[Unit] =
    for
      pid <- pageId.get
      sel <- selection.get
      _   <- commit(d => DesignOps.moveElements(d, pid, sel.toSet, dx, dy), Some(s"nudge-${sel.mkString}"))
    yield ()

  def setBackground(fill: Fill, allPages: Boolean): IO[Unit] =
    pageId.get.flatMap(pid =>
      commit(
        d => if allPages then DesignOps.setBackgroundAll(d, fill) else DesignOps.setBackground(d, pid, fill),
        Some("background")
      )
    )

  def applyLayout(layout: PageLayout): IO[Unit] =
    for
      pid  <- pageId.get
      lang <- i18n.currentLanguage
      _    <- commit(d => PageLayouts.apply(d, pid, layout, lang))
      _    <- selection.set(Nil)
    yield ()

  // ── Photos ───────────────────────────────────────────────────────────────

  /** Registers a picked/dropped photo (bytes already stored by the platform) and places it. */
  def addPhoto(asset: ImageAsset, displayUrl: String, dropPoint: Option[Point] = None): IO[Unit] =
    for
      _ <- assetUrls.update(_ + (asset.id -> displayUrl))
      _ <- commit(d => DesignOps.addAsset(d, asset))
      _ <- placePhoto(asset.id, dropPoint)
    yield ()

  /** Puts a photo into: the slot under the drop point, the selected photo slot, the first empty slot, or a new frame. */
  def placePhoto(assetId: AssetId, dropPoint: Option[Point] = None): IO[Unit] =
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
        case Some(id) => commit(dd => DesignOps.placeImage(dd, pid, id, assetId)).flatMap(_ => selection.set(List(id)))
        case None     =>
          val aspect = asset.map(_.aspect).getOrElse(1.5)
          val w      = d.format.trimWidthMm * 0.6
          addElement(ElementContent.Image(Some(assetId)), w, w / aspect)
    yield ()

  def registerAssetUrl(id: AssetId, url: String): IO[Unit] = assetUrls.update(_ + (id -> url))

  private def resolveAssets(d: DesignDocument): IO[Unit] =
    for
      known <- assetUrls.get
      missing = d.assets.filterNot(a => known.contains(a.id))
      resolved <- missing.traverse(a => host.assets.resolve(a).map(_.map(a.id -> _)))
      _        <- assetUrls.update(_ ++ resolved.flatten)
    yield ()

  // ── Calendar (document-wide) ─────────────────────────────────────────────

  def calendarStart: Signal[Option[(Int, Int)]] =
    doc.map(_.allElements.collectFirst { case DesignElement(_, _, ElementContent.Calendar(s), _, _, _) =>
      (s.year, s.month)
    })

  def setCalendarStart(year: Int, month: Int): IO[Unit] =
    commit(d => DesignOps.setCalendarStart(d, year, month))

  def updateCalendars(f: CalendarSpec => CalendarSpec): IO[Unit] =
    commit(d => DesignOps.updateAllCalendars(d)(f), Some("calendar-all"))

  // ── Die-cut / kiss-cut & auto-contour ────────────────────────────────────

  def setCutSpec(cut: Option[CutSpec]): IO[Unit] =
    commit(d => DesignOps.setCutSpec(d, cut)).flatMap(_ => if cut.isEmpty then previewCut.set(false) else IO.unit)

  def togglePreviewCut: IO[Unit] =
    previewCut.update(!_)

  /** Quick-fix for disconnected cut islands: increases `bridgeGapsMm` and retraces. */
  def mergeAutoContourIslands: IO[Unit] =
    updateAutoContour(
      ac => ac.copy(bridgeGapsMm = math.min(10.0, DesignGeometry.round2(ac.bridgeGapsMm + 2.0))),
      coalesceKey = Some("ac-bridge")
    )

  def setCutKind(kind: CutKind): IO[Unit] =
    commit(d => DesignOps.setCutKind(d, kind))

  def setCutShape(shape: CutShape): IO[Unit] =
    commit(d => DesignOps.setCutShape(d, shape))

  def setCutBorderFill(fill: BorderFill): IO[Unit] =
    commit(d => DesignOps.setCutBorderFill(d, fill), Some("cut-border-fill"))

  def setCutBackingPadding(padMm: Double): IO[Unit] =
    val clamped = math.max(0.0, math.min(25.0, DesignGeometry.round2(padMm)))
    commit(d => DesignOps.updateCutSpec(d)(_.copy(backingPaddingMm = clamped)), Some("cut-backing-pad"))

  def enableAutoContour(source: ContourSource = ContourSource.WholePage): IO[Unit] =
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
  ): IO[Unit] =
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
      _ <- retraceAutoContour(forceMask = forceMask)
    yield ()

  def setRemoveSolidBg(enabled: Boolean): IO[Unit] =
    for
      _ <- removeSolidBg.set(enabled)
      _ <- contourFieldCache.set(None)
      d <- doc.get
      _ <- d.format.cut.map(_.shape) match
        case Some(_: CutShape.AutoContour) => retraceAutoContour(forceMask = true)
        case _                             => IO.unit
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
  def retraceAutoContour(forceMask: Boolean = false): IO[Unit] =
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
                IO.pure(Some(field): Option[CachedDistanceField])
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
                  opts = TraceOptions(
                    offsetMm = ac.offsetMm,
                    smoothingMm = ac.smoothingMm,
                    bridgeGapsMm = ac.bridgeGapsMm,
                    includeHoles = ac.includeHoles
                  )
                  res = ContourTracer.traceFromField(field, opts)
                  _ <-
                    if res.path.isEmpty then
                      commit(dd => DesignOps.updateAutoContourPath(dd, VectorPath()), Some("auto-contour-path"))
                        .flatMap(_ => autoContourStatus.set(AutoContourStatus.NoArtwork))
                    else
                      commit(dd => DesignOps.updateAutoContourPath(dd, res.path), Some("auto-contour-path"))
                        .flatMap(_ =>
                          autoContourStatus.set(
                            AutoContourStatus.Ready(res.islandCount, res.holeCount, res.hasTransparency)
                          )
                        )
                yield ()
          yield ()
        case _ => IO.unit
    yield ()

  // ── Zoom & viewport ──────────────────────────────────────────────────────

  def setViewport(width: Double, height: Double): IO[Unit] =
    viewport.set((width, height)) *> zoomMode.get.flatMap(m => if m == ZoomMode.Fit then applyFit else IO.unit)

  private def fitZoom(d: DesignDocument, vp: (Double, Double)): Double =
    val b      = d.format.bleedBox
    val (w, h) = vp
    val z      = math.min((w - 56) / b.width, (h - 56) / b.height)
    math.max(MinZoom, math.min(MaxZoom, z))

  def applyFit: IO[Unit] =
    for
      d  <- doc.get
      vp <- viewport.get
      _  <- zoom.set(fitZoom(d, vp))
      _  <- zoomMode.set(ZoomMode.Fit)
    yield ()

  def zoomBy(factor: Double): IO[Unit] =
    zoom.update(z => math.max(MinZoom, math.min(MaxZoom, z * factor))) *> zoomMode.set(ZoomMode.Manual)

  // ── Pointer gestures (called synchronously by the browser bridge) ───────

  def pointerDown(target: CanvasTarget, point: Point, shift: Boolean): IO[Unit] =
    for
      d   <- doc.get
      pid <- pageId.get
      sel <- selection.get
      page = d.page(pid)
      _ <- target match
        case CanvasTarget.Background =>
          gesture.set(None).flatMap(_ => if shift then IO.unit else selection.set(Nil))
        case CanvasTarget.Element(id) =>
          page.flatMap(_.element(id)) match
            case None     => IO.unit
            case Some(el) =>
              if shift then
                gesture
                  .set(None)
                  .flatMap(_ => selection.set(if sel.contains(id) then sel.filterNot(_ == id) else sel :+ id))
              else
                val newSel = if sel.contains(id) then sel else List(id)
                val starts =
                  newSel.flatMap(i => page.flatMap(_.element(i))).filterNot(_.locked).map(e => e.id -> e.frame)
                val others = page.toList.flatMap(_.elements).filterNot(e => newSel.contains(e.id)).map(_.frame.bounds)
                selection
                  .set(newSel)
                  .flatMap(_ =>
                    if starts.isEmpty then gesture.set(None)
                    else
                      gesture.set(
                        Some(ActiveGesture(GestureKind.Move, point, starts, DesignGeometry.snapLines(d.format, others)))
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
  def pointerMove(point: Point, shift: Boolean, alt: Boolean): IO[List[GesturePreview]] =
    gesture.get.flatMap {
      case None    => IO.pure(Nil)
      case Some(g) =>
        val (previews, snapGuides) = computePreview(g, point, shift, alt)
        (preview.set(previews) *> guides.set(snapGuides)).as(previews)
    }

  def zoomTolerance: IO[Double] = zoom.get.map(z => 6.0 / math.max(0.1, z))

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

  def pointerUp(point: Point, shift: Boolean, alt: Boolean): IO[Unit] =
    gesture.getAndSet(None).flatMap {
      case None    => preview.set(Nil) *> guides.set(Nil)
      case Some(g) =>
        val (previews, _) = computePreview(g, point, shift, alt)
        val moved         = previews.exists(p => p.start != p.current && distance(p.start, p.current) > 0.05)
        for
          pid <- pageId.get
          _   <-
            if moved then commit(d => previews.foldLeft(d)((acc, p) => DesignOps.setFrame(acc, pid, p.id, p.current)))
            else IO.unit
          _ <- preview.set(Nil)
          _ <- guides.set(Nil)
        yield ()
    }

  def pointerCancel: IO[Unit] =
    gesture.set(None).flatMap(_ => preview.set(Nil)).flatMap(_ => guides.set(Nil))

  def gestureActive: IO[Boolean] = gesture.get.map(_.isDefined)

  private def distance(a: Placement, b: Placement): Double =
    math.abs(a.x - b.x) + math.abs(a.y - b.y) + math.abs(a.width - b.width) + math.abs(a.height - b.height) + math.abs(
      a.rotation - b.rotation
    )

  // ── Commands (keyboard & toolbar) ────────────────────────────────────────

  def run(cmd: EditorCommand): IO[Unit] =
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
            if copies.isEmpty then IO.unit
            else
              commit(dd => copies.foldLeft(dd)((acc, e) => DesignOps.addElement(acc, pid, e)))
                .flatMap(_ => selection.set(ids))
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

  private def selectedNow: IO[List[DesignElement]] =
    for
      p   <- currentPageNow
      sel <- selection.get
    yield p.toList.flatMap(pg => sel.flatMap(pg.element))

  private def currentPageNow: IO[Option[DesignPage]] =
    doc.get.flatMap(d => pageId.get.map(pid => d.page(pid)))

  // ── Review & completion ──────────────────────────────────────────────────

  def openReview: IO[Unit] = saveNow.flatMap(_ => reviewOpen.set(true))

  /** Final hand-off to the host ("Use this design"): ensures used photos are uploaded, syncs design, and emits a
    * low-res preview proof (never a print/cut vector PDF) + preflight summary.
    */
  def complete: IO[Unit] =
    host.onComplete match
      case None           => reviewOpen.set(false)
      case Some(callback) =>
        for
          before <- doc.get
          _      <-
            if host.assetUploader.isDefined && before.pendingUploads.nonEmpty then
              uploadPendingUsedAssets(retryFailed = true)
            else IO.unit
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
                now  <- Effects.now
                _    <- s match
                  case None       => IO.unit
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

  def close: IO[Unit] =
    for
      status <- saveStatus.get
      _      <- if status == SaveStatus.Dirty then saveNow else IO.unit
      _      <- host.onClose match
        case Some(cb) => cb()
        case None     => goHome
    yield ()

  /** Shows a transient message (an i18n key). Most of them say why something was not done. */
  def toastMessage(key: String, tone: Tone = Tone.Warning): IO[Unit] =
    toast.show(i18n.t(key), tone)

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

  def init(i18n: AppI18n[Language], host: EditorHost, launch: EditorLaunch): IO[EditorController] =
    for
      toast   <- ToastState.init()
      upMutex <- Mutex[IO]
      ctrl = new EditorController(
        i18n,
        host,
        launch,
        screen = Ref.make[EditorScreen](EditorScreen.Home),
        doc = Ref.make(placeholderDocument),
        session = Ref.make[Option[EditingSession]](None),
        pageId = Ref.make(placeholderDocument.pages.head.id),
        selection = Ref.make[List[ElementId]](Nil),
        panel = Ref.make[Option[LeftPanel]](Some(LeftPanel.Text)),
        zoom = Ref.make(2.0),
        zoomMode = Ref.make[ZoomMode](ZoomMode.Fit),
        preview = Ref.make[List[GesturePreview]](Nil),
        guides = Ref.make[List[SnapGuide]](Nil),
        saveStatus = Ref.make[SaveStatus](SaveStatus.Idle),
        uploadStatus = Ref.make[AssetUploadStatus](AssetUploadStatus.Idle),
        assetUrls = Ref.make(Map.empty[AssetId, String]),
        designs = Ref.make[List[LocalDesign]](Nil),
        history = Ref.make(History(Nil, Nil, None, 0L)),
        showGuides = Ref.make(true),
        toast = toast,
        reviewOpen = Ref.make(false),
        homeKind = Ref.make[Option[DesignProductKind]](launch.kind),
        confirmTemplate = Ref.make[Option[String]](None),
        removeSolidBg = Ref.make(false),
        autoContourStatus = Ref.make[AutoContourStatus](AutoContourStatus.Idle),
        previewCut = Ref.make(false),
        gesture = Ref.make[Option[ActiveGesture]](None),
        clipboard = Ref.make[List[DesignElement]](Nil),
        dirtyTicket = Ref.make(0L),
        retraceTicket = Ref.make(0L),
        viewport = Ref.make((960.0, 680.0)),
        contourFieldCache = Ref.make[Option[(String, CachedDistanceField)]](None),
        uploadMutex = upMutex,
        failedUploads = Ref.make(Set.empty[AssetId])
      )
      _ <- ctrl.refreshDesigns
      _ <- launch.designId match
        case Some(id) => ctrl.openDesign(id)
        case None     => IO.unit
    yield ctrl
