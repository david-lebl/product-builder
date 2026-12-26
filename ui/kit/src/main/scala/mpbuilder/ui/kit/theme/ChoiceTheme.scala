package mpbuilder.ui.kit.theme

/** CSS of the choices (`Checkbox`, `RadioGroup`, `ComboBox`, …); part of `KitTheme.css`. */
object ChoiceTheme:

  val css: String =
    """.mp-check-row { flex-direction: row; align-items: flex-start; gap: 6px; }
      |.mp-check { position: relative; flex-direction: row; align-items: flex-start; gap: 9px; min-width: 0; color: var(--mp-ink); font-size: 14px; line-height: 20px; cursor: pointer; }
      |.mp-check-text { gap: 2px; flex: 1 1 auto; min-width: 0; }
      |.mp-check-label { flex-wrap: wrap; gap: 0 4px; }
      |.mp-check-label a { color: var(--mp-brand); text-decoration: underline; }
      |.mp-choice-note { font-size: 12px; line-height: 1.4; color: var(--mp-ink-muted); }
      |.mp-choices-sm .mp-check, .mp-choices-sm > .mp-choice { font-size: 13px; }
      |.mp-check-off, .mp-check:has(> input:disabled) { cursor: not-allowed; color: var(--mp-ink-muted); }
      |.mp-check-box, .mp-radio, .mp-switch { -webkit-appearance: none; appearance: none; display: grid; place-content: center; flex-shrink: 0; margin: 1px 0; border: 1px solid var(--mp-border-strong); background-color: var(--mp-surface); color: #ffffff; cursor: inherit; transition: background-color 120ms ease-out, border-color 120ms ease-out, box-shadow 120ms ease-out; }
      |.mp-check-box, .mp-radio { width: 18px; height: 18px; }
      |.mp-check-box { border-radius: 5px; }
      |.mp-radio { border-radius: 999px; }
      |.mp-check:hover > :is(.mp-check-box, .mp-radio):enabled { border-color: var(--mp-brand); }
      |.mp-check-box:checked, .mp-check-box:indeterminate, .mp-radio:checked, .mp-switch:checked { border-color: var(--mp-brand); background-color: var(--mp-brand); }
      |.mp-check-box:checked::before { content: ""; width: 5px; height: 9px; margin-top: -2px; border: solid currentColor; border-width: 0 2px 2px 0; transform: rotate(45deg); }
      |.mp-check-box:indeterminate::before { content: ""; width: 9px; height: 2px; background-color: currentColor; }
      |.mp-radio:checked::before { content: ""; width: 7px; height: 7px; border-radius: 999px; background-color: currentColor; }
      |.mp-switch { place-content: center start; width: 34px; height: 20px; margin: 0; padding: 0 2px; border-radius: 999px; background-color: var(--mp-border-strong); }
      |.mp-switch::before { content: ""; width: 14px; height: 14px; border-radius: 999px; background-color: #ffffff; box-shadow: 0 1px 2px var(--mp-shadow-md); transition: transform 140ms ease-out; }
      |.mp-switch:checked::before { transform: translateX(14px); }
      |:is(.mp-check-box, .mp-radio, .mp-switch):focus-visible { outline: none; border-color: var(--mp-brand); box-shadow: 0 0 0 3px var(--mp-focus-ring); }
      |:is(.mp-check-box, .mp-radio, .mp-switch):disabled { opacity: 0.55; }
      |:is(.mp-check-box, .mp-switch)[aria-invalid="true"], [aria-invalid="true"] > * > .mp-choice > :is(.mp-check-box, .mp-radio) { border-color: var(--mp-rose); }
      |.mp-choices { gap: 9px; }
      |.mp-choices-row { flex-direction: row; flex-wrap: wrap; gap: 8px 18px; }
      |.mp-choices-cards { --gap: 10px; display: grid; gap: var(--gap); grid-template-columns: repeat(auto-fill, minmax(min(100%, max(210px, calc((100% - (var(--columns) - 1) * var(--gap)) / var(--columns)))), 1fr)); }
      |.mp-choices-cards > .mp-choice { align-items: center; gap: 12px; padding: 12px 14px; border: 1px solid var(--mp-border-strong); border-radius: 12px; background-color: var(--mp-surface); transition: border-color 120ms ease-out, background-color 120ms ease-out, box-shadow 120ms ease-out; }
      |.mp-choices-cards.mp-choices-sm > .mp-choice { gap: 9px; padding: 8px 11px; }
      |.mp-choices-cards > .mp-choice .mp-check-label { font-weight: 600; }
      |.mp-choices-cards > .mp-choice:not(.mp-check-off):hover { border-color: var(--mp-ink-muted); }
      |.mp-choices-cards > .mp-choice:has(> input:checked), .mp-choices-cards > .mp-choice:has(> input:checked):hover { border-color: var(--mp-brand); background-color: var(--mp-brand-soft); box-shadow: 0 0 0 1px var(--mp-brand); }
      |.mp-choices-cards > .mp-choice:has(> input:focus-visible) { box-shadow: 0 0 0 3px var(--mp-focus-ring); }
      |.mp-choices-cards > .mp-check-off { opacity: 0.6; }
      |[aria-invalid="true"] > .mp-choices-cards > .mp-choice { border-color: var(--mp-rose); }
      |:is(.mp-choices-pills, .mp-choices-seg) > .mp-choice > input { position: absolute; inset: 0; width: 100%; height: 100%; margin: 0; opacity: 0; }
      |:is(.mp-choices-pills, .mp-choices-seg) > .mp-choice > .mp-check-text { flex-grow: 0; }
      |.mp-choices-seg > .mp-choice { min-width: max-content; }
      |.mp-choice > .mp-check-text ~ * { flex-shrink: 0; white-space: nowrap; font-variant-numeric: tabular-nums; }
      |.mp-choices-pills { flex-direction: row; flex-wrap: wrap; gap: 8px; }
      |.mp-choices-pills > .mp-choice { align-items: center; gap: 6px; min-height: 34px; padding: 5px 14px; border: 1px solid var(--mp-border); border-radius: 999px; background-color: var(--mp-surface); color: var(--mp-ink-secondary); font-family: inherit; font-size: 13px; font-weight: 600; line-height: 1.4; cursor: pointer; transition: all 140ms ease-out; }
      |.mp-choices-pills.mp-choices-sm { gap: 6px; }
      |.mp-choices-pills.mp-choices-sm > .mp-choice { min-height: 28px; padding: 3px 11px; font-size: 12px; }
      |.mp-choices-pills > .mp-choice:not(.mp-check-off):hover { border-color: var(--mp-brand-border); background-color: var(--mp-brand-soft); color: var(--mp-brand); }
      |.mp-choices-pills > .mp-choice:is(:has(> input:checked), [aria-pressed="true"]), .mp-choices-pills > .mp-choice:is(:has(> input:checked), [aria-pressed="true"]):not(.mp-check-off):hover { border-color: var(--mp-brand); background-color: var(--mp-brand); color: #ffffff; }
      |.mp-choices-pills > .mp-check-off { opacity: 0.55; cursor: not-allowed; }
      |.mp-choices-pills > .mp-choice:is(:has(> input:focus-visible), :focus-visible) { outline: none; border-color: var(--mp-brand); box-shadow: 0 0 0 3px var(--mp-focus-ring); }
      |[aria-invalid="true"] > .mp-choices-pills > .mp-choice { border-color: var(--mp-rose); }
      |.mp-choices-pills .mp-choice-note { color: inherit; opacity: 0.8; }
      |.mp-choice-count { min-width: 18px; justify-content: center; padding: 0 5px; border-radius: 999px; background-color: var(--mp-surface-hover); color: var(--mp-ink-secondary); font-size: 11px; line-height: 17px; font-variant-numeric: tabular-nums; }
      |.mp-field:has(> .mp-choices-seg) { flex: 0 0 auto; width: auto; max-width: 100%; }
      |.mp-choices-seg { flex-direction: row; align-self: flex-start; flex-wrap: wrap; max-width: 100%; gap: 2px; padding: 3px; border: 1px solid var(--mp-border); border-radius: 11px; background-color: var(--mp-surface-alt); }
      |.mp-choices-seg > .mp-choice { flex: 1 1 auto; align-items: center; justify-content: center; gap: 6px; min-height: 32px; padding: 4px 14px; border-radius: 8px; color: var(--mp-ink-muted); font-size: 13px; font-weight: 700; line-height: 1.2; text-align: center; transition: all 140ms ease-out; }
      |.mp-choices-seg.mp-choices-sm > .mp-choice { min-height: 24px; padding: 2px 10px; font-size: 12px; }
      |.mp-choices-seg > .mp-choice:not(.mp-check-off):hover { color: var(--mp-ink); }
      |.mp-choices-seg > .mp-choice:has(> input:checked) { background-color: var(--mp-surface); color: var(--mp-ink); box-shadow: 0 0 0 1px var(--mp-border-strong), 0 1px 3px 0 var(--mp-shadow-md); }
      |.mp-choices-seg > .mp-check-off { opacity: 0.6; }
      |.mp-choices-seg > .mp-choice:has(> input:focus-visible) { box-shadow: 0 0 0 3px var(--mp-focus-ring); }
      |.mp-input-box-combo { position: relative; cursor: pointer; }
      |.mp-input-box-combo:has([aria-expanded="true"]) { border-color: var(--mp-brand); }
      |.mp-input-box-combo .mp-input-native { cursor: pointer; text-overflow: ellipsis; }
      |.mp-input-box-combo .mp-input-native[aria-expanded="true"] { cursor: text; }
      |.mp-input-box-combo:has(.mp-input-native:read-only) { cursor: auto; }
      |.mp-input-box-combo:has(.mp-input-native:read-only) .mp-input-chevron { display: none; }
      |.mp-input-box-combo > .mp-popup { left: -1px; right: -1px; }
      |.mp-combo-value { flex: 1 1 0; min-width: 0; padding: 7px 0; }
      |.mp-combo-value > .mp-input-native { flex: none; width: 100%; padding: 0; font-weight: 600; }
      |.mp-combo-value > .mp-option-meta { display: block; width: 0; min-width: 100%; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
      |.mp-options { flex-direction: column; overflow: hidden; cursor: default; }
      |.mp-options-list { gap: 0; max-height: min(340px, 50vh); overflow-y: auto; overscroll-behavior: contain; padding: 4px; }
      |.mp-options-group { padding: 10px 10px 4px; font-size: 11px; font-weight: 800; letter-spacing: 0.5px; text-transform: uppercase; color: var(--mp-ink-muted); }
      |.mp-option { flex-direction: row; align-items: center; gap: 11px; padding: 8px 10px; border-radius: 8px; cursor: pointer; }
      |.mp-option-active { background-color: var(--mp-surface-hover); }
      |.mp-option[aria-selected="true"] .mp-option-name { color: var(--mp-brand-ink); }
      |.mp-option-text { flex: 1 1 0; min-width: 0; gap: 1px; }
      |.mp-option-name { display: block; font-size: 14px; font-weight: 600; line-height: 1.35; }
      |.mp-option-name > * { display: inline; white-space: pre-wrap; }
      |.mp-option-name > mark { border-radius: 3px; background-color: var(--mp-amber-soft); color: var(--mp-amber-ink); }
      |.mp-option-meta { font-size: 12px; line-height: 1.4; color: var(--mp-ink-muted); }
      |.mp-option-start, .mp-option-end, .mp-option-tick { flex-shrink: 0; }
      |.mp-option-end { font-size: 13px; font-weight: 600; font-variant-numeric: tabular-nums; color: var(--mp-ink-secondary); white-space: nowrap; }
      |.mp-option-tick { width: 16px; color: var(--mp-brand); }
      |.mp-option-box { justify-content: center; width: 17px; height: 17px; flex-shrink: 0; border: 1px solid var(--mp-border-strong); border-radius: 5px; background-color: var(--mp-surface); color: #ffffff; }
      |[aria-selected="true"] > .mp-option-box { border-color: var(--mp-brand); background-color: var(--mp-brand); }
      |.mp-options-empty { align-items: center; padding: 18px 16px 22px; font-size: 13px; color: var(--mp-ink-muted); }
      |.mp-options-foot { flex-direction: row; justify-content: space-between; gap: 10px; padding: 7px 12px; border-top: 1px solid var(--mp-border); background-color: var(--mp-surface-alt); font-size: 11px; color: var(--mp-ink-muted); }
      |.mp-chips { flex: 1 1 0; flex-direction: row; flex-wrap: wrap; align-items: center; gap: 5px; min-width: 0; padding: 5px 0; }
      |.mp-chips > .mp-input-native { flex: 1 1 70px; padding: 3px 0; }
      |.mp-chip { gap: 3px; max-width: 100%; padding: 2px 3px 2px 9px; border: 1px solid var(--mp-brand-border); border-radius: 7px; background-color: var(--mp-brand-soft); color: var(--mp-brand-ink); font-size: 12px; font-weight: 600; line-height: 1.5; }
      |.mp-chip:not(:has(button)) { padding-right: 9px; }
      |.mp-chip > .mp-input-action { width: 20px; height: 20px; color: inherit; }
      |.mp-input-box-sm .mp-chips { padding: 3px 0; }
      |""".stripMargin
