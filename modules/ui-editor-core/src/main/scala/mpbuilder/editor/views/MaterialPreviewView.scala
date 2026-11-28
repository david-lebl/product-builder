package mpbuilder.editor.views

import kyo.*
import kyo.UI.*
import mpbuilder.design.*
import mpbuilder.editor.*
import mpbuilder.ui.components.Icons
import mpbuilder.ui.components.Icons.Icon

/** Interactive 3D tilt & substrate material preview stage (pure CSS + SVG, zero external JS deps).
  *
  * Pointer movement on `[data-ve-tilt-stage]` is tracked by `BrowserEditor`, updating `--rx`, `--ry`,
  * `--glint-x`, and `--glint-y` CSS custom properties at 60 fps to drive 3D perspective tilt, holographic
  * diffraction shift, metallic specular sweeps, and directional drop shadows.
  */
object MaterialPreviewView:

  val materials: List[(StickerMaterial, String)] = List(
    StickerMaterial.WhiteGloss     -> "ve-mat-white-gloss",
    StickerMaterial.WhiteMatte     -> "ve-mat-white-matte",
    StickerMaterial.Clear          -> "ve-mat-clear",
    StickerMaterial.Holographic    -> "ve-mat-holographic",
    StickerMaterial.MetallicSilver -> "ve-mat-silver",
    StickerMaterial.MetallicGold   -> "ve-mat-gold",
    StickerMaterial.Glitter        -> "ve-mat-glitter",
    StickerMaterial.Kraft          -> "ve-mat-kraft",
  )

  val backdrops: List[(PreviewBackdrop, String)] = List(
    PreviewBackdrop.Studio           -> "ve-bg-studio-lbl",
    PreviewBackdrop.TransparencyGrid -> "ve-bg-grid-lbl",
    PreviewBackdrop.DarkLaptop       -> "ve-bg-laptop-lbl",
    PreviewBackdrop.LightWall        -> "ve-bg-wall-lbl",
    PreviewBackdrop.Bottle           -> "ve-bg-bottle-lbl",
  )

  def render(ctrl: EditorController): UI =
    val state = ctrl.doc
      .combineLatest(ctrl.pageId)
      .combineLatest(ctrl.assetUrls)
      .combineLatest(ctrl.materialPreview)

    state.render { case (((d, pid), urls), mp) =>
      val page        = d.page(pid).getOrElse(d.pages.head)
      val previewPage = adjustPageForMaterial(d, page, mp)
      val svg         = DesignSvg.renderPage(d, previewPage, RenderOptions(urls.get, RenderMode.Preview, idPrefix = "m3d", clipToTrim = true))
      val vb          = DesignSvg.viewBox(d.format, clipToTrim = true)
      val aspect      = if vb.height > 0 then vb.width / vb.height else 1.0
      val cardW       = math.min(420.0, math.max(220.0, 340.0 * math.min(1.3, aspect)))
      val cardH       = cardW / math.max(0.3, aspect)
      val inkClass    = if mp.material.supportsWhiteUnderprint && !mp.whiteUnderprint then "ve-mat-no-white" else "ve-mat-with-white"
      val maskUrl     = DesignSvg.svgDataUrl(cutOverlaySvg(d.format, vb))
      val maskStyle   = s"-webkit-mask-image:url('$maskUrl');mask-image:url('$maskUrl');-webkit-mask-size:100% 100%;mask-size:100% 100%;-webkit-mask-repeat:no-repeat;mask-repeat:no-repeat"

      div.cssClass(s"ve-stage-3d ${mp.backdrop.cssClass}")(
        div.cssClass("ve-3d-bar")(
          button.cssClass("mp-btn mp-btn-secondary mp-btn-sm").onClick(ctrl.set3DPreview(false))(
            Icons(Icon.ArrowLeft, 14),
            span(ctrl.i18n.t("ve-3d-back")),
          ),
          div.cssClass("ve-3d-pills")(
            backdrops.map { case (bg, key) =>
              val active = mp.backdrop == bg
              button
                .cssClass(if active then "ve-chip ve-chip-active" else "ve-chip")
                .onClick(ctrl.setBackdrop(bg))(ctrl.i18n.t(key))
            }*
          ),
        ),
        div
          .cssClass("ve-tilt-viewport")
          .data(EditorBridge.TiltStageAttr, "true")(
            div
              .cssClass(s"ve-tilt-card ${mp.material.cssClass} $inkClass")
              .style(Style.width(cardW.px).height(cardH.px))(
                UI.rawHtml(s"""<div class="ve-tilt-base" style="$maskStyle"></div>"""),
                div.cssClass("ve-tilt-art")(UI.rawHtml(svg)),
                UI.rawHtml(s"""<div class="ve-tilt-sheen" style="$maskStyle"></div>"""),
              )
          ),
        div.cssClass("ve-3d-footer")(
          div.cssClass("ve-mat-strip")(
            materials.map { case (m, key) =>
              val active = mp.material == m
              button
                .cssClass(if active then "ve-mat-pill ve-mat-pill-active" else "ve-mat-pill")
                .onClick(ctrl.setMaterial(m))(
                  span.cssClass(s"ve-mat-dot ${m.cssClass}"),
                  span(ctrl.i18n.t(key)),
                )
            }*
          ),
          if mp.material.supportsWhiteUnderprint then
            div.cssClass("ve-row ve-row-tight")(
              button
                .cssClass(if mp.whiteUnderprint then "ve-chip ve-chip-active" else "ve-chip")
                .onClick(ctrl.setWhiteUnderprint(!mp.whiteUnderprint))(
                  Icons(Icon.Layers, 13),
                  span(ctrl.i18n.t("ve-mat-white-ink")),
                )
            )
          else UI.empty,
          p(ctrl.i18n.t("ve-3d-hint")).cssClass("ve-hint ve-3d-hint"),
        ),
      )
    }

  /** Renders a compact material-styled preview thumbnail (used in the Review dialog). */
  def renderProofCard(doc: DesignDocument, page: DesignPage, urls: Map[AssetId, String], mp: MaterialPreviewState, idPrefix: String): UI =
    val previewPage = adjustPageForMaterial(doc, page, mp)
    val svg         = DesignSvg.renderPage(doc, previewPage, RenderOptions(urls.get, RenderMode.Preview, idPrefix = idPrefix, clipToTrim = true))
    val inkClass    = if mp.material.supportsWhiteUnderprint && !mp.whiteUnderprint then "ve-mat-no-white" else "ve-mat-with-white"
    div.cssClass(s"ve-art ve-review-art ve-proof-mat ${mp.material.cssClass} $inkClass ${mp.backdrop.cssClass}")(
      UI.rawHtml(svg),
      div.cssClass("ve-proof-sheen"),
    )

  /** On clear / holographic / metallic / kraft substrates with `BorderFill.Material`, drops the default
    * plain white page background during preview so the substrate itself shows through around artwork.
    */
  private[editor] def adjustPageForMaterial(doc: DesignDocument, page: DesignPage, mp: MaterialPreviewState): DesignPage =
    val materialShowsThrough =
      mp.material != StickerMaterial.WhiteGloss &&
        mp.material != StickerMaterial.WhiteMatte &&
        doc.format.cut.forall(_.borderFill == BorderFill.Material) &&
        page.background == Fill.Solid(DesignColor.White)
    if materialShowsThrough then page.copy(background = Fill.NoFill) else page

  /** Emits an SVG mask matching the sticker cut contour (or trim rect) so material base & sheen layers
    * follow the exact die-cut silhouette cleanly.
    */
  private def cutOverlaySvg(format: DesignFormat, vb: Rect): String =
    val U = DesignSvg.U
    def u(mm: Double): String =
      val r = math.round(mm * U * 1000.0) / 1000.0
      if r == r.toLong.toDouble then r.toLong.toString else r.toString
    val shapeMarkup = CutGeometry.resolvePath(format).filter(_.nonEmpty) match
      case Some(path) =>
        val d = CutGeometry.toSvgPathD(path, U)
        s"""<path d="$d" fill="#000000" fill-rule="evenodd"/>"""
      case None =>
        val t = format.trimBox
        s"""<rect x="${u(t.x)}" y="${u(t.y)}" width="${u(t.width)}" height="${u(t.height)}" fill="#000000"/>"""
    s"""<svg xmlns="http://www.w3.org/2000/svg" viewBox="${u(vb.x)} ${u(vb.y)} ${u(vb.width)} ${u(vb.height)}" preserveAspectRatio="xMidYMid meet">$shapeMarkup</svg>"""
