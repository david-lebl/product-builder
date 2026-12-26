package mpbuilder.ui.kit.theme

/** CSS of the overlays and feedback (`Dialog`, `Menu`, toasts, alerts, …); part of `KitTheme.css`.
  *
  * The entrance animations here have no `forwards`: a `transform` that stays would become the frame of every fixed
  * element inside, e.g. of a dialog opened from a dialog.
  */
object OverlayTheme:

  private val layers: String =
    """.mp-overlay { position: fixed; top: 0; left: 0; right: 0; bottom: 0; flex-direction: row; align-items: center; justify-content: center; padding: 16px; background-color: var(--mp-backdrop); -webkit-backdrop-filter: blur(3px); backdrop-filter: blur(3px); animation: mp-fade-in 160ms ease-out; }
      |.mp-overlay-right, .mp-overlay-left, .mp-overlay-bottom { padding: 0; align-items: stretch; justify-content: flex-end; }
      |.mp-overlay-left { justify-content: flex-start; }
      |.mp-overlay-bottom { flex-direction: column; }
      |.mp-dialog, .mp-sheet { max-width: 100%; max-height: 100%; background-color: var(--mp-surface); color: var(--mp-ink); box-shadow: 0 24px 56px -12px var(--mp-shadow-lg); }
      |.mp-dialog:focus, .mp-sheet:focus { outline: none; }
      |.mp-dialog { width: 520px; border: 1px solid var(--mp-border); border-radius: 20px; animation: mp-rise-in 200ms ease-out; }
      |.mp-dialog-sm { width: 400px; }
      |.mp-dialog-lg { width: 820px; }
      |.mp-dialog-full { width: 100%; height: 100%; }
      |.mp-sheet { width: 460px; border: 0 solid var(--mp-border); }
      |.mp-sheet-sm { width: 340px; }
      |.mp-sheet-lg { width: 680px; }
      |.mp-sheet-full { width: 100%; }
      |.mp-overlay-right > .mp-sheet { border-left-width: 1px; animation: mp-slide-in-right 220ms ease-out; }
      |.mp-overlay-left > .mp-sheet { border-right-width: 1px; animation: mp-slide-in-left 220ms ease-out; }
      |@keyframes mp-slide-in-left { from { opacity: 0.6; transform: translate(-32px, 0); } }
      |.mp-overlay-bottom > .mp-sheet { width: 100%; max-height: 60%; border-top-width: 1px; border-radius: 20px 20px 0 0; animation: mp-slide-up 240ms ease-out; }
      |.mp-overlay-bottom > .mp-sheet-sm { max-height: 40%; }
      |.mp-overlay-bottom > .mp-sheet-lg { max-height: 85%; }
      |.mp-overlay-bottom > .mp-sheet-full { height: 100%; max-height: 100%; border-radius: 0; }
      |.mp-dialog-head { flex-direction: row; align-items: flex-start; gap: 10px; flex-shrink: 0; padding: 18px 16px 12px 24px; }
      |.mp-sheet > .mp-dialog-head { padding: 16px 14px 14px 20px; border-bottom: 1px solid var(--mp-border); }
      |.mp-dialog-icon { flex-shrink: 0; height: 30px; color: var(--mp-brand); }
      |.mp-dialog-heading { flex: 1 1 0; min-width: 0; gap: 2px; padding: 3px 0; }
      |.mp-dialog-title { font-size: 18px; font-weight: 800; line-height: 1.35; letter-spacing: -0.2px; overflow-wrap: anywhere; }
      |.mp-dialog-subtitle { font-size: 13px; line-height: 1.5; color: var(--mp-ink-muted); }
      |.mp-dialog-form { flex: 1 1 auto; min-height: 0; gap: 0; }
      |.mp-dialog-body { flex: 1 1 auto; min-height: 0; gap: 14px; padding: 4px 24px 20px 24px; overflow-y: auto; overscroll-behavior: contain; }
      |.mp-dialog-body > * { flex-shrink: 0; }
      |.mp-dialog-body:last-child { border-radius: 0 0 19px 19px; }
      |.mp-sheet .mp-dialog-body { padding: 18px 20px; border-radius: 0; }
      |.mp-dialog-text { font-size: 14px; line-height: 1.55; color: var(--mp-ink-secondary); }
      |.mp-dialog-foot { flex-direction: row; flex-wrap: wrap; align-items: center; justify-content: flex-end; gap: 10px; flex-shrink: 0; padding: 14px 24px 18px 24px; border-top: 1px solid var(--mp-border); }
      |.mp-sheet .mp-dialog-foot { padding: 14px 20px calc(16px + env(safe-area-inset-bottom)) 20px; box-shadow: 0 -8px 24px -12px var(--mp-shadow-md); }
      |@media (max-width: 640px) {
      |  .mp-overlay:not(.mp-overlay-right, .mp-overlay-left, .mp-overlay-bottom) { padding: 12px; }
      |  .mp-dialog { border-radius: 16px; }
      |  .mp-dialog-head { padding: 14px 12px 10px 18px; }
      |  .mp-dialog-body { padding: 4px 18px 16px 18px; }
      |  .mp-dialog-foot { padding: 12px 18px 14px 18px; }
      |  .mp-dialog-foot > .mp-btn { flex: 1 1 auto; }
      |  .mp-overlay-bottom-sm { flex-direction: column; justify-content: flex-end; }
      |  .mp-overlay-bottom-sm > .mp-sheet { width: 100%; max-height: 92%; border-width: 1px 0 0 0; border-radius: 20px 20px 0 0; animation: mp-slide-up 240ms ease-out; }
      |  .mp-overlay-bottom-sm > .mp-sheet::before { content: ""; flex-shrink: 0; width: 40px; height: 4px; margin: 8px auto -4px auto; border-radius: 999px; background-color: var(--mp-border-strong); }
      |}
      |""".stripMargin

  private val popups: String =
    """.mp-popup-wrap { position: relative; width: fit-content; max-width: 100%; flex-shrink: 0; }
      |.mp-popup { position: absolute; top: calc(100% + 6px); left: 0; z-index: 60; border: 1px solid var(--mp-border); border-radius: 12px; background-color: var(--mp-surface); color: var(--mp-ink); box-shadow: 0 12px 32px -6px var(--mp-shadow-lg); animation: mp-drop-in 140ms ease-out; }
      |.mp-popup-end { left: auto; right: 0; }
      |.mp-popup-above { top: auto; bottom: calc(100% + 6px); }
      |.mp-popup-floating { position: fixed; right: auto; bottom: auto; }
      |.mp-popup:focus { outline: none; }
      |.mp-popover { gap: 12px; width: max-content; min-width: 220px; max-width: min(360px, calc(100vw - 24px)); max-height: min(70vh, 520px); padding: 14px; overflow-y: auto; font-size: 14px; line-height: 1.5; }
      |.mp-menu { gap: 2px; width: max-content; min-width: 200px; max-width: min(320px, calc(100vw - 24px)); max-height: min(70vh, 420px); padding: 5px; overflow-y: auto; }
      |.mp-menu-item { flex-direction: row; align-items: center; gap: 9px; width: 100%; flex-shrink: 0; padding: 8px 10px; border: 0 none transparent; border-radius: 7px; background-color: transparent; color: var(--tone-ink, var(--mp-ink)); font-family: inherit; font-size: 13px; font-weight: 600; line-height: 1.4; text-align: left; cursor: pointer; }
      |.mp-menu-item > .mp-icon { flex-shrink: 0; color: var(--tone, var(--mp-ink-muted)); }
      |.mp-menu-item:hover, .mp-menu-item:focus-visible { background-color: var(--tone-soft, var(--mp-surface-hover)); }
      |.mp-menu-item:focus-visible { outline: none; box-shadow: inset 0 0 0 2px var(--tone, var(--mp-brand)); }
      |.mp-menu-item[aria-disabled="true"] { opacity: 0.5; cursor: not-allowed; }
      |.mp-menu-divider { flex-shrink: 0; height: 1px; margin: 3px 0; background-color: var(--mp-border); }
      |.mp-menu-btn > .mp-icon:last-child { transition: transform 140ms ease-out; }
      |.mp-menu-btn[aria-expanded="true"] > .mp-icon:last-child { transform: rotate(180deg); }
      |@media (max-width: 640px) {
      |  .mp-menu-item { padding: 11px 12px; }
      |}
      |""".stripMargin

  private val feedback: String =
    """.mp-toast-stack { position: fixed; top: 72px; left: 0; right: 0; z-index: 140; align-items: center; gap: 8px; width: fit-content; max-width: 420px; margin: 0 auto; pointer-events: none; }
      |.mp-toast { flex-direction: row; align-items: center; gap: 10px; max-width: 100%; padding: 10px 10px 10px 14px; border-radius: 14px; background-color: var(--mp-inverse-bg); color: var(--mp-inverse-ink); font-size: 14px; font-weight: 600; line-height: 1.4; pointer-events: auto; animation: mp-drop-in 220ms ease-out; box-shadow: 0 12px 32px -6px var(--mp-shadow-lg); }
      |.mp-toast-icon { flex-shrink: 0; color: var(--tone); }
      |.mp-toast-text { flex: 1 1 auto; min-width: 0; overflow-wrap: anywhere; }
      |.mp-toast-action { flex-shrink: 0; }
      |.mp-toast-close { flex-shrink: 0; }
      |@media (max-width: 640px) {
      |  .mp-toast-stack { top: calc(10px + env(safe-area-inset-top)); max-width: calc(100% - 24px); }
      |}
      |.mp-alert { flex-direction: row; align-items: flex-start; gap: 10px; padding: 12px 14px; border: 1px solid var(--tone-border); border-radius: 12px; background-color: var(--tone-soft); color: var(--tone-ink); font-size: 13px; line-height: 1.5; }
      |.mp-alert-icon { flex-shrink: 0; height: 20px; color: var(--tone); }
      |.mp-alert-main { flex: 1 1 0; min-width: 0; flex-direction: row; flex-wrap: wrap; align-items: center; gap: 10px 14px; }
      |.mp-alert-content { flex: 1 1 220px; min-width: 0; gap: 3px; overflow-wrap: anywhere; }
      |.mp-alert-title { font-size: 14px; font-weight: 700; line-height: 1.45; }
      |.mp-alert-lines { gap: 2px; }
      |.mp-alert-lines > li { align-items: baseline; gap: 7px; }
      |.mp-alert-lines > li::before { content: "•"; }
      |.mp-alert-actions { flex-direction: row; flex-wrap: wrap; gap: 8px; }
      |.mp-alert-close, .mp-alert-close:hover { flex-shrink: 0; margin: -5px -6px -5px 0; color: inherit; }
      |.mp-bar { gap: 6px; width: 100%; min-width: 0; }
      |.mp-bar-head { flex-direction: row; align-items: center; justify-content: space-between; gap: 12px; font-size: 13px; line-height: 1.4; }
      |.mp-bar-label { min-width: 0; font-weight: 600; color: var(--mp-ink-secondary); }
      |.mp-bar-value { flex-shrink: 0; gap: 5px; color: var(--tone-ink); font-weight: 600; font-variant-numeric: tabular-nums; }
      |.mp-tone-info > .mp-bar-head > .mp-bar-value { color: var(--mp-ink-secondary); }
      |.mp-bar-track { appearance: none; -webkit-appearance: none; display: block; width: 100%; height: 8px; border: 0 none transparent; border-radius: 999px; overflow: hidden; background: var(--mp-surface-hover); }
      |.mp-bar-sm { gap: 4px; }
      |.mp-bar-sm > .mp-bar-head { font-size: 12px; }
      |.mp-bar-sm > .mp-bar-track { height: 5px; }
      |.mp-bar-track::-webkit-progress-bar { background: transparent; }
      |.mp-bar-track::-webkit-progress-value { border-radius: 999px; background: var(--tone); transition: width 200ms ease-out; }
      |.mp-bar-track::-moz-progress-bar { border-radius: 999px; background: var(--tone); }
      |.mp-bar-track::-webkit-meter-inner-element { display: grid; grid-template-rows: 100%; height: 100%; border-radius: 0; }
      |.mp-bar-track::-webkit-meter-bar { grid-row: 1 / -1; height: 100%; border: 0 none transparent; border-radius: 999px; background: transparent; }
      |.mp-bar-track::-webkit-meter-optimum-value { height: 100%; border-radius: 999px; background: var(--tone); }
      |.mp-bar-track::-moz-meter-bar { border-radius: 999px; background: var(--tone); }
      |.mp-bar-track:indeterminate { background: linear-gradient(var(--tone), var(--tone)) no-repeat var(--mp-surface-hover); background-size: 35% 100%; animation: mp-bar-sweep 1.3s ease-in-out infinite; }
      |.mp-bar-track:indeterminate::-moz-progress-bar { background: transparent; }
      |@keyframes mp-bar-sweep { from { background-position: -55% 0; } to { background-position: 155% 0; } }
      |.mp-spinner-wrap { display: inline-flex; flex-direction: row; align-items: center; gap: 8px; color: var(--mp-ink-secondary); font-size: 14px; }
      |.mp-spinner-md { width: 20px; height: 20px; }
      |.mp-spinner-lg { width: 34px; height: 34px; border-width: 3px; }
      |""".stripMargin

  /** For pages without the document-wide rule of `KitTheme.documentCss`. */
  private val lessMotion: String =
    """@media (prefers-reduced-motion: reduce) {
      |  .mp-overlay, .mp-overlay > *, .mp-popup, .mp-toast { animation: none; }
      |  .mp-bar-track:indeterminate { animation: none; background-size: 100% 100%; opacity: 0.55; }
      |}
      |""".stripMargin

  val css: String = layers + popups + feedback + lessMotion
end OverlayTheme
