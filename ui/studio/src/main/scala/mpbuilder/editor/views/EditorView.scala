package mpbuilder.editor.views

import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.ui.kit.dsl.{combineLatest, mapDistinct}
import mpbuilder.ui.kit.reactive.*

import mpbuilder.design.*
import mpbuilder.editor.*
import mpbuilder.editor.views.EditorWidgets.*
import mpbuilder.shared.Language
import mpbuilder.ui.kit.components.Icons
import mpbuilder.ui.kit.components.Icons.Icon

/** The editing workspace: top bar, tool rail + panel, canvas, inspector and page strip. */
object EditorView:

  def render(ctrl: EditorController): Node =
    div(
      cls := "ve-workspace",
      topBar(ctrl),
      div(
        cls := "ve-body",
        SidePanels.rail(ctrl),
        SidePanels.panel(ctrl),
        div(cls := "ve-stage", CanvasView.render(ctrl), pageStrip(ctrl)),
        InspectorView.render(ctrl)
      ),
      reviewDialog(ctrl)
    )

  // ── Top bar ──────────────────────────────────────────────────────────────

  private def topBar(ctrl: EditorController): Node =
    headerTag(
      cls := "ve-topbar",
      button(
        cls := "mp-btn mp-btn-ghost mp-btn-sm ve-back",
        onClick.run(if ctrl.host.onClose.isDefined then ctrl.close else ctrl.goHome),
        Icons(Icon.ArrowLeft, 16),
        span(
          cls := "ve-hide-sm",
          child.text <-- ctrl.i18n.t(if ctrl.host.onClose.isDefined then "ve-back-to-shop" else "ve-my-designs")
        )
      ),
      child <-- ctrl.session.map({
        case None    => (emptyNode: Node)
        case Some(s) =>
          input(
            cls        := "ve-name-input",
            aria.label := "Design name",
            value      := s.name,
            onChange.mapToValue.runWith(v => ctrl.rename(v))
          )
      }),
      saveIndicator(ctrl),
      uploadIndicator(ctrl),
      child <-- ctrl.doc
        .combineLatest(ctrl.language)
        .map({ case (d, lang) =>
          span(
            cls := "ve-format-chip ve-hide-md",
            s"${DesignPresets.kindLabel(d.product.kind)(lang)} · ${fmt(d.format.trimWidthMm)} × ${fmt(d.format.trimHeightMm)} mm"
          )
        }),
      div(cls := "ve-topbar-spacer"),
      child <-- ctrl.canUndo
        .combineLatest(ctrl.canRedo)
        .map({ case (u, r) =>
          div(
            cls := "ve-row ve-row-tight",
            toolButton(Icon.ArrowLeft, "Undo (Ctrl+Z)", ctrl.undo, disabled = !u),
            toolButton(Icon.ArrowRight, "Redo (Ctrl+Shift+Z)", ctrl.redo, disabled = !r)
          )
        }),
      child <-- ctrl.zoom
        .combineLatest(ctrl.zoomMode)
        .map({ case (z, mode) =>
          div(
            cls := "ve-zoom ve-hide-sm",
            toolButton(Icon.Minus, "Zoom out", ctrl.zoomBy(1 / 1.2)),
            button(
              cls := (if mode == ZoomMode.Fit then "ve-zoom-value ve-zoom-fit" else "ve-zoom-value"),
              onClick.run(ctrl.applyFit),
              s"${math.round(z / 3.7795 * 100)} %"
            ),
            toolButton(Icon.Plus, "Zoom in", ctrl.zoomBy(1.2))
          )
        }),
      child <-- ctrl.showGuides.map({ g =>
        iconToggle(Icon.Ruler, "Guides", g, ctrl.showGuides.set(!g))
      }),
      button(
        cls := "mp-btn mp-btn-primary ve-done",
        onClick.run(ctrl.openReview),
        Icons(Icon.Check, 16),
        span(child.text <-- ctrl.i18n.t(if ctrl.host.onComplete.isDefined then ctrl.host.completeLabelKey
        else "ve-preview"))
      )
    )

  private def saveIndicator(ctrl: EditorController): Node =
    div(
      display.contents,
      child <-- ctrl.saveStatus.map({
        case SaveStatus.Idle  => emptyNode
        case SaveStatus.Dirty =>
          span(cls := "ve-status ve-status-dirty ve-hide-sm", child.text <-- ctrl.i18n.t("ve-status-unsaved"))
        case SaveStatus.Saving =>
          span(cls := "ve-status ve-status-saving ve-hide-sm", child.text <-- ctrl.i18n.t("ve-status-saving"))
        case SaveStatus.Saved =>
          span(
            cls := "ve-status ve-status-saved ve-hide-sm",
            Icons(Icon.Check, 13),
            span(child.text <-- ctrl.i18n.t("ve-status-saved"))
          )
        case SaveStatus.Failed(_) =>
          span(cls := "ve-status ve-status-failed", child.text <-- ctrl.i18n.t("ve-status-failed"))
      })
    )

  private def uploadIndicator(ctrl: EditorController): Node =
    div(
      display.contents,
      child <-- ctrl.uploadStatus.map({
        case AssetUploadStatus.Idle                   => emptyNode
        case AssetUploadStatus.Uploading(done, total) =>
          span(
            cls := "ve-status ve-status-saving ve-hide-sm",
            child.text <-- ctrl.i18n.t("ve-photos-uploading", Map("done" -> done.toString, "total" -> total.toString))
          )
        case AssetUploadStatus.Synced =>
          span(
            cls := "ve-status ve-status-saved ve-hide-sm",
            Icons(Icon.Check, 13),
            span(child.text <-- ctrl.i18n.t("ve-photos-synced"))
          )
        case AssetUploadStatus.Failed(count) =>
          button(
            cls := "ve-status ve-status-failed",
            onClick.run(ctrl.retryFailedAssetUploads),
            child.text <-- ctrl.i18n.t("ve-photos-failed", Map("count" -> count.toString))
          )
      })
    )

  // ── Page strip ───────────────────────────────────────────────────────────

  private def pageStrip(ctrl: EditorController): Node =
    div(
      cls := "ve-pagestrip",
      child <-- ctrl.doc
        .combineLatest(ctrl.pageId)
        .combineLatest(ctrl.assetUrls)
        .combineLatest(ctrl.language)
        .map({ case (((d, pid), urls), lang) =>
          div(
            cls := "ve-thumbs",
            d.pages.toList.map { page =>
              val active = page.id == pid
              button(
                cls        := (if active then "ve-thumb ve-thumb-active" else "ve-thumb"),
                aria.label := DesignSvg.pageLabel(d, page, lang),
                onClick.run(ctrl.selectPage(page.id)),
                div(
                  cls       := "ve-art ve-thumb-art",
                  width     := s"${(66 * d.format.trimWidthMm / d.format.trimHeightMm)}px",
                  innerHtml := (
                    DesignSvg.renderPage(
                      d,
                      page,
                      RenderOptions(urls.get, RenderMode.Preview, s"th-${page.id.value}", clipToTrim = true)
                    )
                  )
                ),
                span(cls := "ve-thumb-label", DesignSvg.pageLabel(d, page, lang))
              )
            }
          )
        }),
      child <-- ctrl.doc.map({ d =>
        val policy = d.pagePolicy
        if policy.isFixed then (emptyNode: Node)
        else
          div(
            cls := "ve-page-actions",
            toolButton(Icon.Plus, "Add page", ctrl.addPage, disabled = !policy.canAdd(d.pages.size)),
            if policy.step == 1 then
              toolButton(Icon.Copy, "Duplicate page", ctrl.duplicatePage, disabled = !policy.canAdd(d.pages.size))
            else emptyNode,
            if policy.step == 1 then toolButton(Icon.ChevronLeft, "Move page left", ctrl.movePage(-1)) else emptyNode,
            if policy.step == 1 then toolButton(Icon.ChevronRight, "Move page right", ctrl.movePage(1)) else emptyNode,
            toolButton(Icon.Trash, "Delete page", ctrl.removePage, disabled = !policy.canRemove(d.pages.size))
          )
      })
    )

  // ── Review ("proof") dialog ──────────────────────────────────────────────

  private def reviewDialog(ctrl: EditorController): Node =
    div(
      display.contents,
      child <-- ctrl.reviewOpen.map({
        case false => (emptyNode: Node)
        case true  =>
          div(
            display.contents,
            child <-- ctrl.doc
              .combineLatest(ctrl.assetUrls)
              .combineLatest(ctrl.language)
              .map({ case ((d, urls), lang) =>
                val issues = DesignPreflight.check(d)
                val errors = issues.count(_.severity == IssueSeverity.Error)
                val warns  = issues.count(_.severity == IssueSeverity.Warning)
                div(
                  cls := "mp-modal-backdrop ve-review-backdrop",
                  div(
                    cls                := "mp-modal ve-review",
                    role               := "dialog",
                    attr("aria-modal") := "true",
                    div(
                      cls := "ve-review-head",
                      h2(cls := "ve-review-title", child.text <-- ctrl.i18n.t("ve-review-title")),
                      button(
                        cls        := "mp-icon-btn mp-icon-btn-sm",
                        aria.label := "Close",
                        onClick.run(ctrl.reviewOpen.set(false)),
                        Icons(Icon.Close, 16)
                      )
                    ),
                    p(cls := "ve-hint", child.text <-- ctrl.i18n.t("ve-review-subtitle")),
                    div(
                      cls := "ve-review-pages",
                      d.pages.toList.map { page =>
                        div(
                          cls := "ve-review-page",
                          pageArt(
                            DesignSvg.renderPage(
                              d,
                              page,
                              RenderOptions(urls.get, RenderMode.Preview, s"rv-${page.id.value}", clipToTrim = true)
                            ),
                            "ve-review-art"
                          ),
                          span(cls := "ve-thumb-label", DesignSvg.pageLabel(d, page, lang))
                        )
                      }
                    ),
                    if errors + warns == 0 then
                      div(
                        cls := "ve-check ve-check-ok",
                        Icons(Icon.CheckCircle, 16),
                        span(child.text <-- ctrl.i18n.t("ve-checks-ok"))
                      )
                    else InspectorView.checksPanel(ctrl, d, lang),
                    p(cls := "ve-hint", child.text <-- ctrl.i18n.t("ve-review-colour-note")),
                    div(
                      cls := "ve-review-actions",
                      button(
                        cls                             := "mp-btn mp-btn-secondary",
                        dataAttr("ve-download-preview") := "1",
                        Icons(Icon.Download, 15),
                        span(child.text <-- ctrl.i18n.t("ve-review-download"))
                      ),
                      div(cls := "ve-topbar-spacer"),
                      button(
                        cls := "mp-btn mp-btn-secondary",
                        onClick.run(ctrl.reviewOpen.set(false)),
                        child.text <-- ctrl.i18n.t("ve-review-back")
                      ),
                      if ctrl.host.onComplete.isDefined then
                        button(
                          cls := "mp-btn mp-btn-primary",
                          onClick.run(ctrl.complete),
                          Icons(Icon.Check, 16),
                          span(child.text <-- ctrl.i18n.t(if errors > 0 then "ve-review-confirm-anyway"
                          else ctrl.host.completeLabelKey))
                        )
                      else emptyNode
                    )
                  )
                )
              })
          )
      })
    )
