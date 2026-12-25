package mpbuilder.ui.shared.theme

/** CSS of the domain widgets shared by several apps: artwork drop zones & previews, upload progress, price matrix,
  * order progress stepper, company lookup, detail headers, option cards.
  */
object SharedTheme:

  val css: String =
    """.mp-skel-cell { flex-direction: column; gap: 6px; align-items: center; width: 100%; padding: 10px 6px; }
      |.mp-upload-status { flex-direction: column; gap: 6px; width: 100%; padding: 8px 10px; border-radius: 10px; background-color: var(--mp-surface); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); }
      |.mp-upload-track { width: 100%; height: 6px; border-radius: 999px; background-color: var(--mp-brand-soft); overflow: hidden; position: relative; }
      |.mp-upload-fill { height: 100%; background-color: var(--mp-brand); border-radius: 999px; }
      |.mp-upload-fill-indeterminate { width: 40%; }
      |.mp-upload-preview { width: 40px; height: 40px; min-width: 40px; border-radius: 6px; border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); flex-shrink: 0; }
      |.mp-option-card { flex-direction: column; background-color: var(--mp-surface); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); border-radius: 12px; padding: 12px 14px; gap: 4px; flex-grow: 1; flex-basis: 200px; align-items: stretch; cursor: pointer; text-align: left; color: var(--mp-ink); transition: all 140ms ease-out; }
      |.mp-option-card:hover { border-color: var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border); background-color: var(--mp-surface-alt); }
      |.mp-lookup-row { flex-direction: row; align-items: flex-start; gap: 8px; width: 100%; }
      |.mp-lookup-btn { flex-shrink: 0; white-space: nowrap; margin: 27px 0 0 0; }
      |.mp-backdrop { position: fixed; top: 0; left: 0; right: 0; bottom: 0; z-index: 80; background-color: var(--mp-backdrop); animation: mp-fade-in 160ms ease-out backwards; flex-direction: row; justify-content: flex-end; }
      |.mp-action-bar { flex-direction: row; flex-wrap: wrap; align-items: center; justify-content: flex-end; gap: 8px; flex-shrink: 0; }
      |.mp-detail-head { flex-direction: column; gap: 8px; width: 100%; padding: 0 0 12px; border-width: 0 0 1px; border-color: transparent transparent var(--mp-border) transparent; }
      |.mp-detail-head-row { flex-direction: row; align-items: center; justify-content: space-between; gap: 12px; width: 100%; }
      |.mp-detail-tags-row { flex-direction: row; flex-wrap: wrap; align-items: center; gap: 6px; width: 100%; }
      |.mp-stepper { flex-direction: row; align-items: flex-start; justify-content: space-between; width: 100%; gap: 4px; padding: 10px 4px 6px; }
      |.mp-stepper-step { flex-direction: column; align-items: center; gap: 6px; flex-grow: 1; flex-basis: 0; text-align: center; }
      |.mp-dropzone { flex-direction: column; align-items: center; justify-content: center; width: 100%; padding: 18px 16px; border-radius: 12px; background-color: var(--mp-surface-alt); border-width: 2px; border-style: dashed; border-color: var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong); cursor: pointer; transition: all 140ms ease-out; }
      |.mp-dropzone:hover { border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); background-color: var(--mp-brand-soft); }
      |.mp-dropzone-compact { padding: 11px 12px; border-radius: 10px; }
      |.mp-dropzone-active { border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); background-color: var(--mp-brand-soft); box-shadow: 0 0 0 3px var(--mp-brand-border); }
      |.mp-art-thumb { transition: all 140ms ease-out; }
      |.mp-art-thumb:hover { border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); box-shadow: 0 2px 8px 0 var(--mp-shadow-sm); }
      |.mp-art-preview-modal { max-width: 780px; width: 100%; }
      |.mp-art-preview-frame { flex-direction: row; align-items: center; justify-content: center; width: 100%; min-height: 240px; padding: 16px; border-radius: 12px; background-color: var(--mp-canvas); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); }
      |.mp-logo-mark { flex-direction: row; align-items: center; justify-content: center; width: 34px; height: 34px; flex-shrink: 0; border-radius: 10px; background: linear-gradient(to bottom right, #4F46E5 0%, #7C3AED 100%); color: #ffffff; box-shadow: 0 4px 12px -2px rgba(79, 70, 229, 0.45); }
      |.mp-option-card:focus-visible { box-shadow: 0 0 0 3px var(--mp-focus-ring); border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); }
      |.mp-matrix-cell-btn:focus-visible { box-shadow: 0 0 0 3px var(--mp-focus-ring); border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); }
      |.mp-matrix-modal { width: 680px; }
      |.mp-matrix-scroll { width: 100%; overflow-x: auto; }
      |.mp-matrix-grid { flex-direction: column; width: 100%; min-width: 480px; gap: 6px; }
      |.mp-matrix-header { flex-direction: row; align-items: center; gap: 8px; padding: 0 4px 6px; border-width: 0 0 1px; border-color: transparent transparent var(--mp-border) transparent; }
      |.mp-matrix-row { flex-direction: row; align-items: stretch; gap: 8px; padding: 4px; border-radius: 12px; transition: background-color 140ms ease-out; }
      |.mp-matrix-row-active { background-color: var(--mp-surface-alt); }
      |.mp-matrix-qty-col { flex-direction: column; justify-content: center; align-items: flex-start; gap: 3px; width: 136px; flex-shrink: 0; padding: 6px 8px; }
      |.mp-matrix-speed-col { flex-direction: column; align-items: center; justify-content: center; flex-grow: 1; flex-basis: 110px; min-width: 100px; }
      |.mp-matrix-cell-btn { flex-direction: column; align-items: center; justify-content: center; gap: 2px; width: 100%; padding: 9px 10px; border-radius: 10px; background-color: var(--mp-surface); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); color: var(--mp-ink); cursor: pointer; text-align: center; transition: all 140ms ease-out; }
      |.mp-matrix-cell-btn:hover { border-color: var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border); background-color: var(--mp-surface-alt); }
      |.mp-matrix-cell-active { background-color: var(--mp-brand-soft); border-width: 1px; border-style: solid; border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); box-shadow: 0 0 0 2px var(--mp-focus-ring); }
      |.mp-matrix-cell-active:hover { background-color: var(--mp-brand-soft); border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); }
      |.mp-matrix-cell-disabled { background-color: var(--mp-surface-alt); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); color: var(--mp-ink-muted); opacity: 0.6; cursor: not-allowed; }
      |.mp-matrix-cell-disabled:hover { border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); background-color: var(--mp-surface-alt); }
      |.mp-matrix-unit { font-size: 13px; font-weight: 700; color: var(--mp-ink); line-height: 1.2; }
      |.mp-matrix-unit-active { color: var(--mp-brand-ink); }
      |.mp-matrix-total { font-size: 11px; color: var(--mp-ink-muted); line-height: 1.25; }
      |@media (max-width: 640px) {
      |.mp-option-card { flex-basis: 140px; }
      |}
      |""".stripMargin

  /** Document-level CSS of these components (see `KitTheme.documentCss`). */
  val documentCss: String =
    """.mp-header,.mp-admin-topbar{-webkit-backdrop-filter:saturate(180%) blur(14px);backdrop-filter:saturate(180%) blur(14px)}
      |.mp-dock-sheet,.mp-drawer-body{overscroll-behavior:contain}
      |.mp-upload-fill{transition:width .2s ease-out}.mp-upload-preview{object-fit:cover}
      |""".stripMargin
