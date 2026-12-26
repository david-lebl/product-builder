package mpbuilder.ui.kit.theme

/** Styles of everything above the page (`Dialog`, `Drawer`, `Popover`, `Toasts`) and of the feedback components
  * (`Alert`, `Progress`, `Spinner`); part of `FieldTheme.css`.
  *
  * Layers: popovers 55–60, drawer 80, dialog 90, toasts 130.
  */
object OverlayTheme:

  private val tones =
    Seq("neutral", "brand", "success", "warning", "danger").zip(Seq("", "brand", "emerald", "amber", "rose"))

  private val alertTones = tones.map {
    case (tone, "") =>
      s".mp-alert-$tone{background:var(--mp-surface-alt);border-color:var(--mp-border);color:var(--mp-ink-secondary)}\n"
    case (tone, color) =>
      s".mp-alert-$tone{background:var(--mp-$color-soft);border-color:var(--mp-$color-border);color:var(--mp-$color-ink)}\n"
  }.mkString

  private val progressTones = tones.collect {
    case (tone, color) if color.nonEmpty => s".mp-progress-$tone{color:var(--mp-$color)}\n"
  }.mkString

  // The toast is dark in both themes, so its icons need light colours.
  private val toastTones =
    ".mp-toast-success .mp-toast-icon{color:#34d399}\n.mp-toast-warning .mp-toast-icon{color:#fbbf24}\n" +
      ".mp-toast-danger .mp-toast-icon{color:#fb7185}\n.mp-toast-brand .mp-toast-icon{color:#a5b4fc}\n"

  // A container that keeps the last frame of its entry animation is a layer of its own, and page headers would lie above
  // the overlays in it.
  val css: String =
    """:has([data-mp-overlay]){animation-fill-mode:none!important}
      |html:has([data-mp-overlay="modal"]){overflow:hidden;scrollbar-gutter:stable}
      |[data-mp-overlay]:focus{outline:none}
      |.mp-overlay{position:fixed;inset:0;z-index:90;display:flex;flex-direction:row;align-items:center;justify-content:center;padding:16px;background:var(--mp-backdrop);-webkit-backdrop-filter:blur(3px);backdrop-filter:blur(3px);animation:mp-fade-in 160ms ease-out}
      |.mp-dialog{display:flex;flex-direction:column;align-items:stretch;box-sizing:border-box;width:520px;max-width:100%;max-height:100%;overflow:hidden;border:1px solid var(--mp-border);border-radius:20px;background:var(--mp-surface);color:var(--mp-ink);box-shadow:0 24px 56px -12px var(--mp-shadow-lg);animation:mp-rise-in 200ms ease-out}
      |.mp-dialog-lg{width:680px}
      |.mp-dialog-xl{width:920px}
      |.mp-dialog-head{display:flex;flex-direction:row;align-items:flex-start;justify-content:space-between;gap:12px;flex:none;padding:20px 20px 14px 24px}
      |.mp-dialog-titles{display:flex;flex-direction:column;gap:3px;min-width:0}
      |.mp-dialog-title-row{display:flex;flex-direction:row;flex-wrap:wrap;align-items:center;gap:8px;min-width:0}
      |.mp-dialog-icon{display:flex;color:var(--mp-brand)}
      |.mp-dialog-title{margin:0;font-size:18px;font-weight:800;line-height:1.35;overflow-wrap:anywhere}
      |.mp-dialog-subtitle{margin:0;font-size:12px;line-height:1.45;color:var(--mp-ink-muted)}
      |.mp-dialog-body{display:flex;flex-direction:column;align-items:stretch;gap:16px;flex:1 1 auto;min-height:0;padding:4px 24px 24px;overflow-y:auto;overscroll-behavior:contain}
      |.mp-dialog-body>*{flex-shrink:0}
      |.mp-dialog-text{margin:0;font-size:14px;line-height:1.5;color:var(--mp-ink-secondary)}
      |.mp-dialog-foot{display:flex;flex-direction:row;flex-wrap:wrap;align-items:center;justify-content:flex-end;gap:10px;flex:none;padding:14px 24px;border-top:1px solid var(--mp-border)}
      |.mp-dialog-foot:not(:has(button,a)){display:none}
      |.mp-overlay-end{z-index:80;align-items:stretch;justify-content:flex-end;padding:0}
      |.mp-drawer{width:460px;height:100%;border-width:0 0 0 1px;border-radius:0;box-shadow:-12px 0 40px 0 var(--mp-shadow-lg);animation:mp-slide-in-right 220ms ease-out}
      |.mp-drawer-grabber{display:none}
      |.mp-drawer .mp-dialog-head{align-items:center;padding:18px 20px;border-bottom:1px solid var(--mp-border)}
      |.mp-drawer .mp-dialog-body{padding:18px 20px}
      |.mp-drawer .mp-dialog-foot{flex-direction:column;flex-wrap:nowrap;align-items:stretch;padding:14px 20px calc(16px + env(safe-area-inset-bottom));box-shadow:0 -8px 24px -12px var(--mp-shadow-md)}
      |.mp-popover-anchor{position:relative;display:flex;flex-direction:column}
      |.mp-popover-backdrop{position:fixed;inset:0;z-index:55;background:transparent}
      |.mp-popover{position:absolute;top:100%;left:0;z-index:60;display:flex;flex-direction:column;gap:8px;box-sizing:border-box;width:max-content;min-width:100%;max-width:min(360px,92vw);margin-top:4px;padding:10px;border:1px solid var(--mp-border-strong);border-radius:12px;background:var(--mp-surface);color:var(--mp-ink);box-shadow:0 10px 28px var(--mp-shadow-md);animation:mp-drop-in 140ms ease-out}
      |.mp-action-menu-item:focus-visible{outline:2px solid var(--mp-brand);outline-offset:-2px}
      |.mp-toasts{position:fixed;right:20px;bottom:20px;z-index:130;display:flex;flex-direction:column;align-items:flex-end;gap:8px;max-width:min(420px,calc(100vw - 24px));pointer-events:none}
      |body:has([data-mp-overlay="modal"]) .mp-toasts{right:auto;left:20px;align-items:flex-start}
      |.mp-toast{display:flex;flex-direction:row;align-items:center;gap:10px;box-sizing:border-box;max-width:100%;padding:10px 10px 10px 14px;border-radius:14px;background:var(--mp-inverse-bg);color:var(--mp-inverse-ink);font-size:14px;font-weight:600;line-height:1.4;box-shadow:0 12px 32px -6px var(--mp-shadow-lg);pointer-events:auto;animation:mp-rise-in 220ms ease-out}
      |.mp-toast-icon{display:flex;flex:none}
      |.mp-toast-text{flex:1 1 auto;min-width:0;overflow-wrap:anywhere}
      |.mp-toast-action{flex:none}
      |.mp-toast-close,.mp-toast-close:hover{flex:none;color:inherit;opacity:.75}
      |.mp-toast-close:hover{background:rgba(255,255,255,.12);opacity:1}
      |.mp-alert{display:flex;flex-direction:row;align-items:flex-start;gap:10px;padding:12px 14px;border:1px solid;border-radius:12px;font-size:13px;line-height:1.45}
      |.mp-alert-icon{display:flex;flex:none;height:19px;align-items:center}
      |.mp-alert-body{display:flex;flex-direction:column;gap:4px;flex:1 1 auto;min-width:0;overflow-wrap:anywhere}
      |.mp-alert-title{font-weight:700}
      |.mp-alert-list{display:block;margin:0;padding:0 0 0 18px;list-style:disc}
      |.mp-alert-list>li{display:list-item}
      |.mp-alert-content{display:flex;flex-direction:row;flex-wrap:wrap;align-items:center;gap:8px;padding-top:4px}
      |.mp-alert-close,.mp-alert-close:hover{flex:none;margin:-4px -6px -4px 0;color:inherit}
      |.mp-alert-sm{gap:8px;padding:7px 11px;border-radius:9px;font-size:12px}
      |.mp-alert-sm .mp-alert-icon{height:17px}
      |.mp-progress{position:relative;display:block;width:100%;height:6px;overflow:hidden;border-radius:999px;background:var(--mp-surface-hover)}
      |.mp-progress-fill{height:100%;border-radius:999px;background:currentColor;transition:width .2s ease-out}
      |.mp-progress-running{width:40%;animation:mp-progress-run 1.1s cubic-bezier(.4,0,.2,1) infinite}
      |@keyframes mp-progress-run{from{transform:translateX(-100%)}to{transform:translateX(250%)}}
      |@media (prefers-reduced-motion:reduce){.mp-progress-running{animation:none!important;width:100%;opacity:.55}}
      |.mp-spinner-row{display:inline-flex;flex-direction:row;align-items:center;gap:8px;font-size:13px}
      |@media (max-width:640px){
      |.mp-dialog{border-radius:14px}
      |.mp-dialog-head{padding:16px 14px 12px 18px}
      |.mp-dialog-body{padding:2px 18px 18px}
      |.mp-dialog-foot{padding:12px 18px}
      |.mp-overlay-end{flex-direction:column;align-items:stretch}
      |.mp-drawer{width:100%;height:auto;max-height:92%;border-width:1px 0 0;border-radius:20px 20px 0 0;box-shadow:0 -12px 40px 0 var(--mp-shadow-lg);animation:mp-slide-up 240ms ease-out}
      |.mp-drawer-grabber{display:block;flex:none;width:40px;height:4px;margin:10px auto 2px;border-radius:999px;background:var(--mp-border-strong)}
      |.mp-drawer .mp-dialog-head{padding:10px 16px 12px}
      |.mp-drawer .mp-dialog-body{padding:14px 16px}
      |.mp-drawer .mp-dialog-foot{padding:12px 16px calc(14px + env(safe-area-inset-bottom))}
      |.mp-toasts{left:12px;right:12px;bottom:12px;max-width:none;align-items:stretch}
      |body:has([data-mp-overlay="modal"]) .mp-toasts{top:12px;right:12px;bottom:auto;left:12px;align-items:stretch}
      |}
      |""".stripMargin + alertTones + progressTones + toastTones
