package mpbuilder.ui.kit.theme

/** Styles of what arranges and shows content: `Card`, `Tabs`, `Disclosure`, `Stepper`, `Breadcrumbs`, `KeyValues`,
  * `StatCard`, `EmptyState`, `Badge`, `Avatar`, `Pagination`, `SplitLayout`, `DropZone`; part of `FieldTheme.css`.
  */
object LayoutTheme:

  private val colours = Seq("brand" -> "brand", "success" -> "emerald", "warning" -> "amber", "danger" -> "rose")

  private val tones = colours.map { (tone, c) =>
    s""".mp-badge-$tone{border-color:var(--mp-$c-border);background:var(--mp-$c-soft);color:var(--mp-$c-ink)}
       |.mp-stat-$tone .mp-stat-icon{background:var(--mp-$c-soft);color:var(--mp-$c)}
       |.mp-kv-value-$tone{color:var(--mp-$c)}
       |.mp-step-$tone .mp-step-dot{border-color:var(--mp-$c);background:var(--mp-$c);color:#fff}
       |.mp-step-$tone .mp-step-label{color:var(--mp-$c-ink)}
       |""".stripMargin
  }.mkString

  private val focusable =
    Seq("mp-tab", "mp-stat-btn", "mp-crumb-btn", "mp-disclosure-btn", "mp-dropzone", "mp-split-handle", "mp-dt-row")

  private val focusRing =
    focusable.map(c => s".$c:focus-visible").mkString(",") +
      "{outline:2px solid var(--mp-brand);outline-offset:-2px;box-shadow:0 0 0 3px var(--mp-focus-ring)}\n"

  val css: String =
    """.mp-card{display:flex;flex-direction:column;align-items:stretch;gap:14px;box-sizing:border-box;min-width:0;padding:20px;border:1px solid var(--mp-border);border-radius:16px;background:var(--mp-surface);box-shadow:0 1px 2px 0 var(--mp-shadow-sm)}
      |.mp-card-sm{gap:12px;padding:14px 16px;border-radius:14px;box-shadow:none}
      |.mp-card-active{border-color:var(--mp-brand-border);box-shadow:0 0 0 3px var(--mp-brand-soft)}
      |.mp-card-centered{align-items:center;padding:48px 24px;text-align:center}
      |.mp-card-centered>.mp-card-head{justify-content:center}
      |.mp-card-head{display:flex;flex-direction:row;flex-wrap:wrap;align-items:center;justify-content:space-between;gap:10px}
      |.mp-card-titles{display:flex;flex-direction:column;gap:3px;flex:0 1 auto;min-width:0}
      |.mp-card-title-row{display:flex;flex-direction:row;flex-wrap:wrap;align-items:center;gap:8px;min-width:0}
      |.mp-card-title{margin:0;font-size:18px;font-weight:700;line-height:1.35;color:var(--mp-ink)}
      |.mp-card-sm .mp-card-title{font-size:14px;font-weight:800}
      |.mp-card-icon{display:flex;align-items:center;justify-content:center;flex:none;width:30px;height:30px;border-radius:8px;background:var(--mp-brand-soft);color:var(--mp-brand)}
      |.mp-card-sm .mp-card-icon{width:28px;height:28px}
      |.mp-card-subtitle{margin:0;font-size:13px;line-height:1.5;color:var(--mp-ink-muted)}
      |.mp-card-actions{display:flex;flex-direction:row;flex-wrap:wrap;align-items:center;gap:6px}
      |.mp-tabs{display:flex;flex-direction:row;flex-wrap:wrap;align-items:flex-end;gap:4px;width:100%;border-bottom:1px solid var(--mp-border-strong)}
      |.mp-tabs-sm{gap:2px;border-bottom-color:var(--mp-border)}
      |.mp-tab{display:flex;flex-direction:row;align-items:center;gap:7px;margin:0 0 -1px;padding:9px 15px;border:0;border-bottom:2px solid transparent;border-radius:8px 8px 0 0;background:transparent;color:var(--mp-ink-secondary);font-family:inherit;font-size:13px;font-weight:600;cursor:pointer;transition:background .14s ease-out,color .14s ease-out}
      |.mp-tabs-sm .mp-tab{gap:5px;padding:7px 12px;font-size:12px}
      |.mp-tab:hover{background:var(--mp-surface-hover);color:var(--mp-ink)}
      |.mp-tab-active,.mp-tab-active:hover{border-bottom-color:var(--mp-brand);background:var(--mp-brand-soft);color:var(--mp-brand-ink);font-weight:700}
      |.mp-tab-count{padding:1px 6px;border-radius:999px;background:var(--mp-surface-alt);color:var(--mp-ink-muted);font-size:11px;font-weight:700}
      |.mp-tab-active .mp-tab-count{background:var(--mp-brand-soft);color:var(--mp-brand)}
      |.mp-tab-panel{display:contents}
      |.mp-disclosure{display:flex;flex-direction:column;align-items:stretch;width:100%}
      |.mp-disclosure-btn{display:flex;flex-direction:row;align-items:center;gap:8px;width:100%;margin:0;padding:8px 6px;border:0;border-radius:8px;background:transparent;color:var(--mp-ink-secondary);font-family:inherit;font-size:13px;font-weight:600;text-align:left;cursor:pointer}
      |.mp-disclosure-btn:hover{background:var(--mp-surface-hover);color:var(--mp-ink)}
      |.mp-disclosure-chevron{display:flex;flex:none;transition:transform .14s ease-out}
      |.mp-disclosure-open>.mp-disclosure-btn .mp-disclosure-chevron{transform:rotate(90deg)}
      |.mp-disclosure-title{min-width:0;overflow-wrap:anywhere}
      |.mp-disclosure-body{display:flex;flex-direction:column;align-items:stretch;gap:10px;padding:6px 6px 10px 29px;font-size:13px;line-height:1.55;color:var(--mp-ink-secondary)}
      |.mp-accordion{display:flex;flex-direction:column;align-items:stretch;overflow:hidden;border:1px solid var(--mp-border);border-radius:12px;background:var(--mp-surface)}
      |.mp-accordion .mp-disclosure+.mp-disclosure{border-top:1px solid var(--mp-border)}
      |.mp-accordion .mp-disclosure-btn{padding:12px 14px;border-radius:0;font-size:14px;color:var(--mp-ink)}
      |.mp-accordion .mp-disclosure-body{padding:0 14px 14px 37px}
      |.mp-stepper{display:flex;flex-direction:row;align-items:flex-start;width:100%;margin:0;padding:10px 4px 6px;list-style:none}
      |.mp-step{position:relative;display:flex;flex-direction:column;align-items:center;gap:6px;flex:1 1 0;min-width:0;text-align:center}
      |.mp-step+.mp-step::before{content:"";position:absolute;top:11px;right:50%;width:100%;height:2px;background:var(--mp-border)}
      |.mp-step-done+.mp-step::before{background:var(--mp-emerald)}
      |.mp-step-dot{position:relative;z-index:1;display:flex;align-items:center;justify-content:center;box-sizing:border-box;width:24px;height:24px;border:2px solid var(--mp-border-strong);border-radius:999px;background:var(--mp-surface);color:var(--mp-ink-muted);font-size:11px;font-weight:800}
      |.mp-step-done .mp-step-dot{border-color:var(--mp-emerald);background:var(--mp-emerald);color:#fff}
      |.mp-step-label{font-size:11px;font-weight:600;line-height:1.3;color:var(--mp-ink-muted);overflow-wrap:anywhere}
      |.mp-step-done .mp-step-label{color:var(--mp-emerald-ink)}
      |.mp-step-now .mp-step-label{font-weight:800}
      |.mp-crumbs{display:flex;min-width:0}
      |.mp-crumbs-list{display:flex;flex-direction:row;flex-wrap:wrap;align-items:center;gap:6px;min-width:0;margin:0;padding:0;list-style:none;font-size:14px;color:var(--mp-ink-muted)}
      |.mp-crumb{display:flex;flex-direction:row;align-items:center;gap:6px;min-width:0}
      |.mp-crumb-btn,.mp-crumb-text{display:flex;flex-direction:row;align-items:center;gap:6px;min-width:0}
      |.mp-crumb-btn{margin:0;padding:3px 7px;border:0;border-radius:7px;background:transparent;color:var(--mp-ink-secondary);font-family:inherit;font-size:inherit;font-weight:600;cursor:pointer}
      |.mp-crumb-btn:hover{background:var(--mp-surface-hover);color:var(--mp-brand)}
      |.mp-crumb-sep{display:flex;color:var(--mp-border-strong)}
      |.mp-crumb[aria-current] .mp-crumb-text{color:var(--mp-ink);font-weight:700}
      |.mp-crumb[aria-current] .mp-icon{color:var(--mp-brand)}
      |.mp-kv{display:flex;flex-direction:column;align-items:stretch;gap:8px;width:100%;margin:0;padding:0;list-style:none}
      |.mp-kv-item{display:flex;flex-direction:row;align-items:baseline;justify-content:space-between;gap:16px;min-width:0;font-size:13px}
      |.mp-kv-label{color:var(--mp-ink-secondary);line-height:1.4}
      |.mp-kv-value{min-width:0;color:var(--mp-ink);font-weight:700;line-height:1.4;text-align:right;overflow-wrap:anywhere;font-variant-numeric:tabular-nums}
      |.mp-kv-strong{font-size:16px}
      |.mp-kv-strong .mp-kv-label{color:var(--mp-ink);font-weight:700}
      |.mp-kv-strong .mp-kv-value{font-weight:800}
      |.mp-kv-lined{gap:0}
      |.mp-kv-lined .mp-kv-item{padding:9px 0;border-bottom:1px solid var(--mp-border)}
      |.mp-kv-lined .mp-kv-item:last-child{border-bottom:0}
      |.mp-kv-stacked .mp-kv-item,.mp-kv-columns .mp-kv-item{flex-direction:column;align-items:flex-start;justify-content:flex-start;gap:2px}
      |.mp-kv-stacked .mp-kv-label,.mp-kv-columns .mp-kv-label{font-size:12px;font-weight:600;color:var(--mp-ink-muted)}
      |.mp-kv-stacked .mp-kv-value,.mp-kv-columns .mp-kv-value{font-size:14px;font-weight:600;text-align:left}
      |.mp-kv-columns{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(170px,100%),1fr));gap:14px 20px}
      |.mp-stat-grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(150px,100%),1fr));gap:14px;width:100%}
      |.mp-stat{display:flex;flex-direction:column;align-items:stretch;justify-content:space-between;gap:10px;box-sizing:border-box;min-width:0;margin:0;padding:16px 18px;border:1px solid var(--mp-border);border-radius:16px;background:var(--mp-surface);color:var(--mp-ink);font-family:inherit;text-align:left}
      |.mp-stat-btn{cursor:pointer;transition:border-color .14s ease-out,box-shadow .14s ease-out}
      |.mp-stat-btn:hover{border-color:var(--mp-brand-border);box-shadow:0 6px 18px -8px var(--mp-shadow-md)}
      |.mp-stat-head{display:flex;flex-direction:row;align-items:flex-start;justify-content:space-between;gap:10px}
      |.mp-stat-label{min-width:0;font-size:12px;font-weight:600;line-height:1.35;color:var(--mp-ink-secondary)}
      |.mp-stat-icon{display:flex;align-items:center;justify-content:center;flex:none;width:34px;height:34px;border-radius:10px;background:var(--mp-surface-alt);color:var(--mp-ink-secondary)}
      |.mp-stat-value{font-size:28px;font-weight:800;line-height:1.1;letter-spacing:-.6px;overflow-wrap:anywhere;font-variant-numeric:tabular-nums}
      |.mp-stat-danger .mp-stat-value{color:var(--mp-rose)}
      |.mp-stat-success:not(:has(.mp-stat-icon)) .mp-stat-value{color:var(--mp-emerald)}
      |.mp-stat-note{font-size:12px;line-height:1.35;color:var(--mp-ink-muted)}
      |.mp-stat-sm{gap:3px;padding:10px 12px;border-radius:12px}
      |.mp-stat-sm .mp-stat-value{font-size:18px;letter-spacing:0;line-height:1.25}
      |.mp-stat-sm .mp-stat-note{font-size:11px}
      |.mp-empty{display:flex;flex-direction:column;align-items:center;justify-content:center;gap:10px;padding:48px 24px;border:1px dashed var(--mp-border-strong);border-radius:18px;background:var(--mp-surface);text-align:center}
      |.mp-empty-icon{display:flex;align-items:center;justify-content:center;width:52px;height:52px;border-radius:16px;background:var(--mp-brand-soft);color:var(--mp-brand)}
      |.mp-empty-title{margin:4px 0 0;font-size:17px;font-weight:700;color:var(--mp-ink)}
      |.mp-empty-text{max-width:420px;margin:0;font-size:14px;line-height:1.55;color:var(--mp-ink-muted)}
      |.mp-badge{display:inline-flex;flex-direction:row;align-items:center;gap:5px;box-sizing:border-box;max-width:100%;padding:3px 9px;border:1px solid var(--mp-border);border-radius:999px;background:var(--mp-surface-alt);color:var(--mp-ink-secondary);font-size:12px;font-weight:600;line-height:1.2}
      |.mp-avatar{display:flex;align-items:center;justify-content:center;flex:none;width:32px;height:32px;border-radius:999px;background:linear-gradient(to bottom right,#4f46e5,#7c3aed);color:#fff;font-size:12px;font-weight:800;letter-spacing:.3px;line-height:1}
      |.mp-avatar-sm{width:24px;height:24px;font-size:10px}
      |.mp-avatar-lg{width:40px;height:40px;font-size:14px}
      |.mp-pager{display:flex;flex-direction:row;flex-wrap:wrap;align-items:center;justify-content:space-between;gap:10px;font-size:12px;color:var(--mp-ink-muted)}
      |.mp-pager-controls,.mp-pager-group{display:flex;flex-direction:row;flex-wrap:wrap;align-items:center;gap:8px}
      |.mp-pager-group{gap:5px}
      |.mp-pager-page{padding:0 4px;font-weight:700;font-variant-numeric:tabular-nums}
      |.mp-split{display:flex;flex-direction:row;align-items:stretch;box-sizing:border-box;width:100%;min-height:440px;border:1px solid var(--mp-border);border-radius:14px;background:var(--mp-surface);box-shadow:0 1px 4px 0 var(--mp-shadow-sm)}
      |.mp-split-list{display:flex;flex-direction:column;flex:1 1 0;min-width:0;width:100%}
      |.mp-split-list>:first-child{border-top-left-radius:13px}
      |.mp-split-list:not(.mp-split-list-narrow)>:first-child,.mp-split-detail-head{border-top-right-radius:13px}
      |.mp-split-list-narrow{flex-grow:0;flex-shrink:0}
      |.mp-split-handle{display:flex;align-items:center;justify-content:center;flex:none;width:10px;border:0 solid var(--mp-border);border-width:0 1px;background:var(--mp-surface-alt);cursor:col-resize;user-select:none;touch-action:none;transition:background .12s ease-out}
      |.mp-split-handle:hover{border-color:var(--mp-brand-border);background:var(--mp-brand-soft)}
      |.mp-split-grip{width:3px;height:34px;border-radius:999px;background:var(--mp-border-strong)}
      |.mp-split-detail{display:flex;flex-direction:column;flex:1 1 0;min-width:0;max-height:78vh;border-radius:0 13px 13px 0;background:var(--mp-surface)}
      |.mp-split-detail-head{display:flex;flex-direction:row;align-items:center;justify-content:space-between;gap:10px;flex:none;padding:9px 16px;border-bottom:1px solid var(--mp-border);background:var(--mp-surface-alt)}
      |.mp-split-detail-title,.mp-split-detail-actions{display:flex;flex-direction:row;align-items:center;gap:8px;min-width:0}
      |.mp-split-detail-title{font-size:13px;font-weight:700;color:var(--mp-ink-secondary)}
      |.mp-split-detail-actions{flex:none;gap:6px}
      |.mp-split-detail-body{display:flex;flex-direction:column;gap:14px;flex:1 1 auto;min-height:0;padding:18px 20px;overflow-y:auto}
      |.mp-dt-pane-title{margin:0;font-size:15px;font-weight:800;color:var(--mp-ink)}
      |.mp-dt-root .mp-pager{padding:10px 16px;border-top:1px solid var(--mp-border)}
      |.mp-split-back{display:none}
      |.mp-dropzone{display:flex;flex-direction:row;flex-wrap:wrap;align-items:center;justify-content:center;gap:10px;box-sizing:border-box;width:100%;padding:18px 16px;border:2px dashed var(--mp-border-strong);border-radius:12px;background:var(--mp-surface-alt);cursor:pointer;transition:border-color .14s ease-out,background .14s ease-out}
      |.mp-dropzone>*{pointer-events:none}
      |.mp-dropzone:hover{border-color:var(--mp-brand)}
      |.mp-dropzone-sm{padding:11px 12px;border-radius:10px}
      |.mp-dropzone-active{border-color:var(--mp-brand);background:var(--mp-brand-soft);box-shadow:0 0 0 3px var(--mp-brand-border)}
      |.mp-dropzone-disabled,.mp-dropzone-disabled:hover{border-color:var(--mp-border);opacity:.6;cursor:not-allowed}
      |.mp-dropzone-icon{display:flex;align-items:center;justify-content:center;flex:none;width:36px;height:36px;border-radius:999px;background:var(--mp-brand-soft);color:var(--mp-brand)}
      |.mp-dropzone-sm .mp-dropzone-icon{width:28px;height:28px}
      |.mp-dropzone-texts{display:flex;flex-direction:column;align-items:flex-start;gap:2px;min-width:0;text-align:left}
      |.mp-dropzone-title{font-size:13px;font-weight:700;color:var(--mp-ink)}
      |.mp-dropzone-sm .mp-dropzone-title{font-size:12px}
      |.mp-dropzone-hint{font-size:11px;color:var(--mp-ink-muted)}
      |.mp-input-date{font-family:inherit;min-height:20px}
      |.mp-input-date::-webkit-date-and-time-value{text-align:left}
      |html[data-theme="dark"] .mp-input-date{color-scheme:dark}
      |@media (max-width:960px){
      |.mp-split{flex-direction:column;min-height:0}
      |.mp-split-list-narrow,.mp-split-handle{display:none}
      |.mp-split-detail{flex:0 0 auto;width:100%;max-height:none;border-radius:13px}
      |.mp-split-detail-head{border-radius:13px 13px 0 0}
      |.mp-split-back{display:inline-flex}
      |}
      |@media (max-width:640px){
      |.mp-crumb-wide{display:none}
      |.mp-card{padding:14px}
      |.mp-card-centered{padding:32px 16px}
      |.mp-stat{padding:12px 14px}
      |.mp-stat-value{font-size:22px}
      |.mp-stat-sm .mp-stat-value{font-size:16px}
      |}
      |""".stripMargin + tones + focusRing
end LayoutTheme
