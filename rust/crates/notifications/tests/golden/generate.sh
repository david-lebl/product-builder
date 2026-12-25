#!/usr/bin/env bash
# Regenerates the Scala e-mail goldens (see GenerateEmailGoldens.scala). Run from anywhere; needs scala-cli and the
# Mill compile outputs of modules.json.jvm and modules.notifications.02-o-templates.jvm under out/.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
repo="$(cd "$here/../../../../.." && pwd)"
out="$repo/out"
cp=$(python3 - "$out" <<'PY'
import json, sys, re
out = sys.argv[1]
entries = []
for m in ["modules/json/jvm", "modules/notifications/02-o-templates/jvm"]:
    for e in json.load(open(f"{out}/{m}/compileClasspath.json"))["value"]:
        p = re.sub(r"^(ref:v\d+:[0-9a-f]+:|q)", "", e)
        if p not in entries: entries.append(p)
entries += [f"{out}/modules/json/jvm/compile.dest/classes",
            f"{out}/modules/notifications/02-o-templates/jvm/compile.dest/classes"]
print(":".join(entries))
PY
)
scala-cli run "$here/GenerateEmailGoldens.scala" --server=false --scala 3.9.0 --jvm system \
  --extra-jars "$cp" --main-class GenerateEmailGoldens -- "$repo"
rm -rf "$here/.bsp" "$here/.scala-build"
