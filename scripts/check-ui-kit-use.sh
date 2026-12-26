#!/usr/bin/env bash
# Fails when code outside ui/kit writes a control with the kit's CSS classes instead of using the kit's
# component. If a component lacks an option, add it to ui/kit. See docs/architecture/ui-component-catalog.md.
set -euo pipefail
cd "$(dirname "$0")/.."

status=0

# refuse <what to use> <pattern> <paths…>: lists the lines that match and marks the run as failed.
refuse() {
  local use=$1 pattern=$2 found code=0
  shift 2
  found=$(git grep -nE "$pattern" -- "$@" ':!ui/kit/') || code=$?
  case $code in
    0)
      echo "$use"
      echo "$found"
      status=1
      ;;
    1) ;;
    *) exit "$code" ;;
  esac
}

sources=('ui/*/src/main/*.scala' 'apps/*/src/main/*.scala')
end='($|[^a-z-])'

refuse "Use TextField, Button, IconButton, … from ui/kit instead of their CSS classes:" \
  "(^|[^a-z-])mp-(input|btn|icon-btn)$end" "${sources[@]}"

# A theme may place a component of the kit (`.mp-finish > .mp-check`); a view may not rebuild one.
refuse "Use the component of ui/kit (Card, Badge, Alert, Tabs, Checkbox, Dialog, …) instead of its CSS classes:" \
  "\"([^\"]* )?mp-(card|badge|alert|tab|tabs|check|switch|choice|choices|chip|empty|kpi|facts|avatar|dialog|drawer|menu|toast|drop-zone|meter|progress|spinner)[ \"]" \
  "${sources[@]}" ':!*Theme.scala'

refuse "Use RadioGroup, Checkbox, SearchField, DateField or FileDrop from ui/kit instead of a bare input:" \
  '(typ|tpe) *:= *"(checkbox|radio|date|file|search)"' "${sources[@]}"

if [ "$status" -eq 0 ]; then echo "No hand-written kit components outside ui/kit."; fi
exit "$status"
