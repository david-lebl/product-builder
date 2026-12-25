package mpbuilder.kitcatalog

/** Page layout of the catalog; everything else comes from the kit's own CSS and tokens. */
object CatalogTheme:

  val css: String =
    """.kc-page { min-height: 100vh; background-color: var(--mp-canvas); color: var(--mp-ink); }
      |html { scroll-behavior: smooth; }
      |.kc-header { position: sticky; top: 0; z-index: 40; background-color: var(--mp-glass); border-bottom: 1px solid var(--mp-border); -webkit-backdrop-filter: blur(10px); backdrop-filter: blur(10px); }
      |.kc-bar { flex-direction: row; align-items: center; justify-content: space-between; gap: 12px 20px; flex-wrap: wrap; max-width: 1200px; width: 100%; margin: 0 auto; padding: 10px 24px; box-sizing: border-box; }
      |.kc-brand { flex-direction: row; align-items: center; gap: 10px; text-decoration: none; color: inherit; }
      |.kc-logo { width: 34px; height: 34px; border-radius: 10px; background-color: var(--mp-brand); color: #fff; align-items: center; justify-content: center; flex-shrink: 0; }
      |.kc-brand-text { flex-direction: column; min-width: 0; }
      |.kc-brand-name { font-size: 15px; font-weight: 800; color: var(--mp-ink); }
      |.kc-brand-sub { font-size: 12px; color: var(--mp-ink-muted); }
      |.kc-controls { flex-direction: row; align-items: center; gap: 10px; flex-wrap: wrap; }
      |.kc-theme { width: auto; }
      |.kc-theme .mp-seg-full { width: auto; }
      |.kc-nav { flex-direction: row; gap: 4px; max-width: 1200px; width: 100%; margin: 0 auto; padding: 0 20px 8px; box-sizing: border-box; overflow-x: auto; scrollbar-width: none; }
      |.kc-nav::-webkit-scrollbar { display: none; }
      |.kc-nav-link { flex-direction: row; align-items: center; gap: 6px; padding: 6px 12px; border-radius: 999px; border: 1px solid transparent; color: var(--mp-ink-secondary); font-size: 13px; font-weight: 600; text-decoration: none; white-space: nowrap; flex-shrink: 0; }
      |.kc-nav-link:hover { background-color: var(--mp-surface-alt); color: var(--mp-ink); }
      |.kc-nav-link-active { background-color: var(--mp-brand-soft); color: var(--mp-brand-ink); border-color: var(--mp-brand-border); }
      |.kc-main { max-width: 1200px; width: 100%; margin: 0 auto; padding: 8px 24px 80px; box-sizing: border-box; gap: 48px; }
      |.kc-main > *, .kc-section, .kc-demo-live > * { min-width: 0; max-width: 100%; }
      |.kc-section { gap: 16px; scroll-margin-top: 120px; padding-top: 24px; }
      |.kc-section-head { gap: 6px; }
      |.kc-section-title { margin: 0; font-size: 26px; font-weight: 800; letter-spacing: -0.02em; }
      |.kc-section-intro { margin: 0; font-size: 14px; line-height: 1.55; color: var(--mp-ink-muted); max-width: 70ch; }
      |.kc-demo { gap: 14px; padding: 20px; border-radius: 16px; background-color: var(--mp-surface); border: 1px solid var(--mp-border); box-shadow: 0 1px 2px 0 var(--mp-shadow-sm); min-width: 0; }
      |.kc-demo-head { gap: 4px; }
      |.kc-demo-title { margin: 0; font-size: 16px; font-weight: 700; }
      |.kc-demo-note { margin: 0; font-size: 13px; line-height: 1.5; color: var(--mp-ink-muted); max-width: 80ch; }
      |.kc-demo-live { gap: 14px; min-width: 0; }
      |.kc-demo-state { flex-direction: row; align-items: baseline; gap: 8px; padding: 8px 12px; border-radius: 10px; background-color: var(--mp-surface-alt); border: 1px dashed var(--mp-border-strong); font-size: 12px; min-width: 0; }
      |.kc-demo-state-label { font-weight: 700; color: var(--mp-ink-muted); text-transform: uppercase; letter-spacing: .04em; font-size: 11px; flex-shrink: 0; }
      |.kc-demo-state code { font-family: ui-monospace, "SF Mono", SFMono-Regular, Menlo, Consolas, monospace; color: var(--mp-ink-secondary); overflow-wrap: anywhere; }
      |.kc-demo-code { margin: 0; padding: 12px 14px; border-radius: 10px; background-color: var(--mp-surface-alt); border: 1px solid var(--mp-border); overflow-x: auto; font-size: 12px; line-height: 1.55; }
      |.kc-demo-code code { font-family: ui-monospace, "SF Mono", SFMono-Regular, Menlo, Consolas, monospace; color: var(--mp-ink-secondary); white-space: pre; }
      |.kc-row { flex-direction: row; align-items: center; gap: 10px; flex-wrap: wrap; }
      |.kc-between { justify-content: space-between; }
      |.kc-link { color: var(--mp-brand); font-weight: 600; }
      |.kc-stack { gap: 14px; }
      |.kc-labelled { gap: 6px; }
      |.kc-labelled-label { font-size: 12px; font-weight: 700; color: var(--mp-ink-muted); text-transform: uppercase; letter-spacing: .04em; }
      |.kc-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 16px; align-items: start; }
      |.kc-narrow { max-width: 420px; }
      |.kc-meta { font-size: 11px; color: var(--mp-ink-muted); }
      |.kc-success { flex-direction: row; align-items: center; gap: 10px; padding: 10px 14px; border-radius: 12px; background-color: var(--mp-emerald-soft); border: 1px solid var(--mp-emerald-border); color: var(--mp-emerald-ink); font-size: 13px; font-weight: 600; }
      |.kc-icon-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(104px, 1fr)); gap: 8px; }
      |.kc-icon-tile { flex-direction: column; align-items: center; justify-content: center; gap: 8px; padding: 14px 6px; border-radius: 10px; border: 1px solid var(--mp-border); background-color: var(--mp-surface); color: var(--mp-ink-secondary); cursor: pointer; }
      |.kc-icon-tile:hover { border-color: var(--mp-brand-border); background-color: var(--mp-brand-soft); color: var(--mp-brand-ink); }
      |.kc-icon-tile-active { border-color: var(--mp-brand); background-color: var(--mp-brand-soft); color: var(--mp-brand-ink); }
      |.kc-icon-name { font-size: 11px; font-weight: 600; font-family: ui-monospace, "SF Mono", SFMono-Regular, Menlo, Consolas, monospace; text-align: center; overflow-wrap: anywhere; }
      |@media (max-width: 720px) {
      |  .kc-bar { padding: 8px 14px; }
      |  .kc-nav { padding: 0 10px 8px; }
      |  .kc-main { padding: 4px 14px 64px; gap: 32px; }
      |  .kc-grid { grid-template-columns: minmax(0, 1fr); }
      |  .kc-demo { padding: 14px; }
      |  .kc-section-title { font-size: 22px; }
      |}
      |""".stripMargin
