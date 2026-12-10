package mpbuilder.editor

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import kyo.{Signal as _, Var as _, *}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.design.*
import mpbuilder.shared.*

/** What the host asks the editor to open.
  *
  *   - Opened from the storefront configurator: `product`, `format` and `pageCount` describe the configured item.
  *   - `designId` re-opens an existing design ("Edit design" on a cart line).
  *   - Standalone (`/editor/`): everything empty → the "My designs" home screen.
  */
final case class EditorLaunch(
    product: Option[ProductBinding] = None,
    format: Option[DesignFormat] = None,
    pageCount: Option[Int] = None,
    designId: Option[DesignId] = None,
    title: Option[String] = None,
    year: Option[Int] = None
) derives CanEqual:
  def kind: Option[DesignProductKind] = product.map(_.kind)

/** Everything the host gets back when the customer confirms the design for ordering. */
final case class EditorResult(
    project: DesignProject,
    proofSvg: String,
    proofDataUrl: String,
    issues: List[DesignIssue],
    minimumDpi: Option[Int]
)

/** A design as stored on this device, with its server sync bookkeeping. */
final case class LocalDesign(
    project: DesignProject,
    /** Server revision this local copy was last synced with (`None` = never uploaded). */
    syncedRevision: Option[Long] = None,
    /** Local edits not yet pushed to the server. */
    pendingPush: Boolean = true
)

// ── Outbound ports (implemented per platform) ───────────────────────────────

/** Local design persistence (IndexedDB in the browser, in-memory on the JVM / in tests). */
trait DesignStore:
  def list: List[LocalDesign] < Async
  def load(id: DesignId): Option[LocalDesign] < Async
  def save(design: LocalDesign): Unit < Async
  def delete(id: DesignId): Unit < Async

/** Resolves an image asset to a displayable URL (object URL of the local blob, built-in or server URL). */
trait AssetResolver:
  def resolve(asset: ImageAsset): Option[String] < Async

/** Platform bridge that rasterizes a page or single element into an [[AlphaMask]] for automatic die-cut
  * contour tracing (implemented with Canvas2D in the browser; stubbed in JVM tests).
  */
trait ContourExtractor:
  def extractMask(
      doc: DesignDocument,
      page: DesignPage,
      source: ContourSource,
      assetUrls: Map[AssetId, String],
      removeSolidBg: Boolean
  ): Option[AlphaMask] < Async

object ContourExtractor:
  val none: ContourExtractor = new ContourExtractor:
    def extractMask(
        doc: DesignDocument,
        page: DesignPage,
        source: ContourSource,
        assetUrls: Map[AssetId, String],
        removeSolidBg: Boolean
    ): Option[AlphaMask] < Async = None

/** Optional server sync for session-owned designs (guest & signed-in customer cross-device sync). */
trait DesignSync:
  /** Pushes a local design; `Left(remote)` on a revision conflict with the server copy. */
  def push(design: LocalDesign): Either[DesignProject, DesignProject] < (Async & Abort[DesignError])
  def list: List[DesignSummary] < (Async & Abort[DesignError])
  def pull(id: DesignId): DesignProject < (Async & Abort[DesignError])
  def delete(id: DesignId): Unit < (Async & Abort[DesignError])

/** Uploads local (`DeviceOnly`) photo originals to the backend's private content-addressed design asset store. */
trait AssetUploader:
  /** Checks which SHA-256 digests are already uploaded for this shopper (instant dedup). */
  def check(sha256s: List[Sha256Digest]): Map[Sha256Digest, DesignAssetRecord] < (Async & Abort[String])

  /** Uploads one local asset (reads bytes from IndexedDB, runs chunked staged upload + registerDesignAsset). */
  def upload(asset: ImageAsset): DesignAssetRecord < (Async & Abort[String])

/** Renders a low-resolution, trim-only raster PNG preview (`data:image/png;base64,...`) for customer sample
  * downloads and order proofs. Never emits print/cut vectors.
  */
trait PreviewRasterizer:
  def rasterizePreview(
      doc: DesignDocument,
      page: DesignPage,
      assetUrls: Map[AssetId, String],
      maxDimensionPx: Int = 960
  ): Option[String] < Async

object PreviewRasterizer:
  val none: PreviewRasterizer = new PreviewRasterizer:
    def rasterizePreview(
        doc: DesignDocument,
        page: DesignPage,
        assetUrls: Map[AssetId, String],
        maxDimensionPx: Int
    ): Option[String] < Async = None

object InMemoryDesignStore:
  def make: DesignStore < Sync =
    AtomicRef.init(Map.empty[DesignId, LocalDesign]).map { ref =>
      new DesignStore:
        def list: List[LocalDesign] < Async = ref.get.map(_.values.toList.sortBy(_.project.updatedAt).reverse)
        def load(id: DesignId): Option[LocalDesign] < Async = ref.get.map(_.get(id))
        def save(design: LocalDesign): Unit < Async         = ref.updateAndGet(_ + (design.project.id -> design)).unit
        def delete(id: DesignId): Unit < Async              = ref.updateAndGet(_ - id).unit
    }

