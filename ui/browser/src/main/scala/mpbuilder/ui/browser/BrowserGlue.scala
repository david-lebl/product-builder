package mpbuilder.ui.browser

import com.raquo.laminar.api.L.{render as renderInto, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.identity.SessionToken
import mpbuilder.shared.{ByteSize, Language}
import mpbuilder.ui.kit.components.SplitRatio
import mpbuilder.ui.shared.components.FileDropRegistry
import mpbuilder.ui.ports.{BrowserPickedFile, PixelSize, UploadSource}
import mpbuilder.ui.kit.dsl.{UI, contents}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.task.Run
import mpbuilder.ui.kit.theme.{KitTheme, ThemeController, ThemeMode}
import org.scalajs.dom
import scala.scalajs.js

/** Browser glue shared by the Scala.js SPAs (storefront + backoffice, standalone backoffice): language and theme
  * detection, the master-detail splitter, the artwork file bridge (drag & drop, picker, download, clipboard) and
  * scroll handling, and mounting the page's view.
  */
object BrowserGlue:

  val LangStorageKey          = "mpbuilder.lang"
  val AdminSessionStorageKey  = "mpbuilder.admin.session"
  val SplitRatioStoragePrefix = "mpbuilder.dataTable.splitPct."

  def savedAdminSession: Option[SessionToken] =
    try Option(dom.window.localStorage.getItem(AdminSessionStorageKey)).flatMap(SessionToken(_).toOption)
    catch case _: Throwable => None

  def persistAdminSession(token: Option[SessionToken]): IO[Unit] =
    IO {
      try
        token match
          case Some(t) => dom.window.localStorage.setItem(AdminSessionStorageKey, t.value)
          case None    => dom.window.localStorage.removeItem(AdminSessionStorageKey)
      catch case _: Throwable => ()
    }

  def persistLanguage(lang: Language): IO[Unit] =
    IO {
      try dom.window.localStorage.setItem(LangStorageKey, lang.code)
      catch case _: Throwable => ()
    }

  /** Page-level setup every full-page SPA does before rendering: its CSS (the sections of every UI library it
    * renders, then their document CSS), manual scroll restoration, the persisted colour theme, the master-detail
    * splitter and the artwork file bridge.
    */
  def installPage(appI18n: AppI18n[?], css: String, documentCss: String): IO[ThemeController] =
    for
      _        <- installCss(css + documentCss)
      _        <- IO(disableScrollRestoration())
      themeCtl <- ThemeController.init(detectThemeMode, applyTheme)
      _        <- IO(keepSplitRatios())
      _        <- IO(installArtworkFileBridge(appI18n))
    yield themeCtl

  /** Adds `css` to the document in its own `<style>` element. */
  def installCss(css: String): IO[Unit] =
    IO {
      val styleEl = dom.document.createElement("style")
      styleEl.textContent = css
      val _ = dom.document.head.appendChild(styleEl)
    }

  /** Mounts `ui` into the element matching `selector`, replacing what it held (the static boot splash). */
  def mount(ui: UI, selector: String): IO[Unit] =
    IO {
      val container = dom.document.querySelector(selector)
      container.innerHTML = ""
      val _ = renderInto(container, contents(ui))
    }

  /** Writes `target` to `location.hash` (when it differs) and scrolls to the top: a route change made by the app. */
  def syncHash(target: String): IO[Unit] =
    IO {
      if dom.window.location.hash != target then dom.window.location.hash = target
      scrollToTop()
    }

  /** Runs `onHash(location.hash)` after every `hashchange` (back/forward, typed URL, `<a href="#/…">`), each in its own
    * fiber so a slow navigation never blocks the next event.
    */
  def onHashChange(onHash: String => IO[Unit]): IO[Unit] =
    IO {
      val listener: js.Function1[dom.HashChangeEvent, Unit] = _ =>
        scrollToTop()
        Run.fork(onHash(dom.window.location.hash))
      dom.window.addEventListener("hashchange", listener)
    }

  def detectInitialLanguage: Language =
    val saved =
      try Option(dom.window.localStorage.getItem(LangStorageKey))
      catch case _: Throwable => None
    val raw = saved.orElse(Option(dom.window.navigator.language)).getOrElse("en").toLowerCase
    if raw.startsWith("cs") then Language.Cs else Language.En

  def detectThemeMode: ThemeMode =
    try
      Option(dom.window.localStorage.getItem(KitTheme.ThemeStorageKey))
        .map(ThemeMode.fromCode)
        .getOrElse(ThemeMode.System)
    catch case _: Throwable => ThemeMode.System

  /** Applies the theme to `<html data-theme>` (matching `KitTheme.themeCss`) and persists the choice. */
  def applyTheme(mode: ThemeMode): IO[Unit] =
    IO {
      dom.document.documentElement.setAttribute("data-theme", mode.code)
      try dom.window.localStorage.setItem(KitTheme.ThemeStorageKey, mode.code)
      catch case _: Throwable => ()
    }

  /** Reopens every split view (`SplitLayout`, `DataTable`) with the width the user last chose for it, and saves each
    * change as `<SplitRatioStoragePrefix><id>`.
    */
  def keepSplitRatios(): Unit =
    val saved =
      try
        val store = dom.window.localStorage
        (0 until store.length).iterator
          .flatMap(i => Option(store.key(i)))
          .filter(_.startsWith(SplitRatioStoragePrefix))
          .flatMap(k =>
            Option(store.getItem(k)).flatMap(_.toIntOption).map(k.stripPrefix(SplitRatioStoragePrefix) -> _)
          )
          .toMap
      catch case _: Throwable => Map.empty[String, Int]
    if saved.nonEmpty then Run.now(SplitRatio.restore(saved))
    SplitRatio.persistWith { (key, pct) =>
      try dom.window.localStorage.setItem(SplitRatioStoragePrefix + key, pct.toString)
      catch case _: Throwable => ()
    }

  def installArtworkFileBridge(appI18n: AppI18n[?]): Unit =

    def inferMime(file: dom.File): String =
      val raw = Option(file.`type`).map(_.trim).filter(_.nonEmpty)
      raw.getOrElse {
        val lower = file.name.toLowerCase
        if lower.endsWith(".pdf") then "application/pdf"
        else if lower.endsWith(".png") then "image/png"
        else if lower.endsWith(".jpg") || lower.endsWith(".jpeg") then "image/jpeg"
        else if lower.endsWith(".svg") then "image/svg+xml"
        else if lower.endsWith(".tif") || lower.endsWith(".tiff") then "image/tiff"
        else "application/octet-stream"
      }

    def dispatchPicked(zoneId: String, picked: BrowserPickedFile): Unit =
      Run.fork(FileDropRegistry.dispatch(zoneId, picked))

    /** Registers the picked file (its bytes are read part by part only while uploading, see
      * [[PickedFileRegistry.slicer]]), gives it a `blob:` preview URL, probes images for their pixel size and hands
      * the description to the zone's handler.
      */
    def processFile(zoneId: String, file: dom.File): Unit =
      val mime                              = inferMime(file)
      val (handle, previewUrl)              = PickedFileRegistry.register(zoneId, file)
      def picked(pixels: Option[PixelSize]) = BrowserPickedFile(
        fileName = file.name,
        size = ByteSize.fromBytes(file.size.toLong),
        mediaTypeHint = Some(mime),
        pixels = pixels,
        localPreviewUrl = Some(previewUrl),
        source = UploadSource.Picked(handle)
      )
      if mime.startsWith("image/") then
        val probe = new dom.Image()
        probe.onload = _ =>
          val size = Option.when(probe.naturalWidth > 0 && probe.naturalHeight > 0)(
            PixelSize(probe.naturalWidth, probe.naturalHeight)
          )
          dispatchPicked(zoneId, picked(size))
        probe.addEventListener("error", (_: dom.Event) => dispatchPicked(zoneId, picked(None)))
        probe.src = previewUrl
      else dispatchPicked(zoneId, picked(None))

    def activeDropZone(target: dom.EventTarget): Option[(dom.Element, String)] =
      target match
        case el: dom.Element =>
          val zone = el.closest("[data-mp-dropzone]")
          if zone != null && zone.getAttribute("data-mp-dropzone-disabled") != "true" then
            Option(zone.getAttribute("data-mp-dropzone")).filter(_.nonEmpty).map(id => (zone, id))
          else None
        case _ => None

    val onDragOver: js.Function1[dom.DragEvent, Unit] = ev =>
      activeDropZone(ev.target).foreach { case (zone, _) =>
        ev.preventDefault()
        zone.classList.add("mp-dropzone-active")
      }

    val onDragLeave: js.Function1[dom.DragEvent, Unit] = ev =>
      activeDropZone(ev.target).foreach { case (zone, _) =>
        zone.classList.remove("mp-dropzone-active")
      }

    val onDrop: js.Function1[dom.DragEvent, Unit] = ev =>
      activeDropZone(ev.target).foreach { case (zone, zoneId) =>
        ev.preventDefault()
        zone.classList.remove("mp-dropzone-active")
        val files = ev.dataTransfer.files
        if files != null && files.length > 0 then processFile(zoneId, files(0))
      }

    val onClick: js.Function1[dom.MouseEvent, Unit] = ev =>
      ev.target match
        case el: dom.Element =>
          // 1. Trigger file download
          val dlBtn = el.closest("[data-mp-download-url]")
          if dlBtn != null then
            val url  = dlBtn.getAttribute("data-mp-download-url")
            val name = Option(dlBtn.getAttribute("data-mp-download-name")).filter(_.nonEmpty).getOrElse("artwork.pdf")
            if url != null && url.nonEmpty then
              val a = dom.document.createElement("a").asInstanceOf[dom.HTMLAnchorElement]
              a.href = url
              a.setAttribute("download", name)
              a.style.display = "none"
              dom.document.body.appendChild(a)
              a.click()
              val _ = dom.document.body.removeChild(a)

          // 2. Copy shareable artwork URL to clipboard
          val copyBtn = el.closest("[data-mp-copy-url]")
          if copyBtn != null then
            val url = copyBtn.getAttribute("data-mp-copy-url")
            if url != null && url.nonEmpty then
              try
                val clip = dom.window.navigator.asInstanceOf[js.Dynamic].clipboard
                if !js.isUndefined(clip) && clip != null then
                  val _ = clip.writeText(url)
                else
                  val ta = dom.document.createElement("textarea").asInstanceOf[dom.HTMLTextAreaElement]
                  ta.value = url
                  dom.document.body.appendChild(ta)
                  ta.select()
                  dom.document.execCommand("copy")
                  val _ = dom.document.body.removeChild(ta)
              catch case _: Throwable => ()

          // 3. Open native file picker when clicking a dropzone
          activeDropZone(el).foreach { case (_, zoneId) =>
            val input = dom.document.createElement("input").asInstanceOf[dom.HTMLInputElement]
            input.`type` = "file"
            input.accept = ".pdf,.png,.jpg,.jpeg,.svg,.tif,.tiff,.ai,.eps"
            input.onchange =
              _ => if input.files != null && input.files.length > 0 then processFile(zoneId, input.files(0))
            input.click()
          }
        case _ => ()

    dom.document.addEventListener("dragenter", onDragOver)
    dom.document.addEventListener("dragover", onDragOver)
    dom.document.addEventListener("dragleave", onDragLeave)
    dom.document.addEventListener("drop", onDrop)
    dom.document.addEventListener("click", onClick)

  /** Triggers a browser file download from raw bytes already fetched over an authenticated endpoint
    * (e.g., staff-only manufacturing PDFs that are never served via public blob URLs).
    */
  def triggerBinaryDownload(fileName: String, contentType: String, bytes: Array[Byte]): IO[Unit] =
    IO {
      import scala.scalajs.js.typedarray.byteArray2Int8Array
      val typed = byteArray2Int8Array(bytes)
      val opts  = js.Dynamic.literal(`type` = contentType).asInstanceOf[dom.BlobPropertyBag]
      val blob  = new dom.Blob(js.Array(typed.buffer), opts)
      val url   = dom.URL.createObjectURL(blob)
      val a     = dom.document.createElement("a").asInstanceOf[dom.HTMLAnchorElement]
      a.href = url
      a.setAttribute("download", fileName)
      a.style.display = "none"
      dom.document.body.appendChild(a)
      a.click()
      val _ = dom.document.body.removeChild(a)
      val _ = dom.window.setTimeout(() => dom.URL.revokeObjectURL(url), 1000)
      ()
    }

  /** Every route change opens the new page at the top (SPA navigation would otherwise keep the old scroll offset). */
  def scrollToTop(): Unit =
    dom.window.scrollTo(0, 0)

  /** Stop the browser restoring a stale offset on reload/back — our views re-render asynchronously anyway. */
  def disableScrollRestoration(): Unit =
    try dom.window.history.asInstanceOf[js.Dynamic].updateDynamic("scrollRestoration")("manual")
    catch case _: Throwable => ()

  /** Runs an SPA's boot program; if it fails before (or while) mounting, logs the cause and asks the static boot
    * splash in `index.html` (`window.__mpBootFailed`) to show its localized "couldn't load — retry" message.
    * Once the view is mounted, the splash markup is gone and the hook is a no-op.
    */
  def guardBoot(boot: Resource[IO, Unit]): Resource[IO, Unit] =
    boot.attempt.evalMap {
      case Right(_) => IO.unit
      case Left(e)  => reportBootFailure(e)
    }

  private def reportBootFailure(error: Throwable): IO[Unit] =
    IO {
      dom.console.error("Application failed to start:", error.toString)
      try
        val hook = dom.window.asInstanceOf[js.Dynamic].selectDynamic("__mpBootFailed")
        if js.typeOf(hook) == "function" then
          val _ = hook.asInstanceOf[js.Function0[Any]]()
      catch case _: Throwable => ()
    }
