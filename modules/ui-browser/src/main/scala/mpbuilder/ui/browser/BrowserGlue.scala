package mpbuilder.ui.browser

import kyo.*
import mpbuilder.identity.SessionToken
import mpbuilder.shared.Language
import mpbuilder.ui.components.{BrowserPickedFile, FileDropRegistry}
import mpbuilder.ui.i18n.AppI18n
import mpbuilder.ui.theme.{AppTheme, ThemeMode}
import org.scalajs.dom
import scala.scalajs.js

/** Browser glue shared by the Scala.js SPAs (storefront, standalone backoffice): language and theme
  * detection, runtime API base URL lookup, the master-detail splitter, the artwork file bridge (drag & drop,
  * picker, download, clipboard) and scroll handling. `ui-core` stays DOM-free; this module is where its
  * callbacks meet the browser.
  */
object BrowserGlue:

  val LangStorageKey         = "mpbuilder.lang"
  val AdminSessionStorageKey = "mpbuilder.admin.session"

  /** Reads `window.__API_BASE_URL__` injected by the host page / Caddy `/env-config.js`. */
  def apiBaseUrl: Option[String] =
    try
      val v = dom.window.asInstanceOf[js.Dynamic].selectDynamic("__API_BASE_URL__")
      if js.isUndefined(v) || v == null then None else Option(v.toString.trim).filter(_.nonEmpty)
    catch case _: Throwable => None

  def savedAdminSession: Option[SessionToken] =
    try Option(dom.window.localStorage.getItem(AdminSessionStorageKey)).flatMap(SessionToken(_).toOption)
    catch case _: Throwable => None

  def persistAdminSession(token: Option[SessionToken]): Unit < Sync =
    Sync.defer {
      try
        token match
          case Some(t) => dom.window.localStorage.setItem(AdminSessionStorageKey, t.value)
          case None    => dom.window.localStorage.removeItem(AdminSessionStorageKey)
      catch case _: Throwable => ()
    }

  def detectInitialLanguage: Language =
    val saved =
      try Option(dom.window.localStorage.getItem(LangStorageKey))
      catch case _: Throwable => None
    val raw = saved.orElse(Option(dom.window.navigator.language)).getOrElse("en").toLowerCase
    if raw.startsWith("cs") then Language.Cs else Language.En

  def detectThemeMode: ThemeMode =
    try Option(dom.window.localStorage.getItem(AppTheme.ThemeStorageKey)).map(ThemeMode.fromCode).getOrElse(ThemeMode.System)
    catch case _: Throwable => ThemeMode.System

  /** Applies the theme to `<html data-theme>` (matching `AppTheme.themeStylesheet`) and persists the choice. */
  def applyTheme(mode: ThemeMode): Unit < Sync =
    Sync.defer {
      dom.document.documentElement.setAttribute("data-theme", mode.code)
      try dom.window.localStorage.setItem(AppTheme.ThemeStorageKey, mode.code)
      catch case _: Throwable => ()
    }

  def installMasterDetailSplitter(): Unit =
    val styleEl = dom.document.createElement("style")
    styleEl.textContent = "[data-mp-dt-splitter]{cursor:col-resize;user-select:none;touch-action:none;}"
    dom.document.head.appendChild(styleEl)

    var activeRoot: dom.HTMLElement   = null
    var activeMaster: dom.HTMLElement = null

    val onPointerMove: js.Function1[dom.PointerEvent, Unit] = ev =>
      if activeRoot != null && activeMaster != null then
        val rect = activeRoot.getBoundingClientRect()
        if rect.width > 0 then
          val rawPct = ((ev.clientX - rect.left) / rect.width) * 100.0
          val clamped = math.max(28.0, math.min(72.0, rawPct))
          activeMaster.style.setProperty("flex-basis", f"$clamped%.2f%%")

    val onPointerUp: js.Function1[dom.PointerEvent, Unit] = _ =>
      if activeRoot != null then
        activeRoot = null
        activeMaster = null
        dom.document.body.style.cursor = ""
        dom.document.body.style.asInstanceOf[js.Dynamic].userSelect = ""

    val onPointerDown: js.Function1[dom.PointerEvent, Unit] = ev =>
      ev.target match
        case el: dom.Element =>
          val splitter = el.closest("[data-mp-dt-splitter]")
          if splitter != null then
            val root = splitter.closest("[data-mp-dt-split-root]")
            if root != null then
              val master = root.querySelector("[data-mp-dt-master]")
              if master != null then
                ev.preventDefault()
                activeRoot = root.asInstanceOf[dom.HTMLElement]
                activeMaster = master.asInstanceOf[dom.HTMLElement]
                dom.document.body.style.cursor = "col-resize"
                dom.document.body.style.asInstanceOf[js.Dynamic].userSelect = "none"
        case _ => ()

    val onDblClick: js.Function1[dom.MouseEvent, Unit] = ev =>
      ev.target match
        case el: dom.Element =>
          val splitter = el.closest("[data-mp-dt-splitter]")
          if splitter != null then
            val root = splitter.closest("[data-mp-dt-split-root]")
            if root != null then
              val master = root.querySelector("[data-mp-dt-master]")
              if master != null then
                master.asInstanceOf[dom.HTMLElement].style.setProperty("flex-basis", "50%")
        case _ => ()

    dom.document.addEventListener("pointerdown", onPointerDown)
    dom.window.addEventListener("pointermove", onPointerMove)
    dom.window.addEventListener("pointerup", onPointerUp)
    dom.window.addEventListener("pointercancel", onPointerUp)
    dom.document.addEventListener("dblclick", onDblClick)

  def installArtworkFileBridge(appI18n: AppI18n): Unit =
    import kyo.AllowUnsafe.embrace.danger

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
      val eff = I18n.let(appI18n.handle)(FileDropRegistry.dispatch(zoneId, picked))
      val _   = Sync.Unsafe.evalOrThrow(Fiber.initUnscoped(eff))

    /** Reads the picked file as a `data:` URL so its real bytes reach the server (which validates the format and
      * size and stores it once; the same URL doubles as the preview). Images are probed for pixel dimensions.
      */
    def processFile(zoneId: String, file: dom.File): Unit =
      val mime    = inferMime(file)
      val blobUrl = dom.URL.createObjectURL(file)
      val size    = file.size.toLong.max(1L)
      val reader  = new dom.FileReader()
      reader.onload = _ =>
        val dataUrl = Option(reader.result).map(_.toString).filter(_.nonEmpty).getOrElse(blobUrl)
        if mime.startsWith("image/") then
          val probe = new dom.Image()
          probe.onload = _ =>
            dispatchPicked(
              zoneId,
              BrowserPickedFile(
                fileName = file.name,
                mimeType = mime,
                sizeBytes = size,
                downloadUrl = dataUrl,
                previewUrl = Some(dataUrl),
                pixelWidth = Option.when(probe.naturalWidth > 0)(probe.naturalWidth),
                pixelHeight = Option.when(probe.naturalHeight > 0)(probe.naturalHeight),
              ),
            )
          probe.addEventListener(
            "error",
            (_: dom.Event) => dispatchPicked(zoneId, BrowserPickedFile(file.name, mime, size, dataUrl, Some(dataUrl))),
          )
          probe.src = dataUrl
        else dispatchPicked(zoneId, BrowserPickedFile(file.name, mime, size, dataUrl, Some(dataUrl)))
      reader.onerror = _ =>
        dispatchPicked(zoneId, BrowserPickedFile(file.name, mime, size, blobUrl, Some(blobUrl)))
      reader.readAsDataURL(file)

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
        if files != null && files.length > 0 then
          processFile(zoneId, files(0))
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
              dom.document.body.removeChild(a)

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
                  dom.document.body.removeChild(ta)
              catch case _: Throwable => ()

          // 3. Open native file picker when clicking a dropzone
          activeDropZone(el).foreach { case (_, zoneId) =>
            val input = dom.document.createElement("input").asInstanceOf[dom.HTMLInputElement]
            input.`type` = "file"
            input.accept = ".pdf,.png,.jpg,.jpeg,.svg,.tif,.tiff,.ai,.eps"
            input.onchange = _ =>
              if input.files != null && input.files.length > 0 then
                processFile(zoneId, input.files(0))
            input.click()
          }
        case _ => ()

    dom.document.addEventListener("dragenter", onDragOver)
    dom.document.addEventListener("dragover", onDragOver)
    dom.document.addEventListener("dragleave", onDragLeave)
    dom.document.addEventListener("drop", onDrop)
    dom.document.addEventListener("click", onClick)

  /** Every route change opens the new page at the top (SPA navigation would otherwise keep the old scroll offset). */
  def scrollToTop(): Unit =
    dom.window.scrollTo(0, 0)

  /** Stop the browser restoring a stale offset on reload/back — our views re-render asynchronously anyway. */
  def disableScrollRestoration(): Unit =
    try dom.window.history.asInstanceOf[js.Dynamic].updateDynamic("scrollRestoration")("manual")
    catch case _: Throwable => ()

  /** Runs an SPA's boot program; if it fails before (or while) mounting, logs the cause and asks the static boot
    * splash in `index.html` (`window.__mpBootFailed`) to show its localized "couldn't load — retry" message.
    * Once Kyo UI has mounted, the splash markup is gone and the hook is a no-op.
    */
  def guardBoot(boot: Unit < (Async & Scope)): Unit < (Async & Scope) =
    Abort.run[Throwable](boot).map {
      case Result.Success(_) => Kyo.unit
      case Result.Failure(e) => reportBootFailure(e)
      case Result.Panic(e)   => reportBootFailure(e)
    }

  private def reportBootFailure(error: Throwable): Unit < Sync =
    Sync.defer {
      dom.console.error("Application failed to start:", error.toString)
      try
        val hook = dom.window.asInstanceOf[js.Dynamic].selectDynamic("__mpBootFailed")
        if js.typeOf(hook) == "function" then
          val _ = hook.asInstanceOf[js.Function0[Any]]()
      catch case _: Throwable => ()
    }
