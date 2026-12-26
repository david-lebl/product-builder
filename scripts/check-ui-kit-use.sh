#!/usr/bin/env bash
# Fails when code outside ui/kit writes an input, a button, a dialog, a card, tabs or another kit component by hand instead of using the kit's component. If a component lacks an option, add it to ui/kit. See docs/architecture/ui-component-catalog.md.
set -euo pipefail
cd "$(dirname "$0")/.."

status=0
found=$(git grep --untracked -nE '[" ]mp-(input|btn|icon-btn|choices?|check|pick|card-btn|ms|tag|modal|overlay|dialog|drawer|popover|toasts?|alert|progress)([" -]|$)|[" ]mp-(card(-(sm|head|title|actions))?|tabs?|disclosure|accordion|badge|avatar|empty|stat(-grid)?|kv|stepper|crumbs?|pager|split(-(list|handle|detail))?|dropzone)([" ]|$)|(^|[^A-Za-z.])(checkbox|radio)([.(]|$)' -- 'ui/*/src/main/*.scala' 'apps/*/src/main/*.scala' ':!ui/kit/') || status=$?
case $status in
  0)
    echo "Use TextField, Button, ChoiceGroup, Checkbox, Dialog, Alert, Card, Tabs, Badge, … from ui/kit instead of raw elements and CSS classes:"
    echo "$found"
    exit 1
    ;;
  1) echo "No hand-written kit components outside ui/kit." ;;
  *) exit "$status" ;;
esac
