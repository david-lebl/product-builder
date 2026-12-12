package mpbuilder.editor.views

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.design.*
import mpbuilder.editor.*
import mpbuilder.editor.views.EditorWidgets.*
import mpbuilder.shared.Language
import mpbuilder.ui.kit.components.Icons
import mpbuilder.ui.kit.components.Icons.Icon

/** The editing workspace: top bar, tool rail + panel, canvas, inspector and page strip. */
object EditorView:

  def render(ctrl: EditorController): UI =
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

  private def topBar(ctrl: EditorController): UI =
    headerTag(
      cls := "ve-topbar",
      button(
        cls := "mp-btn mp-btn-ghost mp-btn-sm ve-back",
        onClick.run(if ctrl.host.onClose.isDefined then ctrl.close else ctrl.goHome),
        Icons(Icon.ArrowLeft, 16),
        span(
          cls := "ve-hide-sm",
          ctrl.i18n.t(if ctrl.host.onClose.isDefined then "ve-back-to-shop" else "ve-my-designs")
        )
      ),
      ctrl.session.render {
        case None    => (UI.empty: UI)
        case Some(s) =>
          input(
            cls        := "ve-name-input",
            aria.label := "Design name",
            bindValue(s.name),
            onChange.mapToValue.runWith(v => ctrl.rename(v))
          )
      },
      saveIndicator(ctrl),
      uploadIndicator(ctrl),
      ctrl.doc.combineLatest(ctrl.language).render { case (d, lang) =>
        span(
          cls := "ve-format-chip ve-hide-md",
          s"${DesignPresets.kindLabel(d.product.kind)(lang)} · ${fmt(d.format.trimWidthMm)} × ${fmt(d.format.trimHeightMm)} mm"
        )
      },
      div(cls := "ve-topbar-spacer"),
      ctrl.canUndo.combineLatest(ctrl.canRedo).render { case (u, r) =>
        div(
          cls := "ve-row ve-row-tight",
          toolButton(Icon.ArrowLeft, "Undo (Ctrl+Z)", ctrl.undo, disabled = !u),
          toolButton(Icon.ArrowRight, "Redo (Ctrl+Shift+Z)", ctrl.redo, disabled = !r)
        )
      },
      ctrl.zoom.combineLatest(ctrl.zoomMode).render { case (z, mode) =>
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
      },
      ctrl.showGuides.render { g =>
        iconToggle(Icon.Ruler, "Guides", g, ctrl.showGuides.set(!g))
      },
      button(
        cls := "mp-btn mp-btn-primary ve-done",
        onClick.run(ctrl.openReview),
        Icons(Icon.Check, 16),
        span(ctrl.i18n.t(if ctrl.host.onComplete.isDefined then ctrl.host.completeLabelKey else "ve-preview"))
      )
    )

  private def saveIndicator(ctrl: EditorController): UI =
    ctrl.saveStatus.render {
      case SaveStatus.Idle   => UI.empty
      case SaveStatus.Dirty  => span(cls := "ve-status ve-status-dirty ve-hide-sm", ctrl.i18n.t("ve-status-unsaved"))
      case SaveStatus.Saving => span(cls := "ve-status ve-status-saving ve-hide-sm", ctrl.i18n.t("ve-status-saving"))
      case SaveStatus.Saved  =>
        span(cls := "ve-status ve-status-saved ve-hide-sm", Icons(Icon.Check, 13), span(ctrl.i18n.t("ve-status-saved")))
      case SaveStatus.Failed(_) => span(cls := "ve-status ve-status-failed", ctrl.i18n.t("ve-status-failed"))
    }

  private def uploadIndicator(ctrl: EditorController): UI =
    ctrl.uploadStatus.render {
      case AssetUploadStatus.Idle                   => UI.empty
      case AssetUploadStatus.Uploading(done, total) =>
        span(
          cls := "ve-status ve-status-saving ve-hide-sm",
          ctrl.i18n.t("ve-photos-uploading", Map("done" -> done.toString, "total" -> total.toString))
        )
      case AssetUploadStatus.Synced =>
        span(
          cls := "ve-status ve-status-saved ve-hide-sm",
          Icons(Icon.Check, 13),
          span(ctrl.i18n.t("ve-photos-synced"))
        )
      case AssetUploadStatus.Failed(count) =>
        button(
          cls := "ve-status ve-status-failed",
          onClick.run(ctrl.retryFailedAssetUploads),
          ctrl.i18n.t("ve-photos-failed", Map("count" -> count.toString))
        )
    }

  // ── Page strip ───────────────────────────────────────────────────────────

  private def pageStrip(ctrl: EditorController): UI =
    div(
      cls := "ve-pagestrip",
      ctrl.doc.combineLatest(ctrl.pageId).combineLatest(ctrl.assetUrls).combineLatest(ctrl.language).render {
        case (((d, pid), urls), lang) =>
          div(
            cls := "ve-thumbs",
            d.pages.toList.map { page =>
              val active = page.id == pid
              button(
                cls        := (if active then "ve-thumb ve-thumb-active" else "ve-thumb"),
                aria.label := DesignSvg.pageLabel(d, page, lang),
                onClick.run(ctrl.selectPage(page.id)),
                div(
                  cls   := "ve-art ve-thumb-art",
                  width := s"${(66 * d.format.trimWidthMm / d.format.trimHeightMm)}px",
                  rawHtml(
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
      },
      ctrl.doc.render { d =>
        val policy = d.pagePolicy
        if policy.isFixed then (UI.empty: UI)
        else
          div(
            cls := "ve-page-actions",
            toolButton(Icon.Plus, "Add page", ctrl.addPage, disabled = !policy.canAdd(d.pages.size)),
            if policy.step == 1 then
              toolButton(Icon.Copy, "Duplicate page", ctrl.duplicatePage, disabled = !policy.canAdd(d.pages.size))
            else UI.empty,
            if policy.step == 1 then toolButton(Icon.ChevronLeft, "Move page left", ctrl.movePage(-1)) else UI.empty,
            if policy.step == 1 then toolButton(Icon.ChevronRight, "Move page right", ctrl.movePage(1)) else UI.empty,
            toolButton(Icon.Trash, "Delete page", ctrl.removePage, disabled = !policy.canRemove(d.pages.size))
          )
      }
    )

  // ── Review ("proof") dialog ──────────────────────────────────────────────

  private def reviewDialog(ctrl: EditorController): UI =
    ctrl.reviewOpen.render {
      case false => (UI.empty: UI)
      case true  =>
        ctrl.doc.combineLatest(ctrl.assetUrls).combineLatest(ctrl.language).render { case ((d, urls), lang) =>
          val issues = DesignPreflight.check(d)
          val errors = issues.count(_.severity == IssueSeverity.Error)
          val warns  = issues.count(_.severity == IssueSeverity.Warning)
          div(
            cls := "mp-modal-backdrop ve-review-backdrop",
            div(
              cls               := "mp-modal ve-review",
              role              := "dialog",
              ariaAttr("modal") := "true",
              div(
                cls := "ve-review-head",
                h2(cls := "ve-review-title", ctrl.i18n.t("ve-review-title")),
                button(
                  cls        := "mp-icon-btn mp-icon-btn-sm",
                  aria.label := "Close",
                  onClick.run(ctrl.reviewOpen.set(false)),
                  Icons(Icon.Close, 16)
                )
              ),
              p(cls := "ve-hint", ctrl.i18n.t("ve-review-subtitle")),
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
                div(cls := "ve-check ve-check-ok", Icons(Icon.CheckCircle, 16), span(ctrl.i18n.t("ve-checks-ok")))
              else InspectorView.checksPanel(ctrl, d, lang),
              p(cls := "ve-hint", ctrl.i18n.t("ve-review-colour-note")),
              div(
                cls := "ve-review-actions",
                button(
                  cls                             := "mp-btn mp-btn-secondary",
                  dataAttr("ve-download-preview") := "1",
                  Icons(Icon.Download, 15),
                  span(ctrl.i18n.t("ve-review-download"))
                ),
                div(cls := "ve-topbar-spacer"),
                button(
                  cls := "mp-btn mp-btn-secondary",
                  onClick.run(ctrl.reviewOpen.set(false)),
                  ctrl.i18n.t("ve-review-back")
                ),
                if ctrl.host.onComplete.isDefined then
                  button(
                    cls := "mp-btn mp-btn-primary",
                    onClick.run(ctrl.complete),
                    Icons(Icon.Check, 16),
                    span(ctrl.i18n.t(if errors > 0 then "ve-review-confirm-anyway" else ctrl.host.completeLabelKey))
                  )
                else UI.empty
              )
            )
          )
        }
    }
