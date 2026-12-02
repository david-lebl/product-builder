package mpbuilder.browser

import kyo.*
import mpbuilder.shared.Language
import mpbuilder.ui.components.{BrowserPickedFile, FileDropRegistry}
import mpbuilder.ui.i18n.AppI18n
import mpbuilder.ui.theme.{AppTheme, ThemeMode}
import org.scalajs.dom
import scala.scalajs.js
import scala.scalajs.js.URIUtils

/** Browser-only DOM glue shared across the Scala.js apps (`ui`, `ui-admin`, `ui-calculator`). */
object BrowserGlue:

  val LangStorageKey: String = "mpbuilder.lang"

  // ── `localStorage` helpers ─────────────────────────────────────────────────

  def getStorage(key: String): Option[String] =
    try Option(dom.window.localStorage.getItem(key))
    catch case _: Throwable => None

  def setStorage(key: String, value: String): Unit =
    try dom.window.localStorage.setItem(key, value)
    catch case _: Throwable => ()

  def removeStorage(key: String): Unit =
    try dom.window.localStorage.removeItem(key)
    catch case _: Throwable => ()

  // ── Language & theme persistence ───────────────────────────────────────────

  def detectInitialLanguage: Language =
    val raw = getStorage(LangStorageKey).orElse(Option(dom.window.navigator.language)).getOrElse("en").toLowerCase
    if raw.startsWith("cs") then Language.Cs else Language.En

  def persistLanguage(lang: Language): Unit < Sync =
    Sync.defer(setStorage(LangStorageKey, lang.code))

  def detectThemeMode: ThemeMode =
    getStorage(AppTheme.ThemeStorageKey).map(ThemeMode.fromCode).getOrElse(ThemeMode.System)

  /** Applies the theme to `<html data-theme>` (matching `AppTheme.themeStylesheet`) and persists the choice. */
  def applyTheme(mode: ThemeMode): Unit < Sync =
    Sync.defer {
      dom.document.documentElement.setAttribute("data-theme", mode.code)
      setStorage(AppTheme.ThemeStorageKey, mode.code)
    }

  // ── API base URL resolution ────────────────────────────────────────────────

  /** Resolves an optional explicit override first, then `window.__API_BASE_URL__`. */
  def apiBaseUrl(overrideUrl: Option[String] = None): Option[String] =
    def nonBlank(raw: Option[String]): Option[String] = raw.map(_.trim).filter(_.nonEmpty)
    nonBlank(overrideUrl).orElse {
      try
        val v = dom.window.asInstanceOf[js.Dynamic].selectDynamic("__API_BASE_URL__")
        if js.isUndefined(v) || v == null then None else nonBlank(Some(v.toString))
      catch case _: Throwable => None
    }

  // ── Hash routing & scroll helpers ──────────────────────────────────────────

  def currentHash: String = dom.window.location.hash

  /** Every route change opens the new page at the top (SPA navigation would otherwise keep the old scroll offset). */
  def scrollToTop(): Unit =
    dom.window.scrollTo(0, 0)

  /** Stop the browser restoring a stale offset on reload/back — our views re-render asynchronously anyway. */
  def disableScrollRestoration(): Unit =
    try dom.window.history.asInstanceOf[js.Dynamic].updateDynamic("scrollRestoration")("manual")
    catch case _: Throwable => ()

  def syncHash(target: String): Unit < Sync =
    Sync.defer {
      if dom.window.location.hash != target then dom.window.location.hash = target
      scrollToTop()
    }

  def onHashChange(onChange: String => Unit): Unit =
    val listener: js.Function1[dom.HashChangeEvent, Unit] = _ =>
      scrollToTop()
      onChange(dom.window.location.hash)
    dom.window.addEventListener("hashchange", listener)

  def runI18nFiber(appI18n: AppI18n)(eff: Unit < Async): Unit =
    import kyo.AllowUnsafe.embrace.danger
    val wrapped = I18n.let(appI18n.handle)(eff)
    val _       = Sync.Unsafe.evalOrThrow(Fiber.initUnscoped(wrapped))

  // ── Clipboard & `mailto:` ──────────────────────────────────────────────────

  def copyToClipboard(text: String): Unit =
    try
      val clip = dom.window.navigator.asInstanceOf[js.Dynamic].clipboard
      if !js.isUndefined(clip) && clip != null then
        val _ = clip.writeText(text)
      else
        val ta = dom.document.createElement("textarea").asInstanceOf[dom.HTMLTextAreaElement]
        ta.value = text
        dom.document.body.appendChild(ta)
        ta.select()
        val _ = dom.document.execCommand("copy")
        val _ = dom.document.body.removeChild(ta)
    catch case _: Throwable => ()

  def copyToClipboardEffect(text: String): Unit < Sync =
    Sync.defer(copyToClipboard(text))

  def openMailto(to: String, subject: String, body: String): Unit < Sync =
    Sync.defer {
      val encSubj = URIUtils.encodeURIComponent(subject)
      val encBody = URIUtils.encodeURIComponent(body)
      dom.window.location.href = s"mailto:$to?subject=$encSubj&body=$encBody"
    }

  // ── Document CSS & split-pane resizer ──────────────────────────────────────

  def installDocumentCss(css: String): Unit =
    val styleEl = dom.document.createElement("style")
    styleEl.textContent = css
    val _ = dom.document.head.appendChild(styleEl)

  /** Installs delegated pointer-drag resizing (plus double-click 50/50 reset) on any
    * Vaadin-style `[data-mp-dt-splitter]` divider inside a `[data-mp-dt-split-root]` container.
    */
  def installMasterDetailSplitter(): Unit =
    val styleEl = dom.document.createElement("style")
    styleEl.textContent = "[data-mp-dt-splitter]{cursor:col-resize;user-select:none;touch-action:none;}"
    val _ = dom.document.head.appendChild(styleEl)

    var activeRoot: dom.HTMLElement   = null
    var activeMaster: dom.HTMLElement = null

    val onPointerMove: js.Function1[dom.PointerEvent, Unit] = ev =>
      if activeRoot != null && activeMaster != null then
        val rect = activeRoot.getBoundingClientRect()
        if rect.width > 0 then
          val rawPct  = ((ev.clientX - rect.left) / rect.width) * 100.0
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
              if master != null then master.asInstanceOf[dom.HTMLElement].style.setProperty("flex-basis", "50%")
        case _ => ()

    dom.document.addEventListener("pointerdown", onPointerDown)
    dom.window.addEventListener("pointermove", onPointerMove)
    dom.window.addEventListener("pointerup", onPointerUp)
    dom.window.addEventListener("pointercancel", onPointerUp)
    dom.document.addEventListener("dblclick", onDblClick)

  // ── Artwork drag/drop, file picker, download & copy bridge ─────────────────

  def installArtworkFileBridge(appI18n: AppI18n): Unit =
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
      runI18nFiber(appI18n)(FileDropRegistry.dispatch(zoneId, picked))

    def processFile(zoneId: String, file: dom.File): Unit =
      val mime   = inferMime(file)
      val size   = file.size.toLong.max(1L)
      val reader = new dom.FileReader()
      reader.onload = _ =>
        val dataUrl = Option(reader.result).map(_.toString).getOrElse("")
        if mime.startsWith("image/") && dataUrl.nonEmpty then
          val probe = new dom.Image()
          probe.onload = _ =>
            dispatchPicked(
              zoneId,
              BrowserPickedFile(
                fileName = file.name,
                mimeType = mime,
                sizeBytes = size,
                downloadUrl = dataUrl,
                previewUrl = None,
                pixelWidth = Option.when(probe.naturalWidth > 0)(probe.naturalWidth),
                pixelHeight = Option.when(probe.naturalHeight > 0)(probe.naturalHeight)
              )
            )
          probe.addEventListener(
            "error",
            (_: dom.Event) =>
              dispatchPicked(
                zoneId,
                BrowserPickedFile(file.name, mime, size, downloadUrl = dataUrl, previewUrl = None)
              )
          )
          probe.src = dataUrl
        else
          dispatchPicked(
            zoneId,
            BrowserPickedFile(file.name, mime, size, downloadUrl = dataUrl, previewUrl = None)
          )
      reader.onerror = _ =>
        dispatchPicked(
          zoneId,
          BrowserPickedFile(file.name, mime, size, downloadUrl = "", previewUrl = None)
        )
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
              val _ = dom.document.body.appendChild(a)
              a.click()
              val _ = dom.document.body.removeChild(a)

          // 2. Copy shareable artwork URL to clipboard
          val copyBtn = el.closest("[data-mp-copy-url]")
          if copyBtn != null then
            val url = copyBtn.getAttribute("data-mp-copy-url")
            if url != null && url.nonEmpty then copyToClipboard(url)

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
