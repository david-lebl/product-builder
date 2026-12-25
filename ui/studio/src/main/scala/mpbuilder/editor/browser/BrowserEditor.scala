package mpbuilder.editor.browser

import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.design.*
import mpbuilder.editor.*
import mpbuilder.editor.theme.EditorTheme
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.scalajs.js
import scala.scalajs.js.typedarray.{ArrayBuffer, Uint8Array}

/** DOM glue of the Visual Editor (Scala.js only). Installed once per page; it talks to whichever
  * [[EditorController]] is attached to [[EditorBridge]].
  *
  * Responsibilities: pointer gestures on the canvas (with direct SVG transforms for 60 fps feedback and a
  * single commit on release), keyboard shortcuts, ctrl+wheel zoom, viewport measurement for "fit", photo
  * picking / drag-and-drop (hashing, measuring and storing originals in IndexedDB), dragging photos from the
  * panel onto frames, focusing the text box on double-click, and proof downloads.
  */
object BrowserEditor:

  private var installed = false

  private val U = DesignSvg.U

  // ── Styles & fonts ───────────────────────────────────────────────────────

  def installStyles(): Unit =
    if dom.document.getElementById("ve-styles") == null then
      val style = dom.document.createElement("style")
      style.id = "ve-styles"
      style.textContent = EditorTheme.css
      val _    = dom.document.head.appendChild(style)
      val link = dom.document.createElement("link").asInstanceOf[dom.HTMLLinkElement]
      link.rel = "stylesheet"
      link.href = FontCatalog.googleFontsCssUrl
      val _ = dom.document.head.appendChild(link)

  /** Stable anonymous device id (owner of designs created before signing in). */
  def deviceId: String =
    val key = "mpbuilder.deviceId"
    try
      Option(dom.window.localStorage.getItem(key)).filter(_.nonEmpty).getOrElse {
        val id = "dev-" + java.lang.Long.toString(
          java.lang.System.currentTimeMillis(),
          36
        ) + "-" + scala.util.Random.alphanumeric.take(8).mkString.toLowerCase
        dom.window.localStorage.setItem(key, id)
        id
      }
    catch case _: Throwable => "dev-session"

  // ── Helpers ──────────────────────────────────────────────────────────────

  private def controller: Option[EditorController] = EditorBridge.current

  private def evalSync[A](eff: UIO[A]): A = UiRuntime.runNow(eff)

  private def closest(target: dom.EventTarget, selector: String): Option[dom.Element] =
    target match
      case el: dom.Element => Option(el.closest(selector))
      case _               => None

  private def pageElement: Option[dom.Element] =
    Option(dom.document.querySelector("[data-ve-page]"))

  /** Pointer position in page millimetres (trim origin). */
  private def toMm(page: dom.Element, clientX: Double, clientY: Double): Point =
    val rect             = page.getBoundingClientRect()
    val parts            = page.getAttribute("data-ve-page").split(' ').map(_.toDouble)
    val (bx, by, bw, bh) = (parts(0), parts(1), parts(2), parts(3))
    Point(
      bx + (clientX - rect.left) / math.max(1.0, rect.width) * bw,
      by + (clientY - rect.top) / math.max(1.0, rect.height) * bh
    )

  private def isEditable(target: dom.EventTarget): Boolean =
    target match
      case el: dom.HTMLElement =>
        val tag = el.tagName.toLowerCase
        tag == "input" || tag == "textarea" || tag == "select" || el.isContentEditable
      case _ => false

  /** Ends the edit of a panel input before the canvas changes the selection: the browser moves the focus only after
    * `pointerdown`, when the input's element is no longer the selected one.
    */
  private def commitFocusedInput(): Unit =
    dom.document.activeElement match
      case el: dom.HTMLElement if isEditable(el) => el.blur()
      case _                                     => ()

  private def editing(ctrl: EditorController): Boolean =
    dom.document.querySelector(".ve-workspace") != null && evalSync(ctrl.screen.get) == EditorScreen.Editing

  // ── Gesture state ────────────────────────────────────────────────────────

  private final case class Drag(pointerId: Double, saved: Map[String, Option[String]])
  private var drag: Option[Drag]                    = None
  private var pendingMove: Option[dom.PointerEvent] = None
  private var frameRequested                        = false

  /** Photo dragged from the Photos panel towards a frame on the canvas. */
  private final case class PhotoDrag(assetId: String, startX: Double, startY: Double, var moved: Boolean)
  private var photoDrag: Option[PhotoDrag] = None

  private def transformFor(p: GesturePreview): String =
    val s  = p.start
    val c  = p.current
    val sx = if s.width > 0 then c.width / s.width else 1.0
    val sy = if s.height > 0 then c.height / s.height else 1.0
    s"rotate(${c.rotation} ${c.centerX * U} ${c.centerY * U}) translate(${c.x * U} ${c.y * U}) scale($sx $sy) translate(${-s.x * U} ${-s.y * U})"

  private def elementNode(id: ElementId): Option[dom.Element] =
    pageElement.flatMap(p => Option(p.querySelector(s"""[data-ve-el="${id.value}"]""")))

  private def applyPreviews(previews: List[GesturePreview]): Unit =
    previews.foreach { p =>
      elementNode(p.id).foreach { node =>
        drag.foreach { d =>
          if !d.saved.contains(p.id.value) then
            drag = Some(d.copy(saved = d.saved + (p.id.value -> Option(node.getAttribute("transform")))))
        }
        node.setAttribute("transform", transformFor(p))
      }
    }

  /** Restores nodes the commit did not re-render (no-op gestures, locked elements). */
  private def scheduleRestore(saved: Map[String, Option[String]]): Unit =
    val nodes = saved.flatMap((id, orig) => elementNode(ElementId.unsafe(id)).map(_ -> orig))
    val _     = dom.window.setTimeout(
      () =>
        nodes.foreach { (node, orig) =>
          if node.isConnected then
            orig match
              case Some(t) => node.setAttribute("transform", t)
              case None    => node.removeAttribute("transform")
        },
      400
    )

  private def flushMove(): Unit =
    frameRequested = false
    for
      ev   <- pendingMove
      ctrl <- controller
      page <- pageElement
    do
      pendingMove = None
      val previews = evalSync(ctrl.pointerMove(toMm(page, ev.clientX, ev.clientY), ev.shiftKey, ev.altKey))
      applyPreviews(previews)

  // ── Photo import ─────────────────────────────────────────────────────────

  private val AcceptedTypes = Set("image/jpeg", "image/png", "image/webp", "image/svg+xml")

  private def isAccepted(file: dom.File): Boolean =
    AcceptedTypes.contains(file.`type`) || file.name.toLowerCase.endsWith(".svg")

  private def mimeOf(file: dom.File): String =
    if file.`type` != null && file.`type`.nonEmpty then file.`type`
    else if file.name.toLowerCase.endsWith(".svg") then "image/svg+xml"
    else "application/octet-stream"

  private def hex(buf: ArrayBuffer): String =
    val bytes = new Uint8Array(buf)
    val sb    = new StringBuilder(bytes.length * 2)
    var i     = 0
    while i < bytes.length do
      val b = bytes(i).toInt & 0xff
      sb.append("0123456789abcdef".charAt(b >>> 4)).append("0123456789abcdef".charAt(b & 0x0f))
      i += 1
    sb.toString

  private def sha256(file: dom.File): js.Promise[Option[String]] =
    val subtle = dom.window.asInstanceOf[js.Dynamic].crypto.selectDynamic("subtle")
    if js.isUndefined(subtle) || subtle == null then js.Promise.resolve[Option[String]](None)
    else
      file
        .asInstanceOf[js.Dynamic]
        .arrayBuffer()
        .asInstanceOf[js.Promise[ArrayBuffer]]
        .`then`[Option[String]]((buf: ArrayBuffer) =>
          subtle
            .digest("SHA-256", buf)
            .asInstanceOf[js.Promise[ArrayBuffer]]
            .`then`[Option[String]]((digest: ArrayBuffer) => Some(hex(digest)))
        )

  private def loadImage(url: String): js.Promise[dom.HTMLImageElement] =
    new js.Promise[dom.HTMLImageElement]((resolve, reject) => {
      val img = dom.document.createElement("img").asInstanceOf[dom.HTMLImageElement]
      img.onload = (_: dom.Event) => resolve(img)
      img.addEventListener("error", (_: dom.Event) => reject("decode failed"))
      img.src = url
    })

  private def measure(url: String): js.Promise[(Int, Int)] =
    loadImage(url).`then`[(Int, Int)] { img =>
      // SVGs without explicit width/height attributes may report 0; default to 1000×1000 so scaling works cleanly.
      val w = if img.naturalWidth > 0 then img.naturalWidth else 1000
      val h = if img.naturalHeight > 0 then img.naturalHeight else 1000
      (w, h)
    }

  /** Hashes, measures and stores each photo, then hands it to the controller (placing the first at `drop`). */
  def importFiles(files: Seq[dom.File], drop: Option[Point]): Unit =
    controller.foreach { ctrl =>
      files.filter(isAccepted).zipWithIndex.foreach { (file, idx) =>
        val mime = mimeOf(file)
        val fut  =
          for
            digest <- sha256(file).toFuture
            id = AssetId.unsafe(
              "img-" + digest
                .map(_.take(24))
                .getOrElse(s"${file.size.toLong}-${scala.util.Random.alphanumeric.take(10).mkString.toLowerCase}")
            )
            url = IndexedDbStores.objectUrl(id, file)
            dims <- measure(url).toFuture
            asset = ImageAsset(id, file.name, mime, dims._1, dims._2, file.size.toLong, digest, AssetStorage.DeviceOnly)
            _ <-
              (if IndexedDbStores.available then IndexedDbStores.putAsset(asset, file).toFuture.map(_ => ())
               else scala.concurrent.Future.unit)
          yield (asset, url)
        fut.foreach { (asset, url) =>
          EditorBridge.runAsync(
            ctrl
              .addPhoto(asset, url, if idx == 0 then drop else None) *> ctrl.retraceAutoContour(forceMask = true)
          )
        }
        fut.failed.foreach { err =>
          dom.console.error(s"Photo import failed: $err")
          EditorBridge.runAsync(ctrl.toastMessage("ve-toast-upload-failed"))
        }
      }
    }

  private def pickFiles(): Unit =
    val input = dom.document.createElement("input").asInstanceOf[dom.HTMLInputElement]
    input.`type` = "file"
    input.accept = "image/jpeg,image/png,image/webp,image/svg+xml,.svg"
    input.multiple = true
    input.onchange = (_: dom.Event) =>
      if input.files != null then importFiles((0 until input.files.length).map(input.files(_)), None)
    input.click()

  /** Browser [[PreviewRasterizer]] producing a low-resolution, trim-only PNG sample (max 960 px, no watermark,
    * no vector cut lines) for customer previews and order proofs.
    */
  val previewRasterizer: PreviewRasterizer = new PreviewRasterizer:
    def rasterizePreview(
        doc: DesignDocument,
        page: DesignPage,
        assetUrls: Map[AssetId, String],
        maxDimensionPx: Int
    ): UIO[Option[String]] =
      ZIO.fromFuture(_ => renderPreviewPng(doc, page, assetUrls, maxDimensionPx)).orDie

  private def renderPreviewPng(
      doc: DesignDocument,
      page: DesignPage,
      assetUrls: Map[AssetId, String],
      maxDimensionPx: Int
  ): scala.concurrent.Future[Option[String]] =
    val trim = doc.format.trimBox
    if trim.width <= 0 || trim.height <= 0 then scala.concurrent.Future.successful(None)
    else
      val scale  = maxDimensionPx.toDouble / math.max(trim.width, trim.height)
      val cw     = math.max(32, math.round(trim.width * scale).toInt)
      val ch     = math.max(32, math.round(trim.height * scale).toInt)
      val pxPerX = cw.toDouble / trim.width
      val pxPerY = ch.toDouble / trim.height

      val neededImages: List[(AssetId, String)] = page.elements
        .collect { case DesignElement(_, _, ElementContent.Image(Some(aid), _, _, _, _), _, _, _) => aid }
        .distinct
        .flatMap(aid => assetUrls.get(aid).map(aid -> _))
        .toList

      val loadedFuts = neededImages.map { case (aid, url) => loadImage(url).toFuture.map(aid -> _) }
      scala.concurrent.Future
        .sequence(loadedFuts)
        .map { loadedList =>
          val loaded = loadedList.toMap
          val canvas = dom.document.createElement("canvas").asInstanceOf[dom.HTMLCanvasElement]
          canvas.width = cw
          canvas.height = ch
          val ctx = canvas.getContext("2d").asInstanceOf[dom.CanvasRenderingContext2D]
          ctx.clearRect(0, 0, cw, ch)
          ctx.save()
          ctx.scale(pxPerX, pxPerY)
          // Fill page background
          page.background match
            case Fill.Solid(c) =>
              ctx.fillStyle = c.hex
              ctx.fillRect(0, 0, trim.width, trim.height)
            case Fill.Gradient(from, to, angleDeg) =>
              val rad = math.toRadians(angleDeg)
              val cx  = trim.width / 2
              val cy  = trim.height / 2
              val r   = math.hypot(trim.width, trim.height) / 2
              val g   = ctx.createLinearGradient(
                cx - math.cos(rad) * r,
                cy - math.sin(rad) * r,
                cx + math.cos(rad) * r,
                cy + math.sin(rad) * r
              )
              g.addColorStop(0.0, from.hex)
              g.addColorStop(1.0, to.hex)
              ctx.fillStyle = g
              ctx.fillRect(0, 0, trim.width, trim.height)
            case Fill.NoFill => ()
          page.elements.foreach(el => drawElementForPreview(ctx, doc, el, loaded))
          ctx.restore()
          Some(canvas.toDataURL("image/png"))
        }
        .recover { case err =>
          dom.console.warn(s"Preview PNG rasterization failed: $err")
          None
        }

  private def drawElementForPreview(
      ctx: dom.CanvasRenderingContext2D,
      doc: DesignDocument,
      el: DesignElement,
      images: Map[AssetId, dom.HTMLImageElement]
  ): Unit =
    if el.opacity <= 0.01 then return
    val fr = el.frame
    ctx.save()
    ctx.globalAlpha = math.max(0.0, math.min(1.0, el.opacity))
    if fr.rotation != 0.0 then
      ctx.translate(fr.centerX, fr.centerY)
      ctx.rotate(math.toRadians(fr.rotation))
      ctx.translate(-fr.centerX, -fr.centerY)
    el.content match
      case ElementContent.Image(Some(aid), crop, radius, stroke, _) =>
        for
          asset <- doc.asset(aid)
          img   <- images.get(aid)
        do
          ctx.save()
          clipRoundedRect(ctx, fr.x, fr.y, fr.width, fr.height, radius)
          val p = DesignGeometry.imagePlacement(fr, crop, asset.pixelWidth, asset.pixelHeight)
          ctx.drawImage(img, fr.x + p.x, fr.y + p.y, p.width, p.height)
          ctx.restore()
          stroke.foreach { s =>
            ctx.beginPath()
            traceRoundedRect(ctx, fr.x, fr.y, fr.width, fr.height, radius)
            ctx.strokeStyle = s.color.hex
            ctx.lineWidth = s.widthMm
            ctx.stroke()
          }
      case ElementContent.Shape(kind, fill, stroke, radius) =>
        val hasFill = fill != Fill.NoFill
        fill match
          case Fill.Solid(c)                     => ctx.fillStyle = c.hex
          case Fill.Gradient(from, to, angleDeg) =>
            val rad = math.toRadians(angleDeg)
            val r   = math.hypot(fr.width, fr.height) / 2
            val g   = ctx.createLinearGradient(
              fr.centerX - math.cos(rad) * r,
              fr.centerY - math.sin(rad) * r,
              fr.centerX + math.cos(rad) * r,
              fr.centerY + math.sin(rad) * r
            )
            g.addColorStop(0.0, from.hex)
            g.addColorStop(1.0, to.hex)
            ctx.fillStyle = g
          case Fill.NoFill => ()
        kind match
          case ShapeKind.Rectangle =>
            ctx.beginPath()
            traceRoundedRect(ctx, fr.x, fr.y, fr.width, fr.height, radius)
            if hasFill then ctx.fill()
            stroke.foreach { s => ctx.strokeStyle = s.color.hex; ctx.lineWidth = s.widthMm; ctx.stroke() }
          case ShapeKind.Ellipse =>
            ctx.beginPath()
            ctx.asInstanceOf[js.Dynamic].ellipse(fr.centerX, fr.centerY, fr.width / 2, fr.height / 2, 0, 0, math.Pi * 2)
            if hasFill then ctx.fill()
            stroke.foreach { s => ctx.strokeStyle = s.color.hex; ctx.lineWidth = s.widthMm; ctx.stroke() }
          case ShapeKind.Triangle =>
            ctx.beginPath()
            ctx.moveTo(fr.centerX, fr.y)
            ctx.lineTo(fr.x + fr.width, fr.y + fr.height)
            ctx.lineTo(fr.x, fr.y + fr.height)
            ctx.closePath()
            if hasFill then ctx.fill()
            stroke.foreach { s => ctx.strokeStyle = s.color.hex; ctx.lineWidth = s.widthMm; ctx.stroke() }
          case ShapeKind.Line =>
            ctx.beginPath()
            ctx.moveTo(fr.x, fr.centerY)
            ctx.lineTo(fr.x + fr.width, fr.centerY)
            ctx.strokeStyle = stroke.map(_.color.hex).getOrElse("#000000")
            ctx.lineWidth = stroke.map(_.widthMm).getOrElse(math.max(0.4, fr.height))
            ctx.stroke()
      case ElementContent.Clipart(art, color) =>
        ctx.save()
        ctx.translate(fr.x, fr.y)
        ctx.scale(fr.width / 100.0, fr.height / 100.0)
        ctx.fillStyle = color.hex
        val path2d = js.Dynamic.newInstance(js.Dynamic.global.Path2D)(Clipart.path(art))
        if Clipart.evenOdd(art) then ctx.asInstanceOf[js.Dynamic].fill(path2d, "evenodd")
        else ctx.asInstanceOf[js.Dynamic].fill(path2d)
        ctx.restore()
      case ElementContent.Text(text, style) if text.trim.nonEmpty =>
        val face   = FontCatalog.get(style.fontKey)
        val sizeMm = Units.ptToMm(style.sizePt)
        val weight = face.nearestWeight(style.weight)
        val italic = if style.italic && face.hasItalic then "italic " else ""
        ctx.fillStyle = style.color.hex
        ctx.font = s"$italic$weight ${sizeMm}px ${face.cssFamily}"
        ctx.textBaseline = "middle"
        val lines = (if style.uppercase then text.toUpperCase else text).split('\n').toVector
        val lh    = sizeMm * style.lineHeight
        val total = lines.size * lh
        val y0    = style.verticalAlign match
          case TextVAlign.Top    => fr.y + lh * 0.5
          case TextVAlign.Middle => fr.centerY - total * 0.5 + lh * 0.5
          case TextVAlign.Bottom => fr.y + fr.height - total + lh * 0.5
        val (tx, alignStr) = style.align match
          case TextHAlign.Center => (fr.centerX, "center")
          case TextHAlign.Right  => (fr.x + fr.width, "right")
          case _                 => (fr.x, "left")
        ctx.textAlign = alignStr
        lines.zipWithIndex.foreach { case (line, idx) =>
          ctx.fillText(line, tx, y0 + idx * lh, fr.width)
        }
      case ElementContent.Calendar(spec) =>
        ctx.fillStyle = spec.headerColor.hex
        ctx.font = s"600 ${math.max(2.4, fr.height * 0.08)}px sans-serif"
        ctx.fillText(s"${spec.month}/${spec.year}", fr.x + 2, fr.y + math.max(4.0, fr.height * 0.1))
      case _ => ()
    ctx.restore()

  // ── Canvas2D alpha mask extraction for AutoContour ───────────────────────

  private val MaxMaskDimPx: Int = 512

  /** Browser [[ContourExtractor]] using an offscreen Canvas2D to rasterize transparent PNG/WebP/SVG
    * images, vector shapes, clipart, and text into an [[AlphaMask]] for [[ContourTracer]].
    */
  val contourExtractor: ContourExtractor = new ContourExtractor:
    def extractMask(
        doc: DesignDocument,
        page: DesignPage,
        source: ContourSource,
        assetUrls: Map[AssetId, String],
        removeSolidBg: Boolean
    ): UIO[Option[AlphaMask]] =
      ZIO.fromFuture(_ => rasterizeMask(doc, page, source, assetUrls, removeSolidBg)).orDie

  private def rasterizeMask(
      doc: DesignDocument,
      page: DesignPage,
      source: ContourSource,
      assetUrls: Map[AssetId, String],
      removeSolidBg: Boolean
  ): scala.concurrent.Future[Option[AlphaMask]] =
    val trim    = doc.format.trimBox
    val targets = source match
      case ContourSource.WholePage    => page.elements
      case ContourSource.Element(eid) => page.element(eid).toVector
    if targets.isEmpty || trim.width <= 0 || trim.height <= 0 then scala.concurrent.Future.successful(None)
    else
      val scale  = MaxMaskDimPx.toDouble / math.max(trim.width, trim.height)
      val cw     = math.max(16, math.round(trim.width * scale).toInt)
      val ch     = math.max(16, math.round(trim.height * scale).toInt)
      val pxPerX = cw.toDouble / trim.width
      val pxPerY = ch.toDouble / trim.height

      val neededImages: List[(AssetId, String)] = targets
        .collect { case DesignElement(_, _, ElementContent.Image(Some(aid), _, _, _, _), _, _, _) =>
          aid
        }
        .distinct
        .flatMap(aid => assetUrls.get(aid).map(aid -> _))
        .toList

      val loadedFuts: List[scala.concurrent.Future[(AssetId, dom.HTMLImageElement)]] =
        neededImages.map { case (aid, url) => loadImage(url).toFuture.map(aid -> _) }

      scala.concurrent.Future
        .sequence(loadedFuts)
        .map { loadedList =>
          val loaded = loadedList.toMap
          val canvas = dom.document.createElement("canvas").asInstanceOf[dom.HTMLCanvasElement]
          canvas.width = cw
          canvas.height = ch
          val ctx = canvas.getContext("2d").asInstanceOf[dom.CanvasRenderingContext2D]
          ctx.clearRect(0, 0, cw, ch)
          ctx.save()
          ctx.scale(pxPerX, pxPerY)
          targets.foreach(el => drawElementForMask(ctx, doc, el, loaded))
          ctx.restore()

          val imgData = ctx.getImageData(0, 0, cw, ch)
          val rgba    = imgData.data
          val alpha   = new Array[Byte](cw * ch)
          var i       = 0
          while i < alpha.length do
            alpha(i) = rgba(i * 4 + 3).toByte
            i += 1

          if removeSolidBg then stripSolidCornerBackground(rgba, alpha, cw, ch, tolerance = 34)
          Some(AlphaMask(cw, ch, alpha, trim))
        }
        .recover { case err =>
          dom.console.warn(s"Contour mask extraction failed: $err")
          None
        }

  private def drawElementForMask(
      ctx: dom.CanvasRenderingContext2D,
      doc: DesignDocument,
      el: DesignElement,
      images: Map[AssetId, dom.HTMLImageElement]
  ): Unit =
    if el.opacity <= 0.01 then return
    val fr = el.frame
    ctx.save()
    if fr.rotation != 0.0 then
      ctx.translate(fr.centerX, fr.centerY)
      ctx.rotate(math.toRadians(fr.rotation))
      ctx.translate(-fr.centerX, -fr.centerY)
    el.content match
      case ElementContent.Image(Some(aid), crop, radius, _, _) =>
        for
          asset <- doc.asset(aid)
          img   <- images.get(aid)
        do
          ctx.save()
          clipRoundedRect(ctx, fr.x, fr.y, fr.width, fr.height, radius)
          val p = DesignGeometry.imagePlacement(fr, crop, asset.pixelWidth, asset.pixelHeight)
          ctx.drawImage(img, fr.x + p.x, fr.y + p.y, p.width, p.height)
          ctx.restore()
      case ElementContent.Shape(kind, fill, stroke, radius) =>
        ctx.fillStyle = "#000000"
        ctx.strokeStyle = "#000000"
        val hasFill = fill != Fill.NoFill
        kind match
          case ShapeKind.Rectangle =>
            ctx.beginPath()
            traceRoundedRect(ctx, fr.x, fr.y, fr.width, fr.height, radius)
            if hasFill then ctx.fill()
            stroke.foreach { s => ctx.lineWidth = s.widthMm; ctx.stroke() }
          case ShapeKind.Ellipse =>
            ctx.beginPath()
            ctx.asInstanceOf[js.Dynamic].ellipse(fr.centerX, fr.centerY, fr.width / 2, fr.height / 2, 0, 0, math.Pi * 2)
            if hasFill then ctx.fill()
            stroke.foreach { s => ctx.lineWidth = s.widthMm; ctx.stroke() }
          case ShapeKind.Triangle =>
            ctx.beginPath()
            ctx.moveTo(fr.centerX, fr.y)
            ctx.lineTo(fr.x + fr.width, fr.y + fr.height)
            ctx.lineTo(fr.x, fr.y + fr.height)
            ctx.closePath()
            if hasFill then ctx.fill()
            stroke.foreach { s => ctx.lineWidth = s.widthMm; ctx.stroke() }
          case ShapeKind.Line =>
            ctx.beginPath()
            ctx.moveTo(fr.x, fr.centerY)
            ctx.lineTo(fr.x + fr.width, fr.centerY)
            ctx.lineWidth = stroke.map(_.widthMm).getOrElse(math.max(0.4, fr.height))
            ctx.stroke()
      case ElementContent.Clipart(art, _) =>
        ctx.save()
        ctx.translate(fr.x, fr.y)
        ctx.scale(fr.width / 100.0, fr.height / 100.0)
        ctx.fillStyle = "#000000"
        val path2d = js.Dynamic.newInstance(js.Dynamic.global.Path2D)(Clipart.path(art))
        if Clipart.evenOdd(art) then ctx.asInstanceOf[js.Dynamic].fill(path2d, "evenodd")
        else ctx.asInstanceOf[js.Dynamic].fill(path2d)
        ctx.restore()
      case ElementContent.Text(text, style) if text.trim.nonEmpty =>
        val face   = FontCatalog.get(style.fontKey)
        val sizeMm = Units.ptToMm(style.sizePt)
        val weight = face.nearestWeight(style.weight)
        val italic = if style.italic && face.hasItalic then "italic " else ""
        ctx.fillStyle = "#000000"
        ctx.font = s"$italic$weight ${sizeMm}px ${face.cssFamily}"
        ctx.textBaseline = "middle"
        val lines = (if style.uppercase then text.toUpperCase else text).split('\n').toVector
        val lh    = sizeMm * style.lineHeight
        val total = lines.size * lh
        val y0    = style.verticalAlign match
          case TextVAlign.Top    => fr.y + lh * 0.5
          case TextVAlign.Middle => fr.centerY - total * 0.5 + lh * 0.5
          case TextVAlign.Bottom => fr.y + fr.height - total + lh * 0.5
        val (tx, alignStr) = style.align match
          case TextHAlign.Center => (fr.centerX, "center")
          case TextHAlign.Right  => (fr.x + fr.width, "right")
          case _                 => (fr.x, "left")
        ctx.textAlign = alignStr
        lines.zipWithIndex.foreach { case (line, idx) =>
          ctx.fillText(line, tx, y0 + idx * lh, fr.width)
        }
      case ElementContent.Calendar(_) =>
        ctx.fillStyle = "#000000"
        ctx.fillRect(fr.x, fr.y, fr.width, fr.height)
      case _ => ()
    ctx.restore()

  private def traceRoundedRect(
      ctx: dom.CanvasRenderingContext2D,
      x: Double,
      y: Double,
      w: Double,
      h: Double,
      radius: Double
  ): Unit =
    val r = math.max(0.0, math.min(radius, math.min(w, h) / 2.0))
    if r <= 1e-4 then ctx.rect(x, y, w, h)
    else
      ctx.moveTo(x + r, y)
      ctx.lineTo(x + w - r, y)
      ctx.quadraticCurveTo(x + w, y, x + w, y + r)
      ctx.lineTo(x + w, y + h - r)
      ctx.quadraticCurveTo(x + w, y + h, x + w - r, y + h)
      ctx.lineTo(x + r, y + h)
      ctx.quadraticCurveTo(x, y + h, x, y + h - r)
      ctx.lineTo(x, y + r)
      ctx.quadraticCurveTo(x, y, x + r, y)
      ctx.closePath()

  private def clipRoundedRect(
      ctx: dom.CanvasRenderingContext2D,
      x: Double,
      y: Double,
      w: Double,
      h: Double,
      radius: Double
  ): Unit =
    ctx.beginPath()
    traceRoundedRect(ctx, x, y, w, h, radius)
    ctx.clip()

  /** Deterministic corner flood-fill that knocks out connected solid-colour backgrounds (e.g. white JPG logos). */
  private def stripSolidCornerBackground(
      rgba: scala.scalajs.js.typedarray.Uint8ClampedArray,
      alpha: Array[Byte],
      w: Int,
      h: Int,
      tolerance: Int
  ): Unit =
    val corners = Array(0, w - 1, (h - 1) * w, h * w - 1)
    val tol2    = tolerance * tolerance * 3
    val visited = new Array[Boolean](w * h)
    val queue   = new Array[Int](w * h)

    corners.foreach { startIdx =>
      if !visited(startIdx) && (alpha(startIdx) & 0xff) >= 16 then
        val sr = rgba(startIdx * 4)
        val sg = rgba(startIdx * 4 + 1)
        val sb = rgba(startIdx * 4 + 2)
        // Only treat light/neutral or uniform edge pixels as removable background.
        var head = 0
        var tail = 0
        visited(startIdx) = true
        queue(tail) = startIdx
        tail += 1
        while head < tail do
          val idx = queue(head)
          head += 1
          alpha(idx) = 0.toByte
          val x                                          = idx % w
          val y                                          = idx / w
          inline def tryNeighbor(nx: Int, ny: Int): Unit =
            val ni = ny * w + nx
            if !visited(ni) && (alpha(ni) & 0xff) >= 16 then
              val dr = rgba(ni * 4) - sr
              val dg = rgba(ni * 4 + 1) - sg
              val db = rgba(ni * 4 + 2) - sb
              if dr * dr + dg * dg + db * db <= tol2 then
                visited(ni) = true
                queue(tail) = ni
                tail += 1
          if x > 0 then tryNeighbor(x - 1, y)
          if x + 1 < w then tryNeighbor(x + 1, y)
          if y > 0 then tryNeighbor(x, y - 1)
          if y + 1 < h then tryNeighbor(x, y + 1)
    }

  // ── Listener installation ────────────────────────────────────────────────

  def install(): Unit =
    if !installed then
      installed = true

      dom.document.addEventListener(
        "pointerdown",
        (ev: dom.PointerEvent) =>
          for ctrl <- controller if ev.button == 0 do
            closest(ev.target, "[data-ve-photo]") match
              case Some(photo) if closest(ev.target, "[data-ve-canvas]").isEmpty =>
                photoDrag = Some(PhotoDrag(photo.getAttribute("data-ve-photo"), ev.clientX, ev.clientY, moved = false))
              case _ =>
                if closest(ev.target, "[data-ve-canvas]").isDefined then
                  pageElement.foreach { page =>
                    val point  = toMm(page, ev.clientX, ev.clientY)
                    val target = closest(ev.target, "[data-ve-handle]") match
                      case Some(h) =>
                        val code = h.getAttribute("data-ve-handle")
                        if code == "rotate" then Some(CanvasTarget.RotateHandle)
                        else Handle.fromCode(code).map(CanvasTarget.ResizeHandle(_))
                      case None =>
                        closest(ev.target, "[data-ve-el]") match
                          case Some(el) => Some(CanvasTarget.Element(ElementId.unsafe(el.getAttribute("data-ve-el"))))
                          case None     => Some(CanvasTarget.Background)
                    target.foreach { t =>
                      commitFocusedInput()
                      evalSync(ctrl.pointerDown(t, point, ev.shiftKey))
                      if evalSync(ctrl.gestureActive) then
                        drag = Some(Drag(ev.pointerId, Map.empty))
                        ev.preventDefault()
                    }
                  }
      )

      dom.window.addEventListener(
        "pointermove",
        (ev: dom.PointerEvent) =>
          if drag.exists(_.pointerId == ev.pointerId) then
            pendingMove = Some(ev)
            if !frameRequested then
              frameRequested = true
              val _ = dom.window.requestAnimationFrame((_: Double) => flushMove())
          photoDrag.foreach { pd =>
            if !pd.moved && math.abs(ev.clientX - pd.startX) + math.abs(ev.clientY - pd.startY) > 6 then
              pd.moved = true
              dom.document.body.style.cursor = "copy"
          }
      )

      val finish: js.Function1[dom.PointerEvent, Unit] = (ev: dom.PointerEvent) =>
        drag.filter(_.pointerId == ev.pointerId).foreach { d =>
          drag = None
          pendingMove = None
          for
            ctrl <- controller
            page <- pageElement
          do
            if ev.`type` == "pointercancel" then evalSync(ctrl.pointerCancel)
            else evalSync(ctrl.pointerUp(toMm(page, ev.clientX, ev.clientY), ev.shiftKey, ev.altKey))
          scheduleRestore(d.saved)
        }
        photoDrag.foreach { pd =>
          photoDrag = None
          dom.document.body.style.cursor = ""
          if pd.moved && ev.`type` == "pointerup" then
            val over = dom.document.elementFromPoint(ev.clientX, ev.clientY)
            for
              ctrl <- controller
              page <- pageElement
              if over != null && over.closest("[data-ve-canvas]") != null
            do
              EditorBridge.runAsync(
                ctrl.placePhoto(AssetId.unsafe(pd.assetId), Some(toMm(page, ev.clientX, ev.clientY)))
              )
        }
      dom.window.addEventListener("pointerup", finish)
      dom.window.addEventListener("pointercancel", finish)

      dom.document.addEventListener(
        "keydown",
        (ev: dom.KeyboardEvent) =>
          for ctrl <- controller if editing(ctrl) && !isEditable(ev.target) do
            EditorShortcuts.resolve(ev.key, ev.ctrlKey || ev.metaKey, ev.shiftKey, ev.altKey).foreach { cmd =>
              ev.preventDefault()
              EditorBridge.runAsync(ctrl.run(cmd))
            }
      )

      dom.document.addEventListener(
        "wheel",
        (
            (ev: dom.WheelEvent) =>
              if (ev.ctrlKey || ev.metaKey) && closest(ev.target, "[data-ve-canvas]").isDefined then
                controller.foreach { ctrl =>
                  ev.preventDefault()
                  evalSync(ctrl.zoomBy(if ev.deltaY < 0 then 1.1 else 1 / 1.1))
                }
        ): js.Function1[dom.WheelEvent, Unit],
        js.Dynamic.literal(passive = false).asInstanceOf[dom.EventListenerOptions]
      )

      dom.document.addEventListener(
        "dblclick",
        (ev: dom.MouseEvent) =>
          if closest(ev.target, "[data-ve-canvas]").isDefined && closest(ev.target, "[data-ve-el]").isDefined then
            val _ = dom.window.setTimeout(
              () =>
                Option(dom.document.querySelector("[data-ve-text-input]")).foreach { el =>
                  val ta = el.asInstanceOf[dom.HTMLTextAreaElement]
                  ta.focus()
                  ta.select()
                },
              80
            )
      )

      dom.document.addEventListener(
        "click",
        (ev: dom.MouseEvent) =>
          if controller.isDefined then
            if closest(ev.target, "[data-ve-upload]").isDefined then pickFiles()
            if closest(ev.target, "[data-ve-download-preview]").isDefined then
              controller.foreach { ctrl =>
                val d    = evalSync(ctrl.doc.get)
                val urls = evalSync(ctrl.assetUrls.get)
                val name = evalSync(ctrl.session.get).map(_.name).getOrElse("design")
                val safe = name.trim.replaceAll("[^A-Za-z0-9._-]+", "-").stripPrefix("-").stripSuffix("-").take(48)
                val file = s"${if safe.isEmpty then "design" else safe}-preview.png"
                renderPreviewPng(d, d.pages.head, urls, maxDimensionPx = 960).foreach {
                  case Some(dataUrl) =>
                    val a = dom.document.createElement("a").asInstanceOf[dom.HTMLAnchorElement]
                    a.href = dataUrl
                    a.setAttribute("download", file)
                    dom.document.body.appendChild(a)
                    a.click()
                    dom.document.body.removeChild(a)
                  case None => ()
                }
              }
            closest(ev.target, "[data-ve-download]").foreach { btn =>
              val a = dom.document.createElement("a").asInstanceOf[dom.HTMLAnchorElement]
              a.href = btn.getAttribute("data-ve-download")
              a.setAttribute("download", Option(btn.getAttribute("data-ve-download-name")).getOrElse("design.svg"))
              dom.document.body.appendChild(a)
              a.click()
              dom.document.body.removeChild(a)
            }
      )

      val allowDrop: js.Function1[dom.DragEvent, Unit] = (ev: dom.DragEvent) =>
        if controller.isDefined && closest(ev.target, ".ve-root").isDefined then ev.preventDefault()
      dom.document.addEventListener("dragover", allowDrop)
      dom.document.addEventListener("dragenter", allowDrop)
      dom.document.addEventListener(
        "drop",
        (ev: dom.DragEvent) =>
          if controller.isDefined && closest(ev.target, ".ve-root").isDefined then
            ev.preventDefault()
            val files = ev.dataTransfer.files
            if files != null && files.length > 0 then
              val point =
                if closest(ev.target, "[data-ve-canvas]").isDefined then
                  pageElement.map(p => toMm(p, ev.clientX, ev.clientY))
                else None
              importFiles((0 until files.length).map(files(_)), point)
      )

      // Viewport size drives "zoom to fit" (the canvas element is re-created when screens switch).
      var lastSize = (0.0, 0.0)
      val _        = dom.window.setInterval(
        () =>
          for
            ctrl   <- controller
            canvas <- Option(dom.document.querySelector("[data-ve-canvas]"))
          do
            val size = (canvas.clientWidth.toDouble, canvas.clientHeight.toDouble)
            if size != lastSize && size._1 > 0 && size._2 > 0 then
              lastSize = size
              evalSync(ctrl.setViewport(size._1, size._2))
        ,
        300
      )
