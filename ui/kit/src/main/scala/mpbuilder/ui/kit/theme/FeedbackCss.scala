package mpbuilder.ui.kit.theme

/** Styles of alerts and toasts. */
private[theme] object FeedbackCss:

  val css: String =
    """.mp-alert { flex-direction: row; align-items: flex-start; gap: 10px; width: 100%; padding: 12px 14px; border: 1px solid var(--mp-brand-border); border-radius: 12px; background-color: var(--mp-brand-soft); color: var(--mp-brand-ink); font-size: 13px; line-height: 1.45; }
      |.mp-alert-success { border-color: var(--mp-emerald-border); background-color: var(--mp-emerald-soft); color: var(--mp-emerald-ink); }
      |.mp-alert-warning { border-color: var(--mp-amber-border); background-color: var(--mp-amber-soft); color: var(--mp-amber-ink); }
      |.mp-alert-danger { border-color: var(--mp-rose-border); background-color: var(--mp-rose-soft); color: var(--mp-rose-ink); }
      |.mp-alert > .mp-icon { flex-shrink: 0; margin-top: 1px; }
      |.mp-alert > .mp-btn { flex-shrink: 0; align-self: center; }
      |.mp-alert > .mp-icon-btn { color: inherit; margin: -5px -6px -5px 0; }
      |.mp-alert-content { flex-grow: 1; min-width: 0; gap: 6px; }
      |.mp-alert-title { font-weight: 700; }
      |.mp-alert-lines { gap: 6px; }
      |.mp-alert-lines > li { align-items: flex-start; gap: 6px; }
      |.mp-alert-lines > li::before { content: "•"; flex-shrink: 0; }
      |.mp-toast-stack { position: fixed; bottom: 20px; right: 20px; z-index: 140; gap: 10px; align-items: flex-end; max-width: 420px; pointer-events: none; }
      |.mp-toast { flex-direction: row; align-items: center; gap: 10px; max-width: 100%; padding: 10px 10px 10px 14px; border-radius: 14px; background-color: var(--mp-inverse-bg); color: var(--mp-inverse-ink); font-size: 14px; font-weight: 600; pointer-events: auto; animation: mp-rise-in 220ms ease-out backwards; box-shadow: 0 12px 32px -6px var(--mp-shadow-lg); }
      |.mp-toast > .mp-icon { flex-shrink: 0; color: #38BDF8; }
      |.mp-toast-success > .mp-icon { color: #34D399; }
      |.mp-toast-warning > .mp-icon { color: #FBBF24; }
      |.mp-toast-danger > .mp-icon { color: #F87171; }
      |.mp-toast-text { flex-grow: 1; min-width: 0; }
      |.mp-toast-action { flex-shrink: 0; padding: 5px 9px; border: 0; border-radius: 8px; background-color: transparent; color: inherit; font-size: 13px; font-weight: 700; text-decoration: underline; text-underline-offset: 3px; cursor: pointer; }
      |.mp-toast-action:hover, .mp-toast-close:hover { background-color: rgba(255, 255, 255, 0.12); color: var(--mp-inverse-ink); }
      |.mp-toast-action:focus-visible { box-shadow: 0 0 0 2px var(--mp-focus-ring); }
      |.mp-toast-close { color: rgba(248, 250, 252, 0.72); }
      |@media (max-width: 640px) {
      |.mp-toast-stack { left: 12px; right: 12px; bottom: 12px; max-width: none; align-items: stretch; }
      |.mp-alert { flex-wrap: wrap; }
      |}
      |""".stripMargin
