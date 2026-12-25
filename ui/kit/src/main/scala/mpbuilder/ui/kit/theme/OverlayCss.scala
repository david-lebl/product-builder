package mpbuilder.ui.kit.theme

/** Styles of the surfaces above the page: dialogs, drawers, popovers and action menus. */
private[theme] object OverlayCss:

  val css: String =
    """.mp-overlay-host { display: contents; }
      |.mp-overlay { position: fixed; top: 0; left: 0; right: 0; bottom: 0; flex-direction: row; background-color: var(--mp-backdrop); -webkit-backdrop-filter: blur(3px); backdrop-filter: blur(3px); animation: mp-fade-in 160ms ease-out both; }
      |.mp-overlay-center { align-items: center; justify-content: center; padding: 16px; }
      |.mp-overlay-left { justify-content: flex-start; }
      |.mp-overlay-right { justify-content: flex-end; }
      |.mp-overlay-bottom { align-items: flex-end; justify-content: center; }
      |.mp-dialog, .mp-sheet { min-height: 0; background-color: var(--mp-surface); color: var(--mp-ink); border: 1px solid var(--mp-border); box-shadow: 0 24px 56px -12px var(--mp-shadow-lg); outline: none; }
      |.mp-dialog { width: 520px; max-width: 100%; max-height: 100%; border-radius: 20px; animation: mp-rise-in 200ms ease-out both; }
      |.mp-dialog-sm { width: 400px; }
      |.mp-dialog-lg { width: 820px; }
      |.mp-dialog-full { width: 100%; height: 100%; }
      |.mp-sheet { width: 460px; max-width: 100%; height: 100%; }
      |.mp-sheet-sm { width: 340px; }
      |.mp-sheet-lg { width: 640px; }
      |.mp-sheet-full { width: 100%; }
      |.mp-sheet-right { border-width: 0 0 0 1px; animation: mp-slide-in-right 220ms ease-out both; }
      |.mp-sheet-left { border-width: 0 1px 0 0; animation: mp-slide-in-left 220ms ease-out both; }
      |.mp-sheet-bottom { width: 100%; height: auto; max-height: 92%; border-width: 1px 0 0; border-radius: 20px 20px 0 0; animation: mp-slide-up 220ms ease-out both; }
      |.mp-sheet-bottom.mp-sheet-sm { max-height: 50%; }
      |.mp-sheet-bottom.mp-sheet-full { height: 100%; max-height: 100%; border-radius: 0; }
      |.mp-dialog-form { flex-grow: 1; flex-shrink: 1; min-height: 0; }
      |.mp-dialog-head { flex-direction: row; align-items: flex-start; justify-content: space-between; gap: 12px; padding: 20px 20px 0 24px; flex-shrink: 0; }
      |.mp-dialog-heading { gap: 4px; flex-grow: 1; min-width: 0; }
      |.mp-dialog-title { font-size: 18px; font-weight: 800; line-height: 1.35; color: var(--mp-ink); }
      |.mp-dialog-subtitle { font-size: 13px; line-height: 1.45; color: var(--mp-ink-muted); }
      |.mp-dialog-body { gap: 16px; padding: 16px 24px; flex-grow: 1; flex-shrink: 1; min-height: 0; overflow-y: auto; overscroll-behavior: contain; }
      |.mp-dialog-body:last-child { padding-bottom: 24px; }
      |.mp-dialog-text { font-size: 14px; line-height: 1.5; color: var(--mp-ink-secondary); }
      |.mp-dialog-foot { flex-direction: row; flex-wrap: wrap; align-items: center; justify-content: flex-end; gap: 10px; padding: 14px 24px 20px; flex-shrink: 0; }
      |.mp-popover-wrap { position: relative; display: inline-flex; flex-shrink: 0; }
      |.mp-popup { position: absolute; top: calc(100% + 6px); left: 0; z-index: 60; background-color: var(--mp-surface); color: var(--mp-ink); border: 1px solid var(--mp-border); border-radius: 12px; box-shadow: 0 14px 34px -6px var(--mp-shadow-md); outline: none; animation: mp-drop-in 140ms ease-out both; }
      |.mp-popup-end { left: auto; right: 0; }
      |.mp-popup-above { top: auto; bottom: calc(100% + 6px); }
      |.mp-popover { gap: 12px; padding: 14px; width: max-content; min-width: 200px; max-width: min(420px, calc(100vw - 24px)); }
      |.mp-action-menu-wrap { position: relative; flex-shrink: 0; }
      |.mp-action-menu-backdrop { position: fixed; top: 0; left: 0; right: 0; bottom: 0; z-index: 55; background-color: transparent; }
      |.mp-action-menu-panel { min-width: 200px; padding: 5px; gap: 2px; }
      |.mp-action-menu-item { flex-direction: row; align-items: center; gap: 8px; width: 100%; padding: 8px 10px; border-radius: 7px; background-color: transparent; border-width: 0; border-style: none; border-color: transparent; color: var(--mp-ink); font-size: 13px; font-weight: 600; cursor: pointer; text-align: left; white-space: nowrap; transition: all 110ms ease-out; }
      |.mp-action-menu-item:hover { background-color: var(--mp-surface-alt); }
      |.mp-action-menu-item-primary { color: var(--mp-brand-ink); }
      |.mp-action-menu-item-primary:hover { background-color: var(--mp-brand-soft); }
      |.mp-action-menu-item-amber { color: var(--mp-amber-ink); }
      |.mp-action-menu-item-amber:hover { background-color: var(--mp-amber-soft); }
      |.mp-action-menu-item-danger { color: var(--mp-rose-ink); }
      |.mp-action-menu-item-danger:hover { background-color: var(--mp-rose-soft); }
      |.mp-action-menu-divider { width: 100%; height: 1px; background-color: var(--mp-border); margin: 3px 0; }
      |.mp-action-menu-item:focus-visible { box-shadow: 0 0 0 3px var(--mp-focus-ring); border-color: var(--mp-brand); }
      |.mp-action-menu-caret { opacity: 0.75; }
      |.mp-btn-warning { background-color: var(--mp-amber-soft); color: var(--mp-amber-ink); border-color: var(--mp-amber-border); }
      |.mp-btn-warning:hover { background-color: var(--mp-amber-soft); border-color: var(--mp-amber); }
      |.mp-modal-backdrop { position: fixed; top: 0; left: 0; right: 0; bottom: 0; z-index: 90; background-color: var(--mp-backdrop); animation: mp-fade-in 160ms ease-out both; flex-direction: row; align-items: center; justify-content: center; padding: 16px; }
      |.mp-modal { flex-direction: column; width: 520px; max-width: 100%; max-height: 92%; background-color: var(--mp-surface); color: var(--mp-ink); border-width: 1px; border-style: solid; border-color: var(--mp-border); border-radius: 20px; padding: 24px; gap: 16px; overflow-y: auto; animation: mp-rise-in 200ms ease-out both; box-shadow: 0 24px 56px -12px var(--mp-shadow-lg); }
      |@media (max-width: 640px) {
      |.mp-modal { padding: 18px; border-radius: 14px; }
      |.mp-dialog { border-radius: 14px; }
      |.mp-dialog-head { padding: 16px 14px 0 18px; }
      |.mp-dialog-body { padding: 14px 18px; }
      |.mp-dialog-foot { padding: 12px 18px 16px; }
      |.mp-sheet-right, .mp-sheet-left { width: 100%; border-width: 0; }
      |}
      |""".stripMargin
