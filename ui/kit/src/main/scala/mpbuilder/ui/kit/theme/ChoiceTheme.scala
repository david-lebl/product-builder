package mpbuilder.ui.kit.theme

/** Styles of the choice components (`ChoiceGroup`, `Checkbox`, `Switch`, `Chip`, `CardButton`, `MultiSelect`); part of
  * `FieldTheme.css`.
  *
  * Plain CSS, because nearly every rule depends on the native input inside (`:has(:checked)`), and `kyo.Style` has no
  * such selectors. In the card, pill and segmented looks the input itself is invisible but still there for keyboard and
  * screen readers.
  */
object ChoiceTheme:

  val css: String =
    """.mp-choices{gap:8px;min-width:0}
      |.mp-choices-list{gap:9px}
      |.mp-choices-cards,.mp-choices-pills{flex-direction:row;flex-wrap:wrap;align-items:stretch}
      |.mp-choices-cards{gap:10px}
      |.mp-choices-pills.mp-choices-sm{gap:6px}
      |.mp-choice{position:relative;flex-direction:row;align-items:flex-start;justify-content:flex-start;text-align:left;gap:9px;min-width:0;cursor:pointer;color:var(--mp-ink);font-size:14px;line-height:1.4}
      |.mp-choice:has(:disabled){cursor:not-allowed;opacity:.55}
      |.mp-choice-body{display:flex;flex-direction:column;align-items:stretch;justify-content:flex-start;gap:4px;min-width:0;flex:1 1 auto}
      |.mp-choice-main{display:flex;flex-direction:row;align-items:center;justify-content:flex-start;gap:6px;min-width:0}
      |.mp-choice-main>:not(.mp-choice-label){flex:none;white-space:nowrap}
      |.mp-choice-main~*{font-size:12px;color:var(--mp-ink-muted)}
      |.mp-choice input,.mp-check input{flex:none;width:17px;height:17px;margin:1px 0 0;accent-color:var(--mp-brand);cursor:inherit}
      |.mp-choices-sm .mp-choice{font-size:13px}
      |.mp-choices-list.mp-choices-sm{gap:7px}
      |.mp-choices-list.mp-choices-sm input,.mp-check-sm input{width:15px;height:15px}
      |.mp-choices[aria-invalid="true"] input,.mp-check input[aria-invalid="true"]{outline:2px solid var(--mp-rose);outline-offset:1px;border-radius:4px}
      |.mp-choices:not(.mp-choices-list)>.mp-choice>input{position:absolute;inset:0;width:100%;height:100%;margin:0;opacity:0;outline:none}
      |.mp-choices:not(.mp-choices-list)>.mp-choice:has(:focus-visible){outline:2px solid var(--mp-brand);outline-offset:2px}
      |.mp-choices-cards>.mp-choice{flex:1 1 200px;padding:12px 14px;border:1px solid var(--mp-border);border-radius:12px;background:var(--mp-surface);transition:border-color 140ms,background 140ms}
      |.mp-choices-cards>.mp-choice:hover:not(:has(:disabled)){border-color:var(--mp-brand-border);background:var(--mp-surface-alt)}
      |.mp-choices-cards>.mp-choice:has(:checked){border-color:var(--mp-brand);background:var(--mp-brand-soft);box-shadow:inset 0 0 0 1px var(--mp-brand),0 0 0 3px var(--mp-focus-ring)}
      |.mp-choices-cards .mp-choice-main{justify-content:space-between}
      |.mp-choices-cards .mp-choice-label{font-weight:700}
      |.mp-choices-cards[aria-invalid="true"]>.mp-choice,.mp-choices-pills[aria-invalid="true"]>.mp-choice{border-color:var(--mp-rose)}
      |.mp-choices-pills>.mp-choice,.mp-pick{align-items:center;padding:7px 14px;border:1px solid var(--mp-border);border-radius:999px;background:var(--mp-surface);color:var(--mp-ink-secondary);font-size:13px;font-weight:600;line-height:1.35;transition:border-color 140ms,background 140ms,color 140ms}
      |.mp-choices-pills>.mp-choice:hover:not(:has(:disabled)):not(:has(:checked)):not(.mp-choice-other),.mp-pick:hover:not(:disabled):not(.mp-pick-on){border-color:var(--mp-brand-border);background:var(--mp-brand-soft);color:var(--mp-brand)}
      |.mp-choices-pills>.mp-choice:has(:checked),.mp-choices-pills>.mp-choice-other,.mp-pick-on{border-color:var(--mp-brand);background:var(--mp-brand);color:#fff}
      |.mp-choices-pills>.mp-choice-other{cursor:default}
      |.mp-choices-pills.mp-choices-sm>.mp-choice,.mp-pick-sm{padding:4px 10px;font-size:12px}
      |.mp-choices-pills.mp-choices-full>.mp-choice{flex:1 1 0;justify-content:center}
      |.mp-choices-full .mp-choice-body{align-items:center}
      |.mp-choices-pills .mp-count-pill,.mp-pick .mp-count-pill{background:var(--mp-surface-alt);color:var(--mp-ink-muted)}
      |.mp-choices-pills :checked~.mp-choice-body .mp-count-pill,.mp-pick-on .mp-count-pill{background:rgba(255,255,255,.22);color:#fff}
      |.mp-choices-segmented{align-self:flex-start;flex-direction:row;align-items:stretch;gap:2px;padding:3px;border:1px solid var(--mp-border);border-radius:11px;background:var(--mp-surface-alt);max-width:100%}
      |.mp-choices-segmented.mp-choices-full{align-self:stretch}
      |.mp-choices-segmented>.mp-choice{align-items:center;justify-content:center;padding:6px 12px;border-radius:8px;color:var(--mp-ink-muted);font-size:13px;font-weight:700;line-height:1.2;white-space:nowrap}
      |.mp-choices-segmented.mp-choices-sm>.mp-choice{padding:5px 10px;font-size:12px}
      |.mp-choices-segmented.mp-choices-full>.mp-choice{flex:1 1 0}
      |.mp-choices-segmented>.mp-choice .mp-choice-body{flex:0 1 auto}
      |.mp-choices-segmented>.mp-choice:hover{color:var(--mp-ink)}
      |.mp-choices-segmented>.mp-choice:has(:checked){background:var(--mp-surface);color:var(--mp-ink);box-shadow:0 1px 3px var(--mp-shadow-md)}
      |.mp-check-row{flex-direction:row;align-items:center;gap:6px;min-width:0}
      |.mp-check{flex-direction:row;align-items:flex-start;justify-content:flex-start;text-align:left;gap:9px;min-width:0;cursor:pointer;color:var(--mp-ink);font-size:14px;line-height:1.4}
      |.mp-check:has(:disabled){cursor:not-allowed;opacity:.6}
      |.mp-check-sm{font-size:13px}
      |.mp-check-label{display:flex;flex-direction:row;justify-content:flex-start;gap:3px;min-width:0}
      |.mp-check input.mp-switch{appearance:none;-webkit-appearance:none;position:relative;width:36px;height:20px;margin:0;border-radius:999px;background:var(--mp-border-strong);transition:background 140ms}
      |.mp-check input.mp-switch::after{content:"";position:absolute;top:2px;left:2px;width:16px;height:16px;border-radius:50%;background:#fff;box-shadow:0 1px 2px rgba(15,23,42,.35);transition:transform 140ms}
      |.mp-check input.mp-switch:checked{background:var(--mp-brand)}
      |.mp-check input.mp-switch:checked::after{transform:translateX(16px)}
      |.mp-check input:focus-visible,.mp-choices-list input:focus-visible,.mp-pick:focus-visible,.mp-card-btn:focus-visible{outline:2px solid var(--mp-brand);outline-offset:2px}
      |.mp-check-card{flex:1 1 200px;min-width:0;gap:6px;padding:12px 14px;border:1px solid var(--mp-border);border-radius:12px;background:var(--mp-surface)}
      |.mp-check-card>.mp-check-row>.mp-check{flex:1 1 auto}
      |.mp-check-card .mp-check-label{font-weight:700;font-size:13px}
      |.mp-check-card:has(>.mp-check-row input:checked){border-color:var(--mp-brand);background:var(--mp-brand-soft);box-shadow:inset 0 0 0 1px var(--mp-brand)}
      |.mp-check-card-body{gap:8px;margin-top:2px;padding-top:8px;border-top:1px solid var(--mp-border)}
      |.mp-pick,.mp-tag{display:inline-flex;flex-direction:row;gap:6px;font-family:inherit;cursor:pointer}
      |.mp-pick:disabled{opacity:.55;cursor:not-allowed}
      |.mp-pick>*{pointer-events:none}
      |.mp-tag{align-items:center;gap:4px;padding:2px 7px;border:1px solid var(--mp-brand-border);border-radius:6px;background:var(--mp-brand-soft);color:var(--mp-brand-ink);font-size:11px;font-weight:700;cursor:default}
      |.mp-tag-remove{align-items:center;padding:2px;border:0;border-radius:4px;background:transparent;color:inherit;cursor:pointer}
      |.mp-tag-remove:hover{background:var(--mp-brand-border)}
      |.mp-card-btn{display:flex;flex:1 1 200px;flex-direction:column;align-items:stretch;gap:4px;min-width:0;padding:10px 12px;border:1px solid var(--mp-border);border-radius:12px;background:var(--mp-surface);color:var(--mp-ink);font-family:inherit;text-align:left;cursor:pointer;transition:border-color 140ms,background 140ms}
      |.mp-card-btn:hover{border-color:var(--mp-brand-border);background:var(--mp-surface-alt)}
      |.mp-ms{flex-direction:row;flex-wrap:wrap;align-items:center;gap:6px;min-width:0}
      |.mp-ms-tags{flex-direction:row;flex-wrap:wrap;gap:4px}
      |.mp-ms-box{position:relative;flex:1 1 210px;min-width:0}
      |.mp-ms-menu{position:absolute;top:100%;left:0;right:0;z-index:60;margin-top:4px;padding:8px;gap:8px;border:1px solid var(--mp-border-strong);border-radius:10px;background:var(--mp-surface);box-shadow:0 10px 28px var(--mp-shadow-md)}
      |.mp-ms-options{max-height:220px;overflow-y:auto;padding:2px}
      |.mp-ms-foot{flex-direction:row;justify-content:space-between;align-items:center;padding-top:7px;border-top:1px solid var(--mp-border)}
      |.mp-combo-none{color:var(--mp-ink-muted)}
      |@media (max-width:640px){.mp-choices-cards>.mp-choice,.mp-check-card,.mp-card-btn{flex-basis:140px}}
      |""".stripMargin