object AssetResolver:
  /** Built-in assets resolve to their URL; device/uploaded assets need a platform resolver. */
  val builtinOnly: AssetResolver = new AssetResolver:
    def resolve(asset: ImageAsset): Option[String] < Async = asset.storage match
      case AssetStorage.Builtin(url) => Some(url)
      case _                         => None

/** Host integration: identity, callbacks, optional server sync, and background asset uploader. */
final case class EditorHost(
    deviceId: String,
    store: DesignStore,
    assets: AssetResolver = AssetResolver.builtinOnly,
    contourExtractor: ContourExtractor = ContourExtractor.none,
    previewRasterizer: PreviewRasterizer = PreviewRasterizer.none,
    sync: Option[DesignSync] = None,
    assetUploader: Option[AssetUploader] = None,
    onClose: Option[() => Unit < Async] = None,
    onComplete: Option[EditorResult => Unit < Async] = None,
    /** i18n key of the confirm button ("Use this design", "Add to order" …). */
    completeLabelKey: String = "ve-complete-default",
    /** Signed-in customer (or None for a guest session). */
    customerId: Option[CustomerId] = None,
    /** Session shopper when connected to the backend API (overrides deviceId-derived guest id). */
    shopper: Option[Shopper] = None
):
  def owner: Shopper = shopper.getOrElse {
    customerId match
      case Some(c) => Shopper.Customer(c)
      case None    => Shopper.Guest(GuestId.unsafe(if deviceId.trim.isEmpty then "device" else deviceId.trim))
  }

enum AssetUploadStatus derives CanEqual:
  case Idle
  case Uploading(done: Int, total: Int)
  case Synced
  case Failed(failedCount: Int)

// ── Editor UI state values ──────────────────────────────────────────────────

enum EditorScreen derives CanEqual:
  case Home, Editing

enum LeftPanel derives CanEqual:
  case Templates, Cut, Text, Photos, Elements, Background, Layouts

enum AutoContourStatus derives CanEqual:
  case Idle
  case Tracing
  case Ready(islandCount: Int, holeCount: Int, hasTransparency: Boolean)
  case NoArtwork
  case Unavailable

enum SaveStatus derives CanEqual:
  case Idle
  case Dirty
  case Saving
  case Saved
  case Failed(message: String)

enum ZoomMode derives CanEqual:
  case Fit, Manual

/** Live (un-committed) frames while a pointer gesture is in progress. */
final case class GesturePreview(id: ElementId, start: Placement, current: Placement) derives CanEqual

/** What the pointer went down on (decoded by the browser bridge from `data-ve-*` attributes). */
enum CanvasTarget derives CanEqual:
  case Element(id: ElementId)
  case ResizeHandle(handle: Handle)
  case RotateHandle
  case Background

/** Keyboard / menu commands. */
enum EditorCommand derives CanEqual:
  case Undo, Redo, Delete, Duplicate, Copy, Paste, Deselect, SelectAll, NextPage, PrevPage, ZoomIn, ZoomOut, ZoomFit,
    Save
  case Nudge(dx: Double, dy: Double)

object EditorShortcuts:
  /** Maps a key press to an editor command (`key` is `KeyboardEvent.key`). */
  def resolve(key: String, ctrlOrMeta: Boolean, shift: Boolean, alt: Boolean): Option[EditorCommand] =
    val step = if shift then 10.0 else 1.0
    key match
      case "z" | "Z" if ctrlOrMeta && shift => Some(EditorCommand.Redo)
      case "z" | "Z" if ctrlOrMeta          => Some(EditorCommand.Undo)
      case "y" | "Y" if ctrlOrMeta          => Some(EditorCommand.Redo)
      case "d" | "D" if ctrlOrMeta          => Some(EditorCommand.Duplicate)
      case "c" | "C" if ctrlOrMeta          => Some(EditorCommand.Copy)
      case "v" | "V" if ctrlOrMeta          => Some(EditorCommand.Paste)
      case "a" | "A" if ctrlOrMeta          => Some(EditorCommand.SelectAll)
      case "s" | "S" if ctrlOrMeta          => Some(EditorCommand.Save)
      case "Delete" | "Backspace"           => Some(EditorCommand.Delete)
      case "Escape"                         => Some(EditorCommand.Deselect)
      case "ArrowLeft" if !ctrlOrMeta       => Some(EditorCommand.Nudge(-step, 0))
      case "ArrowRight" if !ctrlOrMeta      => Some(EditorCommand.Nudge(step, 0))
      case "ArrowUp" if !ctrlOrMeta         => Some(EditorCommand.Nudge(0, -step))
      case "ArrowDown" if !ctrlOrMeta       => Some(EditorCommand.Nudge(0, step))
      case "PageDown"                       => Some(EditorCommand.NextPage)
      case "PageUp"                         => Some(EditorCommand.PrevPage)
      case "+" | "=" if ctrlOrMeta          => Some(EditorCommand.ZoomIn)
      case "-" if ctrlOrMeta                => Some(EditorCommand.ZoomOut)
      case "0" if ctrlOrMeta                => Some(EditorCommand.ZoomFit)
      case _                                => None
