package mpbuilder.ui.kit.theme

/** CSS of the field and form components (`FieldChrome`, `TextField`, …) and tooltips; part of `KitTheme.css`.
  *
  * The box takes its colours from the attributes of the control inside it (`:has(…)`), so the state is written down once,
  * where assistive technology reads it too.
  */
object FieldTheme:

  val css: String =
    """.mp-form { gap: 10px; width: 100%; }
      |.mp-field-head { flex-direction: row; align-items: center; gap: 5px; }
      |.mp-field-label { flex-direction: row; gap: 3px; font-size: 13px; font-weight: 600; line-height: 1.35; color: var(--mp-ink-secondary); }
      |.mp-field-star { color: var(--mp-rose); }
      |.mp-input-box { flex-direction: row; align-items: center; gap: 8px; width: 100%; min-height: 40px; padding: 0 11px; border: 1px solid var(--mp-border-strong); border-radius: 10px; background-color: var(--mp-surface); color: var(--mp-ink); transition: all 120ms ease-out; }
      |.mp-input-box:hover { border-color: var(--mp-ink-muted); }
      |.mp-input-box:focus-within { border-color: var(--mp-brand); box-shadow: 0 0 0 3px var(--mp-focus-ring); }
      |.mp-input-box-sm { min-height: 32px; padding: 0 9px; border-radius: 8px; gap: 6px; }
      |.mp-input-box:has([data-tone="success"]) { border-color: var(--mp-emerald); }
      |.mp-input-box:has([data-tone="warning"]) { border-color: var(--mp-amber); }
      |.mp-input-box:has([data-tone="warning"]):focus-within { box-shadow: 0 0 0 3px var(--mp-amber-ring); }
      |.mp-input-box:has([aria-invalid="true"]) { border-color: var(--mp-rose); }
      |.mp-input-box:has([aria-invalid="true"]):focus-within { box-shadow: 0 0 0 3px var(--mp-rose-ring); }
      |.mp-input-box:has(.mp-input-native:read-only:not(select, [type="range"]), .mp-slider[aria-readonly="true"]) { border-style: dashed; background-color: var(--mp-surface-alt); }
      |.mp-input-box:has(.mp-input-native:disabled) { border-style: solid; border-color: var(--mp-border); background-color: var(--mp-surface-alt); opacity: 0.65; cursor: not-allowed; }
      |.mp-input-native { flex: 1 1 0; min-width: 0; padding: 9px 0; border: 0 none transparent; outline: none; background-color: transparent; color: var(--mp-ink); font-family: inherit; font-size: 14px; line-height: 1.4; }
      |.mp-input-native:disabled { cursor: not-allowed; }
      |.mp-input-box-sm .mp-input-native { padding: 5px 0; font-size: 13px; }
      |.mp-input-addon { flex-direction: row; align-items: center; gap: 6px; flex-shrink: 0; color: var(--mp-ink-muted); font-size: 13px; font-weight: 600; white-space: nowrap; }
      |.mp-input-action { flex-direction: row; align-items: center; justify-content: center; width: 24px; height: 24px; flex-shrink: 0; padding: 0; border: 0 none transparent; border-radius: 6px; background-color: transparent; color: var(--mp-ink-muted); cursor: pointer; }
      |.mp-input-action:hover { background-color: var(--mp-surface-hover); color: var(--mp-ink); }
      |.mp-spinner { display: block; width: 14px; height: 14px; flex-shrink: 0; border-radius: 50%; border: 2px solid; border-color: currentColor transparent currentColor currentColor; opacity: .7; animation: mp-spin .8s linear infinite; }
      |@keyframes mp-spin { to { transform: rotate(360deg); } }
      |.mp-field-foot { flex-direction: row; align-items: flex-start; justify-content: space-between; gap: 8px; }
      |.mp-field-foot-reserved { min-height: 17px; }
      |.mp-field-foot:not(.mp-field-foot-reserved):not(:has(.mp-field-msg, .mp-field-help, .mp-field-count)) { margin-top: -6px; }
      |.mp-field-msgs { gap: 2px; flex-grow: 1; min-width: 0; font-size: 12px; line-height: 1.4; }
      |.mp-field-help { color: var(--mp-ink-muted); }
      |.mp-field-msg { flex-direction: row; align-items: center; gap: 5px; font-weight: 600; }
      |.mp-field-msg-error { color: var(--mp-rose-ink); }
      |.mp-field-msg-warning { color: var(--mp-amber-ink); }
      |.mp-field-msg-success { color: var(--mp-emerald-ink); }
      |.mp-field-msg-info { color: var(--mp-ink-secondary); font-weight: 400; }
      |.mp-field-count { flex-shrink: 0; font-size: 11px; line-height: 1.5; font-variant-numeric: tabular-nums; color: var(--mp-ink-muted); }
      |.mp-field-count-near { color: var(--mp-amber-ink); font-weight: 600; }
      |.mp-field-count-over { color: var(--mp-rose-ink); font-weight: 700; }
      |.mp-input-number { font-variant-numeric: tabular-nums; }
      |.mp-input-code { font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; font-size: 12px; line-height: 1.5; }
      |.mp-input-box-area { align-items: flex-start; }
      |textarea.mp-input-native { resize: vertical; min-height: 2.9em; }
      |select.mp-input-native { appearance: none; -webkit-appearance: none; cursor: pointer; text-overflow: ellipsis; padding-right: 26px; margin-right: -30px; }
      |select.mp-input-native option { background-color: var(--mp-surface); color: var(--mp-ink); }
      |.mp-input-steps { flex-direction: row; gap: 2px; flex-shrink: 0; }
      |.mp-input-chevron { flex-direction: row; flex-shrink: 0; color: var(--mp-ink-muted); pointer-events: none; }
      |.mp-input-box-select:has(input) .mp-input-chevron { display: none; }
      |.mp-form-row { flex-direction: row; flex-wrap: wrap; gap: 10px 14px; width: 100%; }
      |.mp-form-row > *, .mp-form-row > .mp-contents > * { flex: 1 1 170px; min-width: 0; }
      |.mp-form-section { gap: 10px; width: 100%; }
      |.mp-form-section-title { font-size: 15px; font-weight: 700; color: var(--mp-ink); }
      |.mp-form-section-note { font-size: 13px; line-height: 1.5; color: var(--mp-ink-secondary); }
      |.mp-form-actions { flex-direction: row; flex-wrap: wrap; align-items: center; gap: 10px; margin-top: 6px; }
      |.mp-error-summary { gap: 8px; padding: 12px 14px; border: 1px solid var(--mp-rose); border-radius: 12px; background-color: var(--mp-rose-soft); color: var(--mp-rose-ink); font-size: 13px; }
      |.mp-error-summary-title { flex-direction: row; align-items: center; gap: 7px; font-weight: 700; }
      |.mp-error-summary-list { display: flex; flex-direction: column; gap: 4px; padding: 0; margin: 0; list-style: none; }
      |.mp-error-summary-link { flex-direction: row; flex-wrap: wrap; gap: 6px; padding: 2px 0; border: 0 none transparent; background-color: transparent; color: var(--mp-rose-ink); font-family: inherit; font-size: 13px; text-align: left; cursor: pointer; }
      |.mp-error-summary-link:hover { text-decoration: underline; }
      |.mp-error-summary-name { font-weight: 700; }
      |.mp-tooltip { position: relative; display: inline-flex; flex-shrink: 0; }
      |.mp-tooltip-bubble { display: none; position: absolute; bottom: calc(100% + 7px); left: 50%; transform: translate(-50%, 0); z-index: 75; width: max-content; max-width: min(260px, 80vw); padding: 6px 10px; border-radius: 8px; background-color: var(--mp-inverse-bg); color: var(--mp-inverse-ink); font-size: 12px; font-weight: 500; line-height: 1.4; pointer-events: none; box-shadow: 0 10px 24px -6px var(--mp-shadow-lg); }
      |.mp-tooltip:not(.mp-tooltip-dismissed):is(:hover, :focus-within) > .mp-tooltip-bubble { display: block; }
      |.mp-tooltip-hint { flex-direction: row; align-items: center; justify-content: center; width: 18px; height: 18px; padding: 0; border: 0 none transparent; border-radius: 999px; background-color: transparent; color: var(--mp-ink-muted); cursor: pointer; }
      |.mp-tooltip-hint:hover, .mp-tooltip-hint:focus { color: var(--mp-brand); }
      |""".stripMargin
