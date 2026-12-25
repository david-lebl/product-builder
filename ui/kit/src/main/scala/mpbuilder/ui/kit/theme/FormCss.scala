package mpbuilder.ui.kit.theme

/** Styles of the form components: field chrome, inputs, tooltips and form layout. */
private[theme] object FormCss:

  val css: String =
    """.mp-field-label { flex-direction: row; align-items: center; gap: 4px; font-size: 13px; font-weight: 600; color: var(--mp-ink-secondary); line-height: 1.3; }
      |.mp-field-label-sm { font-size: 12px; }
      |.mp-field-required { color: var(--mp-rose); font-weight: 700; }
      |.mp-input-box { flex-direction: row; align-items: center; gap: 8px; width: 100%; min-height: 40px; padding: 0 11px; border-radius: 10px; border-width: 1px; border-style: solid; border-color: var(--mp-border-strong); background-color: var(--mp-surface); color: var(--mp-ink); transition: border-color 120ms ease-out, box-shadow 120ms ease-out, background-color 120ms ease-out; }
      |.mp-input-box:hover { border-color: var(--mp-ink-muted); }
      |.mp-input-box:focus-within { border-color: var(--mp-brand); box-shadow: 0 0 0 3px var(--mp-focus-ring); }
      |.mp-input-box-sm { min-height: 32px; padding: 0 9px; border-radius: 8px; gap: 6px; }
      |.mp-input-box-textarea { align-items: flex-start; padding: 8px 11px; min-height: auto; }
      |.mp-input-box-textarea.mp-input-box-sm { padding: 6px 9px; }
      |.mp-input-box-invalid { border-color: var(--mp-rose); }
      |.mp-input-box-invalid:hover { border-color: var(--mp-rose); }
      |.mp-input-box-invalid:focus-within { border-color: var(--mp-rose); box-shadow: 0 0 0 3px var(--mp-rose-ring); }
      |.mp-input-box-readonly { border-style: dashed; border-color: var(--mp-border-strong); background-color: var(--mp-surface-alt); }
      |.mp-input-box-readonly:hover { border-color: var(--mp-border-strong); }
      |.mp-input-box-disabled { background-color: var(--mp-surface-alt); color: var(--mp-ink-muted); opacity: 0.65; cursor: not-allowed; }
      |.mp-input-box-disabled:hover { border-color: var(--mp-border-strong); }
      |.mp-input-native { flex-grow: 1; flex-shrink: 1; min-width: 0; width: 100%; padding: 8px 0; border-width: 0; border-style: none; border-color: transparent; background-color: transparent; color: var(--mp-ink); font-size: 14px; line-height: 1.4; outline: none; }
      |.mp-input-box-sm .mp-input-native { padding: 5px 0; font-size: 13px; }
      |.mp-input-box-textarea .mp-input-native { padding: 0; resize: vertical; }
      |.mp-input-box-disabled .mp-input-native { color: var(--mp-ink-muted); cursor: not-allowed; }
      |.mp-input-box-disabled select.mp-input-native { cursor: not-allowed; }
      |.mp-input-box-readonly select.mp-input-native { cursor: default; pointer-events: none; }
      |.mp-input-addon { flex-direction: row; align-items: center; gap: 4px; flex-shrink: 0; color: var(--mp-ink-muted); font-size: 13px; font-weight: 600; white-space: nowrap; }
      |.mp-input-box-sm .mp-input-addon { font-size: 12px; }
      |.mp-input-action { flex-direction: row; align-items: center; justify-content: center; width: 24px; height: 24px; flex-shrink: 0; padding: 0; border-radius: 6px; border-width: 0; border-style: none; background-color: transparent; color: var(--mp-ink-muted); cursor: pointer; transition: all 110ms ease-out; }
      |.mp-input-action:hover { background-color: var(--mp-surface-hover); color: var(--mp-ink); }
      |.mp-input-action:disabled { opacity: 0.35; cursor: not-allowed; }
      |.mp-input-action:focus-visible { box-shadow: 0 0 0 2px var(--mp-focus-ring); }
      |.mp-input-steps { flex-direction: row; align-items: center; gap: 2px; flex-shrink: 0; }
      |.mp-field-foot { flex-direction: row; align-items: flex-start; justify-content: space-between; gap: 8px; width: 100%; min-height: 0; }
      |.mp-field-foot:not(:has(.mp-field-counter, .mp-field-messages > :not([hidden]))) { display: none; }
      |.mp-field-helper { font-size: 12px; color: var(--mp-ink-muted); line-height: 1.4; flex-grow: 1; min-width: 0; }
      |.mp-field-error { flex-direction: row; align-items: flex-start; gap: 5px; font-size: 12px; font-weight: 600; color: var(--mp-rose-ink); line-height: 1.4; flex-grow: 1; min-width: 0; }
      |.mp-field-counter { font-size: 11px; font-weight: 600; color: var(--mp-ink-muted); font-variant-numeric: tabular-nums; flex-shrink: 0; white-space: nowrap; }
      |.mp-field-counter-over { color: var(--mp-rose-ink); }
      |.mp-tooltip-wrap { position: relative; display: inline-flex; flex-direction: row; align-items: center; flex-shrink: 0; }
      |.mp-help-btn { flex-direction: row; align-items: center; justify-content: center; width: 18px; height: 18px; padding: 0; border-radius: 999px; border-width: 0; border-style: none; background-color: transparent; color: var(--mp-ink-muted); cursor: pointer; transition: color 120ms ease-out, background-color 120ms ease-out; }
      |.mp-help-btn:hover { color: var(--mp-brand); background-color: var(--mp-brand-soft); }
      |.mp-help-btn:focus-visible { box-shadow: 0 0 0 2px var(--mp-focus-ring); color: var(--mp-brand); }
      |.mp-tooltip-bubble { position: absolute; z-index: 75; width: max-content; max-width: 260px; padding: 6px 10px; border-radius: 8px; background-color: var(--mp-inverse-bg); color: var(--mp-inverse-ink); font-size: 12px; font-weight: 500; line-height: 1.4; white-space: normal; pointer-events: none; opacity: 0; visibility: hidden; transition: opacity 120ms ease-out; box-shadow: 0 10px 24px -6px var(--mp-shadow-lg); }
      |.mp-tooltip-wrap:hover > .mp-tooltip-bubble, .mp-tooltip-wrap:focus-within > .mp-tooltip-bubble { opacity: 1; visibility: visible; }
      |.mp-tooltip-top { bottom: calc(100% + 7px); left: 50%; transform: translate(-50%, 0); }
      |.mp-tooltip-bottom { top: calc(100% + 7px); left: 50%; transform: translate(-50%, 0); }
      |.mp-tooltip-left { right: calc(100% + 7px); top: 50%; transform: translate(0, -50%); }
      |.mp-tooltip-right { left: calc(100% + 7px); top: 50%; transform: translate(0, -50%); }
      |.mp-input-centered { text-align: center; }
      |.mp-input-growing { field-sizing: content; }
      |.mp-form { flex-direction: column; gap: 14px; width: 100%; }
      |.mp-form-grid { display: grid; gap: 12px; width: 100%; }
      |.mp-form-grid-2 { grid-template-columns: repeat(2, minmax(0, 1fr)); }
      |.mp-form-grid-1 { grid-template-columns: minmax(0, 1fr); }
      |.mp-form-grid-3 { grid-template-columns: repeat(3, minmax(0, 1fr)); }
      |.mp-form-grid-4 { grid-template-columns: repeat(4, minmax(0, 1fr)); }
      |.mp-form-span-2 { grid-column: span 2; }
      |.mp-form-span-full { grid-column: 1 / -1; }
      |.mp-form-section { flex-direction: column; gap: 12px; padding: 14px 0 0; border-width: 1px 0 0; border-style: solid; border-color: var(--mp-border) transparent transparent transparent; width: 100%; }
      |.mp-form-actions { flex-direction: row; flex-wrap: wrap; align-items: center; gap: 8px; padding: 4px 0 0; }
      |.mp-field-label-lg { font-size: 14px; }
      |.mp-field-label-text { flex-direction: row; align-items: center; gap: 3px; cursor: pointer; }
      |.mp-field-messages { gap: 2px; flex-grow: 1; min-width: 0; }
      |.mp-field-error .mp-icon { margin-top: 2px; flex-shrink: 0; }
      |.mp-input-box-lg { min-height: 48px; padding: 0 14px; border-radius: 12px; }
      |.mp-input-box-lg .mp-input-native { font-size: 16px; }
      |.mp-form-section-title { font-size: 12px; font-weight: 800; color: var(--mp-ink-secondary); text-transform: uppercase; letter-spacing: 0.4px; }
      |.mp-form-section-text { font-size: 12px; color: var(--mp-ink-muted); line-height: 1.4; }
      |.mp-form-section:first-child { padding: 0; border-width: 0; }
      |.mp-form-issue { flex-direction: row; align-items: center; gap: 8px; padding: 11px 14px; border-radius: 12px; border: 1px solid var(--mp-rose-border); background-color: var(--mp-rose-soft); color: var(--mp-rose-ink); font-size: 13px; line-height: 1.4; width: 100%; }
      |.mp-form-issue .mp-icon { flex-shrink: 0; }
      |@media (max-width: 640px) {
      |.mp-form-grid { grid-template-columns: minmax(0, 1fr); }
      |.mp-form-span-2 { grid-column: auto; }
      |}
      |""".stripMargin
