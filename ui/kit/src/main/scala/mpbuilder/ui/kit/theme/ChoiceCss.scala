package mpbuilder.ui.kit.theme

/** Styles of checkboxes, switches, radio and checkbox groups, combo boxes and multi-selects. */
private[theme] object ChoiceCss:

  val css: String =
    """.mp-check-field { gap: 4px; }
      |.mp-check-row { flex-direction: row; align-items: center; gap: 6px; }
      |.mp-check { flex-direction: row; align-items: flex-start; gap: 9px; min-width: 0; color: var(--mp-ink); font-size: 14px; line-height: 1.4; cursor: pointer; }
      |.mp-check-label { flex-direction: row; flex-wrap: wrap; align-items: baseline; gap: 4px; min-width: 0; }
      |.mp-check-disabled { color: var(--mp-ink-muted); cursor: not-allowed; }
      |.mp-check-field > .mp-field-foot { padding-left: 27px; }
      |.mp-check-field:has(.mp-switch) > .mp-field-foot { padding-left: 45px; }
      |.mp-check-field-sm .mp-check, .mp-choices-sm .mp-check { font-size: 13px; }
      |.mp-check-box, .mp-radio, .mp-switch { -webkit-appearance: none; appearance: none; display: grid; place-content: center; flex-shrink: 0; margin: 0; border: 1px solid var(--mp-border-strong); background-color: var(--mp-surface); color: #ffffff; cursor: inherit; transition: background-color 120ms ease-out, border-color 120ms ease-out, box-shadow 120ms ease-out; }
      |.mp-check-box, .mp-radio { width: 18px; height: 18px; margin-top: 1px; }
      |.mp-check-box { border-radius: 5px; }
      |.mp-radio { border-radius: 999px; }
      |.mp-check:hover > .mp-check-box:enabled, .mp-check:hover > .mp-radio:enabled { border-color: var(--mp-brand); }
      |.mp-check-box:checked, .mp-check-box:indeterminate, .mp-radio:checked, .mp-switch:checked { border-color: var(--mp-brand); background-color: var(--mp-brand); }
      |.mp-check-box:checked::before { content: ""; width: 5px; height: 9px; margin-top: -2px; border: solid currentColor; border-width: 0 2px 2px 0; transform: rotate(45deg); }
      |.mp-check-box:indeterminate::before { content: ""; width: 9px; height: 2px; background-color: currentColor; }
      |.mp-radio:checked::before { content: ""; width: 7px; height: 7px; border-radius: 999px; background-color: currentColor; }
      |.mp-switch { place-content: center start; width: 36px; height: 20px; padding: 0 2px; border-radius: 999px; background-color: var(--mp-border-strong); }
      |.mp-switch::before { content: ""; width: 14px; height: 14px; border-radius: 999px; background-color: #ffffff; box-shadow: 0 1px 2px var(--mp-shadow-md); transition: transform 140ms ease-out; }
      |.mp-switch:checked::before { transform: translate(16px, 0); }
      |.mp-check-box:focus-visible, .mp-radio:focus-visible, .mp-switch:focus-visible { outline: none; border-color: var(--mp-brand); box-shadow: 0 0 0 3px var(--mp-focus-ring); }
      |.mp-check-box:disabled, .mp-radio:disabled, .mp-switch:disabled { opacity: 0.55; }
      |.mp-check-box[aria-invalid="true"], .mp-switch[aria-invalid="true"], [role="radiogroup"][aria-invalid="true"] .mp-radio { border-color: var(--mp-rose); }
      |.mp-choices { gap: 9px; }
      |.mp-choices-row { flex-direction: row; flex-wrap: wrap; gap: 8px 18px; }
      |.mp-choice-text { gap: 2px; flex-grow: 1; min-width: 0; }
      |.mp-choice-description { font-size: 12px; line-height: 1.4; color: var(--mp-ink-muted); }
      |.mp-choice-leading { flex-shrink: 0; color: var(--mp-ink-secondary); }
      |.mp-choice-trailing { flex-shrink: 0; font-weight: 700; font-variant-numeric: tabular-nums; }
      |.mp-choices-cards { gap: 10px; }
      |.mp-choices-cards > .mp-choice { align-items: center; gap: 12px; padding: 13px 15px; border: 1px solid var(--mp-border-strong); border-radius: 12px; background-color: var(--mp-surface); transition: border-color 120ms ease-out, background-color 120ms ease-out, box-shadow 120ms ease-out; }
      |.mp-choices-cards.mp-choices-sm > .mp-choice { gap: 9px; padding: 8px 11px; }
      |.mp-choices-cards > .mp-choice:hover { border-color: var(--mp-ink-muted); }
      |.mp-choices-cards > .mp-choice-on, .mp-choices-cards > .mp-choice-on:hover { border-color: var(--mp-brand); background-color: var(--mp-brand-soft); box-shadow: 0 0 0 1px var(--mp-brand); }
      |.mp-choices-cards > .mp-choice-on .mp-choice-leading { color: var(--mp-brand); }
      |.mp-choices-cards > .mp-choice:has(input:focus-visible) { box-shadow: 0 0 0 3px var(--mp-focus-ring); }
      |.mp-choices-cards > .mp-check-disabled { opacity: 0.65; }
      |.mp-choices-cards > .mp-check-disabled:hover { border-color: var(--mp-border-strong); }
      |.mp-choices-cards .mp-check-label { font-weight: 600; }
      |[role="radiogroup"][aria-invalid="true"].mp-choices-cards > .mp-choice { border-color: var(--mp-rose); }
      |.mp-input-box-combo { position: relative; padding: 0; gap: 0; }
      |.mp-combo-trigger { gap: 12px; width: 100%; min-width: 0; min-height: inherit; padding: 8px 12px; border: 0; border-radius: inherit; background-color: transparent; color: inherit; font-size: 14px; text-align: left; cursor: pointer; outline: none; }
      |.mp-input-box-sm .mp-combo-trigger { padding: 5px 9px; font-size: 13px; }
      |.mp-combo-trigger:disabled { cursor: not-allowed; }
      |.mp-combo-placeholder { flex-grow: 1; color: var(--mp-ink-muted); }
      |.mp-combo-clear { margin-right: 8px; }
      |.mp-combo-chevron { flex-shrink: 0; color: var(--mp-ink-muted); pointer-events: none; }
      |.mp-combo-panel { right: 0; overflow: hidden; }
      |.mp-combo-search { flex-direction: row; align-items: center; gap: 8px; padding: 3px 12px; border-bottom: 1px solid var(--mp-border); color: var(--mp-ink-muted); }
      |.mp-combo-scroll { max-height: 360px; overflow-y: auto; overscroll-behavior: contain; padding: 4px; }
      |.mp-combo-option { flex-direction: row; align-items: center; gap: 12px; width: 100%; padding: 8px 10px; border-radius: 8px; color: var(--mp-ink); cursor: pointer; }
      |.mp-combo-body { flex-direction: row; align-items: center; gap: 12px; flex-grow: 1; min-width: 0; }
      |.mp-combo-leading, .mp-combo-trailing { flex-shrink: 0; }
      |.mp-combo-match { display: inline; }
      |.mp-combo-match > span { display: inline; }
      |.mp-combo-check { width: 16px; flex-shrink: 0; color: var(--mp-brand); }
      |.mp-input-box-tokens { position: relative; padding: 4px 11px 4px 6px; }
      |.mp-tokens { flex-direction: row; flex-wrap: wrap; align-items: center; gap: 5px; flex-grow: 1; min-width: 0; cursor: text; }
      |.mp-token { gap: 4px; max-width: 100%; padding: 3px 4px 3px 9px; border: 1px solid var(--mp-brand-border); border-radius: 7px; background-color: var(--mp-brand-soft); color: var(--mp-brand-ink); font-size: 12px; font-weight: 600; line-height: 1.3; }
      |.mp-token-text { display: block; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
      |.mp-token-remove { justify-content: center; width: 18px; height: 18px; flex-shrink: 0; padding: 0; border: 0; border-radius: 5px; background-color: transparent; color: inherit; cursor: pointer; }
      |.mp-token-remove:hover { background-color: var(--mp-brand-border); }
      |.mp-token-remove:focus-visible { box-shadow: 0 0 0 2px var(--mp-focus-ring); }
      |.mp-token-input { width: auto; min-width: 90px; padding: 4px 0 4px 5px; }
      |.mp-combo-group { padding: 10px 10px 4px; font-size: 11px; font-weight: 800; letter-spacing: 0.5px; text-transform: uppercase; color: var(--mp-ink-muted); }
      |.mp-combo-option:hover { background-color: var(--mp-surface-alt); }
      |.mp-combo-option-active { background-color: var(--mp-surface-hover); }
      |.mp-combo-option-active:hover { background-color: var(--mp-surface-hover); }
      |.mp-combo-option-selected .mp-combo-label { color: var(--mp-brand-ink); }
      |.mp-combo-text { flex-direction: column; gap: 2px; flex-grow: 1; min-width: 0; }
      |.mp-combo-label { font-size: 14px; font-weight: 600; color: var(--mp-ink); line-height: 1.3; }
      |.mp-combo-meta { font-size: 12px; color: var(--mp-ink-muted); line-height: 1.35; }
      |.mp-combo-mark { background-color: var(--mp-amber-soft); color: var(--mp-amber-ink); border-radius: 3px; }
      |.mp-combo-empty { flex-direction: column; align-items: center; gap: 10px; padding: 22px 16px; color: var(--mp-ink-muted); font-size: 13px; }
      |.mp-combo-footer { flex-direction: row; justify-content: space-between; gap: 10px; padding: 7px 12px; border-top: 1px solid var(--mp-border); background-color: var(--mp-surface-alt); font-size: 11px; color: var(--mp-ink-muted); }
      |""".stripMargin
